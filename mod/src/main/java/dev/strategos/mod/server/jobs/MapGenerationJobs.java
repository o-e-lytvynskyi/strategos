package dev.strategos.mod.server.jobs;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One worker and one waiting job for generation from immutable inputs. Results are consumed by the server tick. */
public final class MapGenerationJobs implements AutoCloseable {
    private final ThreadPoolExecutor executor =
            new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), job -> {
                Thread thread = new Thread(job, "strategos-map-generation");
                thread.setDaemon(true);
                return thread;
            });

    public <T> Future<T> submit(Callable<T> task) {
        return executor.submit(task);
    }

    public void purge() {
        executor.purge();
    }

    public boolean isShutdown() {
        return executor.isShutdown();
    }

    @Override
    public void close() {
        for (Runnable queued : executor.shutdownNow()) {
            if (queued instanceof Future<?> future) {
                future.cancel(false);
            }
        }
    }
}
