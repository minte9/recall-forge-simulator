package dev.recallforge.simulator.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.dto.SimulationRequest;
import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.dto.SimulationReviewResult;
import dev.recallforge.simulator.model.AnswerStrategy;
import dev.recallforge.simulator.model.SimulatedAnswer;
import dev.recallforge.simulator.model.SimulationStatus;

/**
 * Runs the real engine, answer generator and client against a stubbed
 * RecallForge. No Spring context is needed to connect them.
 */
class SimulationEngineIntegrationTests {

    private static final String LOGIN = "POST /api/simulation/auth/login";
    private static final String LOGOUT = "POST /logout";
    private static final String START =
        "POST /api/reviews/start?category=Docker&mode=RECALL";
    private static final String ANSWER = "POST /api/reviews/answer";

    private RecallForgeStub recallForge;
    private SimulationEngine engine;

    @BeforeEach
    void startStub() throws IOException {
        recallForge = new RecallForgeStub();
        engine = new SimulationEngine(
            new RecallForgeClient(
                recallForge.baseUrl(), RecallForgeStub.SECRET),
            new AnswerGenerator());
    }

    @AfterEach
    void stopStub() {
        recallForge.stop();
    }

    @Test
    void completesTheRequestedReviewsInOneSession() {

        SimulationResult result = simulate(3);

        assertThat(result.status()).isEqualTo(SimulationStatus.COMPLETED);
        assertThat(result.virtualUserId()).isEqualTo("user-1");
        assertThat(result.category()).isEqualTo("Docker");
        assertThat(result.answerStrategy()).isEqualTo(AnswerStrategy.GOOD);
        assertThat(result.requestedReviews()).isEqualTo(3);
        assertThat(result.completedReviews()).isEqualTo(3);
        assertThat(result.dueBefore()).isEqualTo(5);
        assertThat(result.dueAfter()).isEqualTo(2);
        assertThat(result.averageScore()).isCloseTo(0.8, within(1e-9));
        assertThat(result.xpEarned()).isEqualTo(10 + 20 + 30);

        assertThat(result.reviews())
            .extracting(SimulationReviewResult::topicId)
            .containsExactly(1L, 2L, 3L);
        SimulationReviewResult first = result.reviews().getFirst();
        assertThat(first.topicTitle()).isEqualTo("Topic 1");
        assertThat(first.simulatedAnswer()).isEqualTo(SimulatedAnswer.GOOD);
        assertThat(first.expectedScore()).isEqualTo(0.8);
        assertThat(first.actualScore()).isEqualTo(0.8);
        assertThat(first.memoryScore()).isEqualTo(0.6);
        assertThat(first.nextReviewAt()).isEqualTo("2030-01-01T00:00:00");
        assertThat(first.reviewStreak()).isEqualTo(1);
        assertThat(first.xpAwarded()).isEqualTo(10);

        assertThat(recallForge.requests)
            .startsWith(LOGIN)
            .endsWith(LOGOUT)
            .containsOnlyOnce(LOGIN, LOGOUT);
    }

    @Test
    void keepsCompletedReviewsWhenTheQueueRunsOut() {

        recallForge.due = 2;

        SimulationResult result = simulate(5);

        assertThat(result.status()).isEqualTo(SimulationStatus.NO_REVIEWS_DUE);
        assertThat(result.completedReviews()).isEqualTo(2);
        assertThat(result.dueBefore()).isEqualTo(2);
        assertThat(result.dueAfter()).isZero();
        assertThat(count(START)).isEqualTo(2);
        assertLoggedOut();
    }

    @Test
    void submitsNothingWhenPracticeIsRequired() {

        recallForge.forcePractice = true;

        SimulationResult result = simulate(3);

        assertThat(result.status())
            .isEqualTo(SimulationStatus.PRACTICE_REQUIRED);
        assertThat(result.reviews()).isEmpty();
        assertThat(result.averageScore()).isZero();
        assertThat(result.dueAfter()).isEqualTo(5);
        assertThat(count(ANSWER)).isZero();
        assertLoggedOut();
    }

    @Test
    void keepsEarlierReviewsWhenTheDailyReviewLimitIsReached() {

        recallForge.dailyReviewLimit = 2;

        SimulationResult result = simulate(5);

        assertThat(result.status())
            .isEqualTo(SimulationStatus.DAILY_LIMIT_REACHED);
        assertThat(result.message())
            .isEqualTo(RecallForgeStub.REVIEW_LIMIT_MESSAGE);
        assertThat(result.completedReviews()).isEqualTo(2);
        assertThat(result.dueAfter()).isEqualTo(3);
        assertThat(count(ANSWER)).isEqualTo(3); // the last one is rejected
        assertLoggedOut();
    }

    @Test
    void submitsNothingMoreWhenTheDailyQuestionLimitIsReached() {

        recallForge.dailyQuestionLimit = 2;

        SimulationResult result = simulate(5);

        assertThat(result.status())
            .isEqualTo(SimulationStatus.DAILY_QUESTION_LIMIT_REACHED);
        assertThat(result.message())
            .isEqualTo(RecallForgeStub.QUESTION_LIMIT_MESSAGE);
        assertThat(result.completedReviews()).isEqualTo(2);
        assertThat(result.dueAfter()).isEqualTo(3);
        assertThat(count(START)).isEqualTo(3); // the last one is rejected
        assertThat(count(ANSWER)).isEqualTo(2);
        assertLoggedOut();
    }

