package dev.recallforge.simulator.dto;

import java.time.Duration;
import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * A virtual user's clock as RecallForge reports it. The timestamps keep the
 * UTC offset they were sent with, which shows RecallForge's timezone; by
 * default Jackson would convert them to UTC.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SimulationTimeResponse(

    String virtualUserId,

    @JsonFormat(without =
        JsonFormat.Feature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE)
    OffsetDateTime realTime,

    @JsonFormat(without =
        JsonFormat.Feature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE)
    OffsetDateTime simulatedTime,

    Duration offset

) {}
