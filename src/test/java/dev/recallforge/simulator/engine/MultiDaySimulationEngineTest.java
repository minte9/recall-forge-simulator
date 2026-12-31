package dev.recallforge.simulator.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import dev.recallforge.simulator.dto.*;
import dev.recallforge.simulator.generator.PopulationGenerator;
import dev.recallforge.simulator.model.*;
import dev.recallforge.simulator.service.LearningSnapshotService;
import dev.recallforge.simulator.service.PopulationInitializationService;
import dev.recallforge.simulator.service.SimulationCalendar;
import dev.recallforge.simulator.service.SimulationClockService;
import dev.recallforge.simulator.service.SimulationClockService.Advancement;
import dev.recallforge.simulator.statistics.LearningStatisticsAggregator;
import dev.recallforge.simulator.statistics.MultiDayStatisticsAggregator;

/** Scheduling only: which user advances to what time, in what order. */
class MultiDaySimulationEngineTest {

    private static final VirtualUserProfile A = user("virtual-user-0001");
    private static final VirtualUserProfile B = user("virtual-user-0002");

    private final PopulationGenerator generator =
        mock(PopulationGenerator.class);
    private final PopulationInitializationService initialization =
        mock(PopulationInitializationService.class);
    private final PopulationSimulationEngine sessions =
        mock(PopulationSimulationEngine.class);
    private final SimulationClockService clocks =
        mock(SimulationClockService.class);

    private final MultiDaySimulationEngine engine =
        new MultiDaySimulationEngine(
            generator, initialization, sessions, clocks,
            new SimulationCalendar("Europe/Bucharest", "09:00"),
            new MultiDayStatisticsAggregator(),
            mock(LearningSnapshotService.class),
            new LearningStatisticsAggregator());

    @BeforeEach
    void setUp() {
        when(generator.generate(any())).thenReturn(List.of(A, B));
        when(initialization.initialize(any())).thenReturn(
            new PopulationInitializationResult(2, 2, 0, 1, List.of(
                initialized(A), initialized(B))));
        when(clocks.advanceTo(any(), any())).thenAnswer(call ->
            new Advancement(call.getArgument(0), false));
        when(sessions.simulateUser(any())).thenAnswer(call ->
            new UserSimulationResult(call.getArgument(0), session()));
    }

    @Test
    void runsAllUsersOfADayBeforeTheNextDay() {

        openAt(A, LocalDate.of(2027, 1, 1));
        openAt(B, LocalDate.of(2027, 1, 1));

        engine.run(request(2));

        InOrder order = inOrder(generator, initialization, clocks, sessions);
        order.verify(generator).generate(any());
        order.verify(initialization).initialize(List.of(A, B));

        for (String start : List.of(
                "2027-01-02T07:00:00Z", "2027-01-03T07:00:00Z")) {
            for (VirtualUserProfile user : List.of(A, B)) {
                order.verify(clocks).advanceTo(
                    argThat(clock -> clock.virtualUserId()
                        .equals(user.virtualUserId())),
                    eq(Instant.parse(start)));
                order.verify(sessions).simulateUser(user);
                order.verify(clocks).verifyAfterSession(any());
            }
        }

        verifyNoMoreInteractions(generator, initialization, sessions);
    }

    @Test
    void keepsTheLocalSessionTimeAcrossDaylightSaving() {

        openAt(A, LocalDate.of(2027, 3, 26));
        openAt(B, LocalDate.of(2027, 3, 26));

        var result = engine.run(request(2));

        verify(clocks, times(2)).advanceTo(
            any(), eq(Instant.parse("2027-03-27T07:00:00Z")));
        verify(clocks, times(2)).advanceTo(
            any(), eq(Instant.parse("2027-03-28T06:00:00Z")));
        assertThat(result.days())
            .extracting(DailyStatistics::simulatedDate)
            .containsExactly(
                LocalDate.of(2027, 3, 27), LocalDate.of(2027, 3, 28));
    }

    /** Midnight may pass while the users are being initialized. */
    @Test
    void startsAllUsersOnTheDayAfterTheLatestDate() {

        openAt(A, LocalDate.of(2027, 1, 1));
        openAt(B, LocalDate.of(2027, 1, 2));

        engine.run(request(1));

        verify(clocks, times(2)).advanceTo(
            any(), eq(Instant.parse("2027-01-03T07:00:00Z")));
    }

    private void openAt(VirtualUserProfile user, LocalDate date) {
        when(clocks.open(user.virtualUserId())).thenReturn(Optional.of(
            new UserClock(user.virtualUserId(), Duration.ZERO, date)));
    }

    private static MultiDayPopulationRequest request(int days) {
        return new MultiDayPopulationRequest(days, new PopulationRequest(
            2, 1, List.of("Java"), 1, null), null);
    }

    private static VirtualUserProfile user(String id) {
        return new VirtualUserProfile(
            id, LearnerProfile.REGULAR, List.of("Java"));
    }

    private static UserInitializationResult initialized(
            VirtualUserProfile user) {
        return new UserInitializationResult(
            user, InitializationStatus.COMPLETED, 1, "");
    }

    private static SimulationResult session() {
        return new SimulationResult("", "Java", AnswerStrategy.GOOD,
            10, 10, 20, 10, 0.8, 100, 1,
            SimulationStatus.COMPLETED, "", List.of());
    }
}
