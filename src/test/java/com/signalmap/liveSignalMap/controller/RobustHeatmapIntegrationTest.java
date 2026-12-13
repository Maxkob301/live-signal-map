package com.signalmap.liveSignalMap.controller;

import com.signalmap.liveSignalMap.AbstractIntegrationTest;
import com.signalmap.liveSignalMap.config.HeatmapAggregationProperties;
import com.signalmap.liveSignalMap.dto.MobileHeatmapV2Dto;
import com.signalmap.liveSignalMap.dto.WifiHeatmapV2Dto;
import com.signalmap.liveSignalMap.repository.RobustHeatmapQueryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@TestPropertySource(properties = "app.request-limits.heatmap-max-concurrent=1")
@Transactional
class RobustHeatmapIntegrationTest extends AbstractIntegrationTest {

    private static final LocalDateTime FROM = LocalDateTime.parse("2026-03-01T00:00:00");
    private static final LocalDateTime TO = FROM.plusDays(2);
    private static final OffsetDateTime START = FROM.atOffset(ZoneOffset.UTC);
    private static final OffsetDateTime END = TO.atOffset(ZoneOffset.UTC);
    private static final OffsetDateTime MIDDLE = START.plusDays(1);

    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JdbcClient jdbcClient;
    @Autowired private RobustHeatmapQueryRepository heatmap;
    @Autowired private MockMvc mvc;
    private long room;

    @BeforeEach
    void makeRoom() {
        room = room("Aggregation room");
    }

