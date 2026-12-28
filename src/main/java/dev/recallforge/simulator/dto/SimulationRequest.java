package dev.recallforge.simulator.dto;

import dev.recallforge.simulator.model.AnswerStrategy;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;

public record SimulationRequest(

    @NotBlank
    String category,

    @Min(1)
    @Max(100)
    int reviewCount,

    @NotNull
    AnswerStrategy answerStrategy

) {}