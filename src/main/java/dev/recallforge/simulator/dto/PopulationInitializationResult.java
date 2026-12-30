package dev.recallforge.simulator.dto;

import java.util.List;

import dev.recallforge.simulator.model.VirtualUserProfile;

public record PopulationInitializationResult(

    int requestedUsers,
    int initializedUsers,
    int failedUsers,
    long durationMs,
    List<UserInitializationResult> users

) {

    public PopulationInitializationResult {
        users = List.copyOf(users);
    }

    public List<VirtualUserProfile> successfulUsers() {

        return users.stream()
            .filter(UserInitializationResult::isSuccessful)
            .map(UserInitializationResult::user)
            .toList();
    }

    public boolean isSuccessful() {
        return failedUsers == 0;
    }
}