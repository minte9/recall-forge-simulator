package dev.recallforge.simulator.dto;

import dev.recallforge.simulator.model.InitializationStatus;
import dev.recallforge.simulator.model.VirtualUserProfile;

public record UserInitializationResult(

    VirtualUserProfile user,
    InitializationStatus status,
    long durationMs,
    String message

) {

    public boolean isSuccessful() {
        return status == InitializationStatus.COMPLETED;
    }
}