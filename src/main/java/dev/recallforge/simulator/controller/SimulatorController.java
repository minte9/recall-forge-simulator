package dev.recallforge.simulator.controller;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Supplier;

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
import dev.recallforge.simulator.service.VirtualUserGuard;
import dev.recallforge.simulator.dto.AnswerRequest;
import dev.recallforge.simulator.dto.AnswerResponse;
import dev.recallforge.simulator.dto.ReviewQuestionResponse;
import dev.recallforge.simulator.dto.ReviewQueueResponse;

import dev.recallforge.simulator.engine.AnswerGenerator;
import dev.recallforge.simulator.model.AnswerStrategy;
import dev.recallforge.simulator.model.SimulatedAnswer;

import dev.recallforge.simulator.engine.SimulationEngine;
import dev.recallforge.simulator.dto.SimulationRequest;
import dev.recallforge.simulator.dto.SimulationResult;

@RestController
@RequestMapping("/api/simulator")
public class SimulatorController {

    private final RecallForgeClient recallForgeClient;
    private final LearningInitializationService learningInitializationService;
    private final AnswerGenerator answerGenerator;
    private final SimulationEngine simulationEngine;
    private final VirtualUserGuard virtualUserGuard;

    public SimulatorController(
            RecallForgeClient recallForgeClient,
            LearningInitializationService learningInitializationService,
            AnswerGenerator answerGenerator,
            SimulationEngine simulationEngine,
            VirtualUserGuard virtualUserGuard) {

        this.recallForgeClient = recallForgeClient;
        this.learningInitializationService = learningInitializationService;
        this.answerGenerator = answerGenerator;
        this.simulationEngine = simulationEngine;
        this.virtualUserGuard = virtualUserGuard;
    }

    /** 409 if the user is in use, also by a population run. */
    private <T> T reserved(String virtualUserId, Supplier<T> operation) {

        try (var reservation = virtualUserGuard.reserve(virtualUserId)) {
            return operation.get();
        }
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

        return reserved(virtualUserId, () -> test(virtualUserId));
    }

    private Map<String, Object> test(String virtualUserId) {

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

        return reserved(
            virtualUserId,
            () -> learningInitializationService.initialize(
                virtualUserId,
                request.categories()
            )
        );
    }

    public record InitializeRequest(
        @NotNull List<String> categories
    ) {}

    @PostMapping("/test-review/{virtualUserId}")
    public Map<String, Object> testReview(
            @PathVariable String virtualUserId,
            @RequestParam(defaultValue = "Java") String category,
            @RequestParam(defaultValue = "GOOD") AnswerStrategy strategy) {

        return reserved(
            virtualUserId,
            () -> reviewOnce(virtualUserId, category, strategy)
        );
    }

    private Map<String, Object> reviewOnce(
            String virtualUserId,
            String category,
            AnswerStrategy strategy) {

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

            SimulatedAnswer simulatedAnswer =
                answerGenerator.generate(strategy);

            result.put("strategy", strategy);
            result.put("simulatedAnswer", simulatedAnswer.name());
            result.put("expectedScore", simulatedAnswer.getExpectedScore());

            AnswerRequest request = new AnswerRequest(
                question.topicId(),
                question.question(),
                simulatedAnswer.getMarker(),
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

    @PostMapping("/run/{virtualUserId}")
    public SimulationResult runSimulation(
            @PathVariable String virtualUserId,
            @Valid @RequestBody SimulationRequest request) {

        return reserved(
            virtualUserId,
            () -> simulationEngine.run(virtualUserId, request)
        );
    }
}