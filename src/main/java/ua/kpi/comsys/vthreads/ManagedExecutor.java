package ua.kpi.comsys.vthreads;

import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Keeps cancellable handles even for queued tasks and for CF suppliers. */
final class ManagedExecutor implements AutoCloseable {
    private final ExecutorService executor;
    private final Set<Future<?>> tasks = ConcurrentHashMap.newKeySet();
    private boolean closed;

    ManagedExecutor(ExecutorService executor) {
        this.executor = executor;
    }

    <T> Future<T> submit(Callable<T> callable) {
        return submit(callable, null);
    }

    synchronized <T> Future<T> submit(Callable<T> callable, BlockingQueue<Future<T>> completed) {
        if (closed) {
            throw new IllegalStateException("scoring engine is closed");
        }
        FutureTask<T> task = new FutureTask<>(callable) {
            @Override
            protected void done() {
                tasks.remove(this);
                if (completed != null) {
                    completed.add(this);
                }
            }
        };
        tasks.add(task);
        try {
            executor.execute(task);
        } catch (RuntimeException ex) {
            task.cancel(true);
            throw ex;
        }
        return task;
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            tasks.forEach(task -> task.cancel(true));
            executor.shutdownNow();
        }
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("risk agencies did not stop after interruption");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
