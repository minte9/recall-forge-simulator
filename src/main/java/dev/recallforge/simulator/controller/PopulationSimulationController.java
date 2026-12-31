package dev.recallforge.simulator.controller;

import java.util.Map;
import java.util.function.Supplier;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import dev.recallforge.simulator.dto.MultiDayPopulationRequest;
import dev.recallforge.simulator.dto.MultiDaySimulationResult;
import dev.recallforge.simulator.dto.PopulationRequest;
import dev.recallforge.simulator.dto.PopulationSimulationResult;
import dev.recallforge.simulator.engine.MultiDaySimulationEngine;
import dev.recallforge.simulator.engine.PopulationSimulationEngine;
import dev.recallforge.simulator.service.PopulationExecutionGuard;

@RestController
@RequestMapping("/api/simulator/population")
public class PopulationSimulationController {

    private final PopulationSimulationEngine
        populationSimulationEngine;

    private final MultiDaySimulationEngine
        multiDaySimulationEngine;

    private final PopulationExecutionGuard executionGuard;

    public PopulationSimulationController(
            PopulationSimulationEngine populationSimulationEngine,
            MultiDaySimulationEngine multiDaySimulationEngine,
            PopulationExecutionGuard executionGuard) {

        this.populationSimulationEngine =
            populationSimulationEngine;

        this.multiDaySimulationEngine =
            multiDaySimulationEngine;

        this.executionGuard = executionGuard;
    }

    @PostMapping("/run")
    public PopulationSimulationResult run(
            @Valid @RequestBody PopulationRequest request) {

        return runExclusively(
            () -> populationSimulationEngine.run(request)
        );
    }

    /** Check the status field: an aborted run is also a 200. */
    @PostMapping("/run-multi-day")
    public MultiDaySimulationResult runMultiDay(
            @Valid @RequestBody MultiDayPopulationRequest request) {

        return runExclusively(
            () -> multiDaySimulationEngine.run(request)
        );
    }

    private <T> T runExclusively(Supplier<T> simulation) {

        if (!executionGuard.tryStart()) {

            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "A population simulation is already running"
            );
        }

        try {

            return simulation.get();

        } finally {

            executionGuard.finish();
        }
    }

    @GetMapping("/status")
    public Map<String, Boolean> status() {

        return Map.of(
            "running",
            executionGuard.isRunning()
        );
    }
}