    @Test
    void keepsEarlierReviewsWhenSubmittingAnAnswerFails() {

        recallForge.failingAnswer = 2;

        SimulationResult result = simulate(3);

        assertThat(result.status()).isEqualTo(SimulationStatus.FAILED);
        assertThat(result.completedReviews()).isEqualTo(1);
        assertThat(result.xpEarned()).isEqualTo(10);
        assertThat(result.dueBefore()).isEqualTo(5);
        assertThat(result.dueAfter()).isEqualTo(-1); // unknown
        assertThat(count(ANSWER)).isEqualTo(2);
        assertLoggedOut();
    }

    @Test
    void stopsAtAnUnexpectedScore() {

        recallForge.scoreOverride = 0.5;

        SimulationResult result = simulate(3);

        assertThat(result.status()).isEqualTo(SimulationStatus.FAILED);
        assertThat(result.reviews()).singleElement()
            .satisfies(review -> {
                assertThat(review.expectedScore()).isEqualTo(0.8);
                assertThat(review.actualScore()).isEqualTo(0.5);
            });
        assertThat(count(ANSWER)).isEqualTo(1);
        assertLoggedOut();
    }

    @Test
    void reportsFailureWhenLoginIsRejected() {

        recallForge.authenticated = false;

        SimulationResult result = simulate(3);

        assertThat(result.status()).isEqualTo(SimulationStatus.FAILED);
        assertThat(result.reviews()).isEmpty();
        assertThat(result.dueBefore()).isEqualTo(-1);
        assertThat(result.dueAfter()).isEqualTo(-1);
        assertThat(recallForge.requests).containsExactly(LOGIN);
    }

    @Test
    void keepsTheResultWhenLogoutFails() {

        recallForge.logoutStatus = 500;

        SimulationResult result = simulate(2);

        assertThat(result.status()).isEqualTo(SimulationStatus.COMPLETED);
        assertThat(result.completedReviews()).isEqualTo(2);
        assertLoggedOut();
    }

    private SimulationResult simulate(int reviewCount) {
        return engine.run("user-1", new SimulationRequest(
            "Docker", reviewCount, AnswerStrategy.GOOD));
    }

    private long count(String request) {
        return recallForge.requests.stream().filter(request::equals).count();
    }

    private void assertLoggedOut() {
        assertThat(recallForge.requests).endsWith(LOGOUT);
    }

    /** Review N is about topic N and earns N * 10 XP. */
    private static class RecallForgeStub {

        static final String SECRET = "test-secret";
        static final String REVIEW_LIMIT_MESSAGE = "Review limit reached";
        static final String QUESTION_LIMIT_MESSAGE = "Question limit reached";
        private static final String SESSION_COOKIE = "JSESSIONID=stub-session";

        final List<String> requests = new CopyOnWriteArrayList<>();
        volatile int due = 5;
        volatile int dailyReviewLimit = 20;
        volatile int dailyQuestionLimit = 20;
        volatile int failingAnswer;
        volatile Double scoreOverride;
        volatile boolean forcePractice;
        volatile boolean authenticated = true;
        volatile int logoutStatus = 302;

        private volatile int answered;
        private final HttpServer server;

        RecallForgeStub() throws IOException {
            server = HttpServer.create(
                new InetSocketAddress(
                    InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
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
                    respond(exchange, 200,
                        "{\"authenticated\":" + authenticated + "}");
                }
                case "GET /api/reviews/queue/today" ->
                    respond(exchange, 200, """
                        {"dueCount":%d,"nextReviewAt":null,"doneForToday":%b}
                        """.formatted(due - answered, answered >= due));
                case "POST /api/reviews/start" -> respondQuestion(exchange);
                case "POST /api/reviews/answer" ->
                    respondAnswer(exchange, body);
                case "POST /logout" -> {
                    exchange.getResponseHeaders().add("Location", "/login");
                    respond(exchange, logoutStatus, null);
                }
                default -> respond(exchange, 404, null);
            }
        }

        private void respondQuestion(HttpExchange exchange)
                throws IOException {

            if (answered >= dailyQuestionLimit) {
                respond(exchange, 429, QUESTION_LIMIT_MESSAGE);
                return;
            }

            respond(exchange, 200, """
                {"topicId":%d,"topicTitle":"Topic %1$d",
                 "question":"Question %1$d","done":false,
                 "message":null,"forcePractice":%b,
                 "reviewMode":"RECALL"}
                """.formatted(answered + 1, forcePractice));
        }

        private void respondAnswer(HttpExchange exchange, String body)
                throws IOException {

            int number = answered + 1;

            if (number == failingAnswer) {
                respond(exchange, 500, null);
                return;
            }
            if (number > dailyReviewLimit) {
                respond(exchange, 429, REVIEW_LIMIT_MESSAGE);
                return;
            }

            answered = number;
            respond(exchange, 200, """
                {"topicId":%d,"topicTitle":"Topic %1$d","score":%s,
                 "feedback":"Nice","updateMemoryScore":0.6,
                 "nextReviewAt":"2030-01-01T00:00:00",
                 "reviewStreak":1,"reward":{"xp":{"awarded":%d}},
                 "dueInSubcategory":1,"subcategory":"Core"}
                """.formatted(number, scoreFor(body), number * 10));
        }

        private double scoreFor(String body) {

            if (scoreOverride != null) {
                return scoreOverride;
            }

            String marker = JsonPath.read(body, "$.userAnswer");
            return switch (marker) {
                case "SIMULATED_PERFECT" -> 1.0;
                case "SIMULATED_GOOD" -> 0.8;
                case "SIMULATED_POOR" -> 0.3;
                default -> 0.0;
            };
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
