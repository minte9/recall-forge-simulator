package dev.recallforge.simulator.client;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import org.springframework.core.ParameterizedTypeReference;

import dev.recallforge.simulator.dto.AdvanceByRequest;
import dev.recallforge.simulator.dto.AdvanceToRequest;
import dev.recallforge.simulator.dto.AnswerRequest;
import dev.recallforge.simulator.dto.AnswerResponse;
import dev.recallforge.simulator.dto.LearningDashboardResponse;
import dev.recallforge.simulator.dto.ReviewQuestionResponse;
import dev.recallforge.simulator.dto.ReviewQueueResponse;
import dev.recallforge.simulator.dto.SimulationTimeResponse;
import dev.recallforge.simulator.dto.TopicStateResponse;

@Component
public class RecallForgeClient {

    private final String baseUrl;
    private final String simulationSecret;
    private final RestClient restClient;

    public RecallForgeClient(
            @Value("${recallforge.base-url}")
            String baseUrl,

            @Value("${recallforge.simulation-secret}")
            String simulationSecret) {

        this.baseUrl = baseUrl;
        this.simulationSecret = simulationSecret;
        this.restClient = buildRestClient(httpClientBuilder().build());
    }

    // Without cookies: shared by all users, so it must not hold a session.
    private static HttpClient.Builder httpClientBuilder() {

        return HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER);
    }

    private static HttpClient buildUserHttpClient() {

        CookieManager cookieManager = new CookieManager();

        cookieManager.setCookiePolicy(
            CookiePolicy.ACCEPT_ORIGINAL_SERVER
        );

        return httpClientBuilder()
            .cookieHandler(cookieManager)
            .build();
    }

    private RestClient buildRestClient(HttpClient httpClient) {

        JdkClientHttpRequestFactory requestFactory =
            new JdkClientHttpRequestFactory(httpClient);

        requestFactory.setReadTimeout(
            Duration.ofSeconds(30)
        );

        return RestClient.builder()
            .baseUrl(baseUrl)
            .requestFactory(requestFactory)
            .build();
    }

    public int checkConnection() {

        return restClient.get()
            .uri("/login")
            .retrieve()
            .toBodilessEntity()
            .getStatusCode()
            .value();
    }

    public Map<?, ?> createUser(String virtualUserId) {

        return restClient.post()
            .uri("/api/simulation/users")
            .header("X-Simulation-Secret", simulationSecret)
            .body(Map.of("virtualUserId", virtualUserId))
            .retrieve()
            .body(Map.class);
    }

    /** 409 if the user's clock was lost and has to be set again. */
    public SimulationTimeResponse getTime(String virtualUserId) {

        return restClient.get()
            .uri("/api/simulation/time/{id}", virtualUserId)
            .header("X-Simulation-Secret", simulationSecret)
            .retrieve()
            .body(SimulationTimeResponse.class);
    }

    /** 409 if the clock is already past the target. */
    public SimulationTimeResponse advanceTimeTo(
            String virtualUserId,
            Instant target) {

        return restClient.post()
            .uri("/api/simulation/time/{id}/advance-to", virtualUserId)
            .header("X-Simulation-Secret", simulationSecret)
            .body(new AdvanceToRequest(target))
            .retrieve()
            .body(SimulationTimeResponse.class);
    }

    /**
     * Not idempotent: after a timeout, read the clock instead of retrying.
     * Prefer {@link #advanceTimeTo} for calendar days.
     */
    public SimulationTimeResponse advanceTimeBy(
            String virtualUserId,
            Duration duration) {

        return restClient.post()
            .uri("/api/simulation/time/{id}/advance-by", virtualUserId)
            .header("X-Simulation-Secret", simulationSecret)
            .body(new AdvanceByRequest(duration))
            .retrieve()
            .body(SimulationTimeResponse.class);
    }

    /** Every session has to be ended with {@link #logout}. */
    public VirtualUserSession login(String virtualUserId) {

        // Independent HTTP client and cookie store
        HttpClient httpClient = buildUserHttpClient();

        VirtualUserSession session = new VirtualUserSession(
            virtualUserId,
            buildRestClient(httpClient),
            httpClient
        );

        try {

            authenticate(session);

            return session;

        } catch (RuntimeException | Error problem) {

            // The caller gets no session to log out.
            session.close();
            throw problem;
        }
    }

    private void authenticate(VirtualUserSession session) {

        String virtualUserId = session.getVirtualUserId();

        var response = session.getRestClient().post()
            .uri("/api/simulation/auth/login")
            .header("X-Simulation-Secret", simulationSecret)
            .body(Map.of("virtualUserId", virtualUserId))
            .retrieve()
            .toEntity(Map.class);

        if (!response.getStatusCode().is2xxSuccessful()
                || response.getBody() == null
                || !Boolean.TRUE.equals(
                    response.getBody().get("authenticated"))) {

            throw new IllegalStateException(
                "Simulation login failed: " + virtualUserId
            );
        }
    }

    public Map<?, ?> getCurrentUser(VirtualUserSession session) {

        return session.getRestClient()
            .get()
            .uri("/api/me")
            .retrieve()
            .body(Map.class);
    }

    public Map<?, ?> getDashboard(VirtualUserSession session) {

        return session.getRestClient()
            .get()
            .uri("/api/dashboard")
            .retrieve()
            .body(Map.class);
    }

    public LearningDashboardResponse getLearningDashboard(
            VirtualUserSession session,
            String category) {

        return session.getRestClient()
            .get()
            .uri(builder -> builder
                .path("/api/dashboard")
                .queryParam("category", category)
                .queryParam("mode", "RECALL")
                .build())
            .retrieve()
            .body(LearningDashboardResponse.class);
    }

    /** All the user's topics, whatever their category. */
    public List<TopicStateResponse> getTopics(
            VirtualUserSession session) {

        return session.getRestClient()
            .get()
            .uri(builder -> builder
                .path("/api/topics")
                .queryParam("mode", "RECALL")
                .build())
            .retrieve()
            .body(new ParameterizedTypeReference<
                List<TopicStateResponse>>() {});
    }

    /** Also closes the session, even if the logout request fails. */
    public void logout(VirtualUserSession session) {

        try (session) {

            session.getRestClient()
                .post()
                .uri("/logout")
                .retrieve()
                .toBodilessEntity();
        }
    }

    public List<String> getStarterPackCategories(
            VirtualUserSession session) {

        List<List<String>> rows = session.getRestClient()
            .get()
            .uri("/api/starter-packs/rows")
            .retrieve()
            .body(new ParameterizedTypeReference<
                List<List<String>>>() {});

        return rows.stream()
            .flatMap(List::stream)
            .distinct()
            .toList();
    }

    public Map<String, Long> getStarterPackTopicCounts(
            VirtualUserSession session) {

        return session.getRestClient()
            .get()
            .uri("/api/starter-packs/topic-counts")
            .retrieve()
            .body(new ParameterizedTypeReference<
                Map<String, Long>>() {});
    }

    public void importStarterPack(
            VirtualUserSession session,
            String category) {

        var response = session.getRestClient()
            .post()
            .uri("/api/starter-packs/{category}/import", category)
            .retrieve()
            .toBodilessEntity();

        if (response.getStatusCode().value() != 204) {
            throw new IllegalStateException(
                "Starter pack import failed: " + category
            );
        }
    }

    public Map<?, ?> getStarterPackProgress(
            VirtualUserSession session) {

        return session.getRestClient()
            .get()
            .uri("/api/starter-packs/progress")
            .retrieve()
            .body(Map.class);
    }

    public ReviewQueueResponse getDailyQueue(
            VirtualUserSession session,
            String category) {

        return session.getRestClient()
            .get()
            .uri(builder -> builder
                .path("/api/reviews/queue/today")
                .queryParam("category", category)
                .queryParam("mode", "RECALL")
                .build())
            .retrieve()
            .body(ReviewQueueResponse.class);
    }

    public ReviewQuestionResponse startReview(
            VirtualUserSession session,
            String category) {

        return session.getRestClient()
            .post()
            .uri(builder -> builder
                .path("/api/reviews/start")
                .queryParam("category", category)
                .queryParam("mode", "RECALL")
                .build())
            .retrieve()
            .body(ReviewQuestionResponse.class);
    }

    public AnswerResponse submitAnswer(
            VirtualUserSession session,
            AnswerRequest request) {

        return session.getRestClient()
            .post()
            .uri("/api/reviews/answer")
            .body(request)
            .retrieve()
            .body(AnswerResponse.class);
    }

    public List<?> getFeedbackHistory(
            VirtualUserSession session,
            Long topicId) {

        return session.getRestClient()
            .get()
            .uri("/api/reviews/{topicId}/feedback-history", topicId)
            .retrieve()
            .body(List.class);
    }
}