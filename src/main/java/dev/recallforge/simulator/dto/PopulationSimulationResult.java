package dev.recallforge.simulator.dto;

import java.util.List;

public record PopulationSimulationResult(

    PopulationInitializationResult initialization,
    PopulationStatistics statistics,
    List<UserSimulationResult> simulations,
    long simulationDurationMs,
    long totalDurationMs,
    ExecutionInfo execution

) {

    public PopulationSimulationResult {
        simulations = List.copyOf(simulations);
    }
}