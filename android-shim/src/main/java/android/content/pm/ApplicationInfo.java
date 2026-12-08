package android.content.pm;

public class ApplicationInfo {
    public static final int FLAG_DEBUGGABLE = 1 << 1;
    public String packageName;
    public String dataDir;
    public String sourceDir;
    public String nativeLibraryDir;
    public int flags;
    public int targetSdkVersion = 34;
    public int minSdkVersion = 21;
}
