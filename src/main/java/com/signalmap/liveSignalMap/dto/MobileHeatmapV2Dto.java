package com.signalmap.liveSignalMap.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

public record MobileHeatmapV2Dto(
        long auditoriumId, String auditoriumName, String building,
        @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(description = "Operator name, or null for the auditorium-wide aggregate")
        String operator,
        Double medianDownloadSpeed, Double medianUploadSpeed, Double medianLatencyMs,
        long measurementCount, long installationCount
) {
}
