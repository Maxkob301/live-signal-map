package com.signalmap.liveSignalMap.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "wifi_measurements")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WifiMeasurement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String bssid;

    @Column(name = "auditorium_id")
    private Long auditoriumId;

    @Column(name = "download_speed", nullable = false)
    private Double downloadSpeed;

    @Column(name = "upload_speed", nullable = false)
    private Double uploadSpeed;

    private Integer ping;

    @Column(name = "client_measurement_id")
    private UUID clientMeasurementId;

    @Column(name = "measured_at")
    private Instant measuredAt;

    @Column(name = "latency_ms")
    private Double latencyMs;

    private Integer rssi;

    @Column(nullable = false)
    private LocalDateTime timestamp;

    @Column(name = "device_hash")
    private String deviceHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
        if (timestamp == null) {
            timestamp = LocalDateTime.now();
        }
    }
}