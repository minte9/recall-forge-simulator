package dev.recallforge.simulator.controller;

import java.util.Map;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import dev.recallforge.simulator.dto.PopulationRequest;
import dev.recallforge.simulator.dto.PopulationSimulationResult;
import dev.recallforge.simulator.engine.PopulationSimulationEngine;
import dev.recallforge.simulator.service.PopulationExecutionGuard;

@RestController
@RequestMapping("/api/simulator/population")
public class PopulationSimulationController {

    private final PopulationSimulationEngine
        populationSimulationEngine;

    private final PopulationExecutionGuard executionGuard;

    public PopulationSimulationController(
            PopulationSimulationEngine populationSimulationEngine,
            PopulationExecutionGuard executionGuard) {

        this.populationSimulationEngine =
            populationSimulationEngine;

        this.executionGuard = executionGuard;
    }

    @PostMapping("/run")
    public PopulationSimulationResult run(
            @Valid @RequestBody PopulationRequest request) {

        if (!executionGuard.tryStart()) {

            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "A population simulation is already running"
            );
        }

        try {

            return populationSimulationEngine.run(request);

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