package com.signalmap.liveSignalMap.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public sealed interface MeasurementV2Request {

    String UUID_FORMAT = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    String UTC_FORMAT = "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\\.[0-9]{1,9})?Z";

    String clientMeasurementId();

    String measuredAt();

    Double downloadSpeed();

    Double uploadSpeed();

    Double latencyMs();

    record Wifi(
            @NotNull @Pattern(regexp = UUID_FORMAT) String clientMeasurementId,
            @NotNull @Pattern(regexp = UTC_FORMAT) String measuredAt,
            @NotNull Double downloadSpeed,
            @NotNull Double uploadSpeed,
            Double latencyMs,
            @NotNull @Pattern(regexp = "(?i)(?:[0-9a-f]{2}:){5}[0-9a-f]{2}") String bssid,
            @Min(-126) @Max(0) Integer rssi
    ) implements MeasurementV2Request {}

    record Mobile(
            @NotNull @Pattern(regexp = UUID_FORMAT) String clientMeasurementId,
            @NotNull @Pattern(regexp = UTC_FORMAT) String measuredAt,
            @NotNull Double downloadSpeed,
            @NotNull Double uploadSpeed,
            Double latencyMs,
            @NotBlank String operator,
            @NotNull Long auditoriumId
    ) implements MeasurementV2Request {}
}
