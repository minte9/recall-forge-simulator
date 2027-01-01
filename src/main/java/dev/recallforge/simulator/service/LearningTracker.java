package dev.recallforge.simulator.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClientResponseException;

import dev.recallforge.simulator.dto.SimulationResult;
import dev.recallforge.simulator.dto.SnapshotFailure;
import dev.recallforge.simulator.model.SnapshotType;
import dev.recallforge.simulator.model.UserLearningSnapshot;
import dev.recallforge.simulator.model.VirtualUserProfile;

/**
 * The learning snapshots of one multi-day run. A snapshot that can't be
 * collected is recorded and the run goes on; a clock that can't be trusted
 * still stops it.
 *
 * Only for the thread that coordinates the run, never for its workers.
 */
public class LearningTracker {

    private static final Logger log =
        LoggerFactory.getLogger(LearningTracker.class);

    /** The snapshots of all users on one scheduled day. */
    public record Round(
        int day,
        LocalDate date,
        SnapshotType type,
        List<UserLearningSnapshot> snapshots,
        List<SnapshotFailure> failures
    ) {}

    private final LearningSnapshotService snapshotService;
    private final int days;
    private final int intervalDays;

    private final Map<String, ObservedLearning> observed = new HashMap<>();
    private final List<Round> rounds = new ArrayList<>();
    private List<VirtualUserProfile> users = List.of();
    private long collectionNanos;

    /** An interval of 0 leaves only the initial and final snapshots. */
    public LearningTracker(
            LearningSnapshotService snapshotService,
            int days,
            int intervalDays) {

        this.snapshotService = snapshotService;
        this.days = days;
        this.intervalDays = intervalDays;
    }

    public void start(Collection<VirtualUserProfile> simulatedUsers) {
        users = List.copyOf(simulatedUsers);
    }

    public boolean isScheduled(int day) {

        return day == 0
            || day == days
            || (intervalDays > 0 && day % intervalDays == 0);
    }

    /** Day 0 is before the first session. */
    public void startRound(int day, LocalDate date) {

        rounds.add(new Round(
            day,
            date,
            day == 0 ? SnapshotType.INITIAL
                : day == days ? SnapshotType.FINAL
                : SnapshotType.PERIODIC,
            new ArrayList<>(),
            new ArrayList<>()
        ));
    }

    public void addSession(
            VirtualUserProfile user,
            SimulationResult session,
            LocalDate date) {

        observedOf(user).add(session, date);
    }

    /**
     * Adds the user to the current round if the clock check, made right
     * after reading, confirms the round's date. The check always runs, and
     * what it throws is passed on.
     *
     * @param clockCheck the user's date, empty if the clock was lost
     */
    public void snapshot(
            VirtualUserProfile user,
            Supplier<Optional<LocalDate>> clockCheck) {

        Round round = rounds.getLast();
        UserLearningSnapshot snapshot = null;
        String failure = null;

        long startedAt = System.nanoTime();

        try {

            snapshot = snapshotService.collect(
                user, round.date(), observedOf(user));

        } catch (RuntimeException exception) {

            failure = describe(exception);

        } finally {

            collectionNanos += System.nanoTime() - startedAt;
        }

        Optional<LocalDate> date;

        try {

            date = clockCheck.get();

        } catch (SimulationAbortedException exception) {

            fail(round, user, failure != null
                ? failure
                : "The clock could not be verified");

            throw exception;
        }

        if (failure == null && !date.equals(Optional.of(round.date()))) {

            failure = date
                .map(actual -> "The clock was on " + actual)
                .orElse("The clock was lost");
        }

        if (failure != null) {
            fail(round, user, failure);
        } else {
            round.snapshots().add(snapshot);
        }
    }

    private void fail(
            Round round,
            VirtualUserProfile user,
            String reason) {

        log.warn(
            "No learning snapshot of user {} on day {}: {}",
            user.virtualUserId(),
            round.day(),
            reason
        );

        round.failures().add(new SnapshotFailure(
            round.day(),
            round.date(),
            user.virtualUserId(),
            user.learnerProfile(),
            reason
        ));
    }

    private ObservedLearning observedOf(VirtualUserProfile user) {

        return observed.computeIfAbsent(
            user.virtualUserId(), id -> new ObservedLearning());
    }

    private static String describe(RuntimeException exception) {

        return switch (exception) {
            case RestClientResponseException response ->
                "HTTP " + response.getStatusCode().value();
            case IllegalStateException state -> state.getMessage();
            default -> exception.getClass().getSimpleName();
        };
    }

    public List<Integer> scheduledDays() {

        List<Integer> scheduled = new ArrayList<>();

        for (int day = 0; day <= days; day++) {
            if (isScheduled(day)) {
                scheduled.add(day);
            }
        }

        return scheduled;
    }

    public int intervalDays() {
        return intervalDays;
    }

    public List<VirtualUserProfile> users() {
        return users;
    }

    public List<Round> rounds() {
        return rounds;
    }

    /** Time spent reading snapshots, logins included. */
    public long collectionMs() {
        return TimeUnit.NANOSECONDS.toMillis(collectionNanos);
    }
}
