package android.util;

import java.time.LocalTime;

/** Windows logger: writes to stderr. Verbosity via -Dsmarttube.log=v|d|i|w|e (default w). */
public final class Log {
    public static final int VERBOSE = 2, DEBUG = 3, INFO = 4, WARN = 5, ERROR = 6, ASSERT = 7;
    private static final int LEVEL = level(System.getProperty("smarttube.log", "w"));

    private Log() { }

    private static int level(String s) {
        switch (s.toLowerCase()) {
            case "v": return VERBOSE;
            case "d": return DEBUG;
            case "i": return INFO;
            case "e": return ERROR;
            default: return WARN;
        }
    }

    private static int print(int priority, String tag, String msg, Throwable tr) {
        if (priority < LEVEL) return 0;
        String p = "??VDIWEA".substring(priority, priority + 1);
        System.err.println(LocalTime.now() + " " + p + "/" + tag + ": " + msg);
        if (tr != null) tr.printStackTrace();
        return 1;
    }

    public static boolean isLoggable(String tag, int level) { return level >= LEVEL; }
    public static int v(String tag, String msg) { return print(VERBOSE, tag, msg, null); }
    public static int v(String tag, String msg, Throwable tr) { return print(VERBOSE, tag, msg, tr); }
    public static int d(String tag, String msg) { return print(DEBUG, tag, msg, null); }
    public static int d(String tag, String msg, Throwable tr) { return print(DEBUG, tag, msg, tr); }
    public static int i(String tag, String msg) { return print(INFO, tag, msg, null); }
    public static int i(String tag, String msg, Throwable tr) { return print(INFO, tag, msg, tr); }
    public static int w(String tag, String msg) { return print(WARN, tag, msg, null); }
    public static int w(String tag, String msg, Throwable tr) { return print(WARN, tag, msg, tr); }
    public static int w(String tag, Throwable tr) { return print(WARN, tag, "", tr); }
    public static int e(String tag, String msg) { return print(ERROR, tag, msg, null); }
    public static int e(String tag, String msg, Throwable tr) { return print(ERROR, tag, msg, tr); }
    public static int wtf(String tag, String msg) { return print(ASSERT, tag, msg, null); }
    public static int wtf(String tag, String msg, Throwable tr) { return print(ASSERT, tag, msg, tr); }
    public static int println(int priority, String tag, String msg) { return print(priority, tag, msg, null); }
    public static String getStackTraceString(Throwable tr) {
        if (tr == null) return "";
        java.io.StringWriter sw = new java.io.StringWriter();
        tr.printStackTrace(new java.io.PrintWriter(sw));
        return sw.toString();
    }
}
