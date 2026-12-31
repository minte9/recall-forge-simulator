package dev.recallforge.simulator.dto;

/**
 * Learning is the simulated days without the snapshots, as in
 * MultiDayStatistics. The wall clock also has the initialization, so it is
 * more than the other two together. The overhead is analytics as a
 * percentage of learning, null if there was no learning.
 */
public record AnalyticsTiming(
    long learningDurationMs,
    long analyticsDurationMs,
    long wallClockDurationMs,
    Double analyticsOverheadPercentage
) {}
