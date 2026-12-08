package android.os;

/** Describes this Windows PC the way the engine expects an Android device to be described. */
public class Build {
    public static final String UNKNOWN = "unknown";
    public static final String MANUFACTURER = "Microsoft";
    public static final String BRAND = "Windows";
    public static final String MODEL = "Windows PC";
    public static final String DEVICE = "windows";
    public static final String PRODUCT = "windows";
    public static final String HARDWARE = System.getProperty("os.arch", "x86_64");
    public static final String BOARD = UNKNOWN;
    public static final String DISPLAY = System.getProperty("os.name", "Windows");
    public static final String FINGERPRINT = "windows/" + System.getProperty("os.version", "");
    public static final String ID = UNKNOWN;
    public static final String TYPE = "user";
    public static final String TAGS = "release-keys";
    public static final String[] SUPPORTED_ABIS = {"x86_64"};
    public static final String CPU_ABI = "x86_64";

    public static class VERSION {
        public static final int SDK_INT = 34;
        public static final String RELEASE = "14";
        public static final String CODENAME = "REL";
    }

    public static class VERSION_CODES {
        public static final int BASE = 1, KITKAT = 19, LOLLIPOP = 21, LOLLIPOP_MR1 = 22, M = 23, N = 24, N_MR1 = 25,
                O = 26, O_MR1 = 27, P = 28, Q = 29, R = 30, S = 31, S_V2 = 32, TIRAMISU = 33, UPSIDE_DOWN_CAKE = 34;
    }
}
