package dev.recallforge.simulator.dto;

import java.util.List;

import dev.recallforge.simulator.model.AnswerStrategy;
import dev.recallforge.simulator.model.SimulationStatus;

public record SimulationResult(

    String virtualUserId,
    String category,
    AnswerStrategy answerStrategy,

    int requestedReviews,
    int completedReviews,

    long dueBefore,
    long dueAfter,

    double averageScore,
    int xpEarned,

    long durationMs,
    SimulationStatus status,
    String message,

    List<SimulationReviewResult> reviews

) {}