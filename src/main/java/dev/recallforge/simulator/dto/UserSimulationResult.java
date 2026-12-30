package dev.recallforge.simulator.dto;

import dev.recallforge.simulator.model.VirtualUserProfile;

public record UserSimulationResult(

    VirtualUserProfile user,
    SimulationResult simulation

) {
}