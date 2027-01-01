package dev.recallforge.simulator.config;

import jakarta.validation.constraints.Min;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** maxConcurrency: the highest concurrency a population may request. */
@Validated
@ConfigurationProperties("simulator.execution")
public record SimulationExecutionProperties(

    @Min(1)
    @DefaultValue("100")
    int maxConcurrency

) {}
