package android.os;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Android's main thread on Windows: one dedicated thread ("android-main") that Handler, RxAndroid's
 * mainThread() and WebView callbacks all run on, so "am I on the main thread?" checks behave as on Android.
 */
public final class Looper {
    private static final Looper MAIN = new Looper();
    private static volatile Thread sMainThread;
    static final ScheduledExecutorService MAIN_EXECUTOR = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "android-main");
        t.setDaemon(true);
        sMainThread = t;
        return t;
    });

    private Looper() { }

    public static Looper getMainLooper() { return MAIN; }
    public static Looper myLooper() { return Thread.currentThread() == sMainThread ? MAIN : null; }
    public static void prepare() { }
    public static void loop() { }
    public static java.util.concurrent.ScheduledExecutorService mainExecutor() { return MAIN_EXECUTOR; }
    public Thread getThread() { return sMainThread; }
    public boolean isCurrentThread() { return Thread.currentThread() == sMainThread; }
}
