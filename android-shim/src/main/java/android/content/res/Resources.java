package android.content.res;

import java.util.HashMap;
import java.util.Map;

/** String/dimension resources for the Windows build, keyed by the ids in the engine's R classes. */
public class Resources {
    private static final Map<Integer, String> STRINGS = new HashMap<>();
    private final Configuration configuration = new Configuration();

    static {
        STRINGS.put(0x7f020001, "Log stored in %s");
        STRINGS.put(0x7f020002, "Logging to file started: %s");
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException() { }
        public NotFoundException(String name) { super(name); }
    }

    public static void putString(int id, String value) { STRINGS.put(id, value); }

    public String getString(int id) {
        String s = STRINGS.get(id);
        if (s == null) throw new NotFoundException("String resource ID #0x" + Integer.toHexString(id));
        return s;
    }

    public String getString(int id, Object... formatArgs) { return String.format(getString(id), formatArgs); }
    public CharSequence getText(int id) { return getString(id); }
    public float getDimension(int id) { return 16f; }
    public int getDimensionPixelSize(int id) { return 16; }
    public Configuration getConfiguration() { return configuration; }
    public void updateConfiguration(Configuration config, Object metrics) { }
    public static Resources getSystem() { return new Resources(); }
}
