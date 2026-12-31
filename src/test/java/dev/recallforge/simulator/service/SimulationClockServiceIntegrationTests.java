package dev.recallforge.simulator.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.dto.SimulationTimeResponse;
import dev.recallforge.simulator.model.AbortReason;
import dev.recallforge.simulator.model.UserClock;
import dev.recallforge.simulator.support.RecallForgeTimeStub;
import dev.recallforge.simulator.support.RecallForgeTimeStub.Fault;

/** The clock service and the real client against a stubbed RecallForge. */
class SimulationClockServiceIntegrationTests {

    private static final String USER = "virtual-user-0001";
    private static final String OTHER = "virtual-user-0002";
    private static final String ADVANCE =
        "POST /api/simulation/time/" + USER + "/advance-to";

    private final Instant target =
        Instant.now().plus(1, ChronoUnit.DAYS);

    private RecallForgeTimeStub recallForge;
    private RecallForgeClient client;
    private SimulationClockService clocks;

    @BeforeEach
    void start() {
        recallForge = new RecallForgeTimeStub();
        recallForge.createUser(USER);
        recallForge.createUser(OTHER);
        client = new RecallForgeClient(
            recallForge.baseUrl(), RecallForgeTimeStub.SECRET);
        clocks = service("UTC");
    }

    @AfterEach
    void stop() {
        recallForge.stop();
    }

    @Test
    void advancesOneUserWithoutMovingAnother() {

        UserClock clock = open();
        clocks.open(OTHER);

        var advancement = clocks.advanceTo(clock, target);

        assertThat(advancement.recovered()).isFalse();
        assertThat(advancement.clock().offset())
            .isCloseTo(Duration.ofDays(1), Duration.ofSeconds(30));
        assertThat(recallForge.offsetOf(OTHER)).isZero();
        clocks.verifyAfterSession(advancement.clock());
    }

    @Test
    void doesNotAdvanceAClockAlreadyAtTheTarget() {

        UserClock clock = clocks.advanceTo(open(), target).clock();

        clocks.advanceTo(clock, target);

        assertThat(recallForge.count(ADVANCE)).isEqualTo(1);
    }

    @Test
    void treatsAUserWithAnAdvancedClockAsNotFresh() {

        recallForge.setOffset(USER, Duration.ofDays(3));

        assertThat(clocks.open(USER)).isEmpty();
    }

