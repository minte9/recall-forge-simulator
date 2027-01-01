package dev.recallforge.simulator.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

import com.jayway.jsonpath.JsonPath;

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

import dev.recallforge.simulator.support.RecallForgeTimeStub;
import dev.recallforge.simulator.support.RecallForgeTimeStub.Fault;

/** Learning snapshots, from the endpoint to a stubbed RecallForge. */
@SpringBootTest
@AutoConfigureMockMvc
class LearningProgressionIntegrationTests {

    private static final RecallForgeTimeStub RECALLFORGE =
        new RecallForgeTimeStub();

    // Only snapshots ask for the topics.
    private static final String TOPICS = "GET /api/topics";
    private static final String LATEST = "$.learning.comparison.population.latest.";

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
    void takesWeeklySnapshotsOnTheSimulatedDates() throws Exception {

        String json = run(9, 2, "", "\"Java\"")
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.learning.snapshotIntervalDays").value(7))
            .andExpect(jsonPath("$.learning.snapshots.length()").value(3))
            .andExpect(jsonPath("$.learning.snapshots[0].type")
                .value("INITIAL"))
            .andExpect(jsonPath(
                "$.learning.snapshots[0].population.dueTopics").value(200))
            .andExpect(jsonPath("$.learning.snapshots[0].population"
                + ".averageAnswerScore").isEmpty())
            .andExpect(jsonPath("$.learning.snapshots[1].type")
                .value("PERIODIC"))
            .andExpect(jsonPath("$.learning.snapshots[1].day").value(7))
            .andExpect(jsonPath("$.learning.snapshots[2].type")
                .value("FINAL"))
            .andExpect(jsonPath("$.learning.snapshots[2].status")
                .value("COMPLETE"))
            .andExpect(jsonPath("$.learning.snapshotCoverage.coverage")
                .value(1.0))
            // Expert: 100 topics in 5 days. Beginner: the same 5 every day.
            .andExpect(jsonPath("$.learning.comparison.profiles.EXPERT"
                + ".latest.topicCoverage").value(1.0))
            .andExpect(jsonPath("$.learning.comparison.profiles.EXPERT"
                + ".latest.reviewedTopicRetentionRate").value(1.0))
            .andExpect(jsonPath("$.learning.comparison.profiles.BEGINNER"
                + ".latest.overallTopicRetentionRate").value(0.0))
            .andExpect(jsonPath("$.learning.comparison.profiles.BEGINNER"
                + ".latest.observedReviewedTopics").value(5))
            .andExpect(jsonPath("$.learning.comparison.profiles.BEGINNER"
                + ".latest.reviewRepetitionRatio").value(9.0))
            .andExpect(jsonPath("$.learning.comparison.profiles.BEGINNER"
                + ".latest.averageStreakDays").value(9.0))
            .andExpect(jsonPath("$.learning.comparison.population"
                + ".change.xpGained").value(1450))
            .andExpect(jsonPath("$.statistics.xpEarned").value(1450))
            .andReturn().getResponse().getContentAsString();

        LocalDate first = LocalDate.parse(
            JsonPath.read(json, "$.days[0].simulatedDate"));
        assertThat(JsonPath.<List<String>>read(
            json, "$.learning.snapshots[*].simulatedDate"))
            .containsExactly(
                first.minusDays(1).toString(),
                first.plusDays(6).toString(),
                first.plusDays(8).toString());

        assertThat(RECALLFORGE.count(TOPICS)).isEqualTo(6);
        // One per user and day, none for the snapshots.
        assertThat(RECALLFORGE.requests.stream()
            .filter(request -> request.endsWith("/advance-to")))
            .hasSize(18);
    }

    @Test
    void canLeaveOutTheIntermediateSnapshots() throws Exception {

        run(9, 2, "\"snapshotIntervalDays\":0,", "\"Java\"")
            .andExpect(jsonPath("$.learning.scheduledDays.length()").value(2))
            .andExpect(jsonPath("$.learning.snapshots[1].day").value(9));
    }

    @Test
    void countsEachCategoryOnce() throws Exception {

        RECALLFORGE.withTopicsPerUser(3);

        String json = run(3, 2, "", "\"Java\",\"Git\"")
            .andExpect(jsonPath("$.learning.failures").isEmpty())
            .andExpect(jsonPath(LATEST + "totalTopics").value(12))
            .andReturn().getResponse().getContentAsString();

        int xp = JsonPath.read(json, LATEST + "totalXp");
        int sessionXp = JsonPath.read(json, "$.statistics.xpEarned");
        int reviews = JsonPath.read(json, LATEST + "completedReviews");
        assertThat(xp).isEqualTo(sessionXp).isEqualTo(10 * reviews);
    }

