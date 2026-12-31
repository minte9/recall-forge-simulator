package dev.recallforge.simulator.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Calendar days in RecallForge's timezone, which decides when its daily
 * limits reset and reviews become due. The simulator's own timezone is
 * irrelevant.
 */
@Component
public class SimulationCalendar {

    private final ZoneId zone;
    private final LocalTime sessionTime;

    public SimulationCalendar(
            @Value("${recallforge.time-zone}")
            String zone,

            @Value("${simulator.multi-day.session-time}")
            String sessionTime) {

        this.zone = ZoneId.of(zone);
        this.sessionTime = LocalTime.parse(sessionTime);
    }

    /** The same local time every day, whatever daylight saving does. */
    public Instant sessionStart(LocalDate date) {
        return date.atTime(sessionTime).atZone(zone).toInstant();
    }

    public LocalDate dateOf(OffsetDateTime time) {
        return time.atZoneSameInstant(zone).toLocalDate();
    }

    /** Whether a timestamp has the UTC offset this timezone has then. */
    public boolean matchesZone(OffsetDateTime time) {

        return zone.getRules()
            .getOffset(time.toInstant())
            .equals(time.getOffset());
    }

    public ZoneId zone() {
        return zone;
    }

    public LocalTime sessionTime() {
        return sessionTime;
    }
}
