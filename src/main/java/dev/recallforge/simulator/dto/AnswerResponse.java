package dev.recallforge.simulator.dto;

import java.util.Map;

public record AnswerResponse(
    Long topicId,
    String topicTitle,
    double score,
    String feedback,
    double updateMemoryScore,
    String nextReviewAt,
    int reviewStreak,
    Map<String, Object> reward,
    long dueInSubcategory,
    String subcategory
) {}