    @Test
    void reportsAFailedSnapshotWithoutFailingTheRun() throws Exception {

        int[] reads = {0};
        RECALLFORGE.onRequest(request ->
            // Two initial reads, then the first user's final one.
            request.equals(TOPICS) && ++reads[0] == 3
                ? Fault.SERVER_ERROR : Fault.NONE);

        run(2, 2, "", "\"Java\"")
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.statistics.failedSessions").value(0))
            .andExpect(jsonPath("$.learning.failures.length()").value(1))
            .andExpect(jsonPath("$.learning.failures[0].reason")
                .value("HTTP 500"))
            .andExpect(jsonPath("$.learning.snapshots[1].status")
                .value("PARTIAL"))
            .andExpect(jsonPath(
                "$.learning.comparison.population.matchedUsers").value(1));
    }

    /** RecallForge has the review, but the simulator never saw it. */
    @Test
    void withholdsReviewedRetentionAfterALostAnswer() throws Exception {

        RECALLFORGE.failOnce("/api/reviews/answer", Fault.LOST_RESPONSE);

        run(2, 1, "", "\"Java\"", 100)
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.statistics.failedSessions").value(1))
            .andExpect(jsonPath(LATEST + "usersWithIncompleteHistory")
                .value(1))
            .andExpect(jsonPath(LATEST + "reviewedTopicRetentionRate")
                .isEmpty())
            .andExpect(jsonPath(LATEST + "observedReviewedTopics").value(20))
            .andExpect(jsonPath(LATEST + "retainedTopics").value(21))
            .andExpect(jsonPath(LATEST + "overallTopicRetentionRate")
                .value(0.21));
    }

    /** The clock is back at real time without RecallForge noticing. */
    @Test
    void stopsWhenTheClockIsResetDuringASnapshot() throws Exception {

        RECALLFORGE.withTopicsPerUser(1);
        int[] reads = {0};
        RECALLFORGE.onRequest(request -> {
            if (request.equals(TOPICS) && ++reads[0] == 2) {
                RECALLFORGE.setOffset(
                    "virtual-user-0001", Duration.ZERO);
            }
            return Fault.NONE;
        });

        run(2, 1, "", "\"Java\"", 100)
            .andExpect(jsonPath("$.status").value("ABORTED"))
            .andExpect(jsonPath("$.abortReason").value("CLOCK_INCONSISTENT"))
            .andExpect(jsonPath("$.learning.comparison").isEmpty())
            .andExpect(jsonPath("$.learning.snapshots[1].population"
                + ".totalTopics").isEmpty())
            .andExpect(jsonPath("$.learning.failures.length()").value(1));
    }

    @Test
    void keepsEarlierSnapshotsOfAnAbortedRun() throws Exception {

        int[] reads = {0};
        RECALLFORGE.onRequest(request -> {
            if (request.equals(TOPICS)) {
                reads[0]++;
            }
            // Down after the first user's snapshot on day two, when all
            // sessions of that day have ended.
            return reads[0] >= 5 && !request.equals(TOPICS)
                && !request.startsWith("GET /api/simulation/time")
                && !request.equals("POST /logout")
                ? Fault.SERVER_ERROR : Fault.NONE;
        });

        run(3, 2, "\"snapshotIntervalDays\":1,", "\"Java\"")
            .andExpect(jsonPath("$.status").value("ABORTED"))
            .andExpect(jsonPath("$.completedDays").value(2))
            .andExpect(jsonPath("$.learning.snapshots.length()").value(4))
            .andExpect(jsonPath("$.learning.snapshots[2].status")
                .value("PARTIAL"))
            .andExpect(jsonPath("$.learning.snapshots[3].status")
                .value("INTERRUPTED"))
            .andExpect(jsonPath("$.learning.comparison.latestDay").value(2))
            .andExpect(jsonPath("$.learning.comparison.latestIsFinal")
                .value(false))
            .andExpect(jsonPath("$.learning.snapshotCoverage.notReached")
                .value(2));
    }

    private ResultActions run(
            int days, int users, String options, String categories)
            throws Exception {
        return run(days, users, options, categories, 50);
    }

    /** The other users are beginners. */
    private ResultActions run(
            int days, int users, String options, String categories,
            int expertPercentage) throws Exception {

        return mockMvc.perform(
                post("/api/simulator/population/run-multi-day")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"days":%d,%s"population":{"userCount":%d,
                         "startUserId":1,"categories":[%s],
                         "categoriesPerUser":%d,"distribution":
                         {"expert":%d,"regular":0,"beginner":%d,"typical":0}}}
                        """.formatted(days, options, users, categories,
                            categories.split(",").length, expertPercentage,
                            100 - expertPercentage)))
            .andExpect(status().isOk());
    }
}