    static Stream<Arguments> medianCases() {
        return Stream.of(
                Arguments.of("one installation, odd sample", List.of(List.of(0, 10, 999)), 10.0),
                Arguments.of("one installation, even sample", List.of(List.of(0, 10, 20, 999)), 15.0),
                Arguments.of("three equal weights", List.of(List.of(0), List.of(20), List.of(999)), 20.0),
                Arguments.of("different weights", List.of(List.of(0), List.of(10, 40, 90)), 40.0),
                Arguments.of("50% with fractional weights", List.of(List.of(10, 30), List.of(50, 90)), 45.0),
                Arguments.of("50% with different weights", List.of(List.of(10), List.of(20, 30, 40, 50),
                        List.of(70)), 35.0),
                Arguments.of("50% with unequal installation counts", List.of(List.of(10), List.of(20),
                        List.of(40, 50, 60, 70)), 37.5),
                Arguments.of("duplicate medians before the boundary", List.of(List.of(10), List.of(10),
                        List.of(40), List.of(50)), 25.0),
                Arguments.of("duplicate medians spanning the boundary", List.of(List.of(0), List.of(10),
                        List.of(10), List.of(100)), 10.0),
                Arguments.of("many high extremes", List.of(List.of(10), List.of(20), List.of(30),
                        Collections.nCopies(64, 9000)), 30.0),
                Arguments.of("many low extremes", List.of(List.of(10), List.of(20), List.of(30),
                        Collections.nCopies(64, 0)), 10.0),
                Arguments.of("valid zero medians", List.of(List.of(0, 0, 100)), 0.0)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("medianCases")
    void calculatesMedians(String name, List<List<Integer>> readings, double expected) {
        seedWifi(readings);

        assertThat(wifi()).singleElement().satisfies(row -> {
            assertThat(row.medianDownloadSpeed()).isEqualTo(expected).isEqualTo(referenceMedian(readings, 2));
            assertThat(row.medianUploadSpeed()).isEqualTo(expected);
            assertThat(row.medianLatencyMs()).isNull();
            assertThat(row.medianRssi()).isNull();
            assertThat(row.measurementCount()).isEqualTo(readings.stream().mapToInt(List::size).sum());
            assertThat(row.installationCount()).isEqualTo(readings.size());
        });
    }

    @Test
    void honorsConfiguredCapAndRecognizesEquivalentSumsOfDifferentRoots() {
        List<List<Integer>> readings = List.of(List.of(10, 10), List.of(20, 20), Collections.nCopies(8, 80));
        seedWifi(readings);

        assertThat(wifi()).singleElement().extracting(WifiHeatmapV2Dto::medianDownloadSpeed).isEqualTo(20.0);
        var higherCap = new RobustHeatmapQueryRepository(jdbcClient,
                new HeatmapAggregationProperties(new BigDecimal("3")));
        assertThat(higherCap.getWifiHeatmap(FROM, TO)).singleElement()
                .extracting(WifiHeatmapV2Dto::medianDownloadSpeed).isEqualTo(50.0)
                .isEqualTo(referenceMedian(readings, 3));
    }

    @Test
    void weightsLatencyAndRssiByTheirOwnAvailableValues() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        wifi(first, room, MIDDLE, 10, 100, 50.0, null);
        wifi(first, room, MIDDLE, 10, 100, null, null);
        wifi(first, room, MIDDLE, 10, 100, null, -80);
        wifi(first, room, MIDDLE, 10, 100, null, -60);
        wifi(second, room, MIDDLE, 20, 200, 8.0, -40);
        wifi(second, room, MIDDLE, 20, 200, 12.0, null);

        assertThat(wifi()).singleElement().satisfies(row -> {
            assertThat(row.medianDownloadSpeed()).isEqualTo(10.0);
            assertThat(row.medianUploadSpeed()).isEqualTo(100.0);
            assertThat(row.medianLatencyMs()).isEqualTo(10.0);
            assertThat(row.medianRssi()).isEqualTo(-70.0);
            assertThat(row.measurementCount()).isEqualTo(6);
            assertThat(row.installationCount()).isEqualTo(2);
        });
    }

    @Test
    void filtersByMeasuredTimeAndInstallationAndDoesNotJoinPolygons() throws Exception {
        UUID installation = UUID.randomUUID();
        long otherRoom = room("Second room");
        jdbc.update("INSERT INTO auditorium_map_regions (auditorium_id, region_id) VALUES (?, ?), (?, ?)",
                room, "test-aggregation-left", room, "test-aggregation-right");

        wifi(installation, room, START, 10, 10, null, null);
        wifi(installation, room, MIDDLE, 20, 20, null, null);
        wifi(installation, room, END, 30, 30, null, null);
        wifi(installation, room, START.minusSeconds(1), 100, 100, null, null);
        wifi(installation, room, END.plusSeconds(1), 100, 100, null, null);
        wifi(null, room, MIDDLE, 800, 800, null, null); // Historical v2 receipt without an installation.
        jdbc.update("""
                INSERT INTO wifi_measurements (auditorium_id, timestamp, download_speed, upload_speed, ping)
                VALUES (?, ?, 900, 900, 1)
                """, room, MIDDLE); // Historical row without a receipt.
        wifi(installation, otherRoom, MIDDLE, 990, 990, null, null);
        wifi(installation, otherRoom, MIDDLE, 990, 990, null, null);
        wifi(null, otherRoom, MIDDLE, 990, 990, null, null);
        for (int i = 0; i < 3; i++) {
            mobile(installation, otherRoom, "A", 200);
        }

        assertThat(wifi()).singleElement().satisfies(row -> {
            assertThat(row.auditoriumId()).isEqualTo(room);
            assertThat(row.medianDownloadSpeed()).isEqualTo(20.0);
            assertThat(row.measurementCount()).isEqualTo(3);
            assertThat(row.installationCount()).isEqualTo(1);
        });
        assertThat(heatmap.getMobileHeatmap(FROM, TO)).hasSize(2)
                .allSatisfy(row -> assertThat(row.auditoriumId()).isEqualTo(otherRoom));

        String response = mvc.perform(get("/api/v2/heatmap/wifi")
                        .param("from", FROM.toString()).param("to", TO.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].auditoriumId").value(room))
                .andExpect(jsonPath("$[0].measurementCount").value(3))
                .andExpect(jsonPath("$[0].installationCount").value(1))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain(installation.toString(), "installationId", "clientMeasurementId");
    }

    @Test
    void totalsPoolRawMobileReadingsAndCountSharedInstallationsOnce() throws Exception {
        UUID shared = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            mobile(shared, room, "A", 10);
        }
        for (int i = 0; i < 4; i++) {
            mobile(shared, room, "B", 100);
        }
        UUID other = UUID.randomUUID();
        mobile(other, room, "C", 0);
        mobile(other, room, "C", 0);
        mobile(UUID.randomUUID(), room, "D", 1000);

        assertThat(wifi()).isEmpty();
        assertThat(heatmap.getMobileHeatmap(FROM, TO)).containsExactly(
                new MobileHeatmapV2Dto(room, "Aggregation room", "Test building", null, 100.0, 100.0, null, 10, 3),
                new MobileHeatmapV2Dto(room, "Aggregation room", "Test building", "A", 10.0, 10.0, null, 3, 1),
                new MobileHeatmapV2Dto(room, "Aggregation room", "Test building", "B", 100.0, 100.0, null, 4, 1));

        String response = mvc.perform(get("/api/v2/heatmap/mobile")
                        .param("from", FROM.toString()).param("to", TO.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].operator").isEmpty())
                .andExpect(jsonPath("$[0].medianDownloadSpeed").value(100.0))
                .andExpect(jsonPath("$[1].operator").value("A"))
                .andExpect(jsonPath("$[2].operator").value("B"))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).contains("\"operator\":null").doesNotContain(
                shared.toString(), other.toString(), "installationId", "clientMeasurementId", "avgDownloadSpeed");
    }

    @Test
    void totalCanQualifyWithoutAnyOperatorQualifying() {
        UUID installation = UUID.randomUUID();
        mobile(installation, room, "A", 10);
        mobile(installation, room, "A", 20);
        assertThat(heatmap.getMobileHeatmap(FROM, TO)).isEmpty();

        mobile(installation, room, "B", 30);
        assertThat(heatmap.getMobileHeatmap(FROM, TO)).containsExactly(
                new MobileHeatmapV2Dto(room, "Aggregation room", "Test building", null, 20.0, 20.0, null, 3, 1));
    }

    @Test
    void blockedPostgresAggregationHoldsSlotForOtherV2Requests() throws Exception {
        try (var executor = Executors.newSingleThreadExecutor();
             var lockConnection = dataSource.getConnection();
             var statement = lockConnection.createStatement()) {
            lockConnection.setAutoCommit(false);
            statement.execute("LOCK TABLE wifi_measurements IN ACCESS EXCLUSIVE MODE");
            var pending = executor.submit(() -> mvc.perform(get("/api/v2/heatmap/wifi")
                            .param("from", FROM.toString()).param("to", TO.toString()))
                    .andReturn().getResponse().getStatus());
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM pg_stat_activity
                            WHERE datname = current_database() AND wait_event_type = 'Lock'
                              AND query LIKE 'WITH eligible AS (%'
                        )
                        """, Boolean.class)));
                mvc.perform(get("/api/v2/heatmap/mobile").param("from", FROM.toString()).param("to", TO.toString()))
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(header().string("Retry-After", "5"));
                mvc.perform(get("/api/heatmap/mobile").param("from", FROM.toString()).param("to", TO.toString()))
                        .andExpect(status().isUnauthorized());
                mvc.perform(get("/api/heatmap/mobile").param("from", FROM.toString()).param("to", TO.toString())
                                .with(user("admin").roles("ADMIN")))
                        .andExpect(status().isForbidden());
                mvc.perform(post("/api/v2/heatmap/wifi").with(user("admin").roles("ADMIN")))
                        .andExpect(status().isForbidden());
            } finally {
                lockConnection.rollback();
            }
            assertThat(pending.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            mvc.perform(get("/api/v2/heatmap/mobile")
                            .param("from", FROM.toString()).param("to", TO.toString()))
                    .andExpect(status().isOk());
        }
    }

    private List<WifiHeatmapV2Dto> wifi() {
        return heatmap.getWifiHeatmap(FROM, TO);
    }

    private void seedWifi(List<List<Integer>> byInstallation) {
        for (List<Integer> readings : byInstallation) {
            UUID installation = UUID.randomUUID();
            for (int reading : readings) {
                wifi(installation, room, MIDDLE, reading, reading, null, null);
            }
        }
    }

    private long room(String name) {
        return jdbc.queryForObject("""
                INSERT INTO auditoriums (name, building, floor) VALUES (?, 'Test building', 1) RETURNING id
                """, Long.class, name);
    }

    private UUID receipt(UUID installation, String transport) {
        UUID measurement = UUID.randomUUID();
        if (installation != null) {
            jdbc.update("INSERT INTO measurement_installations VALUES (?) ON CONFLICT DO NOTHING", installation);
        }
        jdbc.update("""
                INSERT INTO measurement_submissions
                    (client_measurement_id, transport, payload_hash, installation_id, accepted_at)
                VALUES (?, ?, ?, ?, ?)
                """, measurement, transport, new byte[32], installation, installation == null ? null : MIDDLE);
        return measurement;
    }

    private void wifi(UUID installation, long auditorium, OffsetDateTime measuredAt, double download,
                      double upload, Double latency, Integer rssi) {
        jdbc.update("""
                INSERT INTO wifi_measurements (client_measurement_id, auditorium_id, measured_at, timestamp,
                                               download_speed, upload_speed, latency_ms, rssi)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, receipt(installation, "WIFI"), auditorium, measuredAt, START.minusDays(3),
                download, upload, latency, rssi);
    }

