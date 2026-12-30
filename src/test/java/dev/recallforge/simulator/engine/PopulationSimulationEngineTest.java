package dev.recallforge.simulator.engine;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.recallforge.simulator.dto.*;
import dev.recallforge.simulator.generator.PopulationGenerator;
import dev.recallforge.simulator.model.*;
import dev.recallforge.simulator.service.PopulationInitializationService;
import dev.recallforge.simulator.statistics.PopulationStatisticsAggregator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class PopulationSimulationEngineTest {

    private PopulationGenerator populationGenerator;

    private PopulationInitializationService
        populationInitializationService;

    private SimulationEngine simulationEngine;

    private PopulationSimulationEngine
        populationSimulationEngine;

    @BeforeEach
    void setUp() {

        populationGenerator =
            mock(PopulationGenerator.class);

        populationInitializationService =
            mock(PopulationInitializationService.class);

        simulationEngine =
            mock(SimulationEngine.class);

        populationSimulationEngine =
            new PopulationSimulationEngine(
                populationGenerator,
                populationInitializationService,
                simulationEngine,
                new PopulationStatisticsAggregator()
            );
    }

    private PopulationRequest createRequest() {

        return new PopulationRequest(
            2,
            1000,
            List.of("Java"),
            1,
            ProfileDistribution.defaults()
        );
    }

    private List<VirtualUserProfile> createPopulation() {

        return List.of(
            new VirtualUserProfile(
                "virtual-user-1000",
                LearnerProfile.EXPERT,
                List.of("Java")
            ),
            new VirtualUserProfile(
                "virtual-user-1001",
                LearnerProfile.BEGINNER,
                List.of("Java")
            )
        );
    }

    private SimulationResult mockSimulation() {

        SimulationResult result =
            mock(SimulationResult.class);

        when(result.status())
            .thenReturn(SimulationStatus.COMPLETED);

        return result;
    }

    @Test
    void shouldSimulateInitializedPopulation() {

        var request = createRequest();
        var population = createPopulation();

        var initialization =
            new PopulationInitializationResult(
                2,
                2,
                0,
                100,
                population.stream()
                    .map(user -> new UserInitializationResult(
                        user,
                        InitializationStatus.COMPLETED,
                        50,
                        "Initialized"
                    ))
                    .toList()
            );

        when(populationGenerator.generate(request))
            .thenReturn(population);

        when(populationInitializationService
            .initialize(population))
            .thenReturn(initialization);
        
        var simulation = mockSimulation();

        when(simulationEngine.run(
            anyString(),
            any(SimulationRequest.class)
        )).thenReturn(simulation);

        var result =
            populationSimulationEngine.run(request);

        assertEquals(2, result.simulations().size());
        assertEquals(
            2,
            result.initialization().initializedUsers()
        );

        verify(simulationEngine, times(2)).run(
            anyString(),
            any(SimulationRequest.class)
        );
    }

    @Test
    void shouldUseLearnerProfileConfiguration() {

        var request = createRequest();
        var population = createPopulation();

        var initialization =
            new PopulationInitializationResult(
                2,
                2,
                0,
                100,
                population.stream()
                    .map(user -> new UserInitializationResult(
                        user,
                        InitializationStatus.COMPLETED,
                        50,
                        "Initialized"
                    ))
                    .toList()
            );

        when(populationGenerator.generate(request))
            .thenReturn(population);

        when(populationInitializationService
            .initialize(population))
            .thenReturn(initialization);
        
        var simulation = mockSimulation();

        when(simulationEngine.run(
            anyString(),
            any(SimulationRequest.class)
        )).thenReturn(simulation);

        populationSimulationEngine.run(request);

        verify(simulationEngine).run(
            "virtual-user-1000",
            new SimulationRequest(
                "Java",
                20,
                AnswerStrategy.PERFECT
            )
        );

        verify(simulationEngine).run(
            "virtual-user-1001",
            new SimulationRequest(
                "Java",
                5,
                AnswerStrategy.POOR
            )
        );
    }

    @Test
    void shouldSkipFailedInitialization() {

        var request = createRequest();
        var population = createPopulation();

        var initialization =
            new PopulationInitializationResult(
                2,
                1,
                1,
                100,
                List.of(
                    new UserInitializationResult(
                        population.getFirst(),
                        InitializationStatus.COMPLETED,
                        50,
                        "Initialized"
                    ),
                    new UserInitializationResult(
                        population.getLast(),
                        InitializationStatus.FAILED,
                        50,
                        "Failed"
                    )
                )
            );

        when(populationGenerator.generate(request))
            .thenReturn(population);

        when(populationInitializationService
            .initialize(population))
            .thenReturn(initialization);
        
        var simulation = mockSimulation();

        when(simulationEngine.run(
            anyString(),
            any(SimulationRequest.class)
        )).thenReturn(simulation);

        var result =
            populationSimulationEngine.run(request);

        assertEquals(1, result.simulations().size());

        verify(simulationEngine, never()).run(
            eq("virtual-user-1001"),
            any(SimulationRequest.class)
        );
    }

    @Test
    void shouldSkipSimulationWhenAllUsersFail() {

        var request = createRequest();
        var population = createPopulation();

        var initialization =
            new PopulationInitializationResult(
                2,
                0,
                2,
                100,
                population.stream()
                    .map(user -> new UserInitializationResult(
                        user,
                        InitializationStatus.FAILED,
                        50,
                        "Failed"
                    ))
                    .toList()
            );

        when(populationGenerator.generate(request))
            .thenReturn(population);

        when(populationInitializationService
            .initialize(population))
            .thenReturn(initialization);

        var result =
            populationSimulationEngine.run(request);

        assertTrue(result.simulations().isEmpty());

        verifyNoInteractions(simulationEngine);
    }
}