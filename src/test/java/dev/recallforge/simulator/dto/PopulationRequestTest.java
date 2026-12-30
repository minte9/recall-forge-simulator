package dev.recallforge.simulator.dto;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PopulationRequestTest {

    @Test
    void shouldUseDefaultDistribution() {

        var request = new PopulationRequest(
            100,
            1000,
            List.of("Java", "Spring"),
            2,
            null
        );

        assertNotNull(request.distribution());
        assertTrue(request.distribution().isValidDistribution());
    }

    @Test
    void shouldRejectInvalidCategoryCount() {

        var request = new PopulationRequest(
            100,
            1000,
            List.of("Java"),
            2,
            null
        );

        assertFalse(request.isValidCategoryCount());
    }

    @Test
    void shouldRejectDuplicateCategories() {

        var request = new PopulationRequest(
            100,
            1000,
            List.of("Java", "Java"),
            2,
            null
        );

        assertFalse(request.isUniqueCategories());
    }

    @Test
    void shouldRejectUserIdOverflow() {

        var request = new PopulationRequest(
            100,
            Integer.MAX_VALUE,
            List.of("Java"),
            1,
            null
        );

        assertFalse(request.isValidUserIdRange());
    }
}