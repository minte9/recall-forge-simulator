package dev.recallforge.simulator.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs one task per user, at most a given number at a time. Tasks only return
 * a result; everything that combines results stays on the calling thread.
 *
 * Returns or throws only when no started task is running anymore, so the
 * caller can safely release what the tasks were using. Running tasks are never
 * interrupted: that could lose the confirmation of a saved review.
 */
@Component
public class PopulationTaskRunner {

    static final String THREAD_PREFIX = "population-worker-";

    private static final Logger log =
        LoggerFactory.getLogger(PopulationTaskRunner.class);

    /** What became of one task: a value, or the exception it threw. */
    public record TaskResult<R>(int index, R value, Exception failure) {

        public boolean isFailed() {
            return failure != null;
        }
    }

    /** How many tasks can run at the same time; 0 without tasks. */
    public static int workers(int concurrency, int tasks) {
        return Math.min(concurrency, tasks);
    }

    /**
     * An exception only fails its own task. An {@link Error}, or interrupting
     * the calling thread, stops the run: started tasks finish and are still
     * reported, the others never start.
     *
     * With a single worker the tasks run on the calling thread.
     *
     * @param onCompleted called on the calling thread, in completion order
     * @return one result per item, in the order of the items
     * @throws IllegalStateException if an interruption left tasks unstarted;
     *     the calling thread is then still marked as interrupted
     */
    public <T, R> List<TaskResult<R>> run(
            List<T> items,
            int concurrency,
            Function<T, R> task,
            Consumer<TaskResult<R>> onCompleted) {

        int workers = workers(concurrency, items.size());

        if (workers > 1) {
            return new PooledRun<>(items, task, onCompleted).run(workers);
        }

        List<TaskResult<R>> results = new ArrayList<>(items.size());

        for (int i = 0; i < items.size(); i++) {

            TaskResult<R> result = execute(i, items.get(i), task);

            results.add(result);
            onCompleted.accept(result);
        }

        return results;
    }

    private static <T, R> TaskResult<R> execute(
            int index, T item, Function<T, R> task) {

        try {
            return new TaskResult<>(index, task.apply(item), null);
        } catch (Exception exception) {
            return new TaskResult<>(index, null, exception);
        }
    }

    /** Workers share only the stop flag; the rest is the calling thread's. */
    private static final class PooledRun<T, R> {

        private final List<T> items;
        private final Function<T, R> task;
        private final Consumer<TaskResult<R>> onCompleted;

        // Checked by each task when it starts, so a queued task is skipped
        // and a running one keeps its result. Future.cancel can't tell the
        // two apart.
        private final AtomicBoolean stopped = new AtomicBoolean();

        private final List<TaskResult<R>> results;

        private int skipped;
        private boolean interrupted;
        private Throwable fatal;

        PooledRun(
                List<T> items,
                Function<T, R> task,
                Consumer<TaskResult<R>> onCompleted) {

            this.items = items;
            this.task = task;
            this.onCompleted = onCompleted;
            this.results =
                new ArrayList<>(Collections.nCopies(items.size(), null));
        }

        List<TaskResult<R>> run(int workers) {

            ExecutorService pool = Executors.newFixedThreadPool(
                workers,
                Thread.ofPlatform().name(THREAD_PREFIX, 1).factory()
            );

            try {

                var completions =
                    new ExecutorCompletionService<TaskResult<R>>(pool);

                collect(completions, submit(completions));

            } finally {

                stopped.set(true);
                shutDown(pool);

                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }

            if (fatal instanceof Error error) {
                throw error;
            }
            if (fatal instanceof RuntimeException exception) {
                throw exception;
            }
            if (skipped > 0) {
                throw new IllegalStateException(
                    "Interrupted before " + skipped + " of "
                        + items.size() + " tasks were started");
            }

            return results;
        }

        private int submit(
                ExecutorCompletionService<TaskResult<R>> completions) {

            int submitted = 0;

            try {

                for (; submitted < items.size(); submitted++) {

                    int index = submitted;

                    completions.submit(() -> runUnlessStopped(index));
                }

            } catch (RuntimeException | Error problem) {
                // Such as no memory for another thread.
                stop(problem);
            }

            return submitted;
        }

        // On a worker thread; null if skipped.
        private TaskResult<R> runUnlessStopped(int index) {

            if (stopped.get()) {
                return null;
            }

            try {
                return execute(index, items.get(index), task);
            } catch (Error error) {
                stopped.set(true);
                throw error;
            }
        }

        // Every submitted task completes, also the skipped ones.
        private void collect(
                ExecutorCompletionService<TaskResult<R>> completions,
                int submitted) {

            int collected = 0;

            while (collected < submitted) {

                Future<TaskResult<R>> completed;

                try {
                    completed = completions.take();
                } catch (InterruptedException exception) {
                    interrupted = true;
                    stopped.set(true);
                    continue;
                }

                collected++;

                if (completed.state() == Future.State.FAILED) {
                    stop(completed.exceptionNow());
                } else {
                    record(completed.resultNow());
                }
            }
        }

        private void record(TaskResult<R> result) {

            if (result == null) {
                skipped++;
                return;
            }

            results.set(result.index(), result);

            try {
                onCompleted.accept(result);
            } catch (RuntimeException | Error problem) {
                stop(problem);
            }
        }

        private void stop(Throwable problem) {

            stopped.set(true);

            if (fatal == null) {
                fatal = problem;
            } else if (fatal != problem) {
                fatal.addSuppressed(problem);
            }
        }

        // Not ExecutorService.close(): when interrupted, it interrupts the
        // running tasks. No deadline either, as giving up would release users
        // that are still in use. Every request has timeouts of its own.
        private void shutDown(ExecutorService pool) {

            pool.shutdown();

            while (true) {

                try {

                    if (pool.awaitTermination(1, TimeUnit.MINUTES)) {
                        return;
                    }

                    log.warn("Still waiting for population workers to end");

                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }
        }
    }
}
