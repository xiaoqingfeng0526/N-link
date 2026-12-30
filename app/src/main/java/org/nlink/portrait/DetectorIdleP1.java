package org.nlink.portrait;

import ai.onnxruntime.OrtSession;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Exclusive handoff of one CPU YuNet graph. No input, result, face or image keys. */
public final class DetectorIdleP1 {
    private DetectorIdleP1() {}
    private static long generation;
    private static Slot idle;
    private static final class Timer {
        static final ScheduledThreadPoolExecutor worker = create();
        private static ScheduledThreadPoolExecutor create() {
            ScheduledThreadPoolExecutor t = new ScheduledThreadPoolExecutor(1, r -> {
                Thread thread = new Thread(r, "nlink-detector-expiry");
                thread.setDaemon(true);
                return thread;
            });
            t.setRemoveOnCancelPolicy(true);
            t.setKeepAliveTime(10, TimeUnit.SECONDS);
            t.allowCoreThreadTimeOut(true);
            return t;
        }
    }
    private static final class Slot implements Runnable {
        final OrtSession session;
        final String root;
        final long since = System.nanoTime();
        ScheduledFuture<?> timeout;
        Slot(OrtSession s, String root) { this.session = s; this.root = root; }
        public void run() {
            synchronized (DetectorIdleP1.class) {
                if (idle != this) return;
                idle = null;
            }
            dispose(session);
        }
    }
    static synchronized long epoch() { return generation; }
    static synchronized OrtSession take(String root, long epoch) {
        if (generation != epoch || idle == null || !idle.root.equals(root)
                || System.nanoTime() - idle.since >= TimeUnit.SECONDS.toNanos(5)) return null;
        Slot slot = idle;
        idle = null;
        slot.timeout.cancel(false);
        return slot.session;
    }
    static synchronized boolean offer(OrtSession session, String root, long epoch) {
        if (generation != epoch || idle != null) return false;
        Slot slot = new Slot(session, root);
        slot.timeout = Timer.worker.schedule(slot, 5, TimeUnit.SECONDS);
        idle = slot;
        return true;
    }
    public static synchronized void invalidate() {
        generation++;
        if (idle == null) return;
        Slot stale = idle;
        idle = null;
        stale.timeout.cancel(false);
        Timer.worker.execute(() -> dispose(stale.session));
    }
    private static void dispose(OrtSession s) {
        try { s.close(); } catch (Exception ignored) { }
    }
}
