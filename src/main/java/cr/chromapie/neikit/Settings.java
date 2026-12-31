package cr.chromapie.neikit;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.config.Property;

import cr.chromapie.neikit.preparation.PullPriority;

final class Settings {
    enum Corner {
        TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT;

        boolean right() {
            return this == TOP_RIGHT || this == BOTTOM_RIGHT;
        }

        boolean bottom() {
            return this == BOTTOM_LEFT || this == BOTTOM_RIGHT;
        }
    }

    private static final String HUD = "hud";
    private static final String LAN = "lan";
    static final String MACHINES = "machines";
    static final String RECIPE_TABS = "recipetabs";
    static final String PREPARATION = "preparation";
    private static final String PULL_PRIORITY = "pullPriority";
    private static final String TAB_ORDER = "order";
    private static final String TAB_TAIL = "tailOrder";
    private static final String TAB_HIDDEN = "hidden";
    private static final String[] EMPTY_LIST = {};
    private static final String HIDDEN_CATEGORIES = "hiddenCategories";
    private static final String[] DEFAULT_HIDDEN_CATEGORIES = {
            "codechicken.nei.recipe.ShapedRecipeHandler", "codechicken.nei.recipe.ShapelessRecipeHandler"
    };
    private static final String KEY = "neikit.config.";
    private static final String[] CORNERS = Arrays.stream(Corner.values()).map(Enum::name).toArray(String[]::new);

    static Configuration file;
    static boolean hudEnabled;
    static Corner corner;
    static int offsetX;
    static int offsetY;
    static int maxRows;
    static int maxWidth;
    static boolean showReusableItems;
    static boolean lanEnabled;
    static int lanPort;
    static boolean machineMarkers;
    static boolean inputHints;
    static boolean recipePreview;
    static int machineRadius;
    static float machineScale;
    static boolean machineOutline;
    static boolean processingProgress;
    static boolean machineCoordinates;
    static Set<String> hiddenCategories;
    static PullPriority pullPriority;
    static boolean autoRefill;
    static boolean mainInventoryOnly;
    static RecipeTabRules recipeTabs = RecipeTabRules.EMPTY;

    private static final String[] DESTINATIONS = Arrays.stream(PullPriority.values()).map(Enum::name).toArray(String[]::new);

    private Settings() {}

    static void initialize(File path) {
        file = new Configuration(path);
        configureCategories();
        sync();
    }

    static void reload() throws IOException {
        File path = file.getConfigFile();
        if (!Files.isReadable(path.toPath())) {
            throw new IOException("Cannot read " + path);
        }
        file = new ReloadedConfiguration(path);
        configureCategories();
        sync();
    }

    private static void configureCategories() {
        file.getCategory(HUD).setLanguageKey(KEY + HUD)
                .setPropertyOrder(Arrays.asList("enabled", "corner", "offsetX", "offsetY", "maxRows", "maxWidth",
                        "showReusableItems"));
        file.getCategory(LAN).setLanguageKey(KEY + LAN).setPropertyOrder(Arrays.asList("enabled", "port"));
        if (file.hasKey(MACHINES, "manualAssign")) file.getCategory(MACHINES).remove("manualAssign");
        file.getCategory(MACHINES).setLanguageKey(KEY + MACHINES)
                .setPropertyOrder(Arrays.asList("enabled", "processingProgress", "showCoordinates", "inputHints", "recipePreview",
                        "radius", "scale", "outline", HIDDEN_CATEGORIES));
        file.getCategory(RECIPE_TABS).setLanguageKey(KEY + RECIPE_TABS)
                .setPropertyOrder(Arrays.asList(TAB_ORDER, TAB_TAIL, TAB_HIDDEN));
        file.getCategory(PREPARATION).setLanguageKey(KEY + PREPARATION);
    }

