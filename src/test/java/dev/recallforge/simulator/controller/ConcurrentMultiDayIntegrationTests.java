package dev.recallforge.simulator.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import dev.recallforge.simulator.dto.DailyStatistics;
import dev.recallforge.simulator.dto.ExecutionInfo;
import dev.recallforge.simulator.dto.MultiDayPopulationRequest;
import dev.recallforge.simulator.dto.MultiDaySimulationResult;
import dev.recallforge.simulator.dto.PopulationRequest;
import dev.recallforge.simulator.engine.MultiDaySimulationEngine;
import dev.recallforge.simulator.model.AbortReason;
import dev.recallforge.simulator.model.MultiDayStatus;
import dev.recallforge.simulator.model.ProfileDistribution;
import dev.recallforge.simulator.model.SnapshotStatus;
import dev.recallforge.simulator.support.RecallForgeTimeStub;
import dev.recallforge.simulator.support.RecallForgeTimeStub.Fault;

/** Multi-day populations with several users at the same time. */
@SpringBootTest
@Timeout(60)
class ConcurrentMultiDayIntegrationTests {

    private static final RecallForgeTimeStub RECALLFORGE =
        new RecallForgeTimeStub();

    private static final String ANSWER = "POST /api/reviews/answer";
    private static final String TOPICS = "GET /api/topics";
    private static final String LOGOUT = "POST /logout";

    private static final ProfileDistribution BEGINNERS =
        new ProfileDistribution(0, 0, 100, 0);

    @Autowired
    private MultiDaySimulationEngine engine;

    @DynamicPropertySource
    static void recallForgeProperties(DynamicPropertyRegistry registry) {
        registry.add("recallforge.base-url", RECALLFORGE::baseUrl);
        registry.add("recallforge.simulation-secret",
            () -> RecallForgeTimeStub.SECRET);
        registry.add("recallforge.time-zone", () -> "UTC");
    }

    @BeforeEach
    void resetStub() {
        RECALLFORGE.reset();
    }

    @AfterAll
    static void stopStub() {
        RECALLFORGE.stop();
    }

    /** On both days, each user's first answer waits for the others. */
    @Test
    void usersRunAtTheSameTimeOnEveryDay() {

        var barrier = new CyclicBarrier(4);
        Map<String, AtomicInteger> answers = new ConcurrentHashMap<>();

        RECALLFORGE.onUserRequest((user, request) -> {
            if (!request.equals(ANSWER)) {
                return Fault.NONE;
            }
            int answer = answers
                .computeIfAbsent(user, id -> new AtomicInteger())
                .incrementAndGet();
            // Beginners answer five times a day.
            return answer % 5 == 1 ? meet(barrier) : Fault.NONE;
        });

        var result = run(2, 4, 4, 0);

        assertThat(result.status()).isEqualTo(MultiDayStatus.COMPLETED);
        assertThat(result.statistics().failedSessions()).isZero();
        assertThat(result.statistics().completedReviews()).isEqualTo(40);
        assertThat(result.execution())
            .isEqualTo(new ExecutionInfo(4, 4, 4, null));
    }

    @Test
    void keepsEachUserAndAllSnapshotsSequential() {

        Map<String, AtomicInteger> activeByUser = new ConcurrentHashMap<>();
        var active = new AtomicInteger();
        var userOverlaps = new AtomicInteger();
        var snapshotOverlaps = new AtomicInteger();

        RECALLFORGE.onUserRequest((user, request) -> {

            var ofUser = activeByUser
                .computeIfAbsent(user, id -> new AtomicInteger());

            if (ofUser.incrementAndGet() > 1) {
                userOverlaps.incrementAndGet();
            }
            active.incrementAndGet();
            sleep(request.equals(TOPICS) ? 20 : 2);
            if (request.equals(TOPICS) && active.get() > 1) {
                snapshotOverlaps.incrementAndGet();
            }
            active.decrementAndGet();
            ofUser.decrementAndGet();
            return Fault.NONE;
        });

        var result = run(2, 4, 4, 1);

        assertThat(userOverlaps).hasValue(0);
        assertThat(snapshotOverlaps).hasValue(0);
        assertThat(RECALLFORGE.count(TOPICS)).isEqualTo(12);
        assertThat(result.learning().snapshots()).hasSize(3).allMatch(
            snapshot -> snapshot.status() == SnapshotStatus.COMPLETE);
    }