    @Test
    void acceptsAnAdvanceWhoseResponseWasLost() {

        UserClock clock = open();
        recallForge.failOnce("/advance-to", Fault.LOST_RESPONSE);

        UserClock advanced = clocks.advanceTo(clock, target).clock();

        assertThat(advanced.offset())
            .isEqualTo(recallForge.offsetOf(USER));
        assertThat(recallForge.count(ADVANCE)).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(names = {"LOST_REQUEST", "SERVER_ERROR"})
    void retriesAnAdvanceThatDidNotHappen(Fault fault) {

        UserClock clock = open();
        recallForge.failOnce("/advance-to", fault);

        UserClock advanced = clocks.advanceTo(clock, target).clock();

        assertThat(advanced.offset())
            .isEqualTo(recallForge.offsetOf(USER))
            .isGreaterThan(Duration.ofHours(23));
        assertThat(recallForge.count(ADVANCE)).isEqualTo(2);
    }

    @Test
    void givesUpWhenAdvancingKeepsFailing() {

        UserClock clock = open();
        recallForge.onRequest(request -> request.equals(ADVANCE)
            ? Fault.SERVER_ERROR : Fault.NONE);

        assertAborts(AbortReason.INFRASTRUCTURE_FAILURE,
            () -> clocks.advanceTo(clock, target));
        assertThat(recallForge.count(ADVANCE)).isEqualTo(2);
    }

    @Test
    void stopsAtAConflictThatLeavesTheClockShortOfTheTarget() {

        UserClock clock = open();
        recallForge.failOnce("/advance-to", Fault.CONFLICT);

        assertAborts(AbortReason.CLOCK_INCONSISTENT,
            () -> clocks.advanceTo(clock, target));
        assertThat(recallForge.count(ADVANCE)).isEqualTo(1);
    }

    /** A timed-out advance that arrives late makes the retry a conflict. */
    @Test
    void acceptsAConflictWhenTheClockReachedTheTarget() {

        var client = mock(RecallForgeClient.class);
        var before = response(Duration.ZERO);
        var reached = response(Duration.between(Instant.now(), target));

        when(client.getTime(USER))
            .thenReturn(before, before, reached);
        when(client.advanceTimeTo(anyString(), any()))
            .thenThrow(new ResourceAccessException(
                "timeout", new HttpTimeoutException("timeout")))
            .thenThrow(HttpClientErrorException.create(
                org.springframework.http.HttpStatus.CONFLICT,
                "", null, null, null));

        var service = new SimulationClockService(
            client, new SimulationCalendar("UTC", "09:00"));

        var advancement = service.advanceTo(
            new UserClock(USER, Duration.ZERO, null), target);

        assertThat(advancement.clock().offset())
            .isEqualTo(reached.offset());
        verify(client, times(2)).advanceTimeTo(USER, target);
    }

    @Test
    void restoresAClockThatWasSilentlyReset() {

        UserClock clock = clocks.advanceTo(open(), target).clock();
        recallForge.loseClocks();

        var advancement = clocks.advanceTo(
            clock, target.plus(1, ChronoUnit.DAYS));

        assertThat(advancement.recovered()).isTrue();
        assertThat(recallForge.offsetOf(USER))
            .isGreaterThan(Duration.ofHours(47));
    }

    @Test
    void refusesASessionAfterWhichTheClockIsBackAtRealTime() {

        UserClock clock = clocks.advanceTo(open(), target).clock();
        recallForge.loseClocks();

        assertAborts(AbortReason.CLOCK_INCONSISTENT,
            () -> clocks.verifyAfterSession(clock));
    }

    @Test
    void refusesAClockAdvancedByAnotherClient() {

        UserClock clock = clocks.advanceTo(open(), target).clock();

        client.advanceTimeBy(USER, Duration.ofHours(5));

        assertAborts(AbortReason.CLOCK_INCONSISTENT,
            () -> clocks.verifyAfterSession(clock));
        assertAborts(AbortReason.CLOCK_INCONSISTENT,
            () -> clocks.advanceTo(
                clock, target.plus(1, ChronoUnit.DAYS)));
    }

    @Test
    void refusesARecallForgeInAnotherTimezone() {

        recallForge.inZone("Asia/Tokyo");

        assertAborts(AbortReason.CLOCK_INCONSISTENT,
            () -> clocks.open(USER));
        assertThat(service("Asia/Tokyo").open(USER)).isPresent();
    }

    @Test
    void reportsARejectedSecretWithoutRevealingIt() {

        clocks = new SimulationClockService(
            new RecallForgeClient(recallForge.baseUrl(), "wrong-secret"),
            new SimulationCalendar("UTC", "09:00"));

        assertThatThrownBy(() -> clocks.open(USER))
            .isInstanceOf(SimulationAbortedException.class)
            .hasMessageContaining("HTTP 401")
            .hasMessageNotContaining("wrong-secret");
    }

    @Test
    void reportsAnUnreachableRecallForge() {

        recallForge.stop();

        assertAborts(AbortReason.INFRASTRUCTURE_FAILURE,
            () -> clocks.open(USER));
    }

    @Test
    void advancesByAnExactDuration() {

        SimulationTimeResponse time =
            client.advanceTimeBy(USER, Duration.ofDays(1));

        assertThat(time.offset()).isEqualTo(Duration.ofDays(1));
        assertThat(time.simulatedTime()).isCloseTo(
            time.realTime().plusDays(1), within(1, ChronoUnit.SECONDS));
    }

    private UserClock open() {
        return clocks.open(USER).orElseThrow();
    }

    private SimulationClockService service(String zone) {
        return new SimulationClockService(
            client, new SimulationCalendar(zone, "09:00"));
    }

    private SimulationTimeResponse response(Duration offset) {
        var realTime = Instant.now().atOffset(ZoneOffset.UTC);
        return new SimulationTimeResponse(
            USER, realTime, realTime.plus(offset), offset);
    }

    private void assertAborts(AbortReason reason, Runnable action) {
        var exception = catchThrowableOfType(
            SimulationAbortedException.class, action::run);
        assertThat(exception).isNotNull();
        assertThat(exception.getReason()).isEqualTo(reason);
    }
}
