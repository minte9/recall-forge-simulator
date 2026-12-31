package dev.recallforge.simulator.service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.dto.SimulationReviewResult;
import dev.recallforge.simulator.model.SimulationStatus;

/**
 * What one user's sessions showed so far. An answer RecallForge saved but
 * whose response was lost is missing here.
 */
class ObservedLearning {

    // Topic -> days between its latest review and the next one scheduled
    // then; null if the response had no usable date.
    private final Map<Long, Long> intervalDaysByTopic = new HashMap<>();

    private long completedReviews;
    private double answerScoreSum;
    private long sessionXp;
    private boolean failedSessions;

    void add(SimulationResult session, LocalDate date) {

        for (SimulationReviewResult review : session.reviews()) {

            LocalDate next = dateOf(review.nextReviewAt());

            intervalDaysByTopic.put(
                review.topicId(),
                next == null ? null : ChronoUnit.DAYS.between(date, next)
            );

            answerScoreSum += review.actualScore();
        }

        completedReviews += session.completedReviews();
        sessionXp += session.xpEarned();
        failedSessions |= session.status() == SimulationStatus.FAILED;
    }

    /** The date part of a RecallForge local time, null if there is none. */
    static LocalDate dateOf(String localTime) {

        if (localTime == null) {
            return null;
        }

        try {

            return LocalDate.parse(localTime.split("T")[0]);

        } catch (DateTimeParseException exception) {

            return null;
        }
    }

    Set<Long> topicIds() {
        return intervalDaysByTopic.keySet();
    }

    Map<Long, Long> topicsByIntervalDays() {

        Map<Long, Long> topics = new HashMap<>();

        for (Long days : intervalDaysByTopic.values()) {
            if (days != null) {
                topics.merge(days, 1L, Long::sum);
            }
        }

        return topics;
    }

    long completedReviews() {
        return completedReviews;
    }

    double answerScoreSum() {
        return answerScoreSum;
    }

    long sessionXp() {
        return sessionXp;
    }

    boolean hasFailedSessions() {
        return failedSessions;
    }
}
