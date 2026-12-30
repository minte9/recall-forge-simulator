package dev.recallforge.simulator.dto;

import dev.recallforge.simulator.model.LearnerProfile;

public record LearnerProfileStatistics(

    LearnerProfile learnerProfile,
    int simulatedUsers,
    long requestedReviews,
    long completedReviews,
    double averageScore,
    long xpEarned,
    double averageSessionDurationMs

) {
}