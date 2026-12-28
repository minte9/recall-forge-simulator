package dev.recallforge.simulator.dto;

import dev.recallforge.simulator.model.SimulatedAnswer;

public record SimulationReviewResult(

    Long topicId,
    String topicTitle,
    SimulatedAnswer simulatedAnswer,
    double expectedScore,
    double actualScore,
    double memoryScore,
    String nextReviewAt,
    int reviewStreak,
    int xpAwarded,
    long durationMs

) {}