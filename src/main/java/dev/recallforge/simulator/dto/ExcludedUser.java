package dev.recallforge.simulator.dto;

/** An initialized user left out of the simulation. */
public record ExcludedUser(
    String virtualUserId,
    String reason
) {}
