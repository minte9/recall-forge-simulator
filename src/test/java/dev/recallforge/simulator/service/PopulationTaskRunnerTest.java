package dev.recallforge.simulator.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import dev.recallforge.simulator.service.PopulationTaskRunner.TaskResult;

@Timeout(60)
class PopulationTaskRunnerTest {

    private final PopulationTaskRunner runner = new PopulationTaskRunner();

    /**
     * The tasks have ended when run() returns, but a worker thread can take a
     * moment longer to disappear.
     */
    @AfterEach
    void leavesNoWorkersBehind() throws InterruptedException {

        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName()
                    .startsWith(PopulationTaskRunner.THREAD_PREFIX)) {
                thread.join(5_000);
                assertThat(thread.isAlive()).isFalse();
            }
        }
    }

    /**
     * The barrier only opens when four tasks are running at once. They then
     * stay active for a while, so that a fifth one would be noticed.
     */
    @Test
    void reachesButNeverExceedsTheConcurrency() {

        var barrier = new CyclicBarrier(4);
        var active = new AtomicInteger();
        var peak = new AtomicInteger();

        var results = runner.run(numbers(20), 4, number -> {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            await(barrier);
            sleep(50);
            active.decrementAndGet();
            return number;
        }, result -> {});

        assertThat(results).noneMatch(TaskResult::isFailed).hasSize(20);
        assertThat(peak).hasValue(4);
    }

    /** Each task waits for the next one, so they finish in reverse. */
    @Test
    void returnsResultsInTheOrderOfTheItems() {

        var finished = IntStream.rangeClosed(0, 5)
            .mapToObj(i -> new CountDownLatch(1)).toList();
        finished.getLast().countDown();
        var completionOrder = new ArrayList<Integer>();

        var results = runner.run(numbers(5), 5, number -> {
            await(finished.get(number + 1));
            return "result " + number;
        }, result -> {
            // Only now may the one before it finish.
            completionOrder.add(result.index());
            finished.get(result.index()).countDown();
        });

        assertThat(completionOrder).containsExactly(4, 3, 2, 1, 0);
        assertThat(results).extracting(TaskResult::value).containsExactly(
            "result 0", "result 1", "result 2", "result 3", "result 4");
    }

    @Test
    void runsOnTheCallingThreadWithASingleWorker() {

        var events = new ArrayList<String>();
        var threads = new ArrayList<Thread>();

        for (var run : List.of(List.of(3, 1), List.of(1, 10))) {
            runner.run(numbers(run.getFirst()), run.getLast(), number -> {
                threads.add(Thread.currentThread());
                events.add("run " + number);
                return number;
            }, result -> events.add("done " + result.index()));
        }

        assertThat(threads).hasSize(4).containsOnly(Thread.currentThread());
        assertThat(events).containsExactly(
            "run 0", "done 0", "run 1", "done 1", "run 2", "done 2",
            "run 0", "done 0");
    }

    @Test
    void usesPlatformThreadsAndReportsOnTheCallingThread() {

        var reporters = new ArrayList<Thread>();

        var results = runner.run(
            numbers(4), 2, number -> Thread.currentThread(),
            result -> reporters.add(Thread.currentThread()));

        assertThat(results).extracting(TaskResult::value).allMatch(
            thread -> !thread.isVirtual()
                && thread != Thread.currentThread());
        assertThat(reporters).hasSize(4)
            .containsOnly(Thread.currentThread());
    }

    @Test
    void anExceptionOnlyFailsItsOwnTask() {

        for (int concurrency : List.of(1, 3)) {

            var results = runner.run(numbers(6), concurrency, number -> {
                if (number == 2) {
                    throw new IllegalArgumentException("Broken");
                }
                return number;
            }, result -> {});

            assertThat(results.get(2).failure())
                .isInstanceOf(IllegalArgumentException.class);
            assertThat(results).extracting(TaskResult::value)
                .containsExactly(0, 1, null, 3, 4, 5);
        }
    }

    @Test
    void handlesAnEmptyList() {
        assertThat(runner.run(List.of(), 5, item -> item, result -> {}))
            .isEmpty();
        assertThat(PopulationTaskRunner.workers(5, 0)).isZero();
    }

    /** Task 0 is still running when task 1 breaks the run. */
    @Test
    void anErrorLetsStartedTasksFinishAndStartsNoOthers() {

        var firstStarted = new CountDownLatch(1);
        var errorThrown = new CountDownLatch(1);
        var started = new CopyOnWriteArrayList<Integer>();
        var reported = new ArrayList<Integer>();

        assertThatThrownBy(() -> runner.run(numbers(50), 2, number -> {
            started.add(number);
            if (number == 0) {
                firstStarted.countDown();
                await(errorThrown);
                sleep(200);
            } else {
                await(firstStarted);
                errorThrown.countDown();
                throw new StackOverflowError("Broken");
            }
            return number;
        }, result -> reported.add(result.index())))
            .isInstanceOf(StackOverflowError.class);

        assertThat(started).containsExactlyInAnyOrder(0, 1);
        assertThat(reported).containsExactly(0);
    }

    @Test
    void aResultCanEndTheRunOnTheCallingThread() {

        var started = new ArrayList<Integer>();

        var results = runner.run(numbers(5), 1, number -> {
            started.add(number);
            return number;
        }, result -> result.value() == 1, result -> {});

        assertThat(started).containsExactly(0, 1);
        assertThat(results).extracting(TaskResult::index)
            .containsExactly(0, 1);
    }

    /**
     * Task 0 is still running when the result of task 1 ends the run, and
     * only finishes once that is known. Its result isn't lost.
     */
    @Test
    void admitsNoTaskAfterAResultEndedTheRun() {

        var firstStarted = new CountDownLatch(1);
        var runEnded = new CountDownLatch(1);
        var started = new CopyOnWriteArrayList<Integer>();

        var results = runner.run(numbers(50), 2, number -> {
            started.add(number);
            if (number == 0) {
                firstStarted.countDown();
                await(runEnded);
            } else {
                await(firstStarted);
            }
            return number;
        }, result -> result.index() == 1, result -> {
            // Reported after the stop flag was published.
            if (result.index() == 1) {
                runEnded.countDown();
            }
        });

        assertThat(started).containsExactlyInAnyOrder(0, 1);
        assertThat(results).extracting(TaskResult::value)
            .containsExactly(0, 1);
    }

    @Test
    void aBrokenStopConditionStopsTheRun() {

        for (int concurrency : List.of(1, 2)) {
            assertThatThrownBy(() -> runner.run(
                numbers(50), concurrency, number -> number,
                result -> {
                    throw new IllegalStateException("Condition");
                }, result -> {})).hasMessage("Condition");
        }
    }

    @Test
    void aBrokenCallbackStopsTheRun() {

        var started = new AtomicInteger();

        assertThatThrownBy(() -> runner.run(numbers(1000), 2, number -> {
            started.incrementAndGet();
            sleep(5);
            return number;
        }, result -> {
            throw new IllegalStateException("Callback");
        })).hasMessage("Callback");

        assertThat(started.get()).isLessThan(1000);
    }

    @Test
    void anInterruptionWaitsForRunningTasksWithoutInterruptingThem()
            throws Exception {

        var bothStarted = new CountDownLatch(2);
        var finish = new CountDownLatch(1);
        var started = new AtomicInteger();
        var workerInterrupted = new AtomicBoolean();
        var stillInterrupted = new AtomicBoolean();
        var reported = new CopyOnWriteArrayList<Integer>();
        var outcome = new CompletableFuture<Object>();

        var caller = new Thread(() -> {
            try {
                outcome.complete(runner.run(numbers(10), 2, number -> {
                    started.incrementAndGet();
                    bothStarted.countDown();
                    try {
                        finish.await(20, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        workerInterrupted.set(true);
                    }
                    return number;
                }, result -> reported.add(result.index())));
            } catch (Throwable problem) {
                stillInterrupted.set(Thread.currentThread().isInterrupted());
                outcome.completeExceptionally(problem);
            }
        });

        caller.start();

        try {
            await(bothStarted);
            caller.interrupt();

            assertThatThrownBy(
                () -> outcome.get(300, TimeUnit.MILLISECONDS))
                .isInstanceOf(TimeoutException.class);
        } finally {
            finish.countDown();
        }

        assertThatThrownBy(() -> outcome.get(10, TimeUnit.SECONDS))
            .hasRootCauseMessage(
                "Interrupted before 8 of 10 tasks were started");
        assertThat(started).hasValue(2);
        assertThat(reported).containsExactlyInAnyOrder(0, 1);
        assertThat(workerInterrupted).isFalse();
        assertThat(stillInterrupted).isTrue();
    }

    private static List<Integer> numbers(int count) {
        return IntStream.range(0, count).boxed().toList();
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Nothing happened in time");
            }
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
