package dev.recallforge.simulator.dto;

import java.time.LocalDate;
import java.util.Map;

import dev.recallforge.simulator.model.SimulationStatus;

public record DailyStatistics(

    int day,
    LocalDate simulatedDate,

    int usersAttempted,
    int successfulSessions,
    int failedSessions,

    long completedReviews,

    // Nothing was due when the session started; a queue that ran out
    // during the session doesn't count.
    int usersWithNoDueReviews,

    double averageScore,
    long xpEarned,

    int clockRecoveries,
    long durationMs,

    Map<SimulationStatus, Long> statusCounts

) {

    public DailyStatistics {
        statusCounts = Map.copyOf(statusCounts);
    }
}
