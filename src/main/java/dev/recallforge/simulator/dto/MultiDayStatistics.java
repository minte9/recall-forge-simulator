package dev.recallforge.simulator.dto;

/** Totals over all simulated days. A session is one user on one day. */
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
