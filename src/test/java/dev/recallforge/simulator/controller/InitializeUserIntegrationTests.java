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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.client.HttpServerErrorException;

/**
 * Runs the real controller, service and client against a stubbed RecallForge.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InitializeUserIntegrationTests {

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
    void importsRequestedCategoriesForNewUser() throws Exception {

        initialize("{\"categories\":[\"Java\",\"Docker\"]}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.user.virtualUserId").value("user-1"))
            .andExpect(jsonPath("$.importedCategories[0]").value("Java"))
            .andExpect(jsonPath("$.importedCategories[1]").value("Docker"))
            .andExpect(jsonPath("$.dashboardBefore.imported").value(0))
            .andExpect(jsonPath("$.dashboardAfter.imported").value(2));

        assertThat(RECALLFORGE.requests)
            .startsWith(
                "POST /api/simulation/users",
                "POST /api/simulation/auth/login")
            .endsWith("POST /logout");
        assertThat(RECALLFORGE.importRequests())
            .containsExactly(importOf("Java"), importOf("Docker"));
    }

    @Test
    void importsNothingWhenAnyCategoryIsUnknown() throws Exception {

        initialize("{\"categories\":[\"Java\",\"Unknown\"]}")
            .andExpect(status().isBadRequest());

        assertThat(RECALLFORGE.importRequests()).isEmpty();
        assertThat(RECALLFORGE.requests).endsWith("POST /logout");
    }

    @Test
    void rejectsListedCategoriesWithoutTopics() throws Exception {

        initialize("{\"categories\":[\"ZeroTopics\"]}")
            .andExpect(status().isBadRequest());
        initialize("{\"categories\":[\"NoCount\"]}")
            .andExpect(status().isBadRequest());

        assertThat(RECALLFORGE.importRequests()).isEmpty();
    }

    @Test
    void stopsImportingAndLogsOutWhenAnImportFails() {

        RECALLFORGE.importStatuses.put("Docker", 500);

        assertThatThrownBy(() ->
                initialize("{\"categories\":[\"Java\",\"Docker\",\"Git\"]}"))
            .hasRootCauseInstanceOf(HttpServerErrorException.class);

        assertThat(RECALLFORGE.importRequests())
            .containsExactly(importOf("Java"), importOf("Docker"));
        assertThat(RECALLFORGE.requests).endsWith("POST /logout");
    }

    @Test
    void treatsRedirectedImportAsFailure() {

        RECALLFORGE.importStatuses.put("Java", 302);

        assertThatThrownBy(() ->
                initialize("{\"categories\":[\"Java\"]}"))
            .hasRootCauseInstanceOf(IllegalStateException.class)
            .hasRootCauseMessage("Starter pack import failed: Java");
    }

    @Test
    void rejectsMissingCategoriesBeforeContactingRecallForge() throws Exception {

        initialize("{}").andExpect(status().isBadRequest());

        assertThat(RECALLFORGE.requests).isEmpty();
    }

    private ResultActions initialize(String body) throws Exception {
        return mockMvc.perform(
            post("/api/simulator/initialize/user-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String importOf(String category) {
        return "POST /api/starter-packs/" + category + "/import";
    }

    private static class RecallForgeStub {

        static final String SECRET = "test-secret";
        private static final String SESSION_COOKIE = "JSESSIONID=stub-session";

        final List<String> requests = new CopyOnWriteArrayList<>();
        final Map<String, Integer> importStatuses = new ConcurrentHashMap<>();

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
            importStatuses.clear();
        }

        void stop() {
            server.stop(0);
        }

        List<String> importRequests() {
            return requests.stream()
                .filter(request -> request.endsWith("/import"))
                .toList();
        }

        private void handle(HttpExchange exchange) throws IOException {

            exchange.getRequestBody().readAllBytes();

            String path = exchange.getRequestURI().getPath();
            String request = exchange.getRequestMethod() + " " + path;
            long imported = importRequests().size();
            requests.add(request);

            if (!isAuthorized(exchange, path)) {
                respond(exchange, 401, null);
                return;
            }

            switch (request) {
                case "POST /api/simulation/users" ->
                    respond(exchange, 200, "{\"virtualUserId\":\"user-1\"}");
                case "POST /api/simulation/auth/login" -> {
                    exchange.getResponseHeaders()
                        .add("Set-Cookie", SESSION_COOKIE + "; Path=/");
                    respond(exchange, 200, "{\"authenticated\":true}");
                }
                case "GET /api/starter-packs/rows" ->
                    respond(exchange, 200,
                        "[[\"Java\",\"Docker\"],"
                        + "[\"Git\",\"ZeroTopics\",\"NoCount\"]]");
                case "GET /api/starter-packs/topic-counts" ->
                    respond(exchange, 200,
                        "{\"Java\":3,\"Docker\":2,\"Git\":1,\"ZeroTopics\":0}");
                case "GET /api/dashboard" ->
                    respond(exchange, 200, "{\"imported\":" + imported + "}");
                case "POST /logout" -> redirectToLogin(exchange);
                default -> {
                    if (!request.endsWith("/import")) {
                        respond(exchange, 404, null);
                        return;
                    }
                    int status = importStatuses.getOrDefault(
                        path.split("/")[3], 204);
                    if (status == 302) {
                        redirectToLogin(exchange);
                    } else {
                        respond(exchange, status, null);
                    }
                }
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

        private void redirectToLogin(HttpExchange exchange) throws IOException {
            exchange.getResponseHeaders().add("Location", "/login");
            respond(exchange, 302, null);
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
