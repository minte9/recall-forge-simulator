package dev.recallforge.simulator.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import dev.recallforge.simulator.dto.ExecutionInfo;
import dev.recallforge.simulator.dto.PopulationRequest;
import dev.recallforge.simulator.dto.PopulationSimulationResult;
import dev.recallforge.simulator.dto.UserInitializationResult;
import dev.recallforge.simulator.engine.PopulationSimulationEngine;
import dev.recallforge.simulator.service.VirtualUserGuard;
import dev.recallforge.simulator.support.RecallForgeTimeStub;
import dev.recallforge.simulator.support.RecallForgeTimeStub.Fault;

/** Single-day populations with several users at the same time. */
@SpringBootTest
@AutoConfigureMockMvc
@Timeout(60)
class ConcurrentPopulationIntegrationTests {

    private static final RecallForgeTimeStub RECALLFORGE =
        new RecallForgeTimeStub();

    private static final String IMPORT =
        "POST /api/starter-packs/Java/import";
    private static final String QUEUE = "GET /api/reviews/queue/today";
    private static final String ANSWER = "POST /api/reviews/answer";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PopulationSimulationEngine engine;

    @Autowired
    private VirtualUserGuard guard;

    @DynamicPropertySource
    static void recallForgeProperties(DynamicPropertyRegistry registry) {
        registry.add("recallforge.base-url", RECALLFORGE::baseUrl);
        registry.add("recallforge.simulation-secret",
            () -> RecallForgeTimeStub.SECRET);
        registry.add("recallforge.time-zone", () -> "UTC");
    }

    @BeforeEach
    void resetStub() {
        RECALLFORGE.reset();
    }

    @AfterAll
    static void stopStub() {
        RECALLFORGE.stop();
    }

    /** In both phases, each user's first request waits for the others. */
    @Test
    void usersRunAtTheSameTimeInBothPhases() throws Exception {

        var barrier = new CyclicBarrier(4);
        Set<String> met = ConcurrentHashMap.newKeySet();

        RECALLFORGE.onUserRequest((user, request) ->
            (request.equals(IMPORT) || request.equals(ANSWER))
                    && met.add(user + request)
                ? meet(barrier) : Fault.NONE);

        run(4, 4)
            .andExpect(jsonPath("$.statistics.completedSessions").value(4))
            .andExpect(jsonPath("$.execution.requestedConcurrency").value(4))
            .andExpect(
                jsonPath("$.execution.initializationConcurrency").value(4))
            .andExpect(jsonPath("$.execution.effectiveConcurrency").value(4))
            .andExpect(jsonPath("$.simulations[0].user.virtualUserId")
                .value("virtual-user-0001"))
            .andExpect(jsonPath("$.simulations[3].user.virtualUserId")
                .value("virtual-user-0004"));

        assertThat(met).hasSize(8);
    }

    @Test
    void neverSendsMoreRequestsAtOnceThanTheConcurrency() {

        var active = new AtomicInteger();
        var peak = new AtomicInteger();

        // Counted until just before the response, so never too high.
        RECALLFORGE.onRequest(request -> {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            sleep(2);
            active.decrementAndGet();
            return Fault.NONE;
        });

        simulate(12, 3, 42L);

        assertThat(peak.get()).isBetween(2, 3);
    }

    @Test
    void initializesEveryoneBeforeTheFirstSession() {

        // The last user is the slowest to initialize.
        RECALLFORGE.onUserRequest((user, request) -> {
            if (user.equals("virtual-user-0006") && request.equals(IMPORT)) {
                sleep(300);
            }
            return Fault.NONE;
        });

        simulate(6, 3, 42L);

        assertThat(RECALLFORGE.requests.indexOf(QUEUE))
            .isGreaterThan(RECALLFORGE.requests.lastIndexOf(IMPORT));
    }

    /**
     * Also shows that sessions stay apart: the requests made with each
     * user's cookie are the same, in the same order.
     */
    @Test
    void aSeedGivesTheSameWorkloadAtEveryConcurrency() {

        var sequential = simulate(12, 1, 42L);
        var expectedRequests = requestsByUser(12);

        assertThat(sequential.statistics().completedReviews()).isPositive();

        for (int concurrency : List.of(4, 12)) {

            RECALLFORGE.reset();
            var concurrent = simulate(12, concurrency, 42L);

            assertThat(workload(concurrent)).isEqualTo(workload(sequential));
            assertThat(requestsByUser(12)).isEqualTo(expectedRequests);
            assertThat(concurrent.execution()).isEqualTo(
                new ExecutionInfo(concurrency, concurrency, concurrency, 42L));
        }

        assertThat(RECALLFORGE.openSessions()).isZero();
    }