    private void mobile(UUID installation, long auditorium, String operator, double speed) {
        jdbc.update("""
                INSERT INTO mobile_measurements (client_measurement_id, auditorium_id, measured_at, timestamp,
                                                 operator, download_speed, upload_speed)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, receipt(installation, "MOBILE"), auditorium, MIDDLE, START.minusDays(3), operator, speed, speed);
    }

    private static double referenceMedian(List<List<Integer>> readings, double cap) {
        record Vote(double value, double weight) {}
        List<Vote> votes = readings.stream().map(sample -> {
            int[] sorted = sample.stream().mapToInt(Integer::intValue).toArray();
            Arrays.sort(sorted);
            double middle = (sorted[(sorted.length - 1) / 2] + sorted[sorted.length / 2]) / 2.0;
            return new Vote(middle, Math.min(Math.sqrt(sorted.length), cap));
        }).sorted(Comparator.comparingDouble(Vote::value)).toList();

        double balance = -votes.stream().mapToDouble(Vote::weight).sum();
        for (int index = 0; index < votes.size(); index++) {
            Vote vote = votes.get(index);
            balance += 2 * vote.weight();
            if (Math.abs(balance) < 1e-12 && index + 1 < votes.size()) {
                return (vote.value() + votes.get(index + 1).value()) / 2;
            }
            if (balance > 0) {
                return vote.value();
            }
        }
        throw new AssertionError("No reference median");
    }
}
