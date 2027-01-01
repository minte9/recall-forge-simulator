package dev.recallforge.simulator.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.dto.SimulationTimeResponse;
import dev.recallforge.simulator.model.AbortReason;
import dev.recallforge.simulator.model.UserClock;

/**
 * Keeps RecallForge's clocks on the expected timeline. RecallForge holds them
 * in memory, so a restart loses them: it either answers 409 until the clock is
 * set again, or, for a user without later-dated records, silently starts at
 * real time.
 *
 * Throws {@link SimulationAbortedException} when a clock can't be trusted.
 */
@Service
public class SimulationClockService {

    private static final Logger log =
        LoggerFactory.getLogger(SimulationClockService.class);

    // Far below the hours a lost clock is off by, and above the delay
    // between an advance and reading it back.
    static final Duration TOLERANCE = Duration.ofMinutes(1);

    private static final int MAX_ADVANCE_ATTEMPTS = 2;

    private final RecallForgeClient recallForgeClient;
    private final SimulationCalendar calendar;

    public SimulationClockService(
            RecallForgeClient recallForgeClient,
            SimulationCalendar calendar) {

        this.recallForgeClient = recallForgeClient;
        this.calendar = calendar;
    }

    /** Recovered: the clock had been lost and was set again. */
    public record Advancement(UserClock clock, boolean recovered) {}

    /**
     * The clock of a user starting a simulation. Empty if the user is not
     * fresh: their clock is already ahead of real time, or was lost.
     */
    public Optional<UserClock> open(String virtualUserId) {

        return read(virtualUserId)
            .filter(time ->
                time.offset().abs().compareTo(TOLERANCE) <= 0)
            .map(this::toUserClock);
    }

    /**
     * Moves the clock to the target, restoring it first if it was lost since
     * the last check. Does nothing if it is already there.
     */
    public Advancement advanceTo(UserClock expected, Instant target) {

        String virtualUserId = expected.virtualUserId();

        Optional<SimulationTimeResponse> current = read(virtualUserId);

        boolean lost = current
            .map(time -> isBehind(time, expected))
            .orElse(true);

        if (lost) {

            log.warn(
                "Clock of user {} was lost, restoring it at {}",
                virtualUserId,
                target
            );

        } else {

            requireNotAhead(current.get(), expected);

            if (hasReached(current.get(), target, Duration.ZERO)) {
                return new Advancement(
                    toUserClock(current.get()), false);
            }
        }

        return new Advancement(
            toUserClock(requestAdvance(virtualUserId, target)),
            lost
        );
    }

    /**
     * Checks that a finished session ran on the expected timeline.
     *
     * A clock reported as missing can't be verified, but doesn't stop the run
     * either: RecallForge refuses every learning request without it, so no
     * review got a wrong date, and the next advance restores it. After the
     * last day there is no next advance. A clock silently back at real time
     * does stop the run.
     *
     * @return the date the clock is on, empty if it is missing
     */
    public Optional<LocalDate> verifyAfterSession(UserClock expected) {

        Optional<SimulationTimeResponse> current =
            read(expected.virtualUserId());

        if (current.isEmpty()) {

            log.warn(
                "Clock of user {} was lost during the session",
                expected.virtualUserId()
            );

            return Optional.empty();
        }

        if (isBehind(current.get(), expected)) {

            throw inconsistent(
                "Clock of " + expected.virtualUserId()
                    + " was reset to "
                    + current.get().simulatedTime()
                    + " around its session on " + expected.date()
                    + "; its reviews may have the wrong date"
            );
        }

        requireNotAhead(current.get(), expected);

        return Optional.of(
            calendar.dateOf(current.get().simulatedTime()));
    }

