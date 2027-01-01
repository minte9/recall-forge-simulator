package dev.recallforge.simulator.service;

import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.recallforge.simulator.dto.UserInitializationResult;
import dev.recallforge.simulator.model.InitializationStatus;
import dev.recallforge.simulator.model.LearnerProfile;
import dev.recallforge.simulator.model.VirtualUserProfile;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PopulationInitializationServiceTest {

    private LearningInitializationService
        learningInitializationService;

    private PopulationInitializationService
        populationInitializationService;

    @BeforeEach
    void setUp() {

        learningInitializationService =
            mock(LearningInitializationService.class);

        populationInitializationService =
            new PopulationInitializationService(
                learningInitializationService,
                new PopulationTaskRunner()
            );
    }

    private List<VirtualUserProfile> createPopulation() {

        return List.of(
            new VirtualUserProfile(
                "virtual-user-1000",
                LearnerProfile.EXPERT,
                List.of("Java", "Spring")
            ),
            new VirtualUserProfile(
                "virtual-user-1001",
                LearnerProfile.REGULAR,
                List.of("Java")
            ),
            new VirtualUserProfile(
                "virtual-user-1002",
                LearnerProfile.BEGINNER,
                List.of("Docker")
            )
        );
    }

    @Test
    void shouldInitializeEntirePopulation() {

        var population = createPopulation();

        var result =
            populationInitializationService.initialize(
                population
            );

        assertEquals(3, result.requestedUsers());
        assertEquals(3, result.initializedUsers());
        assertEquals(0, result.failedUsers());
        assertTrue(result.isSuccessful());
    }

    @Test
    void shouldInitializeAssignedCategories() {

        populationInitializationService.initialize(
            createPopulation()
        );

        verify(learningInitializationService).initialize(
            "virtual-user-1000",
            List.of("Java", "Spring")
        );

        verify(learningInitializationService).initialize(
            "virtual-user-1001",
            List.of("Java")
        );

        verify(learningInitializationService).initialize(
            "virtual-user-1002",
            List.of("Docker")
        );
    }

    @Test
    void shouldContinueAfterUserInitializationFailure() {

        when(learningInitializationService.initialize(
            "virtual-user-1001",
            List.of("Java")
        )).thenThrow(
            new IllegalStateException("Initialization failed")
        );

        var result =
            populationInitializationService.initialize(
                createPopulation()
            );

        assertEquals(3, result.requestedUsers());
        assertEquals(2, result.initializedUsers());
        assertEquals(1, result.failedUsers());

        assertEquals(
            InitializationStatus.FAILED,
            result.users().get(1).status()
        );

        verify(learningInitializationService).initialize(
            "virtual-user-1002",
            List.of("Docker")
        );
    }

    @Test
    void shouldReturnOnlySuccessfullyInitializedUsers() {

        when(learningInitializationService.initialize(
            "virtual-user-1001",
            List.of("Java")
        )).thenThrow(
            new IllegalStateException("Initialization failed")
        );

        var result =
            populationInitializationService.initialize(
                createPopulation()
            );

        var successfulUsers = result.successfulUsers();

        assertEquals(2, successfulUsers.size());

        assertTrue(successfulUsers.stream().noneMatch(
            user -> user.virtualUserId()
                .equals("virtual-user-1001")
        ));
    }

    /** Every user is being initialized before the first one can finish. */
    @Test
    void shouldInitializeUsersSimultaneouslyAndKeepTheirOrder() {

        var allStarted = new CyclicBarrier(3);

        when(learningInitializationService.initialize(any(), any()))
            .thenAnswer(call -> {
                allStarted.await(10, TimeUnit.SECONDS);
                if (call.getArgument(0).equals("virtual-user-1000")) {
                    throw new IllegalStateException("Broken");
                }
                return null;
            });

        var population = createPopulation();
        var result =
            populationInitializationService.initialize(population, 3);

        assertEquals(
            population,
            result.users().stream()
                .map(UserInitializationResult::user).toList());
        assertEquals(
            List.of("virtual-user-1001", "virtual-user-1002"),
            result.successfulUsers().stream()
                .map(VirtualUserProfile::virtualUserId).toList());
        assertEquals(1, result.failedUsers());
    }

    @Test
    void shouldHandleEmptyPopulation() {

        var result =
            populationInitializationService.initialize(
                List.of()
            );

        assertEquals(0, result.requestedUsers());
        assertEquals(0, result.initializedUsers());
        assertEquals(0, result.failedUsers());

        verifyNoInteractions(
            learningInitializationService
        );
    }

    @Test
    void shouldReturnImmutableResults() {

        var result =
            populationInitializationService.initialize(
                createPopulation()
            );

        assertThrows(
            UnsupportedOperationException.class,
            () -> result.users().clear()
        );
    }
}