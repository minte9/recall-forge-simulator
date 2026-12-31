package dev.recallforge.simulator.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * nextReviewAt ends in "Z", but is a local time in RecallForge's timezone.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TopicStateResponse(
    Long id,
    Double memoryScore,
    String nextReviewAt
) {}
