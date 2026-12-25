package dev.recallforge.simulator.controller;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.recallforge.simulator.service.RecallForgeClient;

@RestController 
@RequestMapping("/api/simulator") 
public class SimulatorController {

    private RecallForgeClient client;

    public SimulatorController(RecallForgeClient client) {
        this.client = client;
    }

    @GetMapping("/connection")
    public Map<String, Object> connection() {
        return Map.of(
                "recallforgeStatus", client.checkConnection()
        );
    }
}
