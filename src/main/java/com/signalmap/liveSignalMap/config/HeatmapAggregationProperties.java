package com.signalmap.liveSignalMap.config;

import jakarta.validation.constraints.DecimalMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;

@Validated
@ConfigurationProperties("app.heatmap")
public record HeatmapAggregationProperties(
        @DefaultValue("2") @DecimalMin("1") BigDecimal maxInstallationWeight
) {
}