    @Test
    void aFailedInitializationOnlyExcludesItsUser() throws Exception {

        RECALLFORGE.onUserRequest((user, request) ->
            user.equals("virtual-user-0002") && request.equals(IMPORT)
                ? Fault.SERVER_ERROR : Fault.NONE);

        run(4, 4)
            .andExpect(jsonPath("$.initialization.failedUsers").value(1))
            .andExpect(jsonPath("$.initialization.users[1].status")
                .value("FAILED"))
            .andExpect(jsonPath("$.statistics.completedSessions").value(3))
            .andExpect(
                jsonPath("$.execution.initializationConcurrency").value(4))
            .andExpect(
                jsonPath("$.execution.effectiveConcurrency").value(3));
    }

    /** The user's second answer is saved, but its response is lost. */
    @Test
    void aFailedSessionKeepsItsReviewsAndThoseOfOthers() throws Exception {

        var answers = new AtomicInteger();

        RECALLFORGE.onUserRequest((user, request) ->
            user.equals("virtual-user-0003") && request.equals(ANSWER)
                    && answers.incrementAndGet() == 2
                ? Fault.LOST_RESPONSE : Fault.NONE);

        run(4, 4)
            .andExpect(jsonPath("$.statistics.failedSessions").value(1))
            .andExpect(jsonPath("$.statistics.completedSessions").value(3))
            .andExpect(jsonPath("$.simulations[2].simulation.status")
                .value("FAILED"))
            .andExpect(
                jsonPath("$.simulations[2].simulation.completedReviews")
                    .value(1));

        // Not sent again.
        assertThat(answers).hasValue(2);
        assertThat(RECALLFORGE.openSessions()).isZero();
        guard.reserve("virtual-user-0003").close();
    }

    @Test
    void reportsNoReviewCapacityWhenNobodyIsInitialized() throws Exception {

        RECALLFORGE.onRequest(request -> request.equals(IMPORT)
            ? Fault.SERVER_ERROR : Fault.NONE);

        run(3, 2)
            .andExpect(
                jsonPath("$.execution.initializationConcurrency").value(2))
            .andExpect(
                jsonPath("$.execution.effectiveConcurrency").value(0));
    }

    /** Only BEGINNER users, with 5 reviews each. */
    private ResultActions run(int users, int concurrency) throws Exception {

        return mockMvc.perform(post("/api/simulator/population/run")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"userCount":%d,"startUserId":1,"categories":["Java"],
                     "categoriesPerUser":1,"concurrency":%d,
                     "distribution":{"expert":0,"regular":0,
                                     "beginner":100,"typical":0}}
                    """.formatted(users, concurrency)))
            .andExpect(status().isOk());
    }

    private PopulationSimulationResult simulate(
            int users, int concurrency, Long seed) {

        return engine.run(new PopulationRequest(
            users, 1, List.of("Java", "Git"), 1, null, concurrency, seed));
    }

    private static Map<String, List<String>> requestsByUser(int users) {

        Map<String, List<String>> requests = new HashMap<>();

        for (int i = 1; i <= users; i++) {
            String id = "virtual-user-%04d".formatted(i);
            requests.put(id, RECALLFORGE.requestsOf(id));
        }

        return requests;
    }

    /** Everything in order, except durations and dates. */
    private static List<Object> workload(PopulationSimulationResult result) {

        List<Object> workload = new ArrayList<>(
            result.initialization().users().stream()
                .map(UserInitializationResult::user).toList());

        for (var user : result.simulations()) {

            var session = user.simulation();

            workload.add(List.of(
                user.user(), session.category(), session.status(),
                session.dueBefore(), session.dueAfter(),
                session.averageScore(), session.xpEarned()));

            session.reviews().forEach(review -> workload.add(List.of(
                review.topicId(), review.simulatedAnswer(),
                review.actualScore())));
        }

        return workload;
    }

    private static Fault meet(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
            return Fault.NONE;
        } catch (Exception e) {
            return Fault.SERVER_ERROR;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
