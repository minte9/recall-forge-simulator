package dev.recallforge.simulator.statistics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.recallforge.simulator.dto.LearningProgression;
import dev.recallforge.simulator.dto.LearningSnapshot;
import dev.recallforge.simulator.dto.LearningStatistics;
import dev.recallforge.simulator.dto.SnapshotFailure;
import dev.recallforge.simulator.model.*;
import dev.recallforge.simulator.service.LearningSnapshotService;
import dev.recallforge.simulator.service.LearningTracker;

class LearningStatisticsAggregatorTest {

    private static final LocalDate START = LocalDate.of(2027, 1, 1);
    private static final VirtualUserProfile EXPERT =
        user("expert", LearnerProfile.EXPERT);
    private static final VirtualUserProfile BEGINNER =
        user("beginner", LearnerProfile.BEGINNER);

    private final LearningStatisticsAggregator aggregator =
        new LearningStatisticsAggregator();
    private final LearningTracker tracker = new LearningTracker(
        mock(LearningSnapshotService.class), 10, 5);

    @Test
    void weighsUsersByTheirTopicsAndReviews() {

        // Averages of averages would give 0.7 for memory and answers.
        LearningStatistics statistics = aggregator.aggregate(List.of(
            new UserLearningSnapshot(EXPERT, 100, 30, 10, 60, 20, 4, 500,
                90, 80, 5, 76, Map.of(14L, 80L), 160, 160, 500,
                false, false),
            new UserLearningSnapshot(BEGINNER, 50, 0, 0, 0, 50, 2, 0,
                25, 20, 20, 6, Map.of(1L, 15L, 14L, 5L), 40, 12, 0,
                true, true)));

        assertThat(statistics.users()).isEqualTo(2);
        assertThat(statistics.totalTopics()).isEqualTo(150);
        assertThat(statistics.observedReviewedTopics()).isEqualTo(100);
        assertThat(statistics.topicsWithoutObservedReview()).isEqualTo(50);
        assertThat(statistics.topicCoverage()).isEqualTo(100 / 150.0);
        assertThat(statistics.masteryPercentage()).isEqualTo(20);
        assertThat(statistics.almostMasteredTopics()).isEqualTo(10);
        assertThat(statistics.overallTopicRetentionRate()).isEqualTo(0.4);
        assertThat(statistics.dueTopics()).isEqualTo(70);
        assertThat(statistics.dueObservedTopics()).isEqualTo(25);
        assertThat(statistics.dueTopicsWithoutObservedReview())
            .isEqualTo(45);
        assertThat(statistics.averageMemoryScore()).isEqualTo(115 / 150.0);
        assertThat(statistics.averageObservedTopicMemoryScore())
            .isEqualTo(0.82);
        assertThat(statistics.averageStreakDays()).isEqualTo(3);
        assertThat(statistics.averageAnswerScore()).isEqualTo(172 / 200.0);
        assertThat(statistics.reviewRepetitionRatio()).isEqualTo(2);
        assertThat(statistics.latestObservedIntervalDays())
            .isEqualTo(Map.of(1L, 15L, 14L, 85L));
        assertThat(statistics.topicsWithObservedInterval()).isEqualTo(100);
        assertThat(statistics.usersWithFailedSessions()).isEqualTo(1);
    }

    /** 30 of 100 topics retained, 40 of them reviewed. */
    @Test
    void dividesRetentionByTotalAndByReviewedTopics() {

        LearningStatistics statistics =
            aggregator.aggregate(List.of(retaining(false)));

        assertThat(statistics.overallTopicRetentionRate()).isEqualTo(0.3);
        assertThat(statistics.reviewedTopicRetentionRate()).isEqualTo(0.75);
        assertThat(statistics.usersWithIncompleteHistory()).isZero();
    }

    /** One user's gap is enough: the group's denominator is too low. */
    @Test
    void withholdsReviewedRetentionWhenAnyHistoryIsIncomplete() {

        LearningStatistics statistics = aggregator.aggregate(
            List.of(retaining(false), retaining(true)));

        assertThat(statistics.reviewedTopicRetentionRate()).isNull();
        assertThat(statistics.overallTopicRetentionRate()).isEqualTo(0.3);
        assertThat(statistics.retainedTopics()).isEqualTo(60);
        assertThat(statistics.usersWithIncompleteHistory()).isEqualTo(1);
    }

    private static UserLearningSnapshot retaining(boolean incomplete) {
        return new UserLearningSnapshot(EXPERT, 100, 0, 0, 30, 70, 1, 0,
            60, 40, 10, 30, Map.of(), 40, 32, 0, false, incomplete);
    }

    @Test
    void leavesUnknownValuesNull() {

        assertThat(aggregator.aggregate(List.of()))
            .isEqualTo(LearningStatistics.empty());

        // Known counts of zero stay zero; averages over nothing don't.
        LearningStatistics unreviewed =
            aggregator.aggregate(List.of(state(EXPERT, 0, 0)));

        assertThat(unreviewed.observedReviewedTopics()).isZero();
        assertThat(unreviewed.masteryPercentage()).isZero();
        assertThat(unreviewed.averageMemoryScore()).isEqualTo(0.6);
        assertThat(unreviewed.averageObservedTopicMemoryScore()).isNull();
        assertThat(unreviewed.averageAnswerScore()).isNull();
        assertThat(unreviewed.overallTopicRetentionRate()).isZero();
        assertThat(unreviewed.reviewedTopicRetentionRate()).isNull();
        assertThat(unreviewed.reviewRepetitionRatio()).isNull();
    }

