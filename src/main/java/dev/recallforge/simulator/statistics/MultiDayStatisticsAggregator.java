package dev.recallforge.simulator.statistics;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import dev.recallforge.simulator.dto.DailyStatistics;
import dev.recallforge.simulator.dto.MultiDayStatistics;
import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.model.SimulationStatus;

/** Average scores are per review, so busier users and days weigh more. */
@Component
public class MultiDayStatisticsAggregator {

    public DailyStatistics aggregateDay(
            int day,
            LocalDate simulatedDate,
            List<SimulationResult> sessions,
            int clockRecoveries,
            int clocksMissingAfterSession,
            long durationMs) {

        Map<SimulationStatus, Long> statusCounts =
            new EnumMap<>(SimulationStatus.class);

        for (SimulationStatus status : SimulationStatus.values()) {
            statusCounts.put(status, 0L);
        }

        long completedReviews = 0;
        double scoreSum = 0;
        long xpEarned = 0;
        int withNoDueReviews = 0;

        for (SimulationResult session : sessions) {

            statusCounts.merge(session.status(), 1L, Long::sum);

            completedReviews += session.completedReviews();
            scoreSum +=
                session.averageScore() * session.completedReviews();
            xpEarned += session.xpEarned();

            if (session.status() == SimulationStatus.NO_REVIEWS_DUE
                    && session.completedReviews() == 0) {
                withNoDueReviews++;
            }
        }

        int failedSessions =
            statusCounts.get(SimulationStatus.FAILED).intValue();

        return new DailyStatistics(
            day,
            simulatedDate,
            sessions.size(),
            sessions.size() - failedSessions,
            failedSessions,
            completedReviews,
            withNoDueReviews,
            average(scoreSum, completedReviews),
            xpEarned,
            clockRecoveries,
            clocksMissingAfterSession,
            durationMs,
            statusCounts
        );
    }

    public MultiDayStatistics aggregate(
            List<DailyStatistics> days,
            long durationMs) {

        int attempted = 0;
        int successful = 0;
        int failed = 0;
        long completedReviews = 0;
        int withNoDueReviews = 0;
        double scoreSum = 0;
        long xpEarned = 0;
        int clockRecoveries = 0;

        for (DailyStatistics day : days) {

            attempted += day.usersAttempted();
            successful += day.successfulSessions();
            failed += day.failedSessions();
            completedReviews += day.completedReviews();
            withNoDueReviews += day.usersWithNoDueReviews();
            scoreSum += day.averageScore() * day.completedReviews();
            xpEarned += day.xpEarned();
            clockRecoveries += day.clockRecoveries();
        }

        return new MultiDayStatistics(
            attempted,
            successful,
            failed,
            completedReviews,
            withNoDueReviews,
            average(scoreSum, completedReviews),
            xpEarned,
            clockRecoveries,
            durationMs
        );
    }

    private double average(double sum, long count) {
        return count > 0 ? sum / count : 0.0;
    }
}
