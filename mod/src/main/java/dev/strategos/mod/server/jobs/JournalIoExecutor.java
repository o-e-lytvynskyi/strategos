package dev.strategos.mod.server.jobs;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The journal writer's single daemon worker (rule B4 keeps threads in this package): publications drain to disk in
 * order, off the server thread. {@link #close()} stops accepting work; already queued work still runs.
 */
public final class JournalIoExecutor implements AutoCloseable {
    private final ExecutorService executor;

    public JournalIoExecutor() {
        this("strategos-journal");
    }

    public JournalIoExecutor(String threadName) {
        this.executor = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, threadName);
            thread.setDaemon(true);
            return thread;
        });
    }

    public void execute(Runnable task) {
        executor.execute(task);
    }

    public CompletableFuture<Void> runAsync(Runnable task) {
        return CompletableFuture.runAsync(task, executor);
    }

    @Override
    public void close() {
        executor.shutdown();
    }
}
