package dev.recallforge.simulator.dto;

import java.time.Instant;

public record AdvanceToRequest(Instant targetTime) {}
