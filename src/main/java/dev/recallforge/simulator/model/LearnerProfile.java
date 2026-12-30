package dev.recallforge.simulator.model;

public enum LearnerProfile {

    EXPERT(AnswerStrategy.PERFECT, 20),
    REGULAR(AnswerStrategy.GOOD, 10),
    BEGINNER(AnswerStrategy.POOR, 5),
    TYPICAL(AnswerStrategy.MIXED, 10);

    private final AnswerStrategy answerStrategy;
    private final int reviewsPerSession;

    LearnerProfile(
            AnswerStrategy answerStrategy,
            int reviewsPerSession) {

        this.answerStrategy = answerStrategy;
        this.reviewsPerSession = reviewsPerSession;
    }

    public AnswerStrategy getAnswerStrategy() {
        return answerStrategy;
    }

    public int getReviewsPerSession() {
        return reviewsPerSession;
    }
}