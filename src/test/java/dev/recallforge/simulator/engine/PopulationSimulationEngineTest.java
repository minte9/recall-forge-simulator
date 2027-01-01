package dev.recallforge.simulator.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import dev.recallforge.simulator.dto.*;
import dev.recallforge.simulator.generator.ExperimentRandom;
import dev.recallforge.simulator.generator.PopulationGenerator;
import dev.recallforge.simulator.model.*;
import dev.recallforge.simulator.service.PopulationInitializationService;
import dev.recallforge.simulator.service.PopulationTaskRunner;
import dev.recallforge.simulator.service.VirtualUserGuard;
import dev.recallforge.simulator.statistics.PopulationStatisticsAggregator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PopulationSimulationEngineTest {

    private PopulationGenerator populationGenerator;

    private PopulationInitializationService
        populationInitializationService;

    private SimulationEngine simulationEngine;

    private PopulationSimulationEngine
        populationSimulationEngine;

    private final VirtualUserGuard virtualUserGuard =
        new VirtualUserGuard();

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
                new PopulationStatisticsAggregator(),
                virtualUserGuard,
                new PopulationTaskRunner()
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
            .initialize(eq(population), anyInt()))
            .thenReturn(initialization);
        
        var simulation = mockSimulation();

        when(simulationEngine.run(
            anyString(),
            any(SimulationRequest.class),
            any(Random.class)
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
            any(SimulationRequest.class),
            any(Random.class)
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
            .initialize(eq(population), anyInt()))
            .thenReturn(initialization);
        
        var simulation = mockSimulation();

        when(simulationEngine.run(
            anyString(),
            any(SimulationRequest.class),
            any(Random.class)
        )).thenReturn(simulation);

        populationSimulationEngine.run(request);

        verify(simulationEngine).run(
            eq("virtual-user-1000"),
            eq(new SimulationRequest(
                "Java",
                20,
                AnswerStrategy.PERFECT
            )),
            any(Random.class)
        );

        verify(simulationEngine).run(
            eq("virtual-user-1001"),
            eq(new SimulationRequest(
                "Java",
                5,
                AnswerStrategy.POOR
            )),
            any(Random.class)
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
            .initialize(eq(population), anyInt()))
            .thenReturn(initialization);
        
        var simulation = mockSimulation();

        when(simulationEngine.run(
            anyString(),
            any(SimulationRequest.class),
            any(Random.class)
        )).thenReturn(simulation);

        var result =
            populationSimulationEngine.run(request);

        assertEquals(1, result.simulations().size());

        verify(simulationEngine, never()).run(
            eq("virtual-user-1001"),
            any(SimulationRequest.class),
            any(Random.class)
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
            .initialize(eq(population), anyInt()))
            .thenReturn(initialization);

        var result =
            populationSimulationEngine.run(request);

        assertTrue(result.simulations().isEmpty());
        assertEquals(
            new ExecutionInfo(1, 1, 0, null), result.execution());

        verifyNoInteractions(simulationEngine);
    }

    @Test
    void shouldReserveUsersUntilTheRunEnds() {

        var request = createRequest();
        var population = createPopulation();
        var simulation = mockSimulation();

        when(populationGenerator.generate(request)).thenReturn(population);

        when(populationInitializationService.initialize(eq(population), anyInt()))
            .thenAnswer(call -> {
                assertReservedButNotLocked();
                return initialized(population, 2);
            });

        when(simulationEngine.run(any(), any(), any()))
            .thenAnswer(call -> {
                assertReservedButNotLocked();
                return simulation;
            });

        populationSimulationEngine.run(request);

        verify(simulationEngine, times(2)).run(any(), any(), any());
        assertTrue(isFree("virtual-user-1000"));
        assertTrue(isFree("virtual-user-1001"));
    }

    @Test
    void shouldReleaseUsersAfterAnException() {

        var request = createRequest();
        var population = createPopulation();

        when(populationGenerator.generate(request)).thenReturn(population);
        when(populationInitializationService.initialize(eq(population), anyInt()))
            .thenThrow(new IllegalStateException("Broken"));

        assertThrows(
            IllegalStateException.class,
            () -> populationSimulationEngine.run(request)
        );

        assertTrue(isFree("virtual-user-1000"));
        assertTrue(isFree("virtual-user-1001"));
    }

    @Test
    void shouldNotStartWithABusyUser() {

        var request = createRequest();

        when(populationGenerator.generate(request))
            .thenReturn(createPopulation());

        try (var other = virtualUserGuard.reserve("virtual-user-1001")) {

            assertThrows(
                ResponseStatusException.class,
                () -> populationSimulationEngine.run(request)
            );
        }

        verifyNoInteractions(
            populationInitializationService, simulationEngine);
        assertTrue(isFree("virtual-user-1000"));
    }

    /** The second user answers the same, also when the first one failed. */
    @Test
    void shouldKeepSeededAnswersWhenAnotherUserFails() {

        var request = new PopulationRequest(
            2, 1000, List.of("Java"), 1, null, 10, 42L);
        var population = createPopulation();
        var simulation = mockSimulation();
        var draws = new ArrayList<Integer>();

        when(populationGenerator.generate(request)).thenReturn(population);
        when(populationInitializationService.initialize(eq(population), anyInt()))
            .thenReturn(initialized(population.subList(1, 2), 1));
        when(simulationEngine.run(any(), any(), any()))
            .thenAnswer(call -> {
                draws.add(call.<Random>getArgument(2).nextInt());
                return simulation;
            });

        var result = populationSimulationEngine.run(request);

        int expected = ExperimentRandom.of(42L).sessionsOf(population)
            .of(population.getLast(), 1).answers().nextInt();

        assertEquals(List.of(expected), draws);
        assertEquals(new ExecutionInfo(10, 2, 1, 42L), result.execution());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void shouldTurnAnUnexpectedExceptionIntoAFailedSession(int concurrency) {

        var request = new PopulationRequest(
            2, 1000, List.of("Java"), 1, null, concurrency, null);
        var population = createPopulation();
        var simulation = mockSimulation();

        when(populationGenerator.generate(request)).thenReturn(population);
        when(populationInitializationService
            .initialize(population, concurrency))
            .thenReturn(initialized(population, 2));
        when(simulationEngine.run(
            eq("virtual-user-1000"), any(), any()))
            .thenThrow(new IllegalStateException("Broken"));
        when(simulationEngine.run(
            eq("virtual-user-1001"), any(), any()))
            .thenReturn(simulation);

        var result = populationSimulationEngine.run(request);

        var failed = result.simulations().getFirst().simulation();
        assertEquals("virtual-user-1000", failed.virtualUserId());
        assertEquals(SimulationStatus.FAILED, failed.status());
        assertEquals(
            "Simulation interrupted: IllegalStateException",
            failed.message());

        assertSame(simulation, result.simulations().getLast().simulation());
        assertEquals(1, result.statistics().failedSessions());
        assertTrue(isFree("virtual-user-1000"));
    }

    /** The coordinator is interrupted while both users are in a session. */
    @Test
    void shouldKeepUsersReservedWhileWorkersAreStillRunning()
            throws Exception {

        var request = new PopulationRequest(
            2, 1000, List.of("Java"), 1, null, 2, null);
        var population = createPopulation();
        var simulation = mockSimulation();
        var started = new CountDownLatch(2);
        var finish = new CountDownLatch(1);

        when(populationGenerator.generate(request)).thenReturn(population);
        when(populationInitializationService.initialize(population, 2))
            .thenReturn(initialized(population, 2));
        when(simulationEngine.run(any(), any(), any()))
            .thenAnswer(call -> {
                started.countDown();
                assertTrue(finish.await(20, TimeUnit.SECONDS));
                return simulation;
            });

        var result = new CompletableFuture<PopulationSimulationResult>();
        var coordinator = new Thread(() -> {
            try {
                result.complete(populationSimulationEngine.run(request));
            } catch (Throwable problem) {
                result.completeExceptionally(problem);
            }
        });

        coordinator.start();

        try {

            assertTrue(started.await(10, TimeUnit.SECONDS));
            coordinator.interrupt();

            // Long enough for a wrong implementation to return.
            assertThrows(
                TimeoutException.class,
                () -> result.get(300, TimeUnit.MILLISECONDS));
            assertReservedButNotLocked();

        } finally {
            finish.countDown();
        }

        // Every session was running already, so nothing was lost.
        assertEquals(
            2, result.get(10, TimeUnit.SECONDS).simulations().stream()
                .filter(user -> user.simulation() == simulation).count());
        assertTrue(isFree("virtual-user-1000"));
        assertTrue(isFree("virtual-user-1001"));
    }

    /** From another thread, which a lock held by the run would block. */
    private void assertReservedButNotLocked() throws Exception {

        CompletableFuture.runAsync(() -> {
            assertFalse(isFree("virtual-user-1000"));
            assertFalse(isFree("virtual-user-1001"));
            assertTrue(isFree("virtual-user-1002"));
        }).get(10, TimeUnit.SECONDS);
    }

    private boolean isFree(String virtualUserId) {

        try (var reservation = virtualUserGuard.reserve(virtualUserId)) {
            return true;
        } catch (ResponseStatusException exception) {
            return false;
        }
    }

    private static PopulationInitializationResult initialized(
            List<VirtualUserProfile> users, int count) {

        return new PopulationInitializationResult(
            count, count, 0, 1,
            users.stream()
                .map(user -> new UserInitializationResult(
                    user, InitializationStatus.COMPLETED, 1, ""))
                .toList()
        );
    }
}
