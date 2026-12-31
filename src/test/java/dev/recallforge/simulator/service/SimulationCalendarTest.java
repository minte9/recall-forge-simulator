package dev.recallforge.simulator.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;

import org.junit.jupiter.api.Test;

class SimulationCalendarTest {

    private final SimulationCalendar calendar =
        new SimulationCalendar("Europe/Bucharest", "09:00");

    @Test
    void keepsTheLocalHourWhenDaylightSavingStarts() {

        assertThat(calendar.sessionStart(LocalDate.of(2027, 3, 27)))
            .isEqualTo(Instant.parse("2027-03-27T07:00:00Z"));
        assertThat(calendar.sessionStart(LocalDate.of(2027, 3, 28)))
            .isEqualTo(Instant.parse("2027-03-28T06:00:00Z"));
    }

    @Test
    void keepsTheLocalHourWhenDaylightSavingEnds() {

        assertThat(calendar.sessionStart(LocalDate.of(2027, 10, 30)))
            .isEqualTo(Instant.parse("2027-10-30T06:00:00Z"));
        assertThat(calendar.sessionStart(LocalDate.of(2027, 10, 31)))
            .isEqualTo(Instant.parse("2027-10-31T07:00:00Z"));
    }

    @Test
    void takesTheDateInRecallForgesTimezone() {

        assertThat(calendar.dateOf(
                OffsetDateTime.parse("2027-01-01T22:30:00Z")))
            .isEqualTo(LocalDate.of(2027, 1, 2));
    }

    @Test
    void recognizesTheZonesOffsetForThatDate() {

        assertThat(calendar.matchesZone(
            OffsetDateTime.parse("2027-01-01T09:00:00+02:00"))).isTrue();
        assertThat(calendar.matchesZone(
            OffsetDateTime.parse("2027-07-01T09:00:00+03:00"))).isTrue();
        assertThat(calendar.matchesZone(
            OffsetDateTime.parse("2027-07-01T09:00:00Z"))).isFalse();
    }
}
