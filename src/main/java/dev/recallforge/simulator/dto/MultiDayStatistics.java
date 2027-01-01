package dev.recallforge.simulator.dto;

/**
 * Totals over all simulated days. A session is one user on one day. The
 * duration is the wall clock from opening the clocks to the end of the last
 * day, without the time spent reading snapshots, which never overlaps with
 * sessions. It is not a sum of session durations.
 */
public record MultiDayStatistics(

    int sessionsAttempted,
    int successfulSessions,
    int failedSessions,

    long completedReviews,
    int sessionsWithNoDueReviews,

    double averageScore,
    long xpEarned,

    int clockRecoveries,
    long durationMs

) {}
