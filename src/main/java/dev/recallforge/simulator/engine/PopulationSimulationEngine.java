package dev.recallforge.simulator.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.recallforge.simulator.dto.PopulationRequest;
import dev.recallforge.simulator.dto.PopulationSimulationResult;
import dev.recallforge.simulator.dto.SimulationRequest;
import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.dto.UserSimulationResult;
import dev.recallforge.simulator.dto.PopulationStatistics;

import dev.recallforge.simulator.generator.PopulationGenerator;
import dev.recallforge.simulator.model.VirtualUserProfile;
import dev.recallforge.simulator.service.PopulationInitializationService;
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

    public PopulationSimulationEngine(
            PopulationGenerator populationGenerator,
            PopulationInitializationService
                populationInitializationService,
            SimulationEngine simulationEngine,
            PopulationStatisticsAggregator statisticsAggregator) {

        this.populationGenerator = populationGenerator;

        this.populationInitializationService =
            populationInitializationService;

        this.simulationEngine = simulationEngine;

        this.statisticsAggregator = statisticsAggregator;
    }

    public PopulationSimulationResult run(
            PopulationRequest request) {

        long startedAt = System.nanoTime();

        log.info(
            "Starting population simulation: {} users",
            request.userCount()
        );

        List<VirtualUserProfile> population =
            populationGenerator.generate(request);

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

            UserSimulationResult result = simulateUser(user);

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
            totalDurationMs
        );
    }

    /** One learning session, using the user's profile. */
    public UserSimulationResult simulateUser(
            VirtualUserProfile user) {

        String category = selectCategory(user);

        SimulationRequest request = new SimulationRequest(
            category,
            user.reviewsPerSession(),
            user.answerStrategy()
        );

        SimulationResult simulation =
            simulationEngine.run(
                user.virtualUserId(),
                request
            );

        return new UserSimulationResult(
            user,
            simulation
        );
    }

    private String selectCategory(
            VirtualUserProfile user) {

        int index = ThreadLocalRandom.current()
            .nextInt(user.categories().size());

        return user.categories().get(index);
    }

    private long elapsedMs(long startedAt) {

        return TimeUnit.NANOSECONDS.toMillis(
            System.nanoTime() - startedAt
        );
    }
}