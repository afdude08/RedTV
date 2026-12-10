package android.content.pm;

import android.util.AndroidException;

public class PackageManager {
    public static final int GET_META_DATA = 0x80;
    public static final int PERMISSION_GRANTED = 0;
    public static final int PERMISSION_DENIED = -1;
    public static final String FEATURE_LEANBACK = "android.software.leanback";
    public static final String FEATURE_TOUCHSCREEN = "android.hardware.touchscreen";

    /** App version reported to the engine; set from the launcher. */
    public static volatile String sVersionName = "1.0.0";
    public static volatile int sVersionCode = 1;

    public static class NameNotFoundException extends AndroidException {
        public NameNotFoundException() { }
        public NameNotFoundException(String name) { super(name); }
    }

    public PackageInfo getPackageInfo(String packageName, int flags) throws NameNotFoundException {
        if (!android.content.Context.PACKAGE_NAME.equals(packageName)) throw new NameNotFoundException(packageName);
        PackageInfo info = new PackageInfo();
        info.packageName = packageName;
        info.versionName = sVersionName;
        info.versionCode = sVersionCode;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = packageName;
        return info;
    }

    public ApplicationInfo getApplicationInfo(String packageName, int flags) throws NameNotFoundException {
        getPackageInfo(packageName, flags);
        ApplicationInfo a = new ApplicationInfo();
        a.packageName = packageName;
        return a;
    }

    public boolean hasSystemFeature(String name) { return false; }
}
