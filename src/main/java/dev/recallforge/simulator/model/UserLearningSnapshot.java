package dev.recallforge.simulator.model;

import java.util.Map;

/**
 * One user's learning state, over all their categories. "Observed" values
 * come from the simulator's own sessions, the rest from RecallForge.
 */
public record UserLearningSnapshot(

    VirtualUserProfile user,

    long totalTopics,
    long masteredTopics,
    long almostMasteredTopics,
    long retainedTopics,
    long dueTopics,
    int streakDays,
    long totalXp,
    double memoryScoreSum,

    long observedReviewedTopics,
    long dueObservedTopics,
    double observedMemoryScoreSum,
    Map<Long, Long> topicsByIntervalDays,

    long completedReviews,
    double answerScoreSum,
    long sessionXp,
    boolean hasFailedSessions,

    // Some topic was, or may have been, reviewed without being observed.
    boolean hasIncompleteHistory

) {

    public UserLearningSnapshot {
        topicsByIntervalDays = Map.copyOf(topicsByIntervalDays);
    }
}
