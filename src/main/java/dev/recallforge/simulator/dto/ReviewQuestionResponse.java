package dev.recallforge.simulator.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ReviewQuestionResponse(
    Long topicId,
    String topicTitle,
    String question,
    boolean done,
    String message,
    boolean forcePractice,
    String reviewMode
) {}