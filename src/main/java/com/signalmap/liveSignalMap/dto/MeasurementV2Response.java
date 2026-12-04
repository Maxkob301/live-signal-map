package com.signalmap.liveSignalMap.dto;

import java.time.Instant;
import java.util.UUID;

public record MeasurementV2Response(
        UUID clientMeasurementId,
        long id,
        Instant measuredAt,
        Instant receivedAt,
        Long auditoriumId,
        MappingStatus mappingStatus
) {
    public enum MappingStatus { MAPPED, UNMAPPED }
}
