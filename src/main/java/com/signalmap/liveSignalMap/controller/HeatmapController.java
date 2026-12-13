package com.signalmap.liveSignalMap.controller;

import com.signalmap.liveSignalMap.config.RequestLimitsProperties;
import com.signalmap.liveSignalMap.dto.ErrorResponse;
import com.signalmap.liveSignalMap.dto.MobileHeatmapDto;
import com.signalmap.liveSignalMap.dto.WifiHeatmapDto;
import com.signalmap.liveSignalMap.dto.MobileHeatmapV2Dto;
import com.signalmap.liveSignalMap.dto.WifiHeatmapV2Dto;
import com.signalmap.liveSignalMap.repository.HeatmapQueryRepository;
import com.signalmap.liveSignalMap.repository.RobustHeatmapQueryRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api")
@Tag(name = "Heatmap", description = "Aggregated signal data for map visualization")
public class HeatmapController {

    private final HeatmapQueryRepository heatmapRepository;
    private final RobustHeatmapQueryRepository robustHeatmapRepository;
    private final Semaphore aggregationSlots;
    private final String retryAfter;

    public HeatmapController(HeatmapQueryRepository heatmapRepository,
                             RobustHeatmapQueryRepository robustHeatmapRepository,
                             RequestLimitsProperties limits) {
        this.robustHeatmapRepository = robustHeatmapRepository;
        this.heatmapRepository = heatmapRepository;
        this.aggregationSlots = new Semaphore(limits.heatmapMaxConcurrent());
        this.retryAfter = Integer.toString(limits.heatmapRetryAfterSeconds());
    }

    @GetMapping("/heatmap/wifi")
    @Operation(summary = "Get Wi-Fi heatmap",
            description = "Returns average Wi-Fi metrics per auditorium. Only auditoriums with 3+ measurements are included.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Heatmap data returned"),
            @ApiResponse(responseCode = "400", description = "Invalid date format")
    })
    public List<WifiHeatmapDto> getWifi(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to
    ) {
        return aggregate(() -> heatmapRepository.getWifiHeatmap(from, to));
    }

    @GetMapping("/heatmap/mobile")
    @Operation(summary = "Get mobile heatmap",
            description = "Returns average mobile metrics per auditorium and operator. Only groups with 3+ measurements are included.")
    public List<MobileHeatmapDto> getMobile(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to
    ) {
        return aggregate(() -> heatmapRepository.getMobileHeatmap(from, to));
    }

    @GetMapping("/v2/heatmap/wifi")
    @Operation(summary = "Get installation-weighted Wi-Fi medians per auditorium")
    public List<WifiHeatmapV2Dto> getRobustWifi(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to
    ) {
        return aggregate(() -> robustHeatmapRepository.getWifiHeatmap(from, to));
    }

    @GetMapping("/v2/heatmap/mobile")
    @Operation(summary = "Get installation-weighted mobile medians per auditorium and operator",
            description = "Rows with operator=null represent auditorium-wide statistics across operators.")
    public List<MobileHeatmapV2Dto> getRobustMobile(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to
    ) {
        return aggregate(() -> robustHeatmapRepository.getMobileHeatmap(from, to));
    }

    private <T> List<T> aggregate(Supplier<List<T>> operation) {
        if (!aggregationSlots.tryAcquire()) {
            throw new AggregationBusyException();
        }
        try {
            return operation.get();
        } finally {
            aggregationSlots.release();
        }
    }

    @ExceptionHandler(AggregationBusyException.class)
    ResponseEntity<ErrorResponse> aggregationBusy() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, retryAfter)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ErrorResponse.of(HttpStatus.SERVICE_UNAVAILABLE, "Heatmap aggregation is busy", null));
    }

    private static class AggregationBusyException extends RuntimeException {
    }
}