    /** Learning, statistics and every user's requests are all the same. */
    @Test
    void aSeedGivesTheSameLearningAtEveryConcurrency() {

        var sequential = runSeeded(1);
        var expectedRequests = requestsByUser(8);

        assertThat(sequential.status()).isEqualTo(MultiDayStatus.COMPLETED);
        assertThat(sequential.statistics().completedReviews()).isPositive();

        for (int concurrency : List.of(3, 8)) {

            RECALLFORGE.reset();
            var concurrent = runSeeded(concurrency);

            assertThat(daysOf(concurrent)).isEqualTo(daysOf(sequential));
            assertThat(concurrent.learning().snapshots())
                .isEqualTo(sequential.learning().snapshots());
            assertThat(concurrent.learning().comparison())
                .isEqualTo(sequential.learning().comparison());
            assertThat(concurrent.learning().failures()).isEmpty();
            assertThat(requestsByUser(8)).isEqualTo(expectedRequests);
            assertThat(RECALLFORGE.openSessions()).isZero();
        }
    }

    /** Lost when the last session of day one logs out. */
    @Test
    void everyUserRestoresALostClock() {

        // Initialization, initial snapshots and day one.
        loseClocksAtLogout(4 + 4 + 4);

        var result = run(3, 4, 4, 0);

        assertThat(result.status()).isEqualTo(MultiDayStatus.COMPLETED);
        assertThat(result.days()).extracting(DailyStatistics::clockRecoveries)
            .containsExactly(0, 4, 0);
        assertThat(result.days().getFirst().clocksMissingAfterSession())
            .isBetween(1, 4);
        assertThat(result.days().get(1).clocksMissingAfterSession()).isZero();
        assertThat(result.statistics().failedSessions()).isZero();
        assertThat(result.statistics().completedReviews()).isEqualTo(60);
    }

    /** There is no next day to restore it, so it has to be visible. */
    @Test
    void reportsAClockThatIsMissingAfterTheLastDay() {

        loseClocksAtLogout(1 + 1 + 2);

        var result = run(2, 1, 1, 0);

        assertThat(result.status()).isEqualTo(MultiDayStatus.COMPLETED);
        assertThat(result.days())
            .extracting(DailyStatistics::clocksMissingAfterSession)
            .containsExactly(0, 1);
        assertThat(result.statistics().clockRecoveries()).isZero();
        assertThat(result.learning().snapshots().getLast().status())
            .isEqualTo(SnapshotStatus.FAILED);
        assertThat(result.learning().comparison()).isNull();
    }

    @Test
    void aFailedSessionOnlyAffectsItsUserAndDay() {

        var answers = new AtomicInteger();

        RECALLFORGE.onUserRequest((user, request) ->
            user.equals("virtual-user-0002") && request.equals(ANSWER)
                    && answers.incrementAndGet() == 2
                ? Fault.LOST_RESPONSE : Fault.NONE);

        var result = run(2, 4, 4, 0);

        assertThat(result.status()).isEqualTo(MultiDayStatus.COMPLETED);
        assertThat(result.days())
            .extracting(DailyStatistics::failedSessions)
            .containsExactly(1, 0);
        // Of the failed session only the first review is known.
        assertThat(result.days())
            .extracting(DailyStatistics::completedReviews)
            .containsExactly(16L, 20L);
        // Two on day one, the second not sent again, and five on day two.
        assertThat(answers).hasValue(7);
    }

