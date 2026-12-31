package dev.recallforge.simulator.engine;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.recallforge.simulator.dto.DailyStatistics;
import dev.recallforge.simulator.dto.ExcludedUser;
import dev.recallforge.simulator.dto.MultiDayPopulationRequest;
import dev.recallforge.simulator.dto.MultiDaySimulationResult;
import dev.recallforge.simulator.dto.MultiDayStatistics;
import dev.recallforge.simulator.dto.PopulationInitializationResult;
import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.generator.PopulationGenerator;
import dev.recallforge.simulator.model.AbortReason;
import dev.recallforge.simulator.model.MultiDayStatus;
import dev.recallforge.simulator.model.UserClock;
import dev.recallforge.simulator.model.VirtualUserProfile;
import dev.recallforge.simulator.service.PopulationInitializationService;
import dev.recallforge.simulator.service.SimulationAbortedException;
import dev.recallforge.simulator.service.SimulationCalendar;
import dev.recallforge.simulator.service.SimulationClockService;
import dev.recallforge.simulator.statistics.MultiDayStatisticsAggregator;

/**
 * Runs one session per user per simulated day, one after the other. Users are
 * initialized once, at real time; day one is the next calendar day, so every
 * day, the first included, starts by advancing to the session time.
 *
 * A failed session only affects that user and day. When RecallForge or a clock
 * can't be relied on, the whole run stops and returns what it has.
 */
@Service
public class MultiDaySimulationEngine {

    private static final Logger log =
        LoggerFactory.getLogger(MultiDaySimulationEngine.class);

    private final PopulationGenerator populationGenerator;
    private final PopulationInitializationService
        populationInitializationService;
    private final PopulationSimulationEngine populationSimulationEngine;
    private final SimulationClockService clockService;
    private final SimulationCalendar calendar;
    private final MultiDayStatisticsAggregator statisticsAggregator;

    public MultiDaySimulationEngine(
            PopulationGenerator populationGenerator,
            PopulationInitializationService
                populationInitializationService,
            PopulationSimulationEngine populationSimulationEngine,
            SimulationClockService clockService,
            SimulationCalendar calendar,
            MultiDayStatisticsAggregator statisticsAggregator) {

        this.populationGenerator = populationGenerator;
        this.populationInitializationService =
            populationInitializationService;
        this.populationSimulationEngine = populationSimulationEngine;
        this.clockService = clockService;
        this.calendar = calendar;
        this.statisticsAggregator = statisticsAggregator;
    }

    public MultiDaySimulationResult run(
            MultiDayPopulationRequest request) {

        long startedAt = System.nanoTime();

        log.info(
            "Starting multi-day simulation: {} users, {} days",
            request.population().userCount(),
            request.days()
        );

        PopulationInitializationResult initialization =
            populationInitializationService.initialize(
                populationGenerator.generate(request.population())
            );

        List<ExcludedUser> excludedUsers = new ArrayList<>();
        List<DailyStatistics> days = new ArrayList<>();

        long simulationStartedAt = System.nanoTime();

        SimulationAbortedException abort = null;
        int completedDays = 0;

        try {

            Map<VirtualUserProfile, UserClock> clocks = openClocks(
                initialization.successfulUsers(),
                excludedUsers
            );

            LocalDate firstDate = clocks.values().stream()
                .map(UserClock::date)
                .max(LocalDate::compareTo)
                .orElseThrow(() -> new SimulationAbortedException(
                    AbortReason.NO_USERS_AVAILABLE,
                    "No user could be initialized with a fresh clock"
                ))
                .plusDays(1);

            for (int day = 1; day <= request.days(); day++) {

                runDay(
                    day,
                    firstDate.plusDays(day - 1),
                    clocks,
                    days
                );

                completedDays++;
            }

        } catch (SimulationAbortedException exception) {

            abort = exception;

            log.error(
                "Multi-day simulation aborted after {} of {} days",
                completedDays,
                request.days(),
                exception
            );
        }

        MultiDayStatistics statistics =
            statisticsAggregator.aggregate(
                days,
                elapsedMs(simulationStartedAt)
            );

        long totalDurationMs = elapsedMs(startedAt);

        log.info(
            "Multi-day simulation finished: Days={}/{} Sessions={} "
                + "Failed={} Reviews={} AverageScore={} Duration={}ms",
            completedDays,
            request.days(),
            statistics.sessionsAttempted(),
            statistics.failedSessions(),
            statistics.completedReviews(),
            statistics.averageScore(),
            totalDurationMs
        );

        return new MultiDaySimulationResult(
            abort == null
                ? MultiDayStatus.COMPLETED
                : MultiDayStatus.ABORTED,
            abort == null ? null : abort.getReason(),
            abort == null
                ? "Simulation completed"
                : abort.getMessage(),
            calendar.zone(),
            calendar.sessionTime(),
            request.days(),
            completedDays,
            initialization,
            excludedUsers,
            statistics,
            days,
            totalDurationMs
        );
    }

    private Map<VirtualUserProfile, UserClock> openClocks(
            List<VirtualUserProfile> users,
            List<ExcludedUser> excludedUsers) {

        Map<VirtualUserProfile, UserClock> clocks =
            new LinkedHashMap<>();

        for (VirtualUserProfile user : users) {

            clockService.open(user.virtualUserId()).ifPresentOrElse(
                clock -> clocks.put(user, clock),
                () -> {

                    log.warn(
                        "User {} excluded: not fresh",
                        user.virtualUserId()
                    );

                    excludedUsers.add(new ExcludedUser(
                        user.virtualUserId(),
                        "The user already has a simulated timeline; "
                            + "use a new user ID"
                    ));
                }
            );
        }

        return clocks;
    }

    // Updates the clocks, and records the day even if it is cut short.
    private void runDay(
            int day,
            LocalDate date,
            Map<VirtualUserProfile, UserClock> clocks,
            List<DailyStatistics> days) {

        long startedAt = System.nanoTime();

        Instant sessionStart = calendar.sessionStart(date);

        List<SimulationResult> sessions =
            new ArrayList<>(clocks.size());

        int clockRecoveries = 0;

        try {

            for (var entry : clocks.entrySet()) {

                var advancement = clockService.advanceTo(
                    entry.getValue(), sessionStart);

                entry.setValue(advancement.clock());

                if (advancement.recovered()) {
                    clockRecoveries++;
                }

                sessions.add(
                    populationSimulationEngine
                        .simulateUser(entry.getKey())
                        .simulation()
                );

                // Also tells a user's failed session from an outage.
                clockService.verifyAfterSession(advancement.clock());
            }

        } finally {

            DailyStatistics statistics =
                statisticsAggregator.aggregateDay(
                    day,
                    date,
                    sessions,
                    clockRecoveries,
                    elapsedMs(startedAt)
                );

            days.add(statistics);

            log.info(
                "Day {} ({}): Users={} Failed={} Reviews={} "
                    + "NoReviewsDue={} AverageScore={} XP={}",
                day,
                date,
                statistics.usersAttempted(),
                statistics.failedSessions(),
                statistics.completedReviews(),
                statistics.usersWithNoDueReviews(),
                statistics.averageScore(),
                statistics.xpEarned()
            );
        }
    }

    private long elapsedMs(long startedAt) {

        return TimeUnit.NANOSECONDS.toMillis(
            System.nanoTime() - startedAt
        );
    }
}
