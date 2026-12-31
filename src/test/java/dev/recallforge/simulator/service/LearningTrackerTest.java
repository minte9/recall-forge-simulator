package dev.recallforge.simulator.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.dto.SimulationReviewResult;
import dev.recallforge.simulator.dto.SnapshotFailure;
import dev.recallforge.simulator.model.*;

class LearningTrackerTest {

    private static final LocalDate DATE = LocalDate.of(2027, 1, 7);
    private static final VirtualUserProfile USER = new VirtualUserProfile(
        "virtual-user-0001", LearnerProfile.EXPERT, List.of("Java"));

    private final LearningSnapshotService service =
        mock(LearningSnapshotService.class);
    private final LearningTracker tracker =
        new LearningTracker(service, 30, 7);

    @BeforeEach
    void startRound() {
        when(service.collect(any(), any(), any())).thenReturn(snapshot());
        tracker.startRound(7, DATE);
    }

    @Test
    void schedulesTheFirstTheLastAndEveryIntervalBetween() {

        assertThat(tracker.scheduledDays())
            .containsExactly(0, 7, 14, 21, 28, 30);
        assertThat(new LearningTracker(service, 14, 7).scheduledDays())
            .containsExactly(0, 7, 14);
        assertThat(new LearningTracker(service, 3, 1).scheduledDays())
            .containsExactly(0, 1, 2, 3);
        assertThat(new LearningTracker(service, 30, 0).scheduledDays())
            .containsExactly(0, 30);
    }

    @Test
    void keepsASnapshotWhoseDateIsConfirmed() {

        tracker.snapshot(USER, () -> Optional.of(DATE));

        assertThat(tracker.rounds().getLast().snapshots()).hasSize(1);
        assertThat(tracker.rounds().getLast().failures()).isEmpty();
    }

    @Test
    void rejectsASnapshotFromAnotherDateOrALostClock() {

        tracker.snapshot(USER, () -> Optional.of(DATE.plusDays(1)));
        tracker.snapshot(USER, Optional::empty);

        assertThat(tracker.rounds().getLast().snapshots()).isEmpty();
        assertThat(tracker.rounds().getLast().failures())
            .extracting(SnapshotFailure::reason)
            .containsExactly(
                "The clock was on 2027-01-08", "The clock was lost");
    }

    @Test
    void anUntrustedClockStopsTheRunAndDropsTheSnapshot() {

        var abort = new SimulationAbortedException(
            AbortReason.CLOCK_INCONSISTENT, "reset");

        assertThatThrownBy(() -> tracker.snapshot(USER, () -> {
            throw abort;
        })).isSameAs(abort);

        assertThat(tracker.rounds().getLast().snapshots()).isEmpty();
        assertThat(tracker.rounds().getLast().failures()).hasSize(1);
    }

    /** A failed read must not hide what the clock check finds. */
    @Test
    void checksTheClockEvenAfterAFailedRead() {

        when(service.collect(any(), any(), any()))
            .thenThrow(new IllegalStateException("Incomplete"));
        var abort = new SimulationAbortedException(
            AbortReason.CLOCK_INCONSISTENT, "reset");

        assertThatThrownBy(() -> tracker.snapshot(USER, () -> {
            throw abort;
        })).isSameAs(abort);

        assertThat(tracker.rounds().getLast().failures())
            .extracting(SnapshotFailure::reason)
            .containsExactly("Incomplete");
    }

    @Test
    void observesTopicsOnceWithTheirLatestInterval() {

        var observed = new ObservedLearning();

        observed.add(session(
            review(1L, "2027-01-08T00:00:00Z"),
            review(2L, "2027-01-21T00:00:00Z"),
            review(3L, null)), DATE);
        observed.add(
            session(review(1L, "2027-01-15T00:00:00Z")), DATE.plusDays(1));

        assertThat(observed.topicIds()).containsExactlyInAnyOrder(1L, 2L, 3L);
        assertThat(observed.topicsByIntervalDays())
            .isEqualTo(Map.of(7L, 1L, 14L, 1L));
        assertThat(observed.completedReviews()).isEqualTo(4);
    }

    private static SimulationReviewResult review(Long id, String next) {
        return new SimulationReviewResult(id, "Topic", SimulatedAnswer.GOOD,
            0.8, 0.8, 0.7, next, 1, 4, 1);
    }

    private static SimulationResult session(
            SimulationReviewResult... reviews) {
        return new SimulationResult("", "Java", AnswerStrategy.GOOD,
            10, reviews.length, 20, 10, 0.8, 4, 1,
            SimulationStatus.COMPLETED, "", List.of(reviews));
    }

    private static UserLearningSnapshot snapshot() {
        return new UserLearningSnapshot(USER, 1, 0, 0, 0, 1, 0, 0, 0.6,
            0, 0, 0, Map.of(), 0, 0, 0, false, false);
    }
}
