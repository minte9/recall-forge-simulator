package dev.recallforge.simulator.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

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

        return run(virtualUserId, request, ThreadLocalRandom.current());
    }

    /** @param answerRandom what MIXED answers are drawn from */
    public SimulationResult run(
            String virtualUserId,
            SimulationRequest request,
            Random answerRandom) {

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

                long reviewStartedAt = System.nanoTime();

                ReviewQuestionResponse question;

                try {

                    question = recallForgeClient.startReview(
                        session, request.category());

                } catch (HttpClientErrorException.TooManyRequests ex) {

                    status = SimulationStatus.DAILY_QUESTION_LIMIT_REACHED;
                    message = ex.getResponseBodyAsString();

                    log.info(
                        "Question limit reached for user {}: {}",
                        virtualUserId,
                        message
                    );

                    break;
                }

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
                        request.answerStrategy(),
                        answerRandom);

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

                AnswerResponse answer;

                try {

                    answer = recallForgeClient.submitAnswer(
                        session, answerRequest);

                } catch (HttpClientErrorException.TooManyRequests ex) {

                    status = SimulationStatus.DAILY_LIMIT_REACHED;
                    message = ex.getResponseBodyAsString();

                    dueAfter = queue.dueCount();

                    log.info(
                        "Review limit reached for user {}: {}",
                        virtualUserId,
                        message
                    );

                    break;
                }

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