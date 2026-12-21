package io.rungsmith.ignition.gitstudio.designer.client;

import javax.swing.SwingUtilities;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Runs Git RPC calls off the Swing EDT on daemon threads and delivers results on the EDT.
 */
public final class AsyncRunner {
    private static final AtomicInteger THREAD_SEQ = new AtomicInteger(1);
    private static volatile boolean synchronousForTests = false;

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "git-studio-rpc-" + THREAD_SEQ.getAndIncrement());
        t.setDaemon(true);
        return t;
    });

    private AsyncRunner() {
    }

    public static void setSynchronousForTests(boolean sync) {
        synchronousForTests = sync;
    }

    public static <T> void run(
        Callable<T> task,
        Consumer<T> onSuccess,
        Consumer<Throwable> onError
    ) {
        if (synchronousForTests) {
            try {
                T result = task.call();
                if (onSuccess != null) {
                    onSuccess.accept(result);
                }
            } catch (Throwable ex) {
                if (onError != null) {
                    onError.accept(ex);
                }
            }
            return;
        }

        EXECUTOR.submit(() -> {
            try {
                T result = task.call();
                if (onSuccess != null) {
                    SwingUtilities.invokeLater(() -> onSuccess.accept(result));
                }
            } catch (Throwable ex) {
                if (onError != null) {
                    SwingUtilities.invokeLater(() -> onError.accept(ex));
                }
            }
        });
    }
}
