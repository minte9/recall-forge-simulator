package dev.recallforge.simulator.controller;

import java.util.Map;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.client.VirtualUserSession;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/simulator")
public class SimulatorController {

    private final RecallForgeClient recallForgeClient;

    public SimulatorController(
            RecallForgeClient recallForgeClient) {

        this.recallForgeClient = recallForgeClient;
    }

    @GetMapping("/connection")
    public Map<String, Integer> checkConnection() {

        return Map.of(
            "recallforgeStatus",
            recallForgeClient.checkConnection()
        );
    }

    @PostMapping("/test/{virtualUserId}")
    public Map<String, Object> testUser(
            @PathVariable String virtualUserId) {

        Map<?, ?> user =
            recallForgeClient.createUser(virtualUserId);

        VirtualUserSession session =
            recallForgeClient.login(virtualUserId);

        try {

            Map<?, ?> dashboard =
                recallForgeClient.getDashboard(session);

            return Map.of(
                "user", user,
                "authenticated", true,
                "dashboard", dashboard
            );

        } finally {
            recallForgeClient.logout(session);
        }
    }
}