    // After a timeout or conflict the clock itself tells what happened.
    // Trying again is safe because the target is absolute.
    private SimulationTimeResponse requestAdvance(
            String virtualUserId,
            Instant target) {

        long startedAt = System.nanoTime();
        RestClientException failure = null;

        for (int attempt = 1;
                attempt <= MAX_ADVANCE_ATTEMPTS;
                attempt++) {

            try {

                SimulationTimeResponse advanced = validate(
                    virtualUserId,
                    recallForgeClient.advanceTimeTo(
                        virtualUserId, target)
                );

                if (!hasReached(advanced, target, Duration.ZERO)) {
                    throw inconsistent(
                        "Clock of " + virtualUserId + " is at "
                            + advanced.simulatedTime()
                            + " after advancing to " + target
                    );
                }

                return advanced;

            } catch (RestClientException exception) {

                failure = exception;
            }

            boolean conflict =
                failure instanceof HttpClientErrorException.Conflict;

            if (failure instanceof HttpClientErrorException
                    && !conflict) {
                throw infrastructure(virtualUserId, failure);
            }

            log.warn(
                "Advancing the clock of user {} to {} failed ({}), "
                    + "checking the clock",
                virtualUserId,
                target,
                describe(failure)
            );

            Optional<SimulationTimeResponse> current =
                read(virtualUserId);

            Duration elapsed =
                Duration.ofNanos(System.nanoTime() - startedAt);

            if (current.isPresent()
                    && hasReached(current.get(), target, elapsed)) {
                return current.get();
            }

            boolean pastTarget = current.isPresent()
                && !current.get().simulatedTime()
                    .toInstant().isBefore(target);

            if (conflict || pastTarget) {

                throw inconsistent(
                    "Clock of " + virtualUserId
                        + " cannot be advanced to " + target
                        + "; it is " + current
                            .map(time -> "at " + time.simulatedTime())
                            .orElse("missing")
                );
            }
        }

        throw infrastructure(virtualUserId, failure);
    }

    /** Empty if RecallForge reports the clock as lost. */
    private Optional<SimulationTimeResponse> read(
            String virtualUserId) {

        try {

            return Optional.of(validate(
                virtualUserId,
                recallForgeClient.getTime(virtualUserId)
            ));

        } catch (HttpClientErrorException.Conflict exception) {

            return Optional.empty();

        } catch (RestClientException exception) {

            throw infrastructure(virtualUserId, exception);
        }
    }

    private SimulationTimeResponse validate(
            String virtualUserId,
            SimulationTimeResponse time) {

        if (time == null
                || !virtualUserId.equals(time.virtualUserId())
                || time.realTime() == null
                || time.simulatedTime() == null
                || time.offset() == null) {

            throw new SimulationAbortedException(
                AbortReason.INFRASTRUCTURE_FAILURE,
                "Unexpected clock response for " + virtualUserId
            );
        }

        if (!calendar.matchesZone(time.realTime())
                || !calendar.matchesZone(time.simulatedTime())) {

            throw inconsistent(
                "RecallForge is not in the configured timezone "
                    + calendar.zone() + ": it reported "
                    + time.simulatedTime()
            );
        }

        return time;
    }

    private boolean hasReached(
            SimulationTimeResponse time,
            Instant target,
            Duration elapsed) {

        Duration past = Duration.between(
            target, time.simulatedTime().toInstant());

        return !past.isNegative()
            && past.compareTo(elapsed.plus(TOLERANCE)) <= 0;
    }

    private boolean isBehind(
            SimulationTimeResponse time,
            UserClock expected) {

        return expected.offset().minus(time.offset())
            .compareTo(TOLERANCE) > 0;
    }

    private void requireNotAhead(
            SimulationTimeResponse time,
            UserClock expected) {

        if (time.offset().minus(expected.offset())
                .compareTo(TOLERANCE) > 0) {

            throw inconsistent(
                "Clock of " + expected.virtualUserId()
                    + " was advanced by someone else, to "
                    + time.simulatedTime()
            );
        }
    }

    private UserClock toUserClock(SimulationTimeResponse time) {

        return new UserClock(
            time.virtualUserId(),
            time.offset(),
            calendar.dateOf(time.simulatedTime())
        );
    }

    private static SimulationAbortedException inconsistent(
            String message) {

        return new SimulationAbortedException(
            AbortReason.CLOCK_INCONSISTENT, message);
    }

    private static SimulationAbortedException infrastructure(
            String virtualUserId,
            RestClientException exception) {

        return new SimulationAbortedException(
            AbortReason.INFRASTRUCTURE_FAILURE,
            "Clock request for " + virtualUserId + " failed: "
                + describe(exception),
            exception
        );
    }

    private static String describe(RestClientException exception) {

        return exception instanceof RestClientResponseException response
            ? "HTTP " + response.getStatusCode().value()
            : exception.getClass().getSimpleName();
    }
}
