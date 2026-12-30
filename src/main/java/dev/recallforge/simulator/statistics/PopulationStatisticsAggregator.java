package dev.recallforge.simulator.statistics;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import dev.recallforge.simulator.dto.LearnerProfileStatistics;
import dev.recallforge.simulator.dto.PopulationInitializationResult;
import dev.recallforge.simulator.dto.PopulationStatistics;
import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.dto.UserSimulationResult;

import dev.recallforge.simulator.model.LearnerProfile;
import dev.recallforge.simulator.model.SimulationStatus;

@Component
public class PopulationStatisticsAggregator {

    public PopulationStatistics aggregate(
            PopulationInitializationResult initialization,
            List<UserSimulationResult> simulations,
            long simulationDurationMs) {

        int simulatedUsers = simulations.size();

        Map<SimulationStatus, Long> statusCounts =
            calculateStatusCounts(simulations);

        int completedSessions = statusCounts
            .get(SimulationStatus.COMPLETED)
            .intValue();

        int failedSessions = statusCounts
            .get(SimulationStatus.FAILED)
            .intValue();

        int stoppedSessions =
            simulatedUsers
                - completedSessions
                - failedSessions;

        long requestedReviews =
            countRequestedReviews(simulations);

        long completedReviews =
            countCompletedReviews(simulations);

        double averageScore =
            calculateAverageScore(simulations);

        long xpEarned =
            calculateXp(simulations);

        double averageSessionDurationMs =
            calculateAverageDuration(simulations);

        long maxSessionDurationMs = simulations.stream()
            .map(UserSimulationResult::simulation)
            .mapToLong(SimulationResult::durationMs)
            .max()
            .orElse(0);

        double reviewsPerSecond = simulationDurationMs > 0
            ? completedReviews * 1000.0 / simulationDurationMs
            : 0.0;

        return new PopulationStatistics(

            initialization.requestedUsers(),
            initialization.initializedUsers(),
            initialization.failedUsers(),

            simulatedUsers,
            completedSessions,
            failedSessions,
            stoppedSessions,

            requestedReviews,
            completedReviews,

            ratio(
                initialization.initializedUsers(),
                initialization.requestedUsers()
            ),

            ratio(completedSessions, simulatedUsers),

            ratio(completedReviews, requestedReviews),

            averageScore,
            xpEarned,

            reviewsPerSecond,
            averageSessionDurationMs,
            maxSessionDurationMs,

            statusCounts,

            calculateProfileStatistics(simulations)
        );
    }

    private long countRequestedReviews(
            List<UserSimulationResult> simulations) {

        return simulations.stream()
            .map(UserSimulationResult::simulation)
            .mapToLong(SimulationResult::requestedReviews)
            .sum();
    }

    private long countCompletedReviews(
            List<UserSimulationResult> simulations) {

        return simulations.stream()
            .map(UserSimulationResult::simulation)
            .mapToLong(SimulationResult::completedReviews)
            .sum();
    }

    private double calculateAverageScore(
            List<UserSimulationResult> simulations) {

        long completedReviews =
            countCompletedReviews(simulations);

        if (completedReviews == 0) {
            return 0.0;
        }

        double weightedScore = simulations.stream()
            .map(UserSimulationResult::simulation)
            .filter(result -> result.completedReviews() > 0)
            .mapToDouble(result ->
                result.averageScore()
                    * result.completedReviews()
            )
            .sum();

        return weightedScore / completedReviews;
    }

    private long calculateXp(
            List<UserSimulationResult> simulations) {

        return simulations.stream()
            .map(UserSimulationResult::simulation)
            .mapToLong(SimulationResult::xpEarned)
            .sum();
    }

    private double calculateAverageDuration(
            List<UserSimulationResult> simulations) {

        return simulations.stream()
            .map(UserSimulationResult::simulation)
            .mapToLong(SimulationResult::durationMs)
            .average()
            .orElse(0.0);
    }

    private Map<SimulationStatus, Long> calculateStatusCounts(
            List<UserSimulationResult> simulations) {

        Map<SimulationStatus, Long> counts =
            new EnumMap<>(SimulationStatus.class);

        for (SimulationStatus status :
                SimulationStatus.values()) {

            counts.put(status, 0L);
        }

        for (UserSimulationResult result : simulations) {

            counts.merge(
                result.simulation().status(),
                1L,
                Long::sum
            );
        }

        return counts;
    }

    private Map<LearnerProfile, LearnerProfileStatistics>
            calculateProfileStatistics(
                List<UserSimulationResult> simulations) {

        Map<LearnerProfile, List<UserSimulationResult>>
            grouped = simulations.stream()
                .collect(Collectors.groupingBy(
                    result -> result.user().learnerProfile()
                ));

        Map<LearnerProfile, LearnerProfileStatistics>
            statistics = new EnumMap<>(LearnerProfile.class);

        for (LearnerProfile profile : LearnerProfile.values()) {

            List<UserSimulationResult> users =
                grouped.getOrDefault(profile, List.of());

            statistics.put(
                profile,
                new LearnerProfileStatistics(
                    profile,
                    users.size(),
                    countRequestedReviews(users),
                    countCompletedReviews(users),
                    calculateAverageScore(users),
                    calculateXp(users),
                    calculateAverageDuration(users)
                )
            );
        }

        return statistics;
    }

    private double ratio(long numerator, long denominator) {

        return denominator > 0
            ? (double) numerator / denominator
            : 0.0;
    }
}