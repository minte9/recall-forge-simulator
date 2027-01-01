package dev.recallforge.simulator.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import dev.recallforge.simulator.support.RecallForgeTimeStub;
import dev.recallforge.simulator.support.RecallForgeTimeStub.Fault;

/** The whole simulator against a stubbed RecallForge with simulated time. */
@SpringBootTest
@AutoConfigureMockMvc
class MultiDaySimulationIntegrationTests {

    private static final RecallForgeTimeStub RECALLFORGE =
        new RecallForgeTimeStub();

    private static final String EXPERT = """
        {"expert":100,"regular":0,"beginner":0,"typical":0}""";
    private static final String BEGINNER = """
        {"expert":0,"regular":0,"beginner":100,"typical":0}""";

    private static final String LOGIN = "POST /api/simulation/auth/login";
    private static final String ANSWER = "POST /api/reviews/answer";

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void recallForgeProperties(DynamicPropertyRegistry registry) {
        registry.add("recallforge.base-url", RECALLFORGE::baseUrl);
        registry.add("recallforge.simulation-secret",
            () -> RecallForgeTimeStub.SECRET);
        registry.add("recallforge.time-zone", () -> "UTC");
        registry.add("simulator.multi-day.session-time", () -> "09:00");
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
    void resetsTheDailyLimitEveryDayAndInitializesOnce() throws Exception {

        RECALLFORGE.withDailyLimit(15); // below the expert's 20 a day

        String json = run(3, 2, EXPERT)
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.abortReason").isEmpty())
            .andExpect(jsonPath("$.timeZone").value("UTC"))
            .andExpect(jsonPath("$.sessionTime").value("09:00:00"))
            .andExpect(jsonPath("$.completedDays").value(3))
            .andExpect(jsonPath("$.days.length()").value(3))
            .andExpect(jsonPath("$.days[2].usersAttempted").value(2))
            .andExpect(jsonPath("$.days[2].completedReviews").value(30))
            .andExpect(jsonPath(
                "$.days[2].statusCounts.DAILY_LIMIT_REACHED").value(2))
            .andExpect(jsonPath("$.statistics.sessionsAttempted").value(6))
            .andExpect(jsonPath("$.statistics.completedReviews").value(90))
            .andExpect(jsonPath("$.statistics.averageScore").value(1.0))
            .andExpect(jsonPath("$.statistics.xpEarned").value(900))
            .andReturn().getResponse().getContentAsString();

        LocalDate first = LocalDate.parse(
            JsonPath.read(json, "$.days[0].simulatedDate"));

        for (int user = 1; user <= 2; user++) {
            assertThat(RECALLFORGE.reviewsOf("virtual-user-000" + user))
                .hasSize(3)
                .containsEntry(first, 15)
                .containsEntry(first.plusDays(1), 15)
                .containsEntry(first.plusDays(2), 15);
        }

        assertThat(RECALLFORGE.count("POST /api/simulation/users"))
            .isEqualTo(2);
        assertThat(RECALLFORGE.count("POST /api/starter-packs/Java/import"))
            .isEqualTo(2);
    }

    @Test
    void treatsDaysWithoutDueReviewsAsSuccessful() throws Exception {

        RECALLFORGE.withTopicsPerUser(3); // perfect answers: due in 14 days

        run(3, 1, EXPERT)
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.days[0].completedReviews").value(3))
            .andExpect(jsonPath("$.days[0].usersWithNoDueReviews").value(0))
            .andExpect(jsonPath("$.days[1].completedReviews").value(0))
            .andExpect(jsonPath("$.days[1].usersWithNoDueReviews").value(1))
            .andExpect(jsonPath("$.days[1].successfulSessions").value(1))
            .andExpect(jsonPath(
                "$.statistics.sessionsWithNoDueReviews").value(2));
    }

    @Test
    void reviewsWeakTopicsAgainTheNextDay() throws Exception {

        RECALLFORGE.withTopicsPerUser(3);

        run(3, 1, BEGINNER)
            .andExpect(jsonPath("$.days[0].completedReviews").value(3))
            .andExpect(jsonPath("$.days[2].completedReviews").value(3))
            .andExpect(jsonPath("$.statistics.averageScore").value(0.3));
    }

    @Test
    void continuesTheNextDayAfterAFailedSession() throws Exception {

        RECALLFORGE.failOnce(ANSWER, Fault.SERVER_ERROR);

        run(2, 2, BEGINNER)
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.days[0].usersAttempted").value(2))
            .andExpect(jsonPath("$.days[0].failedSessions").value(1))
            .andExpect(jsonPath("$.days[0].successfulSessions").value(1))
            .andExpect(jsonPath("$.days[1].failedSessions").value(0))
            .andExpect(jsonPath("$.statistics.failedSessions").value(1));
    }

    @Test
    void leavesOutUsersThatCannotBeInitialized() throws Exception {

        RECALLFORGE.failOnce("/import", Fault.SERVER_ERROR);

        run(2, 2, BEGINNER)
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.initialization.failedUsers").value(1))
            .andExpect(jsonPath("$.days[0].usersAttempted").value(1))
            .andExpect(jsonPath("$.days[1].usersAttempted").value(1));
    }

    @Test
    void leavesOutUsersFromAnEarlierSimulation() throws Exception {

        RECALLFORGE.createUser("virtual-user-0001");
        RECALLFORGE.setOffset("virtual-user-0001", Duration.ofDays(5));

        run(1, 2, BEGINNER)
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.excludedUsers.length()").value(1))
            .andExpect(jsonPath("$.excludedUsers[0].virtualUserId")
                .value("virtual-user-0001"))
            .andExpect(jsonPath("$.days[0].usersAttempted").value(1));
    }

    @Test
    void stopsWhenNoUserIsAvailable() throws Exception {

        RECALLFORGE.onRequest(request -> request.endsWith("/import")
            ? Fault.SERVER_ERROR : Fault.NONE);

        run(2, 2, BEGINNER)
            .andExpect(jsonPath("$.status").value("ABORTED"))
            .andExpect(jsonPath("$.abortReason").value("NO_USERS_AVAILABLE"))
            .andExpect(jsonPath("$.days").isEmpty());
    }

    /** With reviews dated later, RecallForge knows the clock is missing. */
    @Test
    void restoresClocksLostBetweenSessions() throws Exception {

        int[] logouts = {0};
        RECALLFORGE.onRequest(request -> {
            // Two for the initialization and two for its snapshots come
            // before the two sessions of day one.
            if (request.equals("POST /logout") && ++logouts[0] == 6) {
                RECALLFORGE.loseClocks();
            }
            return Fault.NONE;
        });

        run(2, 2, BEGINNER)
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.days[0].clockRecoveries").value(0))
            .andExpect(jsonPath("$.days[1].clockRecoveries").value(2))
            .andExpect(jsonPath("$.days[1].failedSessions").value(0))
            .andExpect(jsonPath("$.statistics.clockRecoveries").value(2));

        assertThat(RECALLFORGE.reviewsOf("virtual-user-0002")).hasSize(2);
    }

    /** No review yet, so nothing tells RecallForge the clock was lost. */
    @Test
    void stopsWhenASessionRanOnAResetClock() throws Exception {

        int[] logins = {0};
        RECALLFORGE.onRequest(request -> {
            // The first session, after initialization and snapshots.
            if (request.equals(LOGIN) && ++logins[0] == 5) {
                RECALLFORGE.loseClocks();
            }
            return Fault.NONE;
        });

        run(3, 2, BEGINNER)
            .andExpect(jsonPath("$.status").value("ABORTED"))
            .andExpect(jsonPath("$.abortReason").value("CLOCK_INCONSISTENT"))
            .andExpect(jsonPath("$.completedDays").value(0))
            .andExpect(jsonPath("$.days.length()").value(1))
            .andExpect(jsonPath("$.days[0].usersAttempted").value(1));
    }

    @Test
    void stopsWithPartialResultsWhenRecallForgeGoesDown() throws Exception {

        int[] answers = {0};
        RECALLFORGE.onRequest(request -> {
            if (request.equals(ANSWER)) {
                answers[0]++;
            }
            // Two users with five reviews on day one, then two more.
            return answers[0] > 12 ? Fault.SERVER_ERROR : Fault.NONE;
        });

        run(5, 2, BEGINNER)
            .andExpect(jsonPath("$.status").value("ABORTED"))
            .andExpect(jsonPath("$.abortReason")
                .value("INFRASTRUCTURE_FAILURE"))
            .andExpect(jsonPath("$.completedDays").value(1))
            .andExpect(jsonPath("$.days.length()").value(2))
            .andExpect(jsonPath("$.days[1].usersAttempted").value(1))
            .andExpect(jsonPath("$.days[1].failedSessions").value(1))
            .andExpect(jsonPath("$.statistics.completedReviews").value(12));
    }

    @ParameterizedTest
    @CsvSource({"0,1", "181,1", "1,101", "11,100", "1,0"})
    void rejectsWorkloadsOutsideTheLimits(int days, int users)
            throws Exception {

        post(body(days, users, BEGINNER)).andExpect(status().isBadRequest());

        assertThat(RECALLFORGE.requests).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"days\":2}",
        "{\"days\":2,\"population\":{\"userCount\":1,\"startUserId\":1,"
            + "\"categories\":[],\"categoriesPerUser\":1}}"
    })
    void rejectsAnInvalidPopulation(String body) throws Exception {

        post(body).andExpect(status().isBadRequest());

        assertThat(RECALLFORGE.requests).isEmpty();
    }

