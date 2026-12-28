package dev.recallforge.simulator.dto;

public record ReviewQueueResponse(
    long dueCount,
    String nextReviewAt,
    boolean doneForToday
) {}