package android.content;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.content.res.Resources;

import java.io.File;

/**
 * The Windows "application": one context for the whole app. Data lives in
 * %APPDATA%\RedTV on Windows, ~/Library/Application Support/RedTV on macOS (override with -Dsmarttube.home=...).
 */
public class Context {
    public static final int MODE_PRIVATE = 0;
    public static final String CONNECTIVITY_SERVICE = "connectivity";
    public static final String AUDIO_SERVICE = "audio";
    public static final String POWER_SERVICE = "power";
    public static final String WINDOW_SERVICE = "window";
    public static final String ACTIVITY_SERVICE = "activity";
    public static final String INPUT_METHOD_SERVICE = "input_method";
    public static final String UI_MODE_SERVICE = "uimode";
    public static final String USB_SERVICE = "usb";

    public static final String PACKAGE_NAME = "com.liskovsoft.smarttubetv.windows";

    private static File sHome;
    private final Resources resources = new Resources();
    private final PackageManager packageManager = new PackageManager();
    private final AssetManager assets = new AssetManager();

    /**
     * The app was called SmartTube before: its data (settings, sign-in, search history, logs) moves to the new name's
     * folder once. Renamed when possible; if not (a file in use), copied, the old folder left as it is.
     */
    private static void moveOldHome(File old, File home) {
        if (home.exists() || !old.isDirectory()) {
            return;
        }
        if (old.renameTo(home)) {
            return;
        }
        try {
            java.nio.file.Path from = old.toPath(), to = home.toPath();
            try (java.util.stream.Stream<java.nio.file.Path> paths = java.nio.file.Files.walk(from)) {
                for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) paths::iterator) {
                    java.nio.file.Path target = to.resolve(from.relativize(p).toString());
                    if (java.nio.file.Files.isDirectory(p)) {
                        java.nio.file.Files.createDirectories(target);
                    } else {
                        try {
                            java.nio.file.Files.copy(p, target, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES);
                        } catch (java.io.IOException ignored) {
                            // e.g. a log file the old app still has open
                        }
                    }
                }
            }
        } catch (java.io.IOException e) {
            System.err.println("Couldn't copy the old SmartTube data folder: " + e);
        }
    }

    private static final ContentResolver sResolver = new ContentResolver();

    public ContentResolver getContentResolver() {
        return sResolver;
    }

    public static synchronized File homeDir() {
        if (sHome == null) {
            String custom = System.getProperty("smarttube.home");
            String appData = System.getenv("APPDATA");
            File base = appData != null ? new File(appData)
                    : windows.Platform.MAC ? new File(System.getProperty("user.home"), "Library/Application Support")
                    : new File(System.getProperty("user.home"));
            sHome = custom != null ? new File(custom) : new File(base, "RedTV");
            if (custom == null) {
                moveOldHome(new File(base, "SmartTube"), sHome);
            }
            sHome.mkdirs();
        }
        return sHome;
    }

    public Context getApplicationContext() { return this; }
    public Context getBaseContext() { return this; }
    public String getPackageName() { return PACKAGE_NAME; }
    public Resources getResources() { return resources; }
    public AssetManager getAssets() { return assets; }
    public PackageManager getPackageManager() { return packageManager; }
    public Object getSystemService(String name) { return null; }

    public SharedPreferences getSharedPreferences(String name, int mode) {
        return FileSharedPreferences.get(new File(new File(homeDir(), "shared_prefs"), name + ".properties"));
    }

    public File getFilesDir() { return mk(new File(homeDir(), "files")); }
    public File getCacheDir() { return mk(new File(homeDir(), "cache")); }
    public File getExternalCacheDir() { return getCacheDir(); }
    public File getExternalFilesDir(String type) { return mk(type == null ? getFilesDir() : new File(getFilesDir(), type)); }
    public File getDir(String name, int mode) { return mk(new File(homeDir(), "app_" + name)); }
    public File getDataDir() { return homeDir(); }

    public ApplicationInfo getApplicationInfo() {
        ApplicationInfo info = new ApplicationInfo();
        info.packageName = PACKAGE_NAME;
        info.dataDir = homeDir().getAbsolutePath();
        return info;
    }

    public final String getString(int resId) { return resources.getString(resId); }
    public final String getString(int resId, Object... formatArgs) { return resources.getString(resId, formatArgs); }
    public final CharSequence getText(int resId) { return resources.getString(resId); }

    public Context createConfigurationContext(android.content.res.Configuration overrideConfiguration) { return this; }

    private static File mk(File f) { f.mkdirs(); return f; }
}
