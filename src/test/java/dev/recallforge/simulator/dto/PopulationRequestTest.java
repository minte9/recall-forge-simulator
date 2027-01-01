package dev.recallforge.simulator.dto;

import java.util.List;

import jakarta.validation.Validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

    @Test
    void shouldBeSequentialAndUnseededByDefault() {

        var request = withConcurrency(null);

        assertEquals(1, request.concurrency());
        assertNull(request.seed());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 100})
    void shouldAcceptPositiveConcurrency(int concurrency) {

        assertTrue(isValid(withConcurrency(concurrency)));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void shouldRejectConcurrencyBelowOne(int concurrency) {

        assertFalse(isValid(withConcurrency(concurrency)));
    }

    private static PopulationRequest withConcurrency(Integer concurrency) {

        return new PopulationRequest(
            1, 1, List.of("Java"), 1, null, concurrency, null);
    }

    private static boolean isValid(PopulationRequest request) {

        try (var factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validate(request).isEmpty();
        }
    }
}
