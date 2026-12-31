package dev.recallforge.simulator.dto;

/**
 * User snapshots: one per simulated user and scheduled snapshot. The ones
 * an aborted run never got to are neither collected nor failed. Coverage is
 * collected / expected, null if none were expected.
 */
public record SnapshotCoverage(
    int expected,
    int collected,
    int failed,
    int notReached,
    Double coverage
) {}
