package dev.recallforge.simulator.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import dev.recallforge.simulator.service.VirtualUserGuard;
import dev.recallforge.simulator.support.RecallForgeTimeStub;
import dev.recallforge.simulator.support.RecallForgeTimeStub.Fault;

/** Endpoints that would use a virtual user who is already in use. */
@SpringBootTest
@AutoConfigureMockMvc
class VirtualUserConflictIntegrationTests {

    private static final RecallForgeTimeStub RECALLFORGE =
        new RecallForgeTimeStub();

    private static final String USER = "virtual-user-0001";

    private static final String POPULATION = """
        {"userCount":2,"startUserId":1,"categories":["Java"],
         "categoriesPerUser":1}""";

    @Autowired
    private MockMvc mockMvc;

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

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "test/virtual-user-0001        | {}",
        "initialize/virtual-user-0001  | {\"categories\":[\"Java\"]}",
        "test-review/virtual-user-0001 | {}",
        "run/virtual-user-0001         | {\"category\":\"Java\","
            + "\"reviewCount\":1,\"answerStrategy\":\"GOOD\"}"
    })
    void refusesABusyUserAndFreesThemAfterwards(String path, String body)
            throws Exception {

        // /run and /test-review need a user with topics.
        call("initialize/" + USER, "{\"categories\":[\"Java\"]}", 200);
        RECALLFORGE.requests.clear();

        try (var reservation = guard.reserve(USER)) {
            call(path, body, 409);
            assertThat(RECALLFORGE.requests).isEmpty();
        }

        call(path, body, 200);
        guard.reserve(USER).close();
    }

    @Test
    void refusesAPopulationWithABusyUser() throws Exception {

        try (var reservation = guard.reserve("virtual-user-0002")) {

            call("population/run", POPULATION, 409);
            call("population/run-multi-day", multiDay(), 409);

            assertThat(RECALLFORGE.requests).isEmpty();
        }

        // Neither the other user nor the population guard is left behind.
        call("population/run", POPULATION, 200);
    }

    /** Stopped inside the first user's session, the second one is waiting. */
    @Test
    void refusesEveryUserOfARunningPopulation() throws Exception {

        var sessionStarted = new CountDownLatch(1);
        var finishSession = new CountDownLatch(1);

        RECALLFORGE.onRequest(request -> {
            if (request.equals("POST /api/reviews/answer")) {
                sessionStarted.countDown();
                await(finishSession);
            }
            return Fault.NONE;
        });

        var population = CompletableFuture.runAsync(() -> {
            try {
                call("population/run-multi-day", multiDay(), 200);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });

        try {
            await(sessionStarted);
            call("test/virtual-user-0001", "{}", 409);
            call("test/virtual-user-0002", "{}", 409);
        } finally {
            finishSession.countDown();
        }

        population.get(20, TimeUnit.SECONDS);

        call("test/virtual-user-0001", "{}", 200);
        call("test/virtual-user-0002", "{}", 200);
    }

    private static String multiDay() {
        return "{\"days\":1,\"population\":" + POPULATION + "}";
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Nothing happened in time");
            }
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private void call(String path, String body, int expectedStatus)
            throws Exception {

        mockMvc.perform(post("/api/simulator/" + path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().is(expectedStatus));
    }
}
