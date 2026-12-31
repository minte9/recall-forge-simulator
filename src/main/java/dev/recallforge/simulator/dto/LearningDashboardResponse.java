package dev.recallforge.simulator.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The learning part of RecallForge's dashboard, for one category. Boxed, so
 * that a value missing from the response isn't read as zero.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LearningDashboardResponse(
    Long dueNow,
    Long totalTopics,
    Reward reward
) {

    // reviewedTopics means "good score and not due", not "ever reviewed".
    // box3PlusTopics includes the mastered ones.
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reward(
        Integer streakDays,
        Long reviewedTopics,
        Long masteredTopics,
        Long box3PlusTopics,
        Xp xp
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Xp(Long total) {}

    public boolean isComplete() {

        return dueNow != null
            && totalTopics != null
            && reward != null
            && reward.streakDays() != null
            && reward.reviewedTopics() != null
            && reward.masteredTopics() != null
            && reward.box3PlusTopics() != null
            && reward.xp() != null
            && reward.xp().total() != null;
    }
}
