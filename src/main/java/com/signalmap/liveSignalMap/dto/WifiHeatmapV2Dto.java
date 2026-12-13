package com.signalmap.liveSignalMap.dto;

public record WifiHeatmapV2Dto(
        long auditoriumId, String auditoriumName, String building,
        Double medianDownloadSpeed, Double medianUploadSpeed, Double medianLatencyMs, Double medianRssi,
        long measurementCount, long installationCount
) {
}
