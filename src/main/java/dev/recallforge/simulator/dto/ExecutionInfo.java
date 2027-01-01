package dev.recallforge.simulator.dto;

/**
 * How a population was executed. The effective concurrency is what really
 * happened; the seed is null for an unseeded run.
 */
public record ExecutionInfo(

    int requestedConcurrency,
    int effectiveConcurrency,
    Long seed

) {

    /** Users one after the other, whatever was requested. */
    public static ExecutionInfo sequential(PopulationRequest request) {
        return new ExecutionInfo(request.concurrency(), 1, request.seed());
    }
}
