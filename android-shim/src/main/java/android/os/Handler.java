package android.os;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Runs posted work on one shared scheduler thread (the Windows "main" thread for engine callbacks). */
public class Handler {
    private static final ScheduledExecutorService EXEC = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "main");
        t.setDaemon(true);
        return t;
    });
    private final Map<Runnable, ScheduledFuture<?>> pending = new ConcurrentHashMap<>();

    public Handler() { }
    public Handler(Looper looper) { }

    public final boolean post(Runnable r) { return postDelayed(r, 0); }

    public final boolean postDelayed(Runnable r, long delayMillis) {
        pending.put(r, EXEC.schedule(() -> { pending.remove(r); r.run(); }, Math.max(0, delayMillis), TimeUnit.MILLISECONDS));
        return true;
    }

    public final void removeCallbacks(Runnable r) {
        ScheduledFuture<?> f = pending.remove(r);
        if (f != null) f.cancel(false);
    }

    public final void removeCallbacksAndMessages(Object token) {
        for (ScheduledFuture<?> f : pending.values()) f.cancel(false);
        pending.clear();
    }

    public final Looper getLooper() { return Looper.getMainLooper(); }
}