    @Test
    void leavesTheSingleDayEndpointAtRealTime() throws Exception {

        mockMvc.perform(post("/api/simulator/population/run", population(
                2, BEGINNER)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statistics.completedReviews").value(10))
            .andExpect(jsonPath("$.simulations.length()").value(2))
            .andExpect(jsonPath("$.days").doesNotExist());

        assertThat(RECALLFORGE.requests)
            .noneMatch(request -> request.contains("/simulation/time/"));
    }

    /** The requests in this class are all from before these fields. */
    @Test
    void reportsASequentialUnseededExecutionByDefault() throws Exception {

        run(1, 1, BEGINNER)
            .andExpect(jsonPath("$.execution.requestedConcurrency").value(1))
            .andExpect(jsonPath("$.execution.effectiveConcurrency").value(1))
            .andExpect(jsonPath("$.execution.seed").isEmpty());
    }

    @Test
    void reportsNoMoreWorkersThanUsers() throws Exception {

        post(seeded(1, 1, 10, 42))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.execution.requestedConcurrency").value(10))
            .andExpect(
                jsonPath("$.execution.initializationConcurrency").value(4))
            .andExpect(jsonPath("$.execution.effectiveConcurrency").value(4))
            .andExpect(jsonPath("$.execution.seed").value(42));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 101})
    void rejectsConcurrencyOutsideTheLimits(int concurrency)
            throws Exception {

        post(seeded(1, 1, concurrency, 42))
            .andExpect(status().isBadRequest());

        assertThat(RECALLFORGE.requests).isEmpty();
    }

    @Test
    void repeatsASeededExperimentOnFreshUsers() throws Exception {

        String first = learningOf(seeded(3, 1, 1, 42));
        String fresh = learningOf(seeded(3, 101, 1, 42));
        String other = learningOf(seeded(3, 201, 1, 43));

        assertThat(fresh).isEqualTo(first);
        assertThat(other).isNotEqualTo(first);
    }

    /** What the users did and learned, without IDs and durations. */
    private String learningOf(String body) throws Exception {

        String json = post(body)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andReturn().getResponse().getContentAsString();

        return List.of(
                "$.initialization.users[*].user.learnerProfile",
                "$.initialization.users[*].user.categories",
                "$.days[*].completedReviews",
                "$.days[*].averageScore",
                "$.days[*].xpEarned",
                "$.learning.snapshots")
            .stream()
            .map(path -> JsonPath.read(json, path).toString())
            .collect(Collectors.joining("\n"));
    }

    private static String seeded(
            int days, int startUserId, int concurrency, long seed) {
        return """
            {"days":%d,"population":{"userCount":4,"startUserId":%d,
             "categories":["Java","Git"],"categoriesPerUser":2,
             "distribution":{"expert":25,"regular":0,"beginner":0,
                             "typical":75},
             "concurrency":%d,"seed":%d}}
            """.formatted(days, startUserId, concurrency, seed);
    }

    private ResultActions run(int days, int users, String distribution)
            throws Exception {
        return post(body(days, users, distribution))
            .andExpect(status().isOk());
    }

    private ResultActions post(String body) throws Exception {
        return mockMvc.perform(
            post("/api/simulator/population/run-multi-day", body));
    }

    private static org.springframework.test.web.servlet.RequestBuilder post(
            String path, String body) {
        return org.springframework.test.web.servlet.request
            .MockMvcRequestBuilders.post(path)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body);
    }

    private static String body(int days, int users, String distribution) {
        return "{\"days\":%d,\"population\":%s}".formatted(
            days, population(users, distribution));
    }

    private static String population(int users, String distribution) {
        return """
            {"userCount":%d,"startUserId":1,"categories":["Java"],
             "categoriesPerUser":1,"distribution":%s}
            """.formatted(users, distribution);
    }
}
