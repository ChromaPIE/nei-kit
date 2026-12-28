package cr.chromapie.neikit;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.Language;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.LongSerializationPolicy;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

final class LanServer {
    private static final String WEB_ROOT = "/assets/neikit/web/";
    private static final String PLAIN_TEXT = "text/plain; charset=utf-8";
    private static final Gson JSON = new GsonBuilder().setLongSerializationPolicy(LongSerializationPolicy.STRING).create();
    private static final String WEB_KEY = "neikit.web.";
    private static final String[] WEB_LABELS = { "title", "steps", "blocked", "live", "lost", "offline", "batch", "processed",
            "NO_TREE", "SNAPSHOT_OFF", "EMPTY", "COMPLETE", "GATHER", "READY", "STAGED", "WAITING",
            "ME_PENDING", "PROCESSED", "OUTPUT_UNCONFIRMED", "OUTPUT_CONFIRMED" };

    private HttpServer server;
    private ExecutorService executor;
    private Plan publishedPlan;
    private Language publishedLanguage;
    private String publishedMeStatus;
    private volatile byte[] snapshot;

    synchronized void start(int port) throws IOException {
        byte[] page = resource("index.html");
        byte[] css = resource("style.css");
        byte[] script = resource("app.js");
        server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 16);
        executor = Executors.newFixedThreadPool(2, task -> {
            Thread thread = new Thread(task, "NEI Kit HTTP");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(executor);
        server.createContext("/", exchange -> handle(exchange, page, css, script));
        snapshot = null;
        publishedPlan = null;
        server.start();
    }

    synchronized void close() {
        if (server != null) {
            server.stop(0);
            executor.shutdownNow();
            server = null;
            executor = null;
        }
    }

    synchronized boolean isOpen() {
        return server != null;
    }

    synchronized void publish(Plan plan, Language language, String meStatus) {
        if (server == null || (plan == publishedPlan && language.equals(publishedLanguage) && meStatus.equals(publishedMeStatus))) {
            return;
        }
        JsonObject state = JSON.toJsonTree(plan).getAsJsonObject();
        state.addProperty("language", language.getLanguageCode().replace('_', '-'));
        state.addProperty("direction", language.isBidirectional() ? "rtl" : "ltr");
        state.addProperty("meStatus", meStatus);
        JsonObject copy = new JsonObject();
        for (String label : WEB_LABELS) {
            copy.addProperty(label, I18n.format(WEB_KEY + label));
        }
        copy.addProperty("count", I18n.format(WEB_KEY + "count", plan.steps.size()));
        state.add("copy", copy);
        snapshot = bytes(JSON.toJson(state));
        publishedPlan = plan;
        publishedLanguage = language;
        publishedMeStatus = meStatus;
    }

    List<String> urls(int port) {
        List<String> urls = new ArrayList<>();
        try {
            for (InterfaceAddress address : localAddresses()) {
                urls.add("http://" + address.getAddress().getHostAddress() + ":" + port + "/");
            }
        } catch (SocketException e) {
            NeiKit.LOG.warn("Could not list LAN addresses", e);
        }
        return urls.isEmpty() ? Collections.singletonList("http://127.0.0.1:" + port + "/") : urls;
    }

    private void handle(HttpExchange exchange, byte[] page, byte[] css, byte[] script) throws IOException {
        try {
            if (!allowed(exchange)) {
                respond(exchange, 403, PLAIN_TEXT, bytes("Connect using the LAN IP address shown in Minecraft."));
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "GET");
                respond(exchange, 405, PLAIN_TEXT, bytes("Method not allowed"));
                return;
            }
            switch (exchange.getRequestURI().getRawPath()) {
                case "/":
                    respond(exchange, 200, "text/html; charset=utf-8", page);
                    break;
                case "/style.css":
                    respond(exchange, 200, "text/css; charset=utf-8", css);
                    break;
                case "/app.js":
                    respond(exchange, 200, "text/javascript; charset=utf-8", script);
                    break;
                case "/api/plan":
                    byte[] plan = snapshot;
                    if (plan == null) {
                        respond(exchange, 503, PLAIN_TEXT, bytes("Waiting for Minecraft"));
                    } else {
                        respond(exchange, 200, "application/json; charset=utf-8", plan);
                    }
                    break;
                default:
                    respond(exchange, 404, PLAIN_TEXT, bytes("Not found"));
            }
        } finally {
            exchange.close();
        }
    }

    private static boolean allowed(HttpExchange exchange) throws SocketException {
        InetSocketAddress target = exchange.getLocalAddress();
        InetAddress peer = exchange.getRemoteAddress().getAddress();
        String host = exchange.getRequestHeaders().getFirst("Host");
        if (!matchesHost(host, target.getAddress().getHostAddress(), target.getPort())
                && !(peer.isLoopbackAddress() && matchesHost(host, "localhost", target.getPort()))) {
            return false;
        }
        if (peer.isLoopbackAddress()) {
            return true;
        }
        if (isLanAddress(peer)) {
            for (InterfaceAddress address : localAddresses()) {
                int prefix = address.getNetworkPrefixLength();
                if (prefix > 0 && (ipv4(peer) ^ ipv4(address.getAddress())) >>> (32 - prefix) == 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesHost(String header, String host, int port) {
        return (host + ":" + port).equalsIgnoreCase(header) || port == 80 && host.equalsIgnoreCase(header);
    }

    private static List<InterfaceAddress> localAddresses() throws SocketException {
        List<InterfaceAddress> addresses = new ArrayList<>();
        for (NetworkInterface adapter : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (adapter.isUp()) {
                for (InterfaceAddress address : adapter.getInterfaceAddresses()) {
                    if (isLanAddress(address.getAddress())) {
                        addresses.add(address);
                    }
                }
            }
        }
        return addresses;
    }

    private static boolean isLanAddress(InetAddress address) {
        return address instanceof Inet4Address && (address.isSiteLocalAddress() || address.isLinkLocalAddress());
    }

    private static int ipv4(InetAddress address) {
        byte[] ip = address.getAddress();
        return (ip[0] & 255) << 24 | (ip[1] & 255) << 16 | (ip[2] & 255) << 8 | (ip[3] & 255);
    }

    private static void respond(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream input = LanServer.class.getResourceAsStream(WEB_ROOT + name)) {
            if (input == null) {
                throw new IOException("Missing web resource " + name);
            }
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) != -1) {
                data.write(buffer, 0, read);
            }
            return data.toByteArray();
        }
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
