package dev.recallforge.simulator.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.client.VirtualUserSession;
import dev.recallforge.simulator.dto.LearningDashboardResponse;
import dev.recallforge.simulator.dto.TopicStateResponse;
import dev.recallforge.simulator.model.UserLearningSnapshot;
import dev.recallforge.simulator.model.VirtualUserProfile;

/**
 * Reads a user's learning state from RecallForge, in a login of its own so
 * that a failure here can't fail a learning session.
 */
@Service
public class LearningSnapshotService {

    private static final Logger log =
        LoggerFactory.getLogger(LearningSnapshotService.class);

    private final RecallForgeClient recallForgeClient;

    public LearningSnapshotService(RecallForgeClient recallForgeClient) {
        this.recallForgeClient = recallForgeClient;
    }

    /** The user's clock must already be on the given date. */
    UserLearningSnapshot collect(
            VirtualUserProfile user,
            LocalDate date,
            ObservedLearning observed) {

        VirtualUserSession session =
            recallForgeClient.login(user.virtualUserId());

        try {

            return read(user, date, observed, session);

        } finally {

            try {
                recallForgeClient.logout(session);
            } catch (Exception exception) {
                log.warn(
                    "Logout failed for user {}",
                    user.virtualUserId(),
                    exception
                );
            }
        }
    }

    private UserLearningSnapshot read(
            VirtualUserProfile user,
            LocalDate date,
            ObservedLearning observed,
            VirtualUserSession session) {

        long total = 0;
        long mastered = 0;
        long box3Plus = 0;
        long retained = 0;
        long due = 0;
        long xp = 0;
        int streak = 0;

        // RecallForge ignores case in categories, so "java" would count
        // "Java" again.
        Set<String> categories =
            new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        categories.addAll(user.categories());

        for (String category : categories) {

            LearningDashboardResponse dashboard =
                recallForgeClient.getLearningDashboard(session, category);

            if (dashboard == null || !dashboard.isComplete()) {
                throw new IllegalStateException(
                    "Incomplete dashboard response for " + category);
            }

            total += dashboard.totalTopics();
            due += dashboard.dueNow();
            mastered += dashboard.reward().masteredTopics();
            box3Plus += dashboard.reward().box3PlusTopics();
            retained += dashboard.reward().reviewedTopics();
            xp += dashboard.reward().xp().total();
            streak = Math.max(streak, dashboard.reward().streakDays());
        }

        // One list for all categories, which it doesn't name.
        List<TopicStateResponse> topics =
            recallForgeClient.getTopics(session);

        if (topics == null || topics.size() != total) {
            throw new IllegalStateException(
                "The user has "
                    + (topics == null ? "no" : topics.size())
                    + " topics, but the simulated categories have "
                    + total);
        }

        double memorySum = 0;
        long observedTopics = 0;
        long dueObserved = 0;
        double observedMemorySum = 0;
        boolean unobservedReview = false;
        Double unreviewedScore = null;

        for (TopicStateResponse topic : topics) {

            if (topic.id() == null || topic.memoryScore() == null) {
                throw new IllegalStateException(
                    "Incomplete topic response");
            }

            memorySum += topic.memoryScore();

            LocalDate next = ObservedLearning.dateOf(topic.nextReviewAt());
            boolean dueLater = next != null && next.isAfter(date);

            if (observed.topicIds().contains(topic.id())) {

                observedTopics++;
                observedMemorySum += topic.memoryScore();

                // Reviewed topics come due at midnight.
                if (next != null && !dueLater) {
                    dueObserved++;
                }

            } else {

                // New topics are due at once and share one default score;
                // anything else was changed by a review.
                if (unreviewedScore == null) {
                    unreviewedScore = topic.memoryScore();
                }

                unobservedReview |= dueLater
                    || !unreviewedScore.equals(topic.memoryScore());
            }
        }

        return new UserLearningSnapshot(
            user,
            total,
            mastered,
            box3Plus - mastered,
            retained,
            due,
            streak,
            xp,
            memorySum,
            observedTopics,
            dueObserved,
            observedMemorySum,
            observed.topicsByIntervalDays(),
            observed.completedReviews(),
            observed.answerScoreSum(),
            observed.sessionXp(),
            observed.hasFailedSessions(),
            // A failed session may have lost the response to an answer.
            unobservedReview || observed.hasFailedSessions()
        );
    }
}
