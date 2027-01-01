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
import dev.recallforge.simulator.dto.ExecutionInfo;
import dev.recallforge.simulator.dto.MultiDayPopulationRequest;
import dev.recallforge.simulator.dto.MultiDaySimulationResult;
import dev.recallforge.simulator.dto.MultiDayStatistics;
import dev.recallforge.simulator.dto.PopulationInitializationResult;
import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.generator.ExperimentRandom;
import dev.recallforge.simulator.generator.PopulationGenerator;
import dev.recallforge.simulator.model.AbortReason;
import dev.recallforge.simulator.model.MultiDayStatus;
import dev.recallforge.simulator.model.UserClock;
import dev.recallforge.simulator.model.VirtualUserProfile;
import dev.recallforge.simulator.service.LearningSnapshotService;
import dev.recallforge.simulator.service.LearningTracker;
import dev.recallforge.simulator.service.PopulationInitializationService;
import dev.recallforge.simulator.service.SimulationAbortedException;
import dev.recallforge.simulator.service.SimulationCalendar;
import dev.recallforge.simulator.service.SimulationClockService;
import dev.recallforge.simulator.service.VirtualUserGuard;
import dev.recallforge.simulator.statistics.LearningStatisticsAggregator;
import dev.recallforge.simulator.statistics.MultiDayStatisticsAggregator;

/**
 * Runs one session per user per simulated day, one after the other. Users are
 * initialized once, at real time; day one is the next calendar day, so every
 * day, the first included, starts by advancing to the session time.
 *
 * A failed session only affects that user and day. When RecallForge or a clock
 * can't be relied on, the whole run stops and returns what it has.
 *
 * Learning snapshots are read before day one and after the sessions of the
 * scheduled days. They never move a clock, and their time is left out of the
 * execution statistics.
 *
 * All users stay reserved for the whole run, also between their sessions.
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
    private final LearningSnapshotService snapshotService;
    private final LearningStatisticsAggregator learningAggregator;
    private final VirtualUserGuard virtualUserGuard;

    public MultiDaySimulationEngine(
            PopulationGenerator populationGenerator,
            PopulationInitializationService
                populationInitializationService,
            PopulationSimulationEngine populationSimulationEngine,
            SimulationClockService clockService,
            SimulationCalendar calendar,
            MultiDayStatisticsAggregator statisticsAggregator,
            LearningSnapshotService snapshotService,
            LearningStatisticsAggregator learningAggregator,
            VirtualUserGuard virtualUserGuard) {

        this.populationGenerator = populationGenerator;
        this.populationInitializationService =
            populationInitializationService;
        this.populationSimulationEngine = populationSimulationEngine;
        this.clockService = clockService;
        this.calendar = calendar;
        this.statisticsAggregator = statisticsAggregator;
        this.snapshotService = snapshotService;
        this.learningAggregator = learningAggregator;
        this.virtualUserGuard = virtualUserGuard;
    }

    public MultiDaySimulationResult run(
            MultiDayPopulationRequest request) {

        long startedAt = System.nanoTime();

        log.info(
            "Starting multi-day simulation: {} users, {} days",
            request.population().userCount(),
            request.days()
        );

        List<VirtualUserProfile> population =
            populationGenerator.generate(request.population());

        try (var reservation = virtualUserGuard.reserve(
                population.stream()
                    .map(VirtualUserProfile::virtualUserId)
                    .toList())) {

            return simulate(request, population, startedAt);
        }
    }

    private MultiDaySimulationResult simulate(
            MultiDayPopulationRequest request,
            List<VirtualUserProfile> population,
            long startedAt) {

        ExperimentRandom.Sessions random =
            ExperimentRandom.of(request.population().seed())
                .sessionsOf(population);

        PopulationInitializationResult initialization =
            populationInitializationService.initialize(population);

        List<ExcludedUser> excludedUsers = new ArrayList<>();
        List<DailyStatistics> days = new ArrayList<>();

        LearningTracker learning = new LearningTracker(
            snapshotService,
            request.days(),
            request.snapshotIntervalDays()
        );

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

            learning.start(clocks.keySet());
            takeInitialSnapshot(firstDate.minusDays(1), clocks, learning);

            for (int day = 1; day <= request.days(); day++) {

                runDay(
                    day,
                    firstDate.plusDays(day - 1),
                    clocks,
                    days,
                    learning,
                    random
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
                elapsedMs(simulationStartedAt) - learning.collectionMs()
            );

        long totalDurationMs = elapsedMs(startedAt);

        log.info(
            "Multi-day simulation finished: Days={}/{} Sessions={} "
                + "Failed={} Reviews={} AverageScore={} "
                + "Snapshots={}ms Duration={}ms",
            completedDays,
            request.days(),
            statistics.sessionsAttempted(),
            statistics.failedSessions(),
            statistics.completedReviews(),
            statistics.averageScore(),
            learning.collectionMs(),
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
            learningAggregator.aggregate(
                learning,
                statistics.durationMs(),
                totalDurationMs
            ),
            totalDurationMs,
            ExecutionInfo.sequential(
                request.population(),
                statistics.sessionsAttempted() > 0
            )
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

    // Still at real time, on the day before the first session.
    private void takeInitialSnapshot(
            LocalDate date,
            Map<VirtualUserProfile, UserClock> clocks,
            LearningTracker learning) {

        learning.startRound(0, date);

        clocks.forEach((user, clock) -> learning.snapshot(
            user,
            () -> clockService.verifyAfterSession(clock)
        ));
    }

    // Updates the clocks, and records the day even if it is cut short.
    private void runDay(
            int day,
            LocalDate date,
            Map<VirtualUserProfile, UserClock> clocks,
            List<DailyStatistics> days,
            LearningTracker learning,
            ExperimentRandom.Sessions random) {

        long startedAt = System.nanoTime();
        long snapshotMsBefore = learning.collectionMs();

        if (learning.isScheduled(day)) {
            learning.startRound(day, date);
        }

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

                VirtualUserProfile user = entry.getKey();

                SimulationResult session = populationSimulationEngine
                    .simulateUser(user, random.of(user, day))
                    .simulation();

                sessions.add(session);
                learning.addSession(user, session, date);

                // Also tells a user's failed session from an outage.
                if (learning.isScheduled(day)) {
                    learning.snapshot(
                        user,
                        () -> clockService.verifyAfterSession(
                            advancement.clock())
                    );
                } else {
                    clockService.verifyAfterSession(advancement.clock());
                }
            }

        } finally {

            DailyStatistics statistics =
                statisticsAggregator.aggregateDay(
                    day,
                    date,
                    sessions,
                    clockRecoveries,
                    elapsedMs(startedAt)
                        - (learning.collectionMs() - snapshotMsBefore)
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
