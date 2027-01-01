package dev.recallforge.simulator.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

// Separate thread: a test stuck on a lock or latch is given up, not waited for.
@Timeout(value = 20, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class VirtualUserGuardTest {

    private final VirtualUserGuard guard = new VirtualUserGuard();

    @Test
    void refusesABusyUserWithConflict() {

        guard.reserve("user-1");

        assertThatThrownBy(() -> guard.reserve("user-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(e.getReason()).contains("user-1");
            });
    }

    @Test
    void freesTheUsersWhenClosed() {

        guard.reserve(List.of("user-1", "user-2")).close();

        assertFree("user-1", "user-2");
    }

    @Test
    void reservesNobodyWhenOneUserIsBusy() {

        guard.reserve("user-2");

        assertBusy(List.of("user-1", "user-2", "user-3"));

        assertFree("user-1", "user-3");
        assertBusy(List.of("user-2"));
    }

    @Test
    void freesTheUsersAfterAnException() {

        assertThatThrownBy(() -> {
            try (var reservation = guard.reserve("user-1")) {
                throw new IllegalStateException("Simulation failed");
            }
        }).isInstanceOf(IllegalStateException.class);

        assertFree("user-1");
    }

    @Test
    void closingAgainLeavesTheNextReservationAlone() {

        var first = guard.reserve(List.of("user-1", "user-2"));
        first.close();

        var second = guard.reserve("user-1");
        first.close();
        first.close();

        assertBusy(List.of("user-1"));
        assertFree("user-2");

        second.close();
        assertFree("user-1");
    }

    /** All hold their reservation at the barrier, or it is never passed. */
    @Test
    void differentUsersAreReservedAtTheSameTime() throws Exception {

        int threads = 8;
        var allReserved = new CyclicBarrier(threads);

        List<Callable<Void>> tasks = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            String user = "user-" + i;
            tasks.add(() -> {
                try (var reservation = guard.reserve(user)) {
                    allReserved.await(10, TimeUnit.SECONDS);
                }
                return null;
            });
        }

        try (ExecutorService executor =
                Executors.newFixedThreadPool(threads)) {
            for (Future<Void> task : executor.invokeAll(tasks)) {
                task.get();
            }
        }
    }

    /** Every attempt overlaps every other one, in a different order. */
    @Test
    void onlyOneOfManyOverlappingReservationsWins() throws Exception {

        int threads = 16;

        try (ExecutorService executor =
                Executors.newFixedThreadPool(threads)) {

            for (int round = 0; round < 100; round++) {

                var start = new CyclicBarrier(threads);
                var allTried = new CountDownLatch(threads);
                List<Callable<Boolean>> attempts = new ArrayList<>();

                for (int i = 0; i < threads; i++) {
                    List<String> users = List.of("own-" + i, "shared");
                    attempts.add(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        try (var reservation = guard.reserve(users)) {
                            allTried.countDown();
                            // Held until nobody can still be trying.
                            return allTried.await(10, TimeUnit.SECONDS);
                        } catch (ResponseStatusException e) {
                            allTried.countDown();
                            return false;
                        }
                    });
                }

                int winners = 0;
                for (Future<Boolean> attempt : executor.invokeAll(attempts)) {
                    winners += attempt.get() ? 1 : 0;
                }

                assertThat(winners).isEqualTo(1);
                assertFree("shared", "own-0", "own-15");
            }
        }
    }

    private void assertBusy(List<String> users) {
        assertThatThrownBy(() -> guard.reserve(users))
            .isInstanceOf(ResponseStatusException.class);
    }

    private void assertFree(String... users) {
        guard.reserve(List.of(users)).close();
    }
}