    @Test
    void comparesTheSameUsersPerProfile() {

        tracker.start(List.of(EXPERT, BEGINNER));
        round(0, state(EXPERT, 0, 0), state(BEGINNER, 0, 0));
        round(5, state(EXPERT, 1, 10), state(BEGINNER, 0, 5));
        round(10, state(EXPERT, 4, 40));
        fail(BEGINNER);

        LearningProgression result = aggregate();
        var comparison = result.comparison();

        assertThat(comparison.latestDay()).isEqualTo(10);
        assertThat(comparison.latestIsFinal()).isTrue();
        assertThat(comparison.latestStatus())
            .isEqualTo(SnapshotStatus.PARTIAL);
        assertThat(comparison.population().includedUsers()).isEqualTo(2);
        assertThat(comparison.population().matchedUsers()).isEqualTo(1);
        assertThat(comparison.population().initial().users()).isEqualTo(1);

        var expert = comparison.profiles().get(LearnerProfile.EXPERT);
        assertThat(expert.change().masteredTopics()).isEqualTo(4);
        assertThat(expert.change().masteryPercentage()).isEqualTo(40);
        assertThat(expert.change().xpGained()).isEqualTo(40);

        var beginner = comparison.profiles().get(LearnerProfile.BEGINNER);
        assertThat(beginner.matchedUsers()).isZero();
        assertThat(beginner.latest().masteredTopics()).isNull();
        assertThat(beginner.change().masteredTopics()).isNull();
        assertThat(comparison.profiles())
            .containsOnlyKeys(LearnerProfile.EXPERT, LearnerProfile.BEGINNER);

        assertThat(result.snapshotCoverage().expected()).isEqualTo(6);
        assertThat(result.snapshotCoverage().collected()).isEqualTo(5);
        assertThat(result.snapshotCoverage().failed()).isEqualTo(1);
        assertThat(result.snapshotCoverage().notReached()).isZero();
        assertThat(result.snapshotCoverage().coverage())
            .isCloseTo(5 / 6.0, within(1e-9));
    }

    @Test
    void prefersARoundThatReachedEverybodyOverAnInterruptedOne() {

        tracker.start(List.of(EXPERT, BEGINNER));
        round(0, state(EXPERT, 0, 0), state(BEGINNER, 0, 0));
        round(5, state(EXPERT, 1, 10), state(BEGINNER, 0, 5));
        round(10, state(EXPERT, 4, 40)); // stopped here

        LearningProgression result = aggregate();

        assertThat(result.comparison().latestDay()).isEqualTo(5);
        assertThat(result.comparison().latestIsFinal()).isFalse();
        assertThat(result.comparison().population().matchedUsers())
            .isEqualTo(2);
        assertThat(result.snapshots())
            .extracting(LearningSnapshot::status)
            .containsExactly(
                SnapshotStatus.COMPLETE,
                SnapshotStatus.COMPLETE,
                SnapshotStatus.INTERRUPTED);
        assertThat(result.snapshotCoverage().notReached()).isEqualTo(1);
    }

    @Test
    void hasNoComparisonWithoutTwoSnapshots() {

        assertThat(aggregate().comparison()).isNull();
        assertThat(aggregate().snapshotCoverage().coverage()).isNull();

        tracker.start(List.of(EXPERT));
        round(0, state(EXPERT, 0, 0));

        assertThat(aggregate().comparison()).isNull();
        assertThat(aggregate().timing().analyticsOverheadPercentage())
            .isZero();
        assertThat(aggregator.aggregate(tracker, 0, 5)
            .timing().analyticsOverheadPercentage()).isNull();
    }

    private LearningProgression aggregate() {
        return aggregator.aggregate(tracker, 1000, 2000);
    }

    private void round(int day, UserLearningSnapshot... snapshots) {
        tracker.startRound(day, START.plusDays(day));
        tracker.rounds().getLast().snapshots().addAll(List.of(snapshots));
    }

    private void fail(VirtualUserProfile user) {
        var round = tracker.rounds().getLast();
        round.failures().add(new SnapshotFailure(round.day(), round.date(),
            user.virtualUserId(), user.learnerProfile(), "HTTP 500"));
    }

    /** Ten topics, all with the default memory score. */
    private static UserLearningSnapshot state(
            VirtualUserProfile user, long mastered, long xp) {
        return new UserLearningSnapshot(user, 10, mastered, 0, mastered,
            10 - mastered, 0, xp, 6, 0, 0, 0, Map.of(), 0, 0, xp, false, false);
    }

    private static VirtualUserProfile user(String id, LearnerProfile profile) {
        return new VirtualUserProfile(id, profile, List.of("Java"));
    }
}
