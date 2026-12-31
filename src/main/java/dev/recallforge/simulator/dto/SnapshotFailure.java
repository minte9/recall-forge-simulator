package dev.recallforge.simulator.dto;

import java.time.LocalDate;

import dev.recallforge.simulator.model.LearnerProfile;

public record SnapshotFailure(
    int day,
    LocalDate simulatedDate,
    String virtualUserId,
    LearnerProfile learnerProfile,
    String reason
) {}
