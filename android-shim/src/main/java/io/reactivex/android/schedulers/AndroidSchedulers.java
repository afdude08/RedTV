package io.reactivex.android.schedulers;

import io.reactivex.Scheduler;
import io.reactivex.schedulers.Schedulers;

import java.util.concurrent.Executors;

/**
 * Windows stand-in for RxAndroid. Android's "main thread" becomes one dedicated thread;
 * the desktop UI can swap in its own UI-thread scheduler with {@link #setMainThreadScheduler}.
 */
public final class AndroidSchedulers {
    private static volatile Scheduler sMain = Schedulers.from(Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "main");
        t.setDaemon(true);
        return t;
    }));

    private AndroidSchedulers() { }

    public static Scheduler mainThread() { return sMain; }

    public static void setMainThreadScheduler(Scheduler scheduler) { sMain = scheduler; }
}
