package dev.recallforge.simulator.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import jakarta.validation.Validation;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MultiDayPopulationRequestTest {

    @ParameterizedTest
    @CsvSource({
        "1,   1,   true",
        "10,  100, true",
        "180, 5,   true",
        "30,  10,  true",
        "11,  91,  false",
        "181, 1,   false",
        "1,   101, false"
    })
    void limitsDaysUsersAndTheirProduct(
            int days, int users, boolean valid) {

        var request = new MultiDayPopulationRequest(
            days,
            new PopulationRequest(users, 1, List.of("Java"), 1, null),
            null);

        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request).isEmpty())
                .isEqualTo(valid);
        }
    }

    @ParameterizedTest
    @CsvSource({"-1, false", "0, true", "1, true", "180, true", "181, false"})
    void limitsTheSnapshotInterval(int interval, boolean valid) {

        var request = new MultiDayPopulationRequest(
            10,
            new PopulationRequest(1, 1, List.of("Java"), 1, null),
            interval);

        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request).isEmpty())
                .isEqualTo(valid);
        }
    }
}
