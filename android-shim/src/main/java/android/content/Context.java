package android.content;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.content.res.Resources;

import java.io.File;

/**
 * The Windows "application": one context for the whole app. Data lives in
 * %APPDATA%\SmartTube (override with -Dsmarttube.home=...).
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

    public static synchronized File homeDir() {
        if (sHome == null) {
            String custom = System.getProperty("smarttube.home");
            String appData = System.getenv("APPDATA");
            sHome = custom != null ? new File(custom)
                    : new File(appData != null ? appData : System.getProperty("user.home"), "SmartTube");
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
    public Object getContentResolver() { return null; }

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
