package dev.recallforge.simulator.statistics;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.recallforge.simulator.dto.*;
import dev.recallforge.simulator.model.*;

import static org.junit.jupiter.api.Assertions.*;

class PopulationStatisticsAggregatorTest {

    private final PopulationStatisticsAggregator aggregator =
        new PopulationStatisticsAggregator();

    private PopulationInitializationResult initialization(
            int requested,
            int initialized) {

        return new PopulationInitializationResult(
            requested,
            initialized,
            requested - initialized,
            100,
            List.of()
        );
    }

    private UserSimulationResult createResult(
            String userId,
            LearnerProfile profile,
            int requested,
            int completed,
            double averageScore,
            int xp,
            long durationMs,
            SimulationStatus status) {

        var user = new VirtualUserProfile(
            userId,
            profile,
            List.of("Java")
        );

        var simulation = new SimulationResult(
            userId,
            "Java",
            user.answerStrategy(),
            requested,
            completed,
            100,
            100 - completed,
            averageScore,
            xp,
            durationMs,
            status,
            "Test simulation",
            List.of()
        );

        return new UserSimulationResult(
            user,
            simulation
        );
    }

    private List<UserSimulationResult> createSimulations() {

        return List.of(
            createResult(
                "virtual-user-1000",
                LearnerProfile.EXPERT,
                20, 20, 1.0, 80, 2000,
                SimulationStatus.COMPLETED
            ),
            createResult(
                "virtual-user-1001",
                LearnerProfile.BEGINNER,
                5, 5, 0.3, 10, 500,
                SimulationStatus.COMPLETED
            )
        );
    }

    @Test
    void shouldAggregateReviewCounts() {

        var result = aggregator.aggregate(
            initialization(2, 2),
            createSimulations(),
            2500
        );

        assertEquals(25, result.requestedReviews());
        assertEquals(25, result.completedReviews());
        assertEquals(1.0, result.reviewCompletionRate());
    }

    @Test
    void shouldCalculateWeightedAverageScore() {

        var result = aggregator.aggregate(
            initialization(2, 2),
            createSimulations(),
            2500
        );

        assertEquals(
            0.86,
            result.averageScore(),
            0.000001
        );
    }

    @Test
    void shouldAggregateXp() {

        var result = aggregator.aggregate(
            initialization(2, 2),
            createSimulations(),
            2500
        );

        assertEquals(90, result.xpEarned());
    }

    @Test
    void shouldCalculatePerformanceMetrics() {

        var result = aggregator.aggregate(
            initialization(2, 2),
            createSimulations(),
            2500
        );

        assertEquals(
            10.0,
            result.reviewsPerSecond(),
            0.000001
        );

        assertEquals(
            1250.0,
            result.averageSessionDurationMs(),
            0.000001
        );

        assertEquals(
            2000,
            result.maxSessionDurationMs()
        );
    }

    @Test
    void shouldAggregateByLearnerProfile() {

        var result = aggregator.aggregate(
            initialization(2, 2),
            createSimulations(),
            2500
        );

        var expert = result.profileStatistics()
            .get(LearnerProfile.EXPERT);

        var beginner = result.profileStatistics()
            .get(LearnerProfile.BEGINNER);

        assertEquals(1, expert.simulatedUsers());
        assertEquals(20, expert.completedReviews());

        assertEquals(1, beginner.simulatedUsers());
        assertEquals(5, beginner.completedReviews());

        assertEquals(
            0.3,
            beginner.averageScore(),
            0.000001
        );
    }

    @Test
    void shouldDistinguishFailedAndStoppedSessions() {

        var simulations = List.of(
            createResult(
                "virtual-user-1000",
                LearnerProfile.EXPERT,
                20, 20, 1.0, 80, 2000,
                SimulationStatus.COMPLETED
            ),
            createResult(
                "virtual-user-1001",
                LearnerProfile.REGULAR,
                10, 3, 0.8, 12, 500,
                SimulationStatus.DAILY_LIMIT_REACHED
            ),
            createResult(
                "virtual-user-1002",
                LearnerProfile.BEGINNER,
                5, 0, 0.0, 0, 100,
                SimulationStatus.FAILED
            )
        );

        var result = aggregator.aggregate(
            initialization(4, 3),
            simulations,
            2600
        );

        assertEquals(1, result.completedSessions());
        assertEquals(1, result.failedSessions());
        assertEquals(1, result.stoppedSessions());

        assertEquals(1, result.failedInitializations());

        assertEquals(35, result.requestedReviews());
        assertEquals(23, result.completedReviews());

        assertEquals(
            0.75,
            result.initializationSuccessRate(),
            0.000001
        );

        assertEquals(
            1.0 / 3,
            result.sessionSuccessRate(),
            0.000001
        );

        assertEquals(
            23.0 / 35,
            result.reviewCompletionRate(),
            0.000001
        );
    }

    @Test
    void shouldHandleEmptySimulation() {

        var result = aggregator.aggregate(
            initialization(0, 0),
            List.of(),
            0
        );

        assertEquals(0, result.simulatedUsers());
        assertEquals(0, result.completedReviews());

        assertEquals(0.0, result.averageScore());
        assertEquals(0.0, result.reviewsPerSecond());
        assertEquals(0.0, result.sessionSuccessRate());
        assertEquals(0.0, result.reviewCompletionRate());
    }

    @Test
    void shouldIncludeProfilesWithoutUsers() {

        var result = aggregator.aggregate(
            initialization(2, 2),
            createSimulations(),
            2500
        );

        var regular = result.profileStatistics()
            .get(LearnerProfile.REGULAR);

        assertNotNull(regular);
        assertEquals(0, regular.simulatedUsers());
        assertEquals(0, regular.completedReviews());
        assertEquals(0.0, regular.averageScore());
    }
}