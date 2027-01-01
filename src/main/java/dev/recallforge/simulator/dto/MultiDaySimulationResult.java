package dev.recallforge.simulator.dto;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import dev.recallforge.simulator.model.AbortReason;
import dev.recallforge.simulator.model.MultiDayStatus;

/**
 * An aborted run keeps the results up to that point; its last day may cover
 * only some of the users. abortReason is null for a completed run.
 */
public record MultiDaySimulationResult(

    MultiDayStatus status,
    AbortReason abortReason,
    String message,

    ZoneId timeZone,
    LocalTime sessionTime,

    int requestedDays,
    int completedDays,

    PopulationInitializationResult initialization,
    List<ExcludedUser> excludedUsers,

    MultiDayStatistics statistics,
    List<DailyStatistics> days,

    LearningProgression learning,

    long totalDurationMs,

    ExecutionInfo execution

) {

    public MultiDaySimulationResult {
        excludedUsers = List.copyOf(excludedUsers);
        days = List.copyOf(days);
    }
}
