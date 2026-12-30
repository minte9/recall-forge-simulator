package dev.recallforge.simulator.integration;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.dto.AnswerRequest;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(
    named = "RUN_INTEGRATION_TESTS",
    matches = "true"
)
class UserIsolationIntegrationTest {

    private static final String USER_A = "virtual-user-5100";
    private static final String USER_B = "virtual-user-5101";

    private RecallForgeClient client;

    @BeforeEach
    void setUp() {

        String baseUrl = System.getenv()
            .getOrDefault(
                "RECALLFORGE_BASE_URL",
                "http://localhost:9090"
            );

        String secret =
            System.getenv("APP_SIMULATION_SECRET");

        assertNotNull(secret);
        assertFalse(secret.isBlank());

        client = new RecallForgeClient(
            baseUrl,
            secret
        );

        client.createUser(USER_A);
        client.createUser(USER_B);
    }

    @Test
    void shouldMaintainIndependentAuthenticatedSessions() {

        var sessionA = client.login(USER_A);

        try {

            var identityA =
                client.getCurrentUser(sessionA);

            var sessionB = client.login(USER_B);

            try {

                var identityB =
                    client.getCurrentUser(sessionB);

                assertNotNull(identityA.get("id"));
                assertNotNull(identityB.get("id"));

                assertNotEquals(
                    identityA.get("id"),
                    identityB.get("id")
                );

                assertEquals(
                    identityA.get("id"),
                    client.getCurrentUser(sessionA).get("id")
                );

            } finally {

                client.logout(sessionB);
            }

            // Logging out B must not invalidate A.

            assertEquals(
                identityA.get("id"),
                client.getCurrentUser(sessionA).get("id")
            );

        } finally {

            client.logout(sessionA);
        }
    }

    @Test
    void shouldIsolateLearningProgressAndRewards() {

        var sessionA = client.login(USER_A);

        try {

            var sessionB = client.login(USER_B);

            try {

                client.importStarterPack(sessionA, "Java");
                client.importStarterPack(sessionB, "Java");

                var queueBeforeA =
                    client.getDailyQueue(sessionA, "Java");

                var queueBeforeB =
                    client.getDailyQueue(sessionB, "Java");

                var dashboardBeforeB =
                    client.getDashboard(sessionB);

                assertTrue(queueBeforeA.dueCount() > 0);
                assertTrue(queueBeforeB.dueCount() > 0);

                var question =
                    client.startReview(sessionA, "Java");

                assertFalse(question.done());
                assertFalse(question.forcePractice());

                var answer = client.submitAnswer(
                    sessionA,
                    new AnswerRequest(
                        question.topicId(),
                        question.question(),
                        "SIMULATED_PERFECT",
                        false,
                        question.reviewMode()
                    )
                );

                assertEquals(
                    1.0,
                    answer.score(),
                    0.000001
                );

                var queueAfterA =
                    client.getDailyQueue(sessionA, "Java");

                var queueAfterB =
                    client.getDailyQueue(sessionB, "Java");

                var dashboardAfterB =
                    client.getDashboard(sessionB);

                assertEquals(
                    queueBeforeA.dueCount() - 1,
                    queueAfterA.dueCount()
                );

                assertEquals(
                    queueBeforeB.dueCount(),
                    queueAfterB.dueCount()
                );

                assertNotNull(
                    dashboardBeforeB.get("userReviewsToday")
                );

                assertEquals(
                    dashboardBeforeB.get("userReviewsToday"),
                    dashboardAfterB.get("userReviewsToday")
                );

                assertNotNull(dashboardBeforeB.get("reward"));

                assertEquals(
                    dashboardBeforeB.get("reward"),
                    dashboardAfterB.get("reward")
                );

                var exception = assertThrows(
                    org.springframework.web.client.HttpClientErrorException.class,
                    () -> client.submitAnswer(
                        sessionB,
                        new AnswerRequest(
                            question.topicId(),
                            question.question(),
                            "SIMULATED_PERFECT",
                            false,
                            question.reviewMode()
                        )
                    )
                );

                assertEquals(400, exception.getStatusCode().value());
                assertEquals(
                    "Topic not found: " + question.topicId(),
                    exception.getResponseBodyAsString()
                );

            } finally {

                client.logout(sessionB);
            }

        } finally {

            client.logout(sessionA);
        }
    }
}