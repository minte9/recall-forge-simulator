package dev.recallforge.simulator.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Verifies the HTTP contract of the run endpoint against a stubbed RecallForge.
 * The simulation scenarios are covered by SimulationEngineIntegrationTests.
 */
@SpringBootTest
@AutoConfigureMockMvc
class RunSimulationIntegrationTests {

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

    @Test
    void runsTheRequestedSimulation() throws Exception {

        run("""
            {"category":"Docker","reviewCount":2,"answerStrategy":"POOR"}
            """)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.virtualUserId").value("user-1"))
            .andExpect(jsonPath("$.category").value("Docker"))
            .andExpect(jsonPath("$.answerStrategy").value("POOR"))
            .andExpect(jsonPath("$.requestedReviews").value(2))
            .andExpect(jsonPath("$.completedReviews").value(2))
            .andExpect(jsonPath("$.dueBefore").value(5))
            .andExpect(jsonPath("$.dueAfter").value(3))
            .andExpect(jsonPath("$.averageScore").value(0.3))
            .andExpect(jsonPath("$.xpEarned").value(20))
            .andExpect(jsonPath("$.reviews.length()").value(2))
            .andExpect(jsonPath("$.reviews[0].topicTitle").value("Beans"))
            .andExpect(jsonPath("$.reviews[0].simulatedAnswer").value("POOR"))
            .andExpect(jsonPath("$.reviews[0].actualScore").value(0.3));

        assertThat(RECALLFORGE.loginUsers).containsExactly("user-1");
        assertThat(RECALLFORGE.userAnswers)
            .containsExactly("SIMULATED_POOR", "SIMULATED_POOR");
        assertThat(RECALLFORGE.requests)
            .contains("POST /api/reviews/start?category=Docker&mode=RECALL");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"category\":\" \",\"reviewCount\":2,\"answerStrategy\":\"GOOD\"}",
        "{\"reviewCount\":2,\"answerStrategy\":\"GOOD\"}",
        "{\"category\":\"Docker\",\"reviewCount\":0,\"answerStrategy\":\"GOOD\"}",
        "{\"category\":\"Docker\",\"reviewCount\":101,\"answerStrategy\":\"GOOD\"}",
        "{\"category\":\"Docker\",\"answerStrategy\":\"GOOD\"}",
        "{\"category\":\"Docker\",\"reviewCount\":2}",
        "{\"category\":\"Docker\",\"reviewCount\":2,\"answerStrategy\":\"UNKNOWN\"}"
    })
    void rejectsInvalidRequestsBeforeContactingRecallForge(String body)
            throws Exception {

        run(body).andExpect(status().isBadRequest());

        assertThat(RECALLFORGE.requests).isEmpty();
    }

    /** Callers must check the status field, not only the HTTP status. */
    @Test
    void returnsPartialResultsWithOkWhenTheSimulationFails() throws Exception {

        RECALLFORGE.failingAnswer = 2;

        run("""
            {"category":"Docker","reviewCount":3,"answerStrategy":"POOR"}
            """)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.requestedReviews").value(3))
            .andExpect(jsonPath("$.completedReviews").value(1))
            .andExpect(jsonPath("$.reviews.length()").value(1));
    }

    private ResultActions run(String body) throws Exception {
        return mockMvc.perform(
            post("/api/simulator/run/user-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** Has five due reviews; every answer scores 0.3 and earns 10 XP. */
    private static class RecallForgeStub {

        static final String SECRET = "test-secret";
        private static final String SESSION_COOKIE = "JSESSIONID=stub-session";

        final List<String> requests = new CopyOnWriteArrayList<>();
        final List<String> loginUsers = new CopyOnWriteArrayList<>();
        final List<String> userAnswers = new CopyOnWriteArrayList<>();
        volatile int failingAnswer;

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
            loginUsers.clear();
            userAnswers.clear();
            failingAnswer = 0;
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
                    loginUsers.add(JsonPath.read(body, "$.virtualUserId"));
                    exchange.getResponseHeaders()
                        .add("Set-Cookie", SESSION_COOKIE + "; Path=/");
                    respond(exchange, 200, "{\"authenticated\":true}");
                }
                case "GET /api/reviews/queue/today" ->
                    respond(exchange, 200, """
                        {"dueCount":%d,"nextReviewAt":null,"doneForToday":false}
                        """.formatted(5 - userAnswers.size()));
                case "GET /api/dashboard" ->
                    respond(exchange, 200, """
                        {"dailyReviewLimit":20,
                         "reviewsTodayByMode":{"RECALL":0}}
                        """);
                case "POST /api/reviews/start" ->
                    respond(exchange, 200, """
                        {"topicId":42,"topicTitle":"Beans",
                         "question":"What is a bean?","done":false,
                         "message":null,"forcePractice":false,
                         "reviewMode":"RECALL"}
                        """);
                case "POST /api/reviews/answer" -> {
                    userAnswers.add(JsonPath.read(body, "$.userAnswer"));
                    if (userAnswers.size() == failingAnswer) {
                        respond(exchange, 500, null);
                        return;
                    }
                    respond(exchange, 200, """
                        {"topicId":42,"topicTitle":"Beans","score":0.3,
                         "feedback":"Weak","updateMemoryScore":0.6,
                         "nextReviewAt":"2030-01-01T00:00:00",
                         "reviewStreak":0,"reward":{"xp":{"awarded":10}},
                         "dueInSubcategory":1,"subcategory":"Core"}
                        """);
                }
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
