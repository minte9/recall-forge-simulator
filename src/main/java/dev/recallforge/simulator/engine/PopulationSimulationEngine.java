package dev.recallforge.simulator.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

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
import dev.recallforge.simulator.model.VirtualUserProfile;
import dev.recallforge.simulator.service.PopulationInitializationService;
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

    public PopulationSimulationEngine(
            PopulationGenerator populationGenerator,
            PopulationInitializationService
                populationInitializationService,
            SimulationEngine simulationEngine,
            PopulationStatisticsAggregator statisticsAggregator,
            VirtualUserGuard virtualUserGuard) {

        this.populationGenerator = populationGenerator;

        this.populationInitializationService =
            populationInitializationService;

        this.simulationEngine = simulationEngine;

        this.statisticsAggregator = statisticsAggregator;

        this.virtualUserGuard = virtualUserGuard;
    }

    /** Keeps its users reserved until it returns, or throws. */
    public PopulationSimulationResult run(
            PopulationRequest request) {

        long startedAt = System.nanoTime();

        log.info(
            "Starting population simulation: {} users",
            request.userCount()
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
                population
            );

        List<VirtualUserProfile> initializedUsers =
            initialization.successfulUsers();

        long simulationStartedAt = System.nanoTime();

        List<UserSimulationResult> simulations =
            new ArrayList<>(initializedUsers.size());

        for (VirtualUserProfile user : initializedUsers) {

            UserSimulationResult result =
                simulateUser(user, random.of(user, 1));

            simulations.add(result);

            log.info(
                "Population progress: {}/{} User={} Status={}",
                simulations.size(),
                initializedUsers.size(),
                user.virtualUserId(),
                result.simulation().status()
            );
        }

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
            ExecutionInfo.sequential(request)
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