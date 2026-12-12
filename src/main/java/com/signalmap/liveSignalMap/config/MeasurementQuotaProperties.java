package com.signalmap.liveSignalMap.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("app.measurement-quota")
public record MeasurementQuotaProperties(
        @DefaultValue("120") @Min(1) @Max(10_000) int dailyLimit,
        @DefaultValue("20") @Min(1) @Max(10_000) int minuteLimit
) {
}
