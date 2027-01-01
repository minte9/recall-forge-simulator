package dev.recallforge.simulator.dto;

/**
 * How a population was executed. Both concurrencies are worker capacities:
 * how many users could be worked on at once, not a measured peak. The
 * effective one is that of the review sessions, 0 if there were none. The seed
 * is null for an unseeded run.
 */
public record ExecutionInfo(

    int requestedConcurrency,
    int initializationConcurrency,
    int effectiveConcurrency,
    Long seed

) {

    /** Users one after the other, whatever was requested. */
    public static ExecutionInfo sequential(
            PopulationRequest request,
            boolean anySessions) {

        return new ExecutionInfo(
            request.concurrency(),
            1,
            anySessions ? 1 : 0,
            request.seed()
        );
    }
}
