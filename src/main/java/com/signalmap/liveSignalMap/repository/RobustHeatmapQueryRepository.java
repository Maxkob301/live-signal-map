package com.signalmap.liveSignalMap.repository;

import com.signalmap.liveSignalMap.config.HeatmapAggregationProperties;
import com.signalmap.liveSignalMap.dto.MobileHeatmapV2Dto;
import com.signalmap.liveSignalMap.dto.WifiHeatmapV2Dto;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class RobustHeatmapQueryRepository {

    private static final String ELIGIBLE = """
            SELECT m.auditorium_id, %s, s.installation_id,
                   m.download_speed, m.upload_speed, m.latency_ms, %s
            FROM %s m
            JOIN measurement_submissions s
              ON s.client_measurement_id = m.client_measurement_id AND s.transport = '%s'
            WHERE s.installation_id IS NOT NULL AND m.auditorium_id IS NOT NULL
              AND m.measured_at BETWEEN :from AND :to
              AND m.download_speed BETWEEN 0 AND 10000 AND m.upload_speed BETWEEN 0 AND 10000
            """;

    // Accumulate decimal weights. The relative tolerance covers rounding in square roots,
    // including equivalent sums of different roots when the configured cap is above 2.
    // For n >= 4 a cap of at most 2 always applies, so there is no square root to evaluate.
    private static final String AGGREGATE = """
            WITH eligible AS (
                %s
            ), installations AS (
                SELECT auditorium_id, operator, count(*) AS measurement_count,
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY download_speed) AS download,
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY upload_speed) AS upload,
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY latency_ms) AS latency,
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY rssi) AS rssi,
                       count(download_speed) AS download_count, count(upload_speed) AS upload_count,
                       count(latency_ms) AS latency_count, count(rssi) AS rssi_count
                FROM eligible
                GROUP BY %s
            ), sample_counts AS (
                SELECT auditorium_id, operator, sum(measurement_count) AS measurement_count,
                       count(*) AS installation_count
                FROM installations
                GROUP BY auditorium_id, operator
                HAVING sum(measurement_count) >= 3
            ), weights_by_value AS (
                SELECT i.auditorium_id, i.operator, metric, median,
                       sum(LEAST(CASE available
                           WHEN 1 THEN CAST(1 AS numeric)
                           WHEN 2 THEN sqrt(CAST(2 AS numeric(59,40)))
                           WHEN 3 THEN sqrt(CAST(3 AS numeric(59,40)))
                           ELSE CASE WHEN :maxWeight <= 2 THEN CAST(2 AS numeric)
                                     ELSE sqrt(CAST(available AS numeric(59,40))) END
                       END, :maxWeight)) AS weight
                FROM installations i
                JOIN sample_counts c ON c.auditorium_id = i.auditorium_id
                    AND c.operator IS NOT DISTINCT FROM i.operator
                CROSS JOIN LATERAL (VALUES
                    ('download', download, download_count),
                    ('upload', upload, upload_count),
                    ('latency', latency, latency_count),
                    ('rssi', rssi, rssi_count)
                ) AS metrics(metric, median, available)
                WHERE available > 0
                GROUP BY i.auditorium_id, i.operator, metric, median
            ), distribution AS (
                SELECT *,
                       2 * sum(weight) OVER running_weight
                           - sum(weight) OVER metric_partition AS distance,
                       sum(weight) OVER metric_partition * 1e-25 AS tolerance,
                       lead(median) OVER running_weight AS next_median
                FROM weights_by_value
                WINDOW metric_partition AS (PARTITION BY auditorium_id, operator, metric),
                       running_weight AS (metric_partition ORDER BY median ROWS UNBOUNDED PRECEDING)
            ), medians AS (
                SELECT DISTINCT ON (auditorium_id, operator, metric) auditorium_id, operator, metric,
                       CASE WHEN abs(distance) <= tolerance AND next_median IS NOT NULL
                            THEN (median + next_median) / 2 ELSE median END AS value
                FROM distribution
                WHERE distance >= -tolerance
                ORDER BY auditorium_id, operator, metric, median
            )
            SELECT c.auditorium_id, a.name AS auditorium_name, a.building, c.operator,
                   max(value) FILTER (WHERE metric = 'download') AS median_download_speed,
                   max(value) FILTER (WHERE metric = 'upload') AS median_upload_speed,
                   max(value) FILTER (WHERE metric = 'latency') AS median_latency_ms,
                   max(value) FILTER (WHERE metric = 'rssi') AS median_rssi,
                   c.measurement_count, c.installation_count
            FROM sample_counts c
            LEFT JOIN auditoriums a ON a.id = c.auditorium_id
            LEFT JOIN medians v ON v.auditorium_id = c.auditorium_id
                AND v.operator IS NOT DISTINCT FROM c.operator
            GROUP BY c.auditorium_id, a.name, a.building, c.operator, c.measurement_count, c.installation_count
            ORDER BY c.auditorium_id, c.operator NULLS FIRST
            """;

    private static final String WIFI_SQL = AGGREGATE.formatted(
            ELIGIBLE.formatted("CAST(NULL AS text) AS operator", "m.rssi", "wifi_measurements", "WIFI"),
            "auditorium_id, operator, installation_id");
    private static final String MOBILE_SQL = AGGREGATE.formatted(
            ELIGIBLE.formatted("m.operator", "CAST(NULL AS integer) AS rssi", "mobile_measurements", "MOBILE")
                    + " AND m.operator IS NOT NULL",
            "GROUPING SETS ((auditorium_id, installation_id), (auditorium_id, operator, installation_id))");

    private final JdbcClient jdbc;
    private final HeatmapAggregationProperties properties;

    public List<WifiHeatmapV2Dto> getWifiHeatmap(LocalDateTime from, LocalDateTime to) {
        return query(WIFI_SQL, from, to).query(WifiHeatmapV2Dto.class).list();
    }

    public List<MobileHeatmapV2Dto> getMobileHeatmap(LocalDateTime from, LocalDateTime to) {
        return query(MOBILE_SQL, from, to).query(MobileHeatmapV2Dto.class).list();
    }

    private JdbcClient.StatementSpec query(String sql, LocalDateTime from, LocalDateTime to) {
        return jdbc.sql(sql)
                .param("from", from.atOffset(ZoneOffset.UTC))
                .param("to", to.atOffset(ZoneOffset.UTC))
                .param("maxWeight", properties.maxInstallationWeight());
    }
}
