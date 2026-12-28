package dev.recallforge.simulator.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.client.HttpServerErrorException;

/**
 * Runs the real controller, answer generator and client against a stubbed
 * RecallForge.
 */
@SpringBootTest
@AutoConfigureMockMvc
class TestReviewIntegrationTests {

    private static final RecallForgeStub RECALLFORGE = new RecallForgeStub();

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void recallForgeProperties(DynamicPropertyRegistry registry) {
        registry.add("recallforge.base-url", RECALLFORGE::baseUrl);
        registry.add("recallforge.simulation-secret", () -> RecallForgeStub.SECRET);
    }

    @BeforeEach
    void resetStub() {
        RECALLFORGE.reset();
    }

    @AfterAll
    static void stopStub() {
        RECALLFORGE.stop();
    }

    @ParameterizedTest
    @CsvSource({
        "PERFECT, SIMULATED_PERFECT, 1.0",
        "GOOD, SIMULATED_GOOD, 0.8",
        "POOR, SIMULATED_POOR, 0.3"
    })
    void submitsTheMarkerOfTheChosenStrategy(
            String strategy, String marker, double expectedScore)
            throws Exception {

        review("?category=Docker&strategy=" + strategy)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.strategy").value(strategy))
            .andExpect(jsonPath("$.simulatedAnswer").value(strategy))
            .andExpect(jsonPath("$.expectedScore").value(expectedScore));

        assertThat(RECALLFORGE.answers).hasSize(1);
        Map<String, Object> submitted =
            JsonPath.read(RECALLFORGE.answers.getFirst(), "$");
        assertThat(submitted).containsOnly(
            Map.entry("topicId", 42),
            Map.entry("question", "What is a bean?"),
            Map.entry("userAnswer", marker),
            Map.entry("isRetry", false),
            Map.entry("reviewMode", "RECALL"));
    }

    @Test
    void reportsTheCompletedReviewAndLogsOut() throws Exception {

        review("?category=Docker&strategy=GOOD")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.virtualUserId").value("user-1"))
            .andExpect(jsonPath("$.category").value("Docker"))
            .andExpect(jsonPath("$.queueBefore.dueCount").value(2))
            .andExpect(jsonPath("$.question.topicId").value(42))
            .andExpect(jsonPath("$.answer.score").value(0.75))
            .andExpect(jsonPath("$.queueAfter.dueCount").value(1))
            .andExpect(jsonPath("$.feedbackHistory[0].feedback").value("Nice"));

        assertThat(RECALLFORGE.requests).containsExactly(
            "POST /api/simulation/auth/login",
            "GET /api/reviews/queue/today?category=Docker&mode=RECALL",
            "POST /api/reviews/start?category=Docker&mode=RECALL",
            "POST /api/reviews/answer",
            "GET /api/reviews/queue/today?category=Docker&mode=RECALL",
            "GET /api/reviews/42/feedback-history",
            "POST /logout");
    }

    @Test
    void givesGoodAnswerInJavaByDefault() throws Exception {

        review("")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.category").value("Java"))
            .andExpect(jsonPath("$.strategy").value("GOOD"));
    }

    @Test
    void doesNotStartReviewWhenQueueIsDone() throws Exception {

        RECALLFORGE.doneForToday = true;

        review("")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("NO_REVIEWS_DUE"));

