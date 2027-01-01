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

    // Clocks RecallForge reported as missing after the session. The next day
    // restores them; after the last day nothing does.
    int clocksMissingAfterSession,

    // Wall clock from the start of the day until all its sessions ended,
    // without the snapshots.
    long durationMs,

    Map<SimulationStatus, Long> statusCounts

) {

    public DailyStatistics {
        statusCounts = Map.copyOf(statusCounts);
    }
}
