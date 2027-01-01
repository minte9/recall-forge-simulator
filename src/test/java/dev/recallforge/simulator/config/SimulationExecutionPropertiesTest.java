package dev.recallforge.simulator.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class SimulationExecutionPropertiesTest {

    private static final String PROPERTY =
        "simulator.execution.max-concurrency=";

    @Configuration
    @EnableConfigurationProperties(SimulationExecutionProperties.class)
    static class Config {}

    private final ApplicationContextRunner runner =
        new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void allowsAHundredByDefault() {

        runner.run(context -> assertThat(maximum(context)).isEqualTo(100));
    }

    @Test
    void readsTheConfiguredMaximum() {

        runner.withPropertyValues(PROPERTY + 8)
            .run(context -> assertThat(maximum(context)).isEqualTo(8));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "many"})
    void refusesToStartWithAnInvalidMaximum(String value) {

        runner.withPropertyValues(PROPERTY + value)
            .run(context -> assertThat(context).hasFailed());
    }

    private static int maximum(
            org.springframework.context.ApplicationContext context) {

        return context.getBean(SimulationExecutionProperties.class)
            .maxConcurrency();
    }
}