        assertThat(RECALLFORGE.requests)
            .noneMatch(request -> request.contains("/api/reviews/start"));
        assertNothingAnsweredAndLoggedOut();
    }

    @Test
    void submitsNothingWhenNoQuestionIsLeft() throws Exception {

        RECALLFORGE.questionDone = true;

        review("")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("NO_REVIEWS_DUE"));

        assertNothingAnsweredAndLoggedOut();
    }

    @Test
    void submitsNothingWhenPracticeIsRequired() throws Exception {

        RECALLFORGE.forcePractice = true;

        review("")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PRACTICE_REQUIRED"));

        assertNothingAnsweredAndLoggedOut();
    }

    @Test
    void logsOutWhenSubmittingTheAnswerFails() {

        RECALLFORGE.answerStatus = 500;

        assertThatThrownBy(() -> review(""))
            .hasRootCauseInstanceOf(HttpServerErrorException.class);

        assertThat(RECALLFORGE.requests)
            .endsWith("POST /api/reviews/answer", "POST /logout");
    }

    private ResultActions review(String query) throws Exception {
        return mockMvc.perform(
            post("/api/simulator/test-review/user-1" + query));
    }

    private static void assertNothingAnsweredAndLoggedOut() {
        assertThat(RECALLFORGE.answers).isEmpty();
        assertThat(RECALLFORGE.requests).endsWith("POST /logout");
    }

    private static class RecallForgeStub {

        static final String SECRET = "test-secret";
        private static final String SESSION_COOKIE = "JSESSIONID=stub-session";

        final List<String> requests = new CopyOnWriteArrayList<>();
        final List<String> answers = new CopyOnWriteArrayList<>();
        volatile boolean doneForToday;
        volatile boolean questionDone;
        volatile boolean forcePractice;
        volatile int answerStatus;

        private final HttpServer server;

        RecallForgeStub() {
            try {
                server = HttpServer.create(
                    new InetSocketAddress(
                        InetAddress.getLoopbackAddress(), 0), 0);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            server.createContext("/", this::handle);
            server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        void reset() {
            requests.clear();
            answers.clear();
            doneForToday = false;
            questionDone = false;
            forcePractice = false;
            answerStatus = 200;
        }

        void stop() {
            server.stop(0);
        }

        private void handle(HttpExchange exchange) throws IOException {

            String body = new String(
                exchange.getRequestBody().readAllBytes(),
                StandardCharsets.UTF_8);
            String path = exchange.getRequestURI().getPath();

            requests.add(
                exchange.getRequestMethod() + " " + exchange.getRequestURI());

            if (!isAuthorized(exchange, path)) {
                respond(exchange, 401, null);
                return;
            }

            switch (exchange.getRequestMethod() + " " + path) {
                case "POST /api/simulation/auth/login" -> {
                    exchange.getResponseHeaders()
                        .add("Set-Cookie", SESSION_COOKIE + "; Path=/");
                    respond(exchange, 200, "{\"authenticated\":true}");
                }
                case "GET /api/reviews/queue/today" ->
                    respond(exchange, 200, """
                        {"dueCount":%d,"nextReviewAt":null,"doneForToday":%b}
                        """.formatted(2 - answers.size(), doneForToday));
                case "POST /api/reviews/start" ->
                    respond(exchange, 200, """
                        {"topicId":42,"topicTitle":"Beans",
                         "question":"What is a bean?","done":%b,
                         "message":null,"forcePractice":%b,
                         "reviewMode":"RECALL"}
                        """.formatted(questionDone, forcePractice));
                case "POST /api/reviews/answer" -> {
                    answers.add(body);
                    respond(exchange, answerStatus, """
                        {"topicId":42,"topicTitle":"Beans","score":0.75,
                         "feedback":"Nice","updateMemoryScore":0.6,
                         "nextReviewAt":"2030-01-01T00:00:00",
                         "reviewStreak":1,"reward":{"xp":10},
                         "dueInSubcategory":1,"subcategory":"Core"}
                        """);
                }
                case "GET /api/reviews/42/feedback-history" ->
                    respond(exchange, 200, "[{\"feedback\":\"Nice\"}]");
                case "POST /logout" -> {
                    exchange.getResponseHeaders().add("Location", "/login");
                    respond(exchange, 302, null);
                }
                default -> respond(exchange, 404, null);
            }
        }

        /** Simulation endpoints need the secret, all others the session cookie. */
        private boolean isAuthorized(HttpExchange exchange, String path) {

            var headers = exchange.getRequestHeaders();

            if (path.startsWith("/api/simulation/")) {
                return SECRET.equals(headers.getFirst("X-Simulation-Secret"));
            }

            String cookie = headers.getFirst("Cookie");
            return cookie != null && cookie.contains(SESSION_COOKIE);
        }

        private void respond(HttpExchange exchange, int status, String json)
                throws IOException {

            try (exchange) {
                if (json == null) {
                    exchange.sendResponseHeaders(status, -1);
                    return;
                }
                byte[] body = json.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders()
                    .add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            }
        }
    }
}
