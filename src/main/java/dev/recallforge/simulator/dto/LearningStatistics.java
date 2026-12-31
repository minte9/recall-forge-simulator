package dev.recallforge.simulator.dto;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Learning state of a group of users at one moment. Everything except users
 * is null when no user contributes; averages and ratios are also null when
 * their denominator is zero.
 *
 * "Observed" values come from the answers the simulator got back. A review
 * whose response was lost is not in them, so they are lower bounds and
 * "not observed" doesn't prove "never reviewed".
 */
public record LearningStatistics(

    int users,
    Long totalTopics,

    // Observed. Coverage: observed reviewed / total topics.
    Long observedReviewedTopics,
    Long topicsWithoutObservedReview,
    Double topicCoverage,

    // RecallForge's own rules. Percentages: 0 to 100, of total topics.
    // Almost mastered leaves out the mastered ones.
    Long masteredTopics,
    Double masteryPercentage,
    Long almostMasteredTopics,
    Double almostMasteredPercentage,

    // RecallForge's "reviewed": good memory score and not due now.
    // Overall: retained / total topics. Reviewed: retained / observed
    // reviewed topics, null if any user's review history is incomplete,
    // because too few observed topics would make it too high.
    Long retainedTopics,
    Double overallTopicRetentionRate,
    Double reviewedTopicRetentionRate,

    // Due now, split by whether the simulator saw a review.
    Long dueTopics,
    Long dueObservedTopics,
    Long dueTopicsWithoutObservedReview,

    // Per topic. A topic nobody answered keeps RecallForge's default score,
    // which is why the average of all topics can mislead.
    Double averageMemoryScore,
    Double averageObservedTopicMemoryScore,

    // Per user, taking the user's longest category streak.
    Double averageStreakDays,

    // RecallForge's total, with any XP from before the run.
    Long totalXp,

    // Observed, since the start of the run. The score is per review;
    // repetition is reviews per observed reviewed topic.
    Long completedReviews,
    Double averageAnswerScore,
    Long sessionXp,
    Double reviewRepetitionRatio,

    // Days between a topic's latest observed review and the next review
    // scheduled then -> topics. Not the days left until that review.
    Long topicsWithObservedInterval,
    Map<Long, Long> latestObservedIntervalDays,

    // Their observed values are the ones that may be too low.
    Integer usersWithFailedSessions,
    Integer usersWithIncompleteHistory

) {

    public LearningStatistics {
        if (latestObservedIntervalDays != null) {
            latestObservedIntervalDays = Collections.unmodifiableMap(
                new TreeMap<>(latestObservedIntervalDays));
        }
    }

    public static LearningStatistics empty() {

        return new LearningStatistics(
            0, null,
            null, null, null,
            null, null, null, null,
            null, null, null,
            null, null, null,
            null, null,
            null,
            null,
            null, null, null, null,
            null, null,
            null, null
        );
    }
}
