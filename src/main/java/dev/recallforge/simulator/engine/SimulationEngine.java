package dev.recallforge.simulator.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.client.VirtualUserSession;
import dev.recallforge.simulator.dto.AnswerRequest;
import dev.recallforge.simulator.dto.AnswerResponse;
import dev.recallforge.simulator.dto.ReviewQuestionResponse;
import dev.recallforge.simulator.dto.ReviewQueueResponse;
import dev.recallforge.simulator.dto.SimulationRequest;
import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.dto.SimulationReviewResult;
import dev.recallforge.simulator.model.SimulatedAnswer;
import dev.recallforge.simulator.model.SimulationStatus;

@Service
public class SimulationEngine {

    private static final Logger log =
        LoggerFactory.getLogger(SimulationEngine.class);

    private final RecallForgeClient recallForgeClient;
    private final AnswerGenerator answerGenerator;

    public SimulationEngine(
            RecallForgeClient recallForgeClient,
            AnswerGenerator answerGenerator) {

        this.recallForgeClient = recallForgeClient;
        this.answerGenerator = answerGenerator;
    }

    public SimulationResult run(
            String virtualUserId,
            SimulationRequest request) {

        long startedAt = System.nanoTime();

        List<SimulationReviewResult> reviews =
            new ArrayList<>();

        SimulationStatus status =
            SimulationStatus.COMPLETED;

        String message = "Simulation completed";

        long dueBefore = -1;
        long dueAfter = -1;

        VirtualUserSession session = null;

        try {

            session = recallForgeClient.login(virtualUserId);

            ReviewQueueResponse queue =
                recallForgeClient.getDailyQueue(
                    session, request.category());

            dueBefore = queue.dueCount();
            dueAfter = dueBefore;

            for (int i = 0; i < request.reviewCount(); i++) {

                if (queue.doneForToday()
                        || queue.dueCount() == 0) {

                    status = SimulationStatus.NO_REVIEWS_DUE;
                    message = "No more reviews available";
                    break;
                }

                if (dailyReviewLimitReached(session)) {

                    status = SimulationStatus.DAILY_LIMIT_REACHED;
                    message = "Daily review limit reached";
                    break;
                }

                long reviewStartedAt = System.nanoTime();

                ReviewQuestionResponse question =
                    recallForgeClient.startReview(
                        session, request.category());

                if (question.done()) {

                    status = SimulationStatus.NO_REVIEWS_DUE;
                    message = question.message();
                    break;
                }

                if (question.forcePractice()) {

                    status = SimulationStatus.PRACTICE_REQUIRED;
                    message = "Selected topic requires practice";
                    break;
                }

                SimulatedAnswer simulatedAnswer =
                    answerGenerator.generate(
                        request.answerStrategy());

                AnswerRequest answerRequest =
                    new AnswerRequest(
                        question.topicId(),
                        question.question(),
                        simulatedAnswer.getMarker(),
                        false,
                        question.reviewMode()
                    );

                // The queue may change as soon as the answer
                // is submitted, even if the response fails.
                dueAfter = -1;

                AnswerResponse answer =
                    recallForgeClient.submitAnswer(
                        session, answerRequest);

                SimulationReviewResult review =
                    new SimulationReviewResult(
                        answer.topicId(),
                        answer.topicTitle(),
                        simulatedAnswer,
                        simulatedAnswer.getExpectedScore(),
                        answer.score(),
                        answer.updateMemoryScore(),
                        answer.nextReviewAt(),
                        answer.reviewStreak(),
                        extractXp(answer),
                        elapsedMs(reviewStartedAt)
                    );

                reviews.add(review);

                log.info(
                    "User={} Review={}/{} Topic={} Score={} XP={}",
                    virtualUserId,
                    reviews.size(),
                    request.reviewCount(),
                    answer.topicTitle(),
                    answer.score(),
                    review.xpAwarded()
                );

                if (!Double.isFinite(answer.score())
                        || Math.abs(
                            answer.score()
                            - simulatedAnswer.getExpectedScore()
                        ) > 0.000001) {

                    status = SimulationStatus.FAILED;
                    message = "Unexpected evaluation score";
                    break;
                }

                queue = recallForgeClient.getDailyQueue(
                    session, request.category());

                dueAfter = queue.dueCount();
            }

        } catch (Exception exception) {

            status = SimulationStatus.FAILED;
            message = "Simulation interrupted: "
                + exception.getClass().getSimpleName();

            log.error(
                "Simulation failed for user {}",
                virtualUserId,
                exception
            );

        } finally {

            if (session != null) {

                try {
                    recallForgeClient.logout(session);
                } catch (Exception exception) {
                    log.warn(
                        "Logout failed for user {}",
                        virtualUserId,
                        exception
                    );
                }
            }
        }

        double averageScore = reviews.stream()
            .mapToDouble(SimulationReviewResult::actualScore)
            .average()
            .orElse(0.0);

        int xpEarned = reviews.stream()
            .mapToInt(SimulationReviewResult::xpAwarded)
            .sum();

        return new SimulationResult(
            virtualUserId,
            request.category(),
            request.answerStrategy(),
            request.reviewCount(),
            reviews.size(),
            dueBefore,
            dueAfter,
            averageScore,
            xpEarned,
            elapsedMs(startedAt),
            status,
            message,
            List.copyOf(reviews)
        );
    }

    private boolean dailyReviewLimitReached(
            VirtualUserSession session) {

        Map<?, ?> dashboard =
            recallForgeClient.getDashboard(session);

        Object limit = dashboard.get("dailyReviewLimit");
        Object reviewed = dashboard.get("reviewsToday");

        if (limit instanceof Number max
                && reviewed instanceof Number count) {

            return max.longValue() > 0
                && count.longValue() >= max.longValue();
        }

        return false;
    }

    private int extractXp(AnswerResponse answer) {

        if (answer.reward() != null
                && answer.reward().get("xp")
                    instanceof Map<?, ?> xp
                && xp.get("awarded")
                    instanceof Number awarded) {

            return awarded.intValue();
        }

        return 0;
    }

    private long elapsedMs(long startedAt) {

        return TimeUnit.NANOSECONDS.toMillis(
            System.nanoTime() - startedAt
        );
    }
}