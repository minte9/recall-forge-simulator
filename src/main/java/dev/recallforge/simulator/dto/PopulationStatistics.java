package dev.recallforge.simulator.dto;

import java.util.Map;

import dev.recallforge.simulator.model.LearnerProfile;
import dev.recallforge.simulator.model.SimulationStatus;

public record PopulationStatistics(

    int requestedUsers,
    int initializedUsers,
    int failedInitializations,

    int simulatedUsers,
    int completedSessions,
    int failedSessions,
    int stoppedSessions,

    long requestedReviews,
    long completedReviews,

    double initializationSuccessRate,
    double sessionSuccessRate,
    double reviewCompletionRate,

    double averageScore,
    long xpEarned,

    double reviewsPerSecond,
    double averageSessionDurationMs,
    long maxSessionDurationMs,

    Map<SimulationStatus, Long> statusCounts,

    Map<LearnerProfile, LearnerProfileStatistics>
        profileStatistics

) {

    public PopulationStatistics {

        statusCounts = Map.copyOf(statusCounts);

        profileStatistics = Map.copyOf(profileStatistics);
    }
}