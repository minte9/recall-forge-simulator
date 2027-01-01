package dev.recallforge.simulator.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Keeps operations on the same virtual user from overlapping. RecallForge
 * doesn't protect a user's progress and limits against simultaneous requests.
 *
 * Only knows this simulator instance: another instance, or a request sent
 * directly to RecallForge, is not noticed.
 */
@Component
public class VirtualUserGuard {

    // Guarded by this. The lock is only held to read or change the map,
    // never while the reserved users are being simulated.
    private final Map<String, Reservation> holders = new HashMap<>();

    /**
     * Reserves all the users or, if any of them is busy, none.
     *
     * @throws ResponseStatusException 409 if a user is busy
     */
    public Reservation reserve(Collection<String> virtualUserIds) {

        Reservation reservation =
            new Reservation(Set.copyOf(virtualUserIds));

        List<String> busy = acquire(reservation);

        if (!busy.isEmpty()) {

            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                busy.size() + " virtual user(s) already in use, such as "
                    + busy.getFirst()
            );
        }

        return reservation;
    }

    public Reservation reserve(String virtualUserId) {
        return reserve(List.of(virtualUserId));
    }

    /** The users that are busy; empty if the reservation was made. */
    private synchronized List<String> acquire(Reservation reservation) {

        List<String> busy = reservation.virtualUserIds.stream()
            .filter(holders::containsKey)
            .sorted()
            .toList();

        if (busy.isEmpty()) {
            reservation.virtualUserIds.forEach(
                id -> holders.put(id, reservation));
        }

        return busy;
    }

    // Only what this reservation still holds: closed a second time, its
    // users may already belong to another one.
    private synchronized void release(Reservation reservation) {
        reservation.virtualUserIds.forEach(
            id -> holders.remove(id, reservation));
    }

    /** Close it when the operation ends; closing again does nothing. */
    public final class Reservation implements AutoCloseable {

        private final Set<String> virtualUserIds;

        private Reservation(Set<String> virtualUserIds) {
            this.virtualUserIds = virtualUserIds;
        }

        @Override
        public void close() {
            release(this);
        }
    }
}
