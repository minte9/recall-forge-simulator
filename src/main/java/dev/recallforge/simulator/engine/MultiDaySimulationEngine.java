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
import dev.recallforge.simulator.service.PopulationTaskRunner;
import dev.recallforge.simulator.service.PopulationTaskRunner.TaskResult;
import dev.recallforge.simulator.service.SimulationAbortedException;
import dev.recallforge.simulator.service.SimulationCalendar;
import dev.recallforge.simulator.service.SimulationClockService;
import dev.recallforge.simulator.service.VirtualUserGuard;
import dev.recallforge.simulator.statistics.LearningStatisticsAggregator;
import dev.recallforge.simulator.statistics.MultiDayStatisticsAggregator;

/**
 * Runs one session per user per simulated day. Users are initialized once, at
 * real time; day one is the next calendar day, so every day, the first
 * included, starts by advancing to the session time.
 *
 * On each day, up to the requested number of users run at the same time. A
 * day only starts when nothing of the previous one is running anymore. The
 * workers get immutable input and return a {@link UserDay}; clocks, results
 * and the learning history are only touched by the calling thread.
 *
 * A failed session only affects that user and day. When RecallForge or a clock
 * can't be relied on, the whole run stops and returns what it has, with the
 * sessions that were already running.
 *
 * Learning snapshots are read one user at a time, before day one and after all
 * sessions of the scheduled days. They never move a clock, and their time is
 * left out of the execution statistics.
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
    private final PopulationTaskRunner taskRunner;

    /**
     * What one user's task of one day found out.
     *
     * @param clock the last one known to be right
     * @param session null if the clock couldn't be advanced
     * @param clockMissing it was gone after the session
     * @param abort why the whole run has to stop, or null
     */
    private record UserDay(
        UserClock clock,
        boolean recovered,
        SimulationResult session,
        boolean clockMissing,
        SimulationAbortedException abort
    ) {}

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
            VirtualUserGuard virtualUserGuard,
            PopulationTaskRunner taskRunner) {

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
        this.taskRunner = taskRunner;
    }

    public MultiDaySimulationResult run(
            MultiDayPopulationRequest request) {

        long startedAt = System.nanoTime();

        log.info(
            "Starting multi-day simulation: {} users, {} days, "
                + "concurrency {}",
            request.population().userCount(),
            request.days(),
            request.population().concurrency()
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

        int concurrency = request.population().concurrency();

        ExperimentRandom.Sessions random =
            ExperimentRandom.of(request.population().seed())
                .sessionsOf(population);

        PopulationInitializationResult initialization =
            populationInitializationService.initialize(
                population, concurrency);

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
                    random,
                    concurrency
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

        // Snapshots are read on this thread, while no session is running, so
        // their time is a separate part of the wall clock.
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
            new ExecutionInfo(
                concurrency,
                PopulationTaskRunner.workers(
                    concurrency, population.size()),
                statistics.sessionsAttempted() == 0
                    ? 0
                    : PopulationTaskRunner.workers(
                        concurrency, learning.users().size()),
                request.population().seed()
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
        takeSnapshots(clocks, learning);
    }

    private void takeSnapshots(
            Map<VirtualUserProfile, UserClock> clocks,
            LearningTracker learning) {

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
            ExperimentRandom.Sessions random,
            int concurrency) {

        long startedAt = System.nanoTime();

        // Before the sessions, so that a day they cut short still shows up
        // as an interrupted round.
        if (learning.isScheduled(day)) {
            learning.startRound(day, date);
        }

        Instant sessionStart = calendar.sessionStart(date);

        List<VirtualUserProfile> users = List.copyOf(clocks.keySet());
        Map<VirtualUserProfile, UserClock> clocksBefore =
            Map.copyOf(clocks);

        // The barrier: returns when no task of this day is running anymore.
        List<TaskResult<UserDay>> results = taskRunner.run(
            users,
            concurrency,
            user -> runUserDay(
                user, clocksBefore.get(user), sessionStart, day, random),
            result -> result.isFailed() || result.value().abort() != null,
            result -> logProblem(users.get(result.index()), day, result)
        );

        long durationMs = elapsedMs(startedAt);

        List<SimulationResult> sessions = new ArrayList<>(results.size());
        List<SimulationAbortedException> aborts = new ArrayList<>();
        Exception unexpected = null;
        int clockRecoveries = 0;
        int missingClocks = 0;

        for (TaskResult<UserDay> result : results) {

            if (result.isFailed()) {
                unexpected = unexpected == null
                    ? result.failure() : unexpected;
                continue;
            }

            VirtualUserProfile user = users.get(result.index());
            UserDay userDay = result.value();

            clocks.put(user, userDay.clock());
            clockRecoveries += userDay.recovered() ? 1 : 0;
            missingClocks += userDay.clockMissing() ? 1 : 0;

            if (userDay.session() != null) {
                sessions.add(userDay.session());
                learning.addSession(user, userDay.session(), date);
            }
            if (userDay.abort() != null) {
                aborts.add(userDay.abort());
            }
        }

        DailyStatistics statistics = statisticsAggregator.aggregateDay(
            day,
            date,
            sessions,
            clockRecoveries,
            missingClocks,
            durationMs
        );

        days.add(statistics);

        log.info(
            "Day {} ({}): Users={} Failed={} Reviews={} "
                + "NoReviewsDue={} AverageScore={} XP={} MissingClocks={}",
            day,
            date,
            statistics.usersAttempted(),
            statistics.failedSessions(),
            statistics.completedReviews(),
            statistics.usersWithNoDueReviews(),
            statistics.averageScore(),
            statistics.xpEarned(),
            missingClocks
        );

        // An abort returns the results so far, so it goes first.
        if (!aborts.isEmpty()) {
            throw mostSerious(aborts);
        }
        if (unexpected != null) {
            throw unexpected instanceof RuntimeException exception
                ? exception
                : new IllegalStateException(unexpected);
        }

        if (learning.isScheduled(day)) {
            takeSnapshots(clocks, learning);
        }
    }

    // On a worker's thread, which is also where unseeded random numbers have
    // to be taken. Must not touch anything shared.
    private UserDay runUserDay(
            VirtualUserProfile user,
            UserClock clock,
            Instant sessionStart,
            int day,
            ExperimentRandom.Sessions random) {

        SimulationClockService.Advancement advancement;

        try {
            advancement = clockService.advanceTo(clock, sessionStart);
        } catch (SimulationAbortedException abort) {
            return new UserDay(clock, false, null, false, abort);
        }

        SimulationResult session = populationSimulationEngine
            .simulateUser(user, random.of(user, day))
            .simulation();

        boolean clockMissing = false;
        SimulationAbortedException abort = null;

        // Also tells a user's failed session from an outage.
        try {
            clockMissing = clockService
                .verifyAfterSession(advancement.clock()).isEmpty();
        } catch (SimulationAbortedException exception) {
            abort = exception;
        }

        return new UserDay(
            advancement.clock(),
            advancement.recovered(),
            session,
            clockMissing,
            abort
        );
    }

    private void logProblem(
            VirtualUserProfile user,
            int day,
            TaskResult<UserDay> result) {

        Exception problem = result.isFailed()
            ? result.failure()
            : result.value().abort();

        if (problem != null) {

            log.error(
                "User {} stops the simulation on day {}",
                user.virtualUserId(),
                day,
                problem
            );
        }
    }

    // A wrong clock may have put reviews on wrong dates, which an outage
    // that happened at the same time must not hide.
    private static SimulationAbortedException mostSerious(
            List<SimulationAbortedException> aborts) {

        return aborts.stream()
            .filter(abort ->
                abort.getReason() == AbortReason.CLOCK_INCONSISTENT)
            .findFirst()
            .orElse(aborts.getFirst());
    }

    private long elapsedMs(long startedAt) {

        return TimeUnit.NANOSECONDS.toMillis(
            System.nanoTime() - startedAt
        );
    }
}
