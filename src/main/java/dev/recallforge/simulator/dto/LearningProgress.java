package dev.recallforge.simulator.dto;

/** Both sides cover the same users: those in both snapshots. */
public record LearningProgress(
    int includedUsers,
    int matchedUsers,
    LearningStatistics initial,
    LearningStatistics latest,
    LearningChange change
) {}
