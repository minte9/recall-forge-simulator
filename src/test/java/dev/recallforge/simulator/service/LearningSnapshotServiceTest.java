package dev.recallforge.simulator.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.dto.LearningDashboardResponse;
import dev.recallforge.simulator.dto.LearningDashboardResponse.Reward;
import dev.recallforge.simulator.dto.LearningDashboardResponse.Xp;
import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.dto.SimulationReviewResult;
import dev.recallforge.simulator.dto.TopicStateResponse;
import dev.recallforge.simulator.model.*;

/** Whether RecallForge's topics fit the reviews the simulator observed. */
class LearningSnapshotServiceTest {

    private static final LocalDate DATE = LocalDate.of(2027, 1, 7);
    private static final TopicStateResponse NEW_1 = topic(1, 0.6, "2027-01-01");
    private static final TopicStateResponse NEW_2 = topic(2, 0.6, "2027-01-01");

    private final RecallForgeClient client = mock(RecallForgeClient.class);
    private final ObservedLearning observed = new ObservedLearning();

    @Test
    void untouchedTopicsLeaveTheHistoryComplete() {

        observe(3, SimulationStatus.COMPLETED);

        assertThat(isIncomplete(NEW_1, NEW_2, topic(3, 0.88, "2027-01-21")))
            .isFalse();
    }

    @Test
    void anUnobservedTopicThatIsNotDueWasReviewed() {

        assertThat(isIncomplete(topic(1, 0.88, "2027-01-21"))).isTrue();
    }

    /** Weak reviews from before the run: due again, so only the score tells. */
    @Test
    void anUnobservedTopicWithAnotherScoreWasReviewed() {

        assertThat(isIncomplete(NEW_1, topic(2, 0.39, "2027-01-02")))
            .isTrue();
    }

    @Test
    void aFailedSessionMayHaveLostAReview() {

        observe(1, SimulationStatus.FAILED);

        assertThat(isIncomplete(topic(1, 0.88, "2027-01-21"), NEW_2))
            .isTrue();
    }

    private boolean isIncomplete(TopicStateResponse... topics) {

        when(client.getLearningDashboard(any(), any())).thenReturn(
            new LearningDashboardResponse(0L, (long) topics.length,
                new Reward(0, 0L, 0L, 0L, new Xp(0L))));
        when(client.getTopics(any())).thenReturn(List.of(topics));

        return new LearningSnapshotService(client).collect(
            new VirtualUserProfile("virtual-user-0001",
                LearnerProfile.EXPERT, List.of("Java")),
            DATE, observed).hasIncompleteHistory();
    }

    private void observe(long topicId, SimulationStatus status) {
        observed.add(new SimulationResult("", "Java", AnswerStrategy.PERFECT,
            1, 1, 1, 0, 1, 5, 1, status, "",
            List.of(new SimulationReviewResult(topicId, "Topic",
                SimulatedAnswer.PERFECT, 1, 1, 0.88,
                "2027-01-21T00:00:00Z", 1, 5, 1))), DATE);
    }

    private static TopicStateResponse topic(
            long id, double memoryScore, String nextReview) {
        return new TopicStateResponse(
            id, memoryScore, nextReview + "T00:00:00Z");
    }
}
