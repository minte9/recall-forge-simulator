package dev.recallforge.simulator.statistics;

import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import dev.recallforge.simulator.dto.AnalyticsTiming;
import dev.recallforge.simulator.dto.LearningChange;
import dev.recallforge.simulator.dto.LearningComparison;
import dev.recallforge.simulator.dto.LearningProgress;
import dev.recallforge.simulator.dto.LearningProgression;
import dev.recallforge.simulator.dto.LearningSnapshot;
import dev.recallforge.simulator.dto.LearningStatistics;
import dev.recallforge.simulator.dto.SnapshotCoverage;
import dev.recallforge.simulator.dto.SnapshotFailure;
import dev.recallforge.simulator.model.LearnerProfile;
import dev.recallforge.simulator.model.SnapshotStatus;
import dev.recallforge.simulator.model.SnapshotType;
import dev.recallforge.simulator.model.UserLearningSnapshot;
import dev.recallforge.simulator.model.VirtualUserProfile;
import dev.recallforge.simulator.service.LearningTracker;
import dev.recallforge.simulator.service.LearningTracker.Round;

/**
 * Averages divide sums by sums, so users with more topics or reviews weigh
 * more. The denominators are documented on {@link LearningStatistics}.
 */
@Component
public class LearningStatisticsAggregator {

    public LearningProgression aggregate(
            LearningTracker tracker,
            long learningDurationMs,
            long wallClockDurationMs) {

        List<VirtualUserProfile> users = tracker.users();
        List<Round> rounds = tracker.rounds();
        List<Integer> scheduledDays = tracker.scheduledDays();

        int expected = scheduledDays.size() * users.size();
        int collected = rounds.stream()
            .mapToInt(round -> round.snapshots().size()).sum();
        List<SnapshotFailure> failures = rounds.stream()
            .flatMap(round -> round.failures().stream()).toList();

        return new LearningProgression(
            tracker.intervalDays(),
            scheduledDays,
            new SnapshotCoverage(
                expected,
                collected,
                failures.size(),
                expected - collected - failures.size(),
                ratio(collected, expected)
            ),
            compare(users, rounds),
            rounds.stream()
                .map(round -> toSnapshot(users, round))
                .toList(),
            failures,
            new AnalyticsTiming(
                learningDurationMs,
                tracker.collectionMs(),
                wallClockDurationMs,
                percentage(tracker.collectionMs(), learningDurationMs)
            )
        );
    }

    LearningStatistics aggregate(
            Collection<UserLearningSnapshot> snapshots) {

        if (snapshots.isEmpty()) {
            return LearningStatistics.empty();
        }

        long total = 0;
        long mastered = 0;
        long almostMastered = 0;
        long retained = 0;
        long due = 0;
        long streaks = 0;
        long totalXp = 0;
        double memorySum = 0;
        long observed = 0;
        long dueObserved = 0;
        double observedMemorySum = 0;
        long reviews = 0;
        double answerSum = 0;
        long sessionXp = 0;
        int withFailedSessions = 0;
        int withIncompleteHistory = 0;
        Map<Long, Long> intervals = new HashMap<>();

        for (UserLearningSnapshot user : snapshots) {

            total += user.totalTopics();
            mastered += user.masteredTopics();
            almostMastered += user.almostMasteredTopics();
            retained += user.retainedTopics();
            due += user.dueTopics();
            streaks += user.streakDays();
            totalXp += user.totalXp();
            memorySum += user.memoryScoreSum();
            observed += user.observedReviewedTopics();
            dueObserved += user.dueObservedTopics();
            observedMemorySum += user.observedMemoryScoreSum();
            reviews += user.completedReviews();
            answerSum += user.answerScoreSum();
            sessionXp += user.sessionXp();
            withFailedSessions += user.hasFailedSessions() ? 1 : 0;
            withIncompleteHistory += user.hasIncompleteHistory() ? 1 : 0;

            user.topicsByIntervalDays().forEach((days, topics) ->
                intervals.merge(days, topics, Long::sum));
        }

        return new LearningStatistics(
            snapshots.size(),
            total,
            observed,
            total - observed,
            ratio(observed, total),
            mastered,
            percentage(mastered, total),
            almostMastered,
            percentage(almostMastered, total),
            retained,
            ratio(retained, total),
            withIncompleteHistory == 0 ? ratio(retained, observed) : null,
            due,
            dueObserved,
            due - dueObserved,
            ratio(memorySum, total),
            ratio(observedMemorySum, observed),
            ratio(streaks, snapshots.size()),
            totalXp,
            reviews,
            ratio(answerSum, reviews),
            sessionXp,
            ratio(reviews, observed),
            intervals.values().stream()
                .mapToLong(Long::longValue).sum(),
            intervals,
            withFailedSessions,
            withIncompleteHistory
        );
    }

