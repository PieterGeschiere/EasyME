package dev.easyme.db;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Single-threaded, strictly FIFO write queue with head-of-line retry.
 *
 * <p>Every persistence mutation (drive snapshots, attach/detach, network delete, upgrades) goes through
 * this queue. A task that reports failure is retried <em>in place</em> with backoff, so a failed older write
 * can never be applied after a newer write for the same drive (stale-overwrite) and can never be dropped.
 */
public final class OrderedWriter {
    private record Task(String name, BooleanSupplier body) {
    }

    private static final long MAX_BACKOFF_MS = 5_000L;

    private final Logger logger;
    private final LinkedBlockingQueue<Task> queue = new LinkedBlockingQueue<>();
    private final Thread worker;
    private final long initialBackoffMs;
    private final Object sleepLock = new Object();
    private volatile boolean stopping;
    private volatile int failedOnShutdown;

    public OrderedWriter(Logger logger) {
        this(logger, 250L);
    }

    public OrderedWriter(Logger logger, long initialBackoffMs) {
        this.logger = logger;
        this.initialBackoffMs = Math.max(1L, initialBackoffMs);
        this.worker = new Thread(this::run, "EasyME-DB-Writer");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    /**
     * Enqueues a write. {@code body} must return {@code true} on success and {@code false} if it should be retried.
     */
    public void submit(String name, BooleanSupplier body) {
        queue.add(new Task(name, body));
    }

    public int pending() {
        return queue.size();
    }

    private void run() {
        while (true) {
            Task task;
            try {
                task = queue.poll(200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                task = null;
            }
            if (task == null) {
                if (stopping && queue.isEmpty()) {
                    return;
                }
                continue;
            }
            execute(task);
        }
    }

    private void execute(Task task) {
        long backoff = initialBackoffMs;
        int attempts = 0;
        while (true) {
            attempts++;
            boolean ok;
            try {
                ok = task.body().getAsBoolean();
            } catch (RuntimeException e) {
                logger.log(Level.SEVERE, "EasyME write '" + task.name() + "' threw", e);
                ok = false;
            }
            if (ok) {
                if (attempts > 1) {
                    logger.info("EasyME write '" + task.name() + "' succeeded after " + attempts + " attempts.");
                }
                return;
            }
            if (stopping) {
                // Shutdown: bounded effort, then report. Never spin forever.
                if (attempts >= 3) {
                    failedOnShutdown++;
                    logger.severe("EasyME write '" + task.name() + "' could NOT be persisted at shutdown.");
                    return;
                }
            } else {
                logger.warning("EasyME write '" + task.name() + "' failed (attempt " + attempts
                        + "); retrying in " + backoff + "ms. " + queue.size() + " write(s) queued behind it.");
                synchronized (sleepLock) {
                    try {
                        if (!stopping) {
                            sleepLock.wait(backoff);
                        }
                    } catch (InterruptedException ignored) {
                        // loop re-checks `stopping`
                    }
                }
                backoff = Math.min(MAX_BACKOFF_MS, backoff * 2);
            }
        }
    }

    /**
     * Drains the queue (bounded retries per task) and stops the worker.
     *
     * @return the number of writes that could not be persisted
     */
    public int shutdown(long timeoutMs) {
        stopping = true;
        synchronized (sleepLock) {
            sleepLock.notifyAll();
        }
        try {
            worker.join(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        int stillQueued = queue.size();
        if (worker.isAlive() || stillQueued > 0) {
            logger.severe("EasyME writer did not drain in time; " + stillQueued + " write(s) unpersisted.");
        }
        return failedOnShutdown + stillQueued;
    }
}
