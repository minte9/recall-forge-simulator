package dev.recallforge.simulator.model;

import java.time.Duration;
import java.time.LocalDate;

/**
 * What a virtual user's clock is expected to be. RecallForge's clocks keep
 * ticking, so between advances only the offset from real time stays the same.
 */
public record UserClock(
    String virtualUserId,
    Duration offset,
    LocalDate date
) {}
