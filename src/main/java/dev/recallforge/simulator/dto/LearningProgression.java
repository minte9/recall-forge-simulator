package dev.recallforge.simulator.dto;

import java.util.List;

/** comparison is null without an initial and at least one later snapshot. */
public record LearningProgression(

    int snapshotIntervalDays,
    List<Integer> scheduledDays,
    SnapshotCoverage snapshotCoverage,

    LearningComparison comparison,
    List<LearningSnapshot> snapshots,
    List<SnapshotFailure> failures,

    AnalyticsTiming timing

) {

    public LearningProgression {
        scheduledDays = List.copyOf(scheduledDays);
        snapshots = List.copyOf(snapshots);
        failures = List.copyOf(failures);
    }
}
