package com.signalmap.liveSignalMap.repository;

import com.signalmap.liveSignalMap.dto.MeasurementV2Response;
import com.signalmap.liveSignalMap.dto.MeasurementV2Response.MappingStatus;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class MeasurementSubmissionRepository {

    private static final String RESPONSE_COLUMNS = "id, client_measurement_id, measured_at, created_at, auditorium_id";

    private static final RowMapper<MeasurementV2Response> RESPONSE = (rs, row) -> {
        Long auditorium = rs.getObject("auditorium_id", Long.class);
        return new MeasurementV2Response(rs.getObject("client_measurement_id", UUID.class), rs.getLong("id"),
                rs.getObject("measured_at", OffsetDateTime.class).toInstant(),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                auditorium, auditorium == null ? MappingStatus.UNMAPPED : MappingStatus.MAPPED);
    };

    private final JdbcClient jdbc;

    public boolean reserve(UUID id, String transport, byte[] hash) {
        return jdbc.sql("""
                INSERT INTO measurement_submissions (client_measurement_id, transport, payload_hash)
                VALUES (:id, :transport, :hash)
                ON CONFLICT (client_measurement_id) DO NOTHING
                RETURNING client_measurement_id
                """).param("id", id).param("transport", transport).param("hash", hash)
                .query(UUID.class).optional().isPresent();
    }

    public StoredSubmission findSubmission(UUID id) {
        return jdbc.sql("""
                SELECT transport, payload_hash, installation_id FROM measurement_submissions WHERE client_measurement_id = :id
                """).param("id", id).query((rs, row) ->
                new StoredSubmission(rs.getString("transport"), rs.getBytes("payload_hash"),
                        rs.getObject("installation_id", UUID.class))).single();
    }

    public void lockInstallation(UUID installationId) {
        jdbc.sql("""
                INSERT INTO measurement_installations (installation_id) VALUES (:id) ON CONFLICT DO NOTHING
                """).param("id", installationId).update();
        jdbc.sql("""
                SELECT installation_id FROM measurement_installations WHERE installation_id = :id FOR NO KEY UPDATE
                """).param("id", installationId).query(UUID.class).single();
    }

    public Instant quotaTime() {
        return jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single().toInstant();
    }

    public Optional<Instant> quotaThreshold(UUID installationId, Instant cutoff, int limit) {
        return jdbc.sql("""
                SELECT accepted_at FROM measurement_submissions
                WHERE installation_id = :id AND accepted_at > :cutoff
                ORDER BY accepted_at DESC
                LIMIT 1 OFFSET :offset
                """).param("id", installationId).param("cutoff", cutoff.atOffset(ZoneOffset.UTC))
                .param("offset", limit - 1).query(OffsetDateTime.class).optional().map(OffsetDateTime::toInstant);
    }

    public void markAccepted(UUID id, UUID installationId, Instant acceptedAt) {
        jdbc.sql("""
                UPDATE measurement_submissions SET installation_id = :installation, accepted_at = :acceptedAt
                WHERE client_measurement_id = :id
                """).param("id", id).param("installation", installationId)
                .param("acceptedAt", acceptedAt.atOffset(ZoneOffset.UTC)).update();
    }

    public MeasurementV2Response findMeasurement(UUID id, String transport) {
        String table = switch (transport) {
            case "WIFI" -> "wifi_measurements";
            case "MOBILE" -> "mobile_measurements";
            default -> throw new IllegalArgumentException("Неизвестный тип измерения");
        };
        return jdbc.sql("SELECT " + RESPONSE_COLUMNS + " FROM " + table + " WHERE client_measurement_id = :id")
                .param("id", id).query(RESPONSE).single();
    }

    public MeasurementV2Response insertWifi(UUID id, Metrics metrics, String bssid, Integer rssi) {
        // В старом справочнике возможны варианты регистра. При разных аудиториях привязка неоднозначна.
        return bindMetrics(jdbc.sql("""
                INSERT INTO wifi_measurements (client_measurement_id, measured_at, download_speed, upload_speed,
                                               latency_ms, timestamp, created_at, bssid, rssi, auditorium_id)
                VALUES (:id, :measuredAt, :download, :upload, :latency, statement_timestamp(),
                        statement_timestamp(), :bssid, :rssi,
                        (SELECT min(auditorium_id) FROM bssid_mapping WHERE lower(bssid) = :bssid
                         HAVING count(DISTINCT auditorium_id) = 1))
                RETURNING
                """ + RESPONSE_COLUMNS), id, metrics).param("bssid", bssid).param("rssi", rssi)
                .query(RESPONSE).single();
    }

    public boolean lockAuditorium(long id) {
        return jdbc.sql("SELECT id FROM auditoriums WHERE id = :id FOR KEY SHARE")
                .param("id", id).query(Long.class).optional().isPresent();
    }

    public MeasurementV2Response insertMobile(UUID id, Metrics metrics, String operator, long auditorium) {
        return bindMetrics(jdbc.sql("""
                INSERT INTO mobile_measurements (client_measurement_id, measured_at, download_speed, upload_speed,
                                                 latency_ms, timestamp, created_at, operator, auditorium_id)
                VALUES (:id, :measuredAt, :download, :upload, :latency,
                        statement_timestamp(), statement_timestamp(), :operator, :auditorium)
                RETURNING
                """ + RESPONSE_COLUMNS), id, metrics).param("operator", operator).param("auditorium", auditorium)
                .query(RESPONSE).single();
    }

    private JdbcClient.StatementSpec bindMetrics(JdbcClient.StatementSpec statement, UUID id, Metrics metrics) {
        return statement.param("id", id).param("measuredAt", metrics.measuredAt().atOffset(ZoneOffset.UTC))
                .param("download", metrics.download()).param("upload", metrics.upload()).param("latency", metrics.latency());
    }

    public record StoredSubmission(String transport, byte[] hash, UUID installationId) {}

    public record Metrics(Instant measuredAt, double download, double upload, Double latency) {}
}