    /** The clock of one user can't be advanced to the last day. */
    @Test
    void anAbortedDayHasNoSnapshotsInsteadOfZeroProgress() {

        var advances = new AtomicInteger();

        RECALLFORGE.onUserRequest((user, request) ->
            user.equals("virtual-user-0003")
                    && request.endsWith("/advance-to")
                    && advances.incrementAndGet() > 2
                ? Fault.SERVER_ERROR : Fault.NONE);

        var result = run(3, 4, 4, 1);

        assertThat(result.status()).isEqualTo(MultiDayStatus.ABORTED);
        assertThat(result.abortReason())
            .isEqualTo(AbortReason.INFRASTRUCTURE_FAILURE);
        assertThat(result.completedDays()).isEqualTo(2);
        assertThat(result.days()).hasSize(3);

        // Whoever had started finished the session.
        var lastDay = result.days().getLast();
        assertThat(lastDay.usersAttempted()).isBetween(0, 3);
        assertThat(lastDay.failedSessions()).isZero();
        assertThat(lastDay.completedReviews())
            .isEqualTo(5L * lastDay.usersAttempted());

        // Day 0, 1 and 2 only.
        assertThat(RECALLFORGE.count(TOPICS)).isEqualTo(12);

        var interrupted = result.learning().snapshots().getLast();
        assertThat(interrupted.day()).isEqualTo(3);
        assertThat(interrupted.status())
            .isEqualTo(SnapshotStatus.INTERRUPTED);
        assertThat(interrupted.population().users()).isZero();
        assertThat(interrupted.population().totalTopics()).isNull();
        assertThat(interrupted.population().totalXp()).isNull();

        var comparison = result.learning().comparison();
        assertThat(comparison.latestDay()).isEqualTo(2);
        assertThat(comparison.latestIsFinal()).isFalse();
        assertThat(comparison.population().matchedUsers()).isEqualTo(4);
        assertThat(RECALLFORGE.openSessions()).isZero();
    }

    private static void loseClocksAtLogout(int number) {

        var logouts = new AtomicInteger();

        RECALLFORGE.onRequest(request -> {
            if (request.equals(LOGOUT)
                    && logouts.incrementAndGet() == number) {
                RECALLFORGE.loseClocks();
            }
            return Fault.NONE;
        });
    }

    private MultiDaySimulationResult run(
            int days, int users, int concurrency, int snapshotInterval) {

        return engine.run(new MultiDayPopulationRequest(
            days,
            new PopulationRequest(users, 1, List.of("Java"), 1, BEGINNERS,
                concurrency, null),
            snapshotInterval));
    }

    private MultiDaySimulationResult runSeeded(int concurrency) {

        return engine.run(new MultiDayPopulationRequest(
            6,
            new PopulationRequest(8, 1, List.of("Java", "Git"), 2,
                new ProfileDistribution(25, 0, 25, 50), concurrency, 42L),
            2));
    }

    /** Without the durations. */
    private static List<DailyStatistics> daysOf(
            MultiDaySimulationResult result) {

        return result.days().stream()
            .map(day -> new DailyStatistics(
                day.day(), day.simulatedDate(), day.usersAttempted(),
                day.successfulSessions(), day.failedSessions(),
                day.completedReviews(), day.usersWithNoDueReviews(),
                day.averageScore(), day.xpEarned(), day.clockRecoveries(),
                day.clocksMissingAfterSession(), 0, day.statusCounts()))
            .toList();
    }

    private static Map<String, List<String>> requestsByUser(int users) {

        Map<String, List<String>> requests = new HashMap<>();

        for (int i = 1; i <= users; i++) {
            String id = "virtual-user-%04d".formatted(i);
            requests.put(id, RECALLFORGE.requestsOf(id));
        }

        return requests;
    }

    private static Fault meet(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
            return Fault.NONE;
        } catch (Exception e) {
            return Fault.SERVER_ERROR;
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
