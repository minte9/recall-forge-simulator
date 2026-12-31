package dev.recallforge.simulator.dto;

import java.time.LocalDate;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

import dev.recallforge.simulator.model.LearnerProfile;
import dev.recallforge.simulator.model.SnapshotStatus;
import dev.recallforge.simulator.model.SnapshotType;

/**
 * Taken after each user's session of that day; day 0 is before the first
 * session. The statistics cover only the users collected.
 */
public record LearningSnapshot(

    int day,
    LocalDate simulatedDate,
    SnapshotType type,
    SnapshotStatus status,

    int expectedUsers,
    int collectedUsers,
    int failedUsers,

    LearningStatistics population,
    Map<LearnerProfile, LearningStatistics> profiles

) {

    public LearningSnapshot {
        profiles = Collections.unmodifiableMap(new EnumMap<>(profiles));
    }
}