    static void sync() {
        hudEnabled = file.getBoolean("enabled", HUD, true, "Show the live crafting plan in game.", KEY + "hud.enabled");
        Property position = file.get(HUD, "corner", Corner.TOP_LEFT.name(), "Corner of the scaled HUD.", CORNERS);
        position.setLanguageKey(KEY + "hud.corner");
        if (!Arrays.asList(CORNERS).contains(position.getString())) {
            position.set(Corner.TOP_LEFT.name());
        }
        corner = Corner.valueOf(position.getString());
        offsetX = file.getInt("offsetX", HUD, 8, 0, 1000, "Horizontal inset in scaled pixels.", KEY + "hud.offsetX");
        offsetY = file.getInt("offsetY", HUD, 8, 0, 1000, "Vertical inset in scaled pixels.", KEY + "hud.offsetY");
        maxRows = file.getInt("maxRows", HUD, 8, 1, 40, "Maximum number of visible steps.", KEY + "hud.maxRows");
        maxWidth = file.getInt("maxWidth", HUD, 220, 100, 500, "Maximum width in scaled pixels.", KEY + "hud.maxWidth");
        showReusableItems = file.getBoolean("showReusableItems", HUD, true,
                "Show reusable inputs alongside circuits on the HUD and machine markers.", KEY + "hud.showReusableItems");
        lanEnabled = file.getBoolean("enabled", LAN, false, "Share the crafting plan on the local IPv4 network.",
                KEY + "lan.enabled");
        lanPort = file.getInt("port", LAN, 8765, 1, 65535, "HTTP listening port.", KEY + "lan.port");
        machineMarkers = file.getBoolean("enabled", MACHINES, true, "Show crafting machine markers in the world.",
                KEY + "machines.enabled");
        processingProgress = file.getBoolean("processingProgress", MACHINES, true,
                "Show live processing progress on recipe rows in the HUD and world markers.", KEY + "machines.processingProgress");
        machineCoordinates = file.getBoolean("showCoordinates", MACHINES, false,
                "Show controller coordinates on machine markers.", KEY + "machines.showCoordinates");
        inputHints = file.getBoolean("inputHints", MACHINES, true,
                "Show remaining inputs for manual loading while a machine is open.", KEY + "machines.inputHints");
        recipePreview = file.getBoolean("recipePreview", MACHINES, false,
                "Show the focused recipe beside or below NEI bookmarks when space is available.", KEY + "machines.recipePreview");
        machineRadius = file.getInt("radius", MACHINES, 24, 1, 64, "Maximum distance from the player in blocks.",
                KEY + "machines.radius");
        machineScale = file.getFloat("scale", MACHINES, 1.0F, 0.5F, 2.0F,
                "Scale of the dynamic machine markers.", KEY + "machines.scale");
        if (!Float.isFinite(machineScale)) {
            machineScale = 1.0F;
        }
        machineOutline = file.getBoolean("outline", MACHINES, false,
                "Show readiness-colored machine outlines through walls.", KEY + "machines.outline");
        String[] hidden = file.getStringList(HIDDEN_CATEGORIES, MACHINES, DEFAULT_HIDDEN_CATEGORIES,
                "NEI category IDs hidden from machine markers.", null, KEY + "machines.hiddenCategories");
        hiddenCategories = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(hidden)));
        recipeTabs = new RecipeTabRules(
                file.getStringList(TAB_ORDER, RECIPE_TABS, EMPTY_LIST,
                        "Recipe tab IDs to place first, in this order. See neikit-recipe-tabs.txt.", null, KEY + "recipetabs.order"),
                file.getStringList(TAB_TAIL, RECIPE_TABS, EMPTY_LIST,
                        "Order of remaining tabs when the priority list has entries.", null, KEY + "recipetabs.tailOrder"),
                file.getStringList(TAB_HIDDEN, RECIPE_TABS, EMPTY_LIST,
                        "Recipe tab IDs to hide. Hidden tabs take precedence over the custom order.",
                        null, KEY + "recipetabs.hidden"));
        Property destination = file.get(PREPARATION, PULL_PRIORITY, PullPriority.PREPARATION_FIRST.name(),
                "Choose where to put materials pulled from a crafting tree.", DESTINATIONS);
        destination.setLanguageKey(KEY + PREPARATION + "." + PULL_PRIORITY);
        if (!Arrays.asList(DESTINATIONS).contains(destination.getString())) {
            destination.set(PullPriority.PREPARATION_FIRST.name());
        }
        pullPriority = PullPriority.valueOf(destination.getString());
        mainInventoryOnly = file.getBoolean("mainInventoryOnly", PREPARATION, true,
                "Use the 27 main inventory slots for preparation pulls, batches, Fill, Shift-click and scrolling.",
                KEY + "preparation.mainInventoryOnly");
        autoRefill = file.getBoolean("autoRefill", PREPARATION, true,
                "Stage missing intermediate materials from the linked ME network.", KEY + "preparation.autoRefill");
        if (file.hasChanged()) {
            file.save();
        }
    }

    static void cyclePullPriority() {
        file.getCategory(PREPARATION).get(PULL_PRIORITY).set(pullPriority.next().name());
        sync();
    }

    static void storeRecipeTabs(RecipeTabRules tabs) {
        if (tabs.sameAs(recipeTabs)) return;
        file.getCategory(RECIPE_TABS).get(TAB_ORDER).set(tabs.order.toArray(EMPTY_LIST));
        file.getCategory(RECIPE_TABS).get(TAB_TAIL).set(tabs.tail.toArray(EMPTY_LIST));
        file.getCategory(RECIPE_TABS).get(TAB_HIDDEN).set(tabs.hidden.toArray(EMPTY_LIST));
    }

    static void setCategoryDisplay(String id, boolean display) {
        Set<String> hidden = new LinkedHashSet<>(hiddenCategories);
        boolean changed = display ? hidden.remove(id) : hidden.add(id);
        if (changed) {
            file.getCategory(MACHINES).get(HIDDEN_CATEGORIES).set(hidden.toArray(new String[0]));
            sync();
        }
    }

    private static final class ReloadedConfiguration extends Configuration {
        ReloadedConfiguration(File path) {
            super(path);
            super.load();
        }

        @Override
        public void load() {
            // Load outside Forge's constructor so a syntax error preserves the current config and the disk edit.
        }
    }
}
