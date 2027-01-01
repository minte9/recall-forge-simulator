package dev.recallforge.simulator.engine;

import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.recallforge.simulator.dto.ExecutionInfo;
import dev.recallforge.simulator.dto.PopulationRequest;
import dev.recallforge.simulator.dto.PopulationSimulationResult;
import dev.recallforge.simulator.dto.SimulationRequest;
import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.dto.UserSimulationResult;
import dev.recallforge.simulator.dto.PopulationStatistics;

import dev.recallforge.simulator.generator.ExperimentRandom;
import dev.recallforge.simulator.generator.ExperimentRandom.SessionRandom;
import dev.recallforge.simulator.generator.PopulationGenerator;
import dev.recallforge.simulator.model.SimulationStatus;
import dev.recallforge.simulator.model.VirtualUserProfile;
import dev.recallforge.simulator.service.PopulationInitializationService;
import dev.recallforge.simulator.service.PopulationTaskRunner;
import dev.recallforge.simulator.service.PopulationTaskRunner.TaskResult;
import dev.recallforge.simulator.service.VirtualUserGuard;
import dev.recallforge.simulator.statistics.PopulationStatisticsAggregator;

@Service
public class PopulationSimulationEngine {

    private static final Logger log =
        LoggerFactory.getLogger(
            PopulationSimulationEngine.class
        );

    private final PopulationGenerator populationGenerator;
    private final PopulationInitializationService populationInitializationService;
    private final SimulationEngine simulationEngine;
    private final PopulationStatisticsAggregator statisticsAggregator;
    private final VirtualUserGuard virtualUserGuard;
    private final PopulationTaskRunner taskRunner;

    public PopulationSimulationEngine(
            PopulationGenerator populationGenerator,
            PopulationInitializationService
                populationInitializationService,
            SimulationEngine simulationEngine,
            PopulationStatisticsAggregator statisticsAggregator,
            VirtualUserGuard virtualUserGuard,
            PopulationTaskRunner taskRunner) {

        this.populationGenerator = populationGenerator;

        this.populationInitializationService =
            populationInitializationService;

        this.simulationEngine = simulationEngine;

        this.statisticsAggregator = statisticsAggregator;

        this.virtualUserGuard = virtualUserGuard;

        this.taskRunner = taskRunner;
    }

    /**
     * Initializes all users, then runs one session for each. In both phases up
     * to the requested number of users run at the same time, but never two
     * operations of the same user.
     *
     * Keeps its users reserved until it returns, or throws; by then none of
     * them is in use anymore.
     */
    public PopulationSimulationResult run(
            PopulationRequest request) {

        long startedAt = System.nanoTime();

        log.info(
            "Starting population simulation: {} users, concurrency {}",
            request.userCount(),
            request.concurrency()
        );

        List<VirtualUserProfile> population =
            populationGenerator.generate(request);

        try (var reservation = virtualUserGuard.reserve(
                population.stream()
                    .map(VirtualUserProfile::virtualUserId)
                    .toList())) {

            return simulate(request, population, startedAt);
        }
    }

    private PopulationSimulationResult simulate(
            PopulationRequest request,
            List<VirtualUserProfile> population,
            long startedAt) {

        ExperimentRandom.Sessions random =
            ExperimentRandom.of(request.seed()).sessionsOf(population);

        var initialization =
            populationInitializationService.initialize(
                population,
                request.concurrency()
            );

        List<VirtualUserProfile> initializedUsers =
            initialization.successfulUsers();

        long simulationStartedAt = System.nanoTime();

        AtomicInteger completed = new AtomicInteger();

        List<UserSimulationResult> simulations = taskRunner.run(
            initializedUsers,
            request.concurrency(),
            // The random numbers have to be taken on the worker's thread.
            user -> simulateUser(user, random.of(user, 1)),
            result -> logProgress(
                initializedUsers, result, completed.incrementAndGet())
        ).stream()
            .map(result -> result.isFailed()
                ? failedSession(
                    initializedUsers.get(result.index()),
                    result.failure())
                : result.value())
            .toList();

        long simulationDurationMs =
            elapsedMs(simulationStartedAt);

        PopulationStatistics statistics =
            statisticsAggregator.aggregate(
                initialization,
                simulations,
                simulationDurationMs
            );

        long totalDurationMs =
            elapsedMs(startedAt);

        log.info(
            "Population simulation finished: " +
            "Initialized={} Simulated={} Reviews={} " +
            "AverageScore={} ReviewsPerSecond={} Duration={}ms",

            statistics.initializedUsers(),
            statistics.simulatedUsers(),
            statistics.completedReviews(),
            statistics.averageScore(),
            statistics.reviewsPerSecond(),
            totalDurationMs
        );

        return new PopulationSimulationResult(
            initialization,
            statistics,
            simulations,
            simulationDurationMs,
            totalDurationMs,
            new ExecutionInfo(
                request.concurrency(),
                PopulationTaskRunner.workers(
                    request.concurrency(), population.size()),
                PopulationTaskRunner.workers(
                    request.concurrency(), initializedUsers.size()),
                request.seed()
            )
        );
    }

    private void logProgress(
            List<VirtualUserProfile> users,
            TaskResult<UserSimulationResult> result,
            int completed) {

        String virtualUserId = users.get(result.index()).virtualUserId();

        if (result.isFailed()) {
            log.error(
                "Session failed unexpectedly for user {}",
                virtualUserId,
                result.failure()
            );
        }

        log.info(
            "Population progress: {}/{} User={} Status={}",
            completed,
            users.size(),
            virtualUserId,
            result.isFailed()
                ? SimulationStatus.FAILED
                : result.value().simulation().status()
        );
    }

    // For an exception the session didn't handle itself, so nothing is known
    // about its category, queue or reviews.
    private UserSimulationResult failedSession(
            VirtualUserProfile user,
            Exception exception) {

        return new UserSimulationResult(
            user,
            new SimulationResult(
                user.virtualUserId(),
                null,
                user.answerStrategy(),
                user.reviewsPerSession(),
                0,
                -1,
                -1,
                0.0,
                0,
                0,
                SimulationStatus.FAILED,
                "Simulation interrupted: "
                    + exception.getClass().getSimpleName(),
                List.of()
            )
        );
    }

    /** One learning session, using the user's profile. */
    public UserSimulationResult simulateUser(
            VirtualUserProfile user,
            SessionRandom random) {

        String category = selectCategory(user, random.category());

        SimulationRequest request = new SimulationRequest(
            category,
            user.reviewsPerSession(),
            user.answerStrategy()
        );

        SimulationResult simulation =
            simulationEngine.run(
                user.virtualUserId(),
                request,
                random.answers()
            );

        return new UserSimulationResult(
            user,
            simulation
        );
    }

    private String selectCategory(
            VirtualUserProfile user,
            Random random) {

        int index = random.nextInt(user.categories().size());

        return user.categories().get(index);
    }

    private long elapsedMs(long startedAt) {

        return TimeUnit.NANOSECONDS.toMillis(
            System.nanoTime() - startedAt
        );
    }
}