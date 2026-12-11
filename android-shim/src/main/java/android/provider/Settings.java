package android.provider;

import android.content.ContentResolver;

/**
 * Android's system settings. On the desktop the only ones asked for are the device's name (shown to phones as the
 * screen they cast to): the computer's name.
 */
public final class Settings {
    private Settings() {
    }

    static String get(String name) {
        if ("bluetooth_name".equals(name) || "device_name".equals(name)) {
            return windows.Platform.computerName();
        }
        return null;
    }

    public static final class System {
        public static String getString(ContentResolver resolver, String name) {
            return get(name);
        }

        public static boolean putString(ContentResolver resolver, String name, String value) {
            return false;
        }
    }

    public static final class Secure {
        public static String getString(ContentResolver resolver, String name) {
            return get(name);
        }

        public static boolean putString(ContentResolver resolver, String name, String value) {
            return false;
        }
    }

    public static final class Global {
        public static String getString(ContentResolver resolver, String name) {
            return get(name);
        }
    }
}
