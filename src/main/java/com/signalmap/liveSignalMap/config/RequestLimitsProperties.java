package com.signalmap.liveSignalMap.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("app.request-limits")
public record RequestLimitsProperties(
        @DefaultValue("8192") @Min(1) @Max(1_048_576) int measurementMaxBodyBytes,
        @DefaultValue("4") @Min(1) @Max(256) int heatmapMaxConcurrent,
        @DefaultValue("5") @Min(1) @Max(3_600) int heatmapRetryAfterSeconds
) {
}
