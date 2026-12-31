package dev.recallforge.simulator.dto;

import java.time.LocalDate;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

import dev.recallforge.simulator.model.LearnerProfile;
import dev.recallforge.simulator.model.SnapshotStatus;

/**
 * From the initial snapshot to the latest usable one, the same for all
 * profiles. If latestIsFinal is false, the run was aborted or its final
 * snapshot failed.
 */
public record LearningComparison(

    LocalDate initialDate,
    SnapshotStatus initialStatus,

    int latestDay,
    LocalDate latestDate,
    SnapshotStatus latestStatus,
    boolean latestIsFinal,

    LearningProgress population,
    Map<LearnerProfile, LearningProgress> profiles

) {

    public LearningComparison {
        profiles = Collections.unmodifiableMap(new EnumMap<>(profiles));
    }
}
