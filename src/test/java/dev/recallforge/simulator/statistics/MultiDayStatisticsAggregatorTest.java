package dev.recallforge.simulator.statistics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.model.AnswerStrategy;
import dev.recallforge.simulator.model.SimulationStatus;

class MultiDayStatisticsAggregatorTest {

    private static final LocalDate DATE = LocalDate.of(2027, 1, 1);

    private final MultiDayStatisticsAggregator aggregator =
        new MultiDayStatisticsAggregator();

    @Test
    void summarizesOneDay() {

        var day = aggregator.aggregateDay(3, DATE, List.of(
            session(SimulationStatus.COMPLETED, 3, 1.0, 30),
            session(SimulationStatus.DAILY_LIMIT_REACHED, 1, 0.2, 5),
            session(SimulationStatus.NO_REVIEWS_DUE, 0, 0, 0),
            session(SimulationStatus.FAILED, 0, 0, 0)
        ), 1, 2, 250);

        assertThat(day.day()).isEqualTo(3);
        assertThat(day.simulatedDate()).isEqualTo(DATE);
        assertThat(day.clocksMissingAfterSession()).isEqualTo(2);
        assertThat(day.usersAttempted()).isEqualTo(4);
        assertThat(day.successfulSessions()).isEqualTo(3);
        assertThat(day.failedSessions()).isEqualTo(1);
        assertThat(day.completedReviews()).isEqualTo(4);
        assertThat(day.usersWithNoDueReviews()).isEqualTo(1);
        assertThat(day.averageScore()).isCloseTo(0.8, within(1e-9));
        assertThat(day.xpEarned()).isEqualTo(35);
        assertThat(day.clockRecoveries()).isEqualTo(1);
        assertThat(day.durationMs()).isEqualTo(250);
        assertThat(day.statusCounts())
            .containsEntry(SimulationStatus.DAILY_LIMIT_REACHED, 1L)
            .containsEntry(SimulationStatus.PRACTICE_REQUIRED, 0L);
    }

    @Test
    void doesNotCountAQueueThatRanOutDuringTheSession() {

        var day = aggregator.aggregateDay(1, DATE, List.of(
            session(SimulationStatus.NO_REVIEWS_DUE, 2, 0.8, 20)), 0, 0, 1);

        assertThat(day.usersWithNoDueReviews()).isZero();
    }

    @Test
    void weighsTheTotalAverageByReviews() {

        var busy = aggregator.aggregateDay(1, DATE, List.of(
            session(SimulationStatus.COMPLETED, 9, 1.0, 90)), 1, 0, 10);
        var quiet = aggregator.aggregateDay(2, DATE.plusDays(1), List.of(
            session(SimulationStatus.COMPLETED, 1, 0.0, 1),
            session(SimulationStatus.NO_REVIEWS_DUE, 0, 0, 0)), 0, 0, 10);

        var total = aggregator.aggregate(List.of(busy, quiet), 500);

        assertThat(total.sessionsAttempted()).isEqualTo(3);
        assertThat(total.successfulSessions()).isEqualTo(3);
        assertThat(total.failedSessions()).isZero();
        assertThat(total.completedReviews()).isEqualTo(10);
        assertThat(total.sessionsWithNoDueReviews()).isEqualTo(1);
        assertThat(total.averageScore()).isCloseTo(0.9, within(1e-9));
        assertThat(total.xpEarned()).isEqualTo(91);
        assertThat(total.clockRecoveries()).isEqualTo(1);
        assertThat(total.durationMs()).isEqualTo(500);
    }

    @Test
    void reportsZerosWithoutAnyDay() {

        var total = aggregator.aggregate(List.of(), 0);

        assertThat(total.averageScore()).isZero();
        assertThat(total.sessionsAttempted()).isZero();
    }

    private static SimulationResult session(
            SimulationStatus status, int reviews, double score, int xp) {
        return new SimulationResult("", "Java", AnswerStrategy.GOOD,
            10, reviews, 0, 0, score, xp, 1, status, "", List.of());
    }
}
