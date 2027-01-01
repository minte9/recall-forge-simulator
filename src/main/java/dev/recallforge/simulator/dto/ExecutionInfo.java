package dev.recallforge.simulator.dto;

/**
 * How a population was executed. Both concurrencies are worker capacities:
 * how many users could be worked on at once, not a measured peak. The
 * effective one is that of the review sessions, on each day of a multi-day
 * run, and 0 if there were no sessions. The seed is null for an unseeded run.
 */
public record ExecutionInfo(

    int requestedConcurrency,
    int initializationConcurrency,
    int effectiveConcurrency,
    Long seed

) {}