    private LearningSnapshot toSnapshot(
            List<VirtualUserProfile> users, Round round) {

        return new LearningSnapshot(
            round.day(),
            round.date(),
            round.type(),
            statusOf(users, round),
            users.size(),
            round.snapshots().size(),
            round.failures().size(),
            aggregate(round.snapshots()),
            byProfile(users, profile -> aggregate(
                ofProfile(round.snapshots(), profile)))
        );
    }

    private SnapshotStatus statusOf(
            List<VirtualUserProfile> users, Round round) {

        int collected = round.snapshots().size();

        if (collected + round.failures().size() < users.size()) {
            return SnapshotStatus.INTERRUPTED;
        }

        return collected == users.size() ? SnapshotStatus.COMPLETE
            : collected == 0 ? SnapshotStatus.FAILED
            : SnapshotStatus.PARTIAL;
    }

    // An interrupted round only has the first few users, so an earlier one
    // that got to everybody is preferred.
    private LearningComparison compare(
            List<VirtualUserProfile> users, List<Round> rounds) {

        List<Round> later = rounds.stream()
            .filter(round -> round.type() != SnapshotType.INITIAL)
            .filter(round -> !round.snapshots().isEmpty())
            .toList();

        if (later.isEmpty() || rounds.getFirst().snapshots().isEmpty()) {
            return null;
        }

        Round initial = rounds.getFirst();
        Round latest = later.stream()
            .filter(round ->
                statusOf(users, round) != SnapshotStatus.INTERRUPTED)
            .reduce((first, second) -> second)
            .orElse(later.getLast());

        return new LearningComparison(
            initial.date(),
            statusOf(users, initial),
            latest.day(),
            latest.date(),
            statusOf(users, latest),
            latest.type() == SnapshotType.FINAL,
            progress(
                users.size(), initial.snapshots(), latest.snapshots()),
            byProfile(users, profile -> progress(
                (int) users.stream()
                    .filter(user -> user.learnerProfile() == profile)
                    .count(),
                ofProfile(initial.snapshots(), profile),
                ofProfile(latest.snapshots(), profile)
            ))
        );
    }

    private LearningProgress progress(
            int includedUsers,
            List<UserLearningSnapshot> initial,
            List<UserLearningSnapshot> latest) {

        List<UserLearningSnapshot> before = matching(initial, latest);

        LearningStatistics from = aggregate(before);
        LearningStatistics to = aggregate(matching(latest, initial));

        return new LearningProgress(
            includedUsers, before.size(), from, to, change(from, to));
    }

    private List<UserLearningSnapshot> matching(
            List<UserLearningSnapshot> snapshots,
            List<UserLearningSnapshot> others) {

        Set<String> ids = others.stream()
            .map(other -> other.user().virtualUserId())
            .collect(Collectors.toSet());

        return snapshots.stream()
            .filter(snapshot ->
                ids.contains(snapshot.user().virtualUserId()))
            .toList();
    }

    private LearningChange change(
            LearningStatistics from, LearningStatistics to) {

        return new LearningChange(
            minus(to.observedReviewedTopics(),
                from.observedReviewedTopics()),
            minus(to.topicCoverage(), from.topicCoverage()),
            minus(to.masteredTopics(), from.masteredTopics()),
            minus(to.masteryPercentage(), from.masteryPercentage()),
            minus(to.almostMasteredTopics(), from.almostMasteredTopics()),
            minus(to.retainedTopics(), from.retainedTopics()),
            minus(to.overallTopicRetentionRate(),
                from.overallTopicRetentionRate()),
            minus(to.dueTopics(), from.dueTopics()),
            minus(to.averageMemoryScore(), from.averageMemoryScore()),
            minus(to.averageStreakDays(), from.averageStreakDays()),
            minus(to.totalXp(), from.totalXp())
        );
    }

    // Only the profiles that have users.
    private <T> Map<LearnerProfile, T> byProfile(
            List<VirtualUserProfile> users,
            Function<LearnerProfile, T> value) {

        Map<LearnerProfile, T> result = new EnumMap<>(LearnerProfile.class);

        for (VirtualUserProfile user : users) {
            result.computeIfAbsent(user.learnerProfile(), value);
        }

        return result;
    }

    private List<UserLearningSnapshot> ofProfile(
            List<UserLearningSnapshot> snapshots,
            LearnerProfile profile) {

        return snapshots.stream()
            .filter(snapshot ->
                snapshot.user().learnerProfile() == profile)
            .toList();
    }

    private static Long minus(Long to, Long from) {
        return to == null || from == null ? null : to - from;
    }

    private static Double minus(Double to, Double from) {
        return to == null || from == null ? null : to - from;
    }

    private static Double ratio(double numerator, long denominator) {
        return denominator > 0 ? numerator / denominator : null;
    }

    private static Double percentage(long numerator, long denominator) {
        return ratio(100.0 * numerator, denominator);
    }
}
