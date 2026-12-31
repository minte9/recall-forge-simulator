package dev.recallforge.simulator.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record MultiDayPopulationRequest(

    @Min(1)
    @Max(MAX_DAYS)
    int days,

    @NotNull
    @Valid
    PopulationRequest population,

    /** Days between learning snapshots; 0 for only the first and last. */
    @Min(0)
    @Max(MAX_DAYS)
    Integer snapshotIntervalDays

) {

    public static final int MAX_DAYS = 180;
    public static final int MAX_USERS = 100;

    /** Users multiplied by days: the number of sessions in one run. */
    public static final int MAX_USER_DAYS = 1000;

    public static final int DEFAULT_SNAPSHOT_INTERVAL_DAYS = 7;

    public MultiDayPopulationRequest {

        if (snapshotIntervalDays == null) {
            snapshotIntervalDays = DEFAULT_SNAPSHOT_INTERVAL_DAYS;
        }
    }

    @AssertTrue(
        message = "A multi-day simulation supports at most "
            + MAX_USERS + " users"
    )
    public boolean isWithinUserLimit() {

        return population == null
            || population.userCount() <= MAX_USERS;
    }

    @AssertTrue(
        message = "Users multiplied by days cannot exceed "
            + MAX_USER_DAYS
    )
    public boolean isWithinWorkloadLimit() {

        return population == null
            || (long) population.userCount() * days <= MAX_USER_DAYS;
    }
}
