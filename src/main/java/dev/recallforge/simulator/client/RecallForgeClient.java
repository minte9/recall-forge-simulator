package dev.recallforge.simulator.client;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import org.springframework.web.bind.annotation.*;
import org.springframework.core.ParameterizedTypeReference;

import dev.recallforge.simulator.dto.AnswerRequest;
import dev.recallforge.simulator.dto.AnswerResponse;
import dev.recallforge.simulator.dto.ReviewQuestionResponse;
import dev.recallforge.simulator.dto.ReviewQueueResponse;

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
        this.restClient = buildClient();
    }

    private RestClient buildClient() {

        CookieManager cookieManager = new CookieManager();

        cookieManager.setCookiePolicy(
            CookiePolicy.ACCEPT_ORIGINAL_SERVER
        );

        HttpClient httpClient = HttpClient.newBuilder()
            .cookieHandler(cookieManager)
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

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

    public VirtualUserSession login(String virtualUserId) {

        // Independent HTTP client and cookie store
        RestClient userClient = buildClient();

        var response = userClient.post()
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

        return new VirtualUserSession(
            virtualUserId,
            userClient
        );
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

    public void logout(VirtualUserSession session) {

        session.getRestClient()
            .post()
            .uri("/logout")
            .retrieve()
            .toBodilessEntity();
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