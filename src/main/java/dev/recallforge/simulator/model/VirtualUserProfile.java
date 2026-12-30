package dev.recallforge.simulator.model;

import java.util.List;

public record VirtualUserProfile(

    String virtualUserId,
    LearnerProfile learnerProfile,
    List<String> categories

) {

    public VirtualUserProfile {
        categories = List.copyOf(categories);
    }

    public AnswerStrategy answerStrategy() {
        return learnerProfile.getAnswerStrategy();
    }

    public int reviewsPerSession() {
        return learnerProfile.getReviewsPerSession();
    }
}