package dev.recallforge.simulator.controller;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.client.VirtualUserSession;
import dev.recallforge.simulator.service.LearningInitializationService;

@RestController
@RequestMapping("/api/simulator")
public class SimulatorController {

    private final RecallForgeClient recallForgeClient;
    private final LearningInitializationService learningInitializationService;

    public SimulatorController(
            RecallForgeClient recallForgeClient,
            LearningInitializationService learningInitializationService) {

        this.recallForgeClient = recallForgeClient;
        this.learningInitializationService =
            learningInitializationService;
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

    @PostMapping("/initialize/{virtualUserId}")
    public Map<String, Object> initializeUser(
            @PathVariable String virtualUserId,
            @Valid @RequestBody InitializeRequest request) {

        return learningInitializationService.initialize(
            virtualUserId,
            request.categories()
        );
    }

    public record InitializeRequest(
        @NotNull List<String> categories
    ) {}
}