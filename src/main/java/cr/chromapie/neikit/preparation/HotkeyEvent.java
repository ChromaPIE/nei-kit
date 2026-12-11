package cr.chromapie.neikit.preparation;

import codechicken.nei.KeyManager;

public final class HotkeyEvent {
    private static final ThreadLocal<Integer> EVENT_KEY = new ThreadLocal<>();

    private HotkeyEvent() {}

    public static void run(int key, boolean repeat, Runnable action) {
        Integer previous = EVENT_KEY.get();
        EVENT_KEY.set(repeat ? Integer.MIN_VALUE : key);
        try {
            action.run();
        } finally {
            if (previous == null) EVENT_KEY.remove();
            else EVENT_KEY.set(previous);
        }
    }

    public static boolean matches(String binding) {
        Integer key = EVENT_KEY.get();
        return key == null || key == KeyManager.getKeyCode(binding);
    }
}
