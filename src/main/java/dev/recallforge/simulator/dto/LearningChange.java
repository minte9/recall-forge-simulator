package dev.recallforge.simulator.dto;

/**
 * Latest minus initial. Null when either value is missing. Percentages
 * change in percentage points.
 */
public record LearningChange(

    Long observedReviewedTopics,
    Double topicCoverage,

    Long masteredTopics,
    Double masteryPercentage,
    Long almostMasteredTopics,
    Long retainedTopics,
    Double overallTopicRetentionRate,

    Long dueTopics,
    Double averageMemoryScore,
    Double averageStreakDays,
    Long xpGained

) {}
