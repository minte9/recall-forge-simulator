package dev.recallforge.simulator.dto;

public record AnswerRequest(
    Long topicId,
    String question,
    String userAnswer,
    boolean isRetry,
    String reviewMode
) {}