package dev.recallforge.simulator.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.InOrder;
import org.springframework.web.server.ResponseStatusException;

import dev.recallforge.simulator.dto.*;
import dev.recallforge.simulator.generator.ExperimentRandom;
import dev.recallforge.simulator.generator.ExperimentRandom.SessionRandom;
import dev.recallforge.simulator.generator.PopulationGenerator;
import dev.recallforge.simulator.model.*;
import dev.recallforge.simulator.service.LearningSnapshotService;
import dev.recallforge.simulator.service.PopulationInitializationService;
import dev.recallforge.simulator.service.PopulationTaskRunner;
import dev.recallforge.simulator.service.SimulationAbortedException;
import dev.recallforge.simulator.service.SimulationCalendar;
import dev.recallforge.simulator.service.SimulationClockService;
import dev.recallforge.simulator.service.SimulationClockService.Advancement;
import dev.recallforge.simulator.service.VirtualUserGuard;
import dev.recallforge.simulator.statistics.LearningStatisticsAggregator;
import dev.recallforge.simulator.statistics.MultiDayStatisticsAggregator;

/** Scheduling only: which user advances to what time, in what order. */
@Timeout(60)
class MultiDaySimulationEngineTest {

    private static final VirtualUserProfile A = user("virtual-user-0001");
    private static final VirtualUserProfile B = user("virtual-user-0002");

    private final PopulationGenerator generator =
        mock(PopulationGenerator.class);
    private final PopulationInitializationService initialization =
        mock(PopulationInitializationService.class);
    private final PopulationSimulationEngine sessions =
        mock(PopulationSimulationEngine.class);
    private final SimulationClockService clocks =
        mock(SimulationClockService.class);

    private final VirtualUserGuard guard = new VirtualUserGuard();

    private final MultiDaySimulationEngine engine =
        new MultiDaySimulationEngine(
            generator, initialization, sessions, clocks,
            new SimulationCalendar("Europe/Bucharest", "09:00"),
            new MultiDayStatisticsAggregator(),
            mock(LearningSnapshotService.class),
            new LearningStatisticsAggregator(),
            guard,
            new PopulationTaskRunner());

    @BeforeEach
    void setUp() {
        when(generator.generate(any())).thenReturn(List.of(A, B));
        when(initialization.initialize(any(), anyInt())).thenReturn(
            new PopulationInitializationResult(2, 2, 0, 1, List.of(
                initialized(A), initialized(B))));
        when(clocks.advanceTo(any(), any())).thenAnswer(call ->
            new Advancement(call.getArgument(0), false));
        when(sessions.simulateUser(any(), any())).thenAnswer(call ->
            new UserSimulationResult(call.getArgument(0), session()));
    }

    @Test
    void runsAllUsersOfADayBeforeTheNextDay() {

        openAt(A, LocalDate.of(2027, 1, 1));
        openAt(B, LocalDate.of(2027, 1, 1));

        engine.run(request(2));

        InOrder order = inOrder(generator, initialization, clocks, sessions);
        order.verify(generator).generate(any());
        order.verify(initialization).initialize(List.of(A, B), 1);

        for (String start : List.of(
                "2027-01-02T07:00:00Z", "2027-01-03T07:00:00Z")) {
            for (VirtualUserProfile user : List.of(A, B)) {
                order.verify(clocks).advanceTo(
                    argThat(clock -> clock.virtualUserId()
                        .equals(user.virtualUserId())),
                    eq(Instant.parse(start)));
                order.verify(sessions).simulateUser(eq(user), any());
                // After everyone's session of the last day, both users are
                // checked again with their final snapshots.
                boolean last = user == B && start.startsWith("2027-01-03");
                order.verify(clocks, times(last ? 3 : 1))
                    .verifyAfterSession(any());
            }
        }

        verifyNoMoreInteractions(generator, initialization, sessions);
    }

    @Test
    void keepsTheLocalSessionTimeAcrossDaylightSaving() {

        openAt(A, LocalDate.of(2027, 3, 26));
        openAt(B, LocalDate.of(2027, 3, 26));

        var result = engine.run(request(2));

        verify(clocks, times(2)).advanceTo(
            any(), eq(Instant.parse("2027-03-27T07:00:00Z")));
        verify(clocks, times(2)).advanceTo(
            any(), eq(Instant.parse("2027-03-28T06:00:00Z")));
        assertThat(result.days())
            .extracting(DailyStatistics::simulatedDate)
            .containsExactly(
                LocalDate.of(2027, 3, 27), LocalDate.of(2027, 3, 28));
    }

    /** Midnight may pass while the users are being initialized. */
    @Test
    void startsAllUsersOnTheDayAfterTheLatestDate() {

        openAt(A, LocalDate.of(2027, 1, 1));
        openAt(B, LocalDate.of(2027, 1, 2));

        engine.run(request(1));

        verify(clocks, times(2)).advanceTo(
            any(), eq(Instant.parse("2027-01-03T07:00:00Z")));
    }

    /** Each advance to the next day comes between two sessions of a user. */
    @Test
    void keepsAllUsersReservedBetweenDays() {

        openAt(A, LocalDate.of(2027, 1, 1));
        openAt(B, LocalDate.of(2027, 1, 1));

        when(clocks.advanceTo(any(), any())).thenAnswer(call -> {
            assertThat(isFree(A) || isFree(B)).isFalse();
            return new Advancement(call.getArgument(0), false);
        });

        engine.run(request(3));

        verify(clocks, times(6)).advanceTo(any(), any());
        assertThat(isFree(A) && isFree(B)).isTrue();
    }

    @Test
    void releasesTheUsersOfAnAbortedRun() {

        when(clocks.open(any())).thenThrow(new SimulationAbortedException(
            AbortReason.INFRASTRUCTURE_FAILURE, "Down"));

        assertThat(engine.run(request(1)).status())
            .isEqualTo(MultiDayStatus.ABORTED);
        assertThat(isFree(A) && isFree(B)).isTrue();
    }

    @Test
    void releasesTheUsersAfterAnUnexpectedException() {

        when(clocks.open(any())).thenThrow(
            new IllegalStateException("Broken"));

        assertThatThrownBy(() -> engine.run(request(1)))
            .isInstanceOf(IllegalStateException.class);
        assertThat(isFree(A) && isFree(B)).isTrue();
    }

    @Test
    void givesEveryUserAndDayItsOwnRandomNumbers() {

        openAt(A, LocalDate.of(2027, 1, 1));
        openAt(B, LocalDate.of(2027, 1, 1));

        Map<String, List<Integer>> draws = new ConcurrentHashMap<>();
        when(sessions.simulateUser(any(), any())).thenAnswer(call -> {
            draws.computeIfAbsent(
                    call.<VirtualUserProfile>getArgument(0).virtualUserId(),
                    id -> new CopyOnWriteArrayList<>())
                .add(call.<SessionRandom>getArgument(1)
                    .answers().nextInt());
            return new UserSimulationResult(call.getArgument(0), session());
        });

        var result = engine.run(new MultiDayPopulationRequest(
            2,
            new PopulationRequest(2, 1, List.of("Java"), 1, null, 5, 42L),
            null));

        var expected = ExperimentRandom.of(42L).sessionsOf(List.of(A, B));
        for (VirtualUserProfile user : List.of(A, B)) {
            assertThat(draws.get(user.virtualUserId())).containsExactly(
                expected.of(user, 1).answers().nextInt(),
                expected.of(user, 2).answers().nextInt());
        }
        assertThat(result.execution())
            .isEqualTo(new ExecutionInfo(5, 2, 2, 42L));
    }

    /** A barrier proves that two run at once; a third one would be seen. */
    @Test
    void neverRunsMoreUsersThanTheConcurrency() {

        openAll(4);
        var barrier = new CyclicBarrier(2);
        var active = new AtomicInteger();
        var peak = new AtomicInteger();

        when(sessions.simulateUser(any(), any())).thenAnswer(call -> {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            barrier.await(10, TimeUnit.SECONDS);
            Thread.sleep(50);
            active.decrementAndGet();
            return new UserSimulationResult(call.getArgument(0), session());
        });

        var result = engine.run(request(2, 4, 2));

        assertThat(peak).hasValue(2);
        assertThat(result.statistics().failedSessions()).isZero();
        assertThat(result.statistics().sessionsAttempted()).isEqualTo(8);
        assertThat(result.execution().effectiveConcurrency()).isEqualTo(2);
    }

    /** On day one, the first user is held back until the others are done. */
    @Test
    void startsADayOnlyAfterAllTasksOfThePreviousOne() {

        var users = openAll(3);
        var othersDone = new CountDownLatch(2);
        var finished = new AtomicInteger();
        var finishedAtDayTwo = new CopyOnWriteArrayList<Integer>();

        when(clocks.advanceTo(any(), any())).thenAnswer(call -> {
            if (call.getArgument(1).equals(
                    Instant.parse("2027-01-03T07:00:00Z"))) {
                finishedAtDayTwo.add(finished.get());
            }
            return new Advancement(call.getArgument(0), false);
        });
        when(sessions.simulateUser(any(), any())).thenAnswer(call -> {
            if (call.getArgument(0).equals(users.getFirst())) {
                await(othersDone);
                // Time for the others to run ahead, if they could.
                Thread.sleep(100);
            }
            finished.incrementAndGet();
            othersDone.countDown();
            return new UserSimulationResult(call.getArgument(0), session());
        });

        engine.run(request(2, 3, 3));

        assertThat(finishedAtDayTwo).hasSize(3).allMatch(n -> n >= 3);
    }

    /**
     * The first user stops the run while the second one is in a session. The
     * other two are still waiting for a worker.
     */
    @Test
    void anAbortKeepsRunningSessionsAndStartsNothingElse() {

        var users = openAll(4);
        var second = users.get(1);
        var secondRunning = new CountDownLatch(1);
        var aborting = new CountDownLatch(1);

        when(clocks.advanceTo(any(), any())).thenAnswer(call -> {
            if (isFor(users.getFirst(), call.getArgument(0))) {
                await(secondRunning);
                aborting.countDown();
                throw new SimulationAbortedException(
                    AbortReason.INFRASTRUCTURE_FAILURE, "Down");
            }
            return new Advancement(call.getArgument(0), false);
        });
        when(sessions.simulateUser(any(), any())).thenAnswer(call -> {
            secondRunning.countDown();
            await(aborting);
            // Let the abort get as far as it can without this session.
            Thread.sleep(200);
            assertThat(users).noneMatch(this::isFree);
            return new UserSimulationResult(call.getArgument(0), session());
        });

        var result = engine.run(request(3, 4, 2));

        assertThat(result.status()).isEqualTo(MultiDayStatus.ABORTED);
        assertThat(result.completedDays()).isZero();
        assertThat(result.days()).singleElement().satisfies(day -> {
            assertThat(day.usersAttempted()).isEqualTo(1);
            assertThat(day.failedSessions()).isZero();
            assertThat(day.completedReviews()).isEqualTo(10);
        });
        verify(sessions).simulateUser(eq(second), any());
        verifyNoMoreInteractions(sessions);
        verify(clocks, times(2)).advanceTo(any(), any());
        assertThat(users).allMatch(this::isFree);
    }

    /** Both users fail at the same time, the outage in the earlier one. */
    @Test
    void reportsAWrongClockBeforeAnOutage() {

        openAll(2);
        var barrier = new CyclicBarrier(2);

        when(clocks.advanceTo(any(), any())).thenAnswer(call -> {
            barrier.await(10, TimeUnit.SECONDS);
            throw isFor(A, call.getArgument(0))
                ? new SimulationAbortedException(
                    AbortReason.INFRASTRUCTURE_FAILURE, "Down")
                : new SimulationAbortedException(
                    AbortReason.CLOCK_INCONSISTENT, "Reset");
        });

        var result = engine.run(request(1, 2, 2));

        assertThat(result.abortReason())
            .isEqualTo(AbortReason.CLOCK_INCONSISTENT);
        assertThat(result.message()).isEqualTo("Reset");
        assertThat(result.execution())
            .isEqualTo(new ExecutionInfo(2, 2, 0, null));
    }

    @Test
    void passesOnAnUnexpectedClockException() {

        openAll(2);
        when(clocks.advanceTo(any(), any()))
            .thenThrow(new IllegalArgumentException("Broken"));

        for (int concurrency : List.of(1, 2)) {
            assertThatThrownBy(
                () -> engine.run(request(1, 2, concurrency)))
                .isInstanceOf(IllegalArgumentException.class);
            assertThat(isFree(A) && isFree(B)).isTrue();
        }
    }

    private static boolean isFor(VirtualUserProfile user, UserClock clock) {
        return clock.virtualUserId().equals(user.virtualUserId());
    }

    private static void await(CountDownLatch latch) throws Exception {
        assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
    }

    /** That many users, starting with A and B, all initialized and fresh. */
    private List<VirtualUserProfile> openAll(int count) {

        var users = IntStream.rangeClosed(1, count)
            .mapToObj(i -> user("virtual-user-000" + i)).toList();

        when(generator.generate(any())).thenReturn(users);
        when(initialization.initialize(any(), anyInt())).thenReturn(
            new PopulationInitializationResult(count, count, 0, 1,
                users.stream().map(
                    MultiDaySimulationEngineTest::initialized).toList()));
        users.forEach(user -> openAt(user, LocalDate.of(2027, 1, 1)));

        return users;
    }

    private static MultiDayPopulationRequest request(
            int days, int users, int concurrency) {
        return new MultiDayPopulationRequest(days, new PopulationRequest(
            users, 1, List.of("Java"), 1, null, concurrency, null), 0);
    }

    private boolean isFree(VirtualUserProfile user) {
        try (var reservation = guard.reserve(user.virtualUserId())) {
            return true;
        } catch (ResponseStatusException e) {
            return false;
        }
    }

    private void openAt(VirtualUserProfile user, LocalDate date) {
        when(clocks.open(user.virtualUserId())).thenReturn(Optional.of(
            new UserClock(user.virtualUserId(), Duration.ZERO, date)));
    }

    private static MultiDayPopulationRequest request(int days) {
        return new MultiDayPopulationRequest(days, new PopulationRequest(
            2, 1, List.of("Java"), 1, null), null);
    }

    private static VirtualUserProfile user(String id) {
        return new VirtualUserProfile(
            id, LearnerProfile.REGULAR, List.of("Java"));
    }

    private static UserInitializationResult initialized(
            VirtualUserProfile user) {
        return new UserInitializationResult(
            user, InitializationStatus.COMPLETED, 1, "");
    }

    private static SimulationResult session() {
        return new SimulationResult("", "Java", AnswerStrategy.GOOD,
            10, 10, 20, 10, 0.8, 100, 1,
            SimulationStatus.COMPLETED, "", List.of());
    }
}
