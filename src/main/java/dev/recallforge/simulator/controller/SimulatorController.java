package dev.recallforge.simulator.controller;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.client.VirtualUserSession;
import dev.recallforge.simulator.service.LearningInitializationService;
import dev.recallforge.simulator.client.VirtualUserSession;
import dev.recallforge.simulator.dto.AnswerRequest;
import dev.recallforge.simulator.dto.AnswerResponse;
import dev.recallforge.simulator.dto.ReviewQuestionResponse;
import dev.recallforge.simulator.dto.ReviewQueueResponse;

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

    @PostMapping("/test-review/{virtualUserId}")
    public Map<String, Object> testReview(
            @PathVariable String virtualUserId,
            @RequestParam(defaultValue = "Java") String category) {

        VirtualUserSession session =
            recallForgeClient.login(virtualUserId);

        try {
            Map<String, Object> result = new LinkedHashMap<>();

            result.put("virtualUserId", virtualUserId);
            result.put("category", category);

            ReviewQueueResponse queueBefore =
                recallForgeClient.getDailyQueue(session, category);

            result.put("queueBefore", queueBefore);

            if (queueBefore.doneForToday()) {
                result.put("status", "NO_REVIEWS_DUE");
                return result;
            }

            ReviewQuestionResponse question =
                recallForgeClient.startReview(session, category);

            result.put("question", question);

            if (question.done()) {
                result.put("status", "NO_REVIEWS_DUE");
                return result;
            }

            if (question.forcePractice()) {
                result.put("status", "PRACTICE_REQUIRED");
                return result;
            }

            AnswerRequest request = new AnswerRequest(
                question.topicId(),
                question.question(),
                "SIMULATED_GOOD",
                false,
                question.reviewMode()
            );

            AnswerResponse answer =
                recallForgeClient.submitAnswer(session, request);

            result.put("answer", answer);

            result.put("queueAfter",
                recallForgeClient.getDailyQueue(session, category));

            result.put("feedbackHistory",
                recallForgeClient.getFeedbackHistory(
                    session, question.topicId()));

            result.put("status", "COMPLETED");

            return result;

        } finally {
            recallForgeClient.logout(session);
        }
    }
}