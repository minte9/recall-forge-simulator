package dev.recallforge.simulator.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PopulationExecutionGuardTest {

    @Test
    void shouldInitiallyBeIdle() {

        var guard = new PopulationExecutionGuard();

        assertFalse(guard.isRunning());
    }

    @Test
    void shouldAllowFirstExecution() {

        var guard = new PopulationExecutionGuard();

        assertTrue(guard.tryStart());
        assertTrue(guard.isRunning());
    }

    @Test
    void shouldRejectOverlappingExecution() {

        var guard = new PopulationExecutionGuard();

        assertTrue(guard.tryStart());
        assertFalse(guard.tryStart());
    }

    @Test
    void shouldAllowExecutionAfterFinish() {

        var guard = new PopulationExecutionGuard();

        assertTrue(guard.tryStart());

        guard.finish();

        assertFalse(guard.isRunning());
        assertTrue(guard.tryStart());
    }

    @Test
    void shouldAllowOnlyOneConcurrentExecution()
            throws Exception {

        var guard = new PopulationExecutionGuard();

        int threadCount = 20;

        var executor = Executors.newFixedThreadPool(
            threadCount
        );

        var startSignal = new CountDownLatch(1);

        try {

            List<Future<Boolean>> results =
                new ArrayList<>();

            for (int i = 0; i < threadCount; i++) {

                results.add(executor.submit(() -> {

                    startSignal.await();

                    return guard.tryStart();
                }));
            }

            startSignal.countDown();

            int successfulExecutions = 0;

            for (Future<Boolean> result : results) {

                if (result.get(5, TimeUnit.SECONDS)) {

                    successfulExecutions++;
                }
            }

            assertEquals(1, successfulExecutions);

        } finally {

            executor.shutdownNow();
        }
    }
}