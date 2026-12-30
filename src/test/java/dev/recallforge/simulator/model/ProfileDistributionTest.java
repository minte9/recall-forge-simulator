package dev.recallforge.simulator.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProfileDistributionTest {

    @Test
    void shouldAcceptValidDistribution() {

        var distribution =
            new ProfileDistribution(10, 40, 20, 30);

        assertTrue(distribution.isValidDistribution());
    }

    @Test
    void shouldRejectInvalidDistribution() {

        var distribution =
            new ProfileDistribution(10, 40, 20, 40);

        assertFalse(distribution.isValidDistribution());
    }

    @Test
    void shouldProvideDefaultDistribution() {

        var distribution = ProfileDistribution.defaults();

        assertEquals(10, distribution.expert());
        assertEquals(40, distribution.regular());
        assertEquals(20, distribution.beginner());
        assertEquals(30, distribution.typical());
    }

    @Test
    void shouldReturnPercentageForLearnerProfile() {

        var distribution = ProfileDistribution.defaults();

        assertEquals(
            10,
            distribution.percentage(LearnerProfile.EXPERT)
        );

        assertEquals(
            40,
            distribution.percentage(LearnerProfile.REGULAR)
        );
    }
}