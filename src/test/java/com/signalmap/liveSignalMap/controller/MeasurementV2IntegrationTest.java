package com.signalmap.liveSignalMap.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.signalmap.liveSignalMap.AbstractIntegrationTest;
import com.signalmap.liveSignalMap.repository.MeasurementSubmissionRepository;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.sql.DataSource;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.datasource.hikari.connection-init-sql=SET TIME ZONE 'Asia/Tokyo'")
class MeasurementV2IntegrationTest extends AbstractIntegrationTest {

    private static final String MEASURED_AT = "2024-06-01T10:15:30.123456Z";

    private final UUID installation = UUID.randomUUID();

    @MockitoSpyBean MeasurementSubmissionRepository submissions;
    @Autowired MockMvc mvc;
    @Autowired HeatmapController heatmapController;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired DataSourceProperties dataSourceProperties;

    @Test
    void savesWifiWithExactSpeedsFractionalLatencyAndTwoDistinctTimes() throws Exception {
        UUID id = UUID.randomUUID();
        long room = room();
        addMapping("AA:77:00:00:00:01", room);
        Instant before = databaseTime();
        JsonNode response = send("wifi", wifi(id, "Aa:77:00:00:00:01", "12.123456789"), 201);

        assertThat(response.path("clientMeasurementId").asText()).isEqualTo(id.toString());
        assertThat(response.has("installationId")).isFalse();
        assertThat(jdbc.queryForObject("SELECT installation_id FROM measurement_submissions WHERE client_measurement_id = ?",
                UUID.class, id)).isEqualTo(installation);
        assertThat(response.path("measuredAt").asText()).isEqualTo(MEASURED_AT);
        assertThat(Instant.parse(response.path("receivedAt").asText())).isBetween(before, databaseTime());
        assertThat(response.path("mappingStatus").asText()).isEqualTo("MAPPED");
        assertThat(response.path("auditoriumId").asLong()).isEqualTo(room);
        var row = jdbc.queryForMap("SELECT * FROM wifi_measurements WHERE client_measurement_id = ?", id);
        assertThat(row.get("id")).isEqualTo(response.path("id").asLong());
        assertThat(row.get("bssid")).isEqualTo("aa:77:00:00:00:01");
        assertThat(row.get("download_speed")).isEqualTo(54.12345678901234);
        assertThat(row.get("upload_speed")).isEqualTo(7.123456789012345);
        assertThat(row.get("latency_ms")).isEqualTo(12.123456789);
        assertThat(row.get("ping")).isNull();
        assertThat(row.get("rssi")).isEqualTo(-126);
        assertThat(jdbc.queryForObject("SELECT current_setting('TimeZone')", String.class)).isEqualTo("Asia/Tokyo");
        Instant storedTime = jdbc.queryForObject("SELECT measured_at FROM wifi_measurements WHERE client_measurement_id = ?",
                (rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant(), id);
        assertThat(storedTime).isEqualTo(Instant.parse(MEASURED_AT));
    }

    @Test
    void savesMobileWithoutLatencyAndReplaysOriginalResponse() throws Exception {
        UUID id = UUID.randomUUID();
        long room = room();
        String request = mobile(id, room, "null");
        JsonNode first = send("mobile", request, 201);
        JsonNode replay = send("mobile", request.replace("  MTS  ", "MTS"), 200);

        assertThat(replay).isEqualTo(first);
        assertThat(first.path("auditoriumId").asLong()).isEqualTo(room);
        assertThat(first.path("mappingStatus").asText()).isEqualTo("MAPPED");
        var row = jdbc.queryForMap("SELECT * FROM mobile_measurements WHERE client_measurement_id = ?", id);
        assertThat(row.get("latency_ms")).isNull();
        assertThat(row.get("ping")).isNull();
        assertThat(row.get("operator")).isEqualTo("MTS");
    }

    @Test
    void lostResponseAndCatalogChangeStillReplayUnmappedMeasurement() throws Exception {
        UUID id = UUID.randomUUID();
        String bssid = "aa:77:00:00:00:02";
        String request = wifi(id, bssid, "null");
        MvcResult ignoredResponse = perform("wifi", request);
        assertThat(ignoredResponse.getResponse().getStatus()).isEqualTo(201);
        addMapping(bssid, room());

        JsonNode replay = send("wifi", request, 200);
        assertThat(replay).isEqualTo(json(ignoredResponse));
        assertThat(replay.path("mappingStatus").asText()).isEqualTo("UNMAPPED");
        assertThat(replay.path("auditoriumId").isNull()).isTrue();
        assertThat(count("wifi_measurements", id)).isOne();
    }

    @Test
    void ambiguousCaseInsensitiveCatalogMatchRemainsUnmapped() throws Exception {
        addMapping("AA:77:00:00:00:03", room());
        addMapping("aa:77:00:00:00:03", room());
        JsonNode response = send("wifi", wifi(UUID.randomUUID(), "aa:77:00:00:00:03", "null"), 201);
        assertThat(response.path("mappingStatus").asText()).isEqualTo("UNMAPPED");
    }

    @Test
    void canonicalizesZeroTimeAndBssidButDistinguishesNullAndDifferentPreciseValues() throws Exception {
        UUID id = UUID.randomUUID();
        String first = wifi(id, "AA:77:00:00:00:04", "-0.0").replace(MEASURED_AT, "2024-06-01T10:15:30.1Z");
        String equivalent = wifi(id, "aa:77:00:00:00:04", "0").replace(MEASURED_AT, "2024-06-01T10:15:30.100000Z");
        JsonNode original = send("wifi", first, 201);
        assertThat(send("wifi", equivalent, 200)).isEqualTo(original);
        assertError("wifi", equivalent.replace("\"latencyMs\":0", "\"latencyMs\":null"), 409, "MEASUREMENT_ID_CONFLICT");
        assertError("wifi", equivalent.replace("54.12345678901234", "54.12345678901235"), 409, "MEASUREMENT_ID_CONFLICT");
        assertError("mobile", mobile(id, room(), "0"), 409, "MEASUREMENT_ID_CONFLICT");
    }

    @Test
    void unknownAuditoriumRollsBackReservation() throws Exception {
        UUID id = UUID.randomUUID();
        assertError("mobile", mobile(id, Long.MAX_VALUE, "1.25"), 422, "AUDITORIUM_NOT_FOUND");
        assertThat(count("measurement_submissions", id)).isZero();
        send("mobile", mobile(id, room(), "1.25"), 201);
    }

    @Test
    void databaseInsertFailureRollsBackReservationAndRemainsInternalError() throws Exception {
        UUID id = UUID.randomUUID();
        String bssid = "aa:77:00:00:00:05";
        String request = wifi(id, bssid, "1");
        freezeQuotaTime();
        fillMinute(19);
        jdbc.execute("ALTER TABLE wifi_measurements ADD CONSTRAINT force_v2_test_failure CHECK (bssid <> '" + bssid + "')");
        try {
            assertError("wifi", request, 500, "INTERNAL_ERROR");
            assertThat(count("measurement_submissions", id)).isZero();
        } finally {
            jdbc.execute("ALTER TABLE wifi_measurements DROP CONSTRAINT force_v2_test_failure");
        }
        assertThat(acceptedCount(installation)).isEqualTo(19);
        send("wifi", request, 201);
        assertThat(acceptedCount(installation)).isEqualTo(20);
    }

    @Test
    void confirmedTransientFailureReturns503AndCanBeRetried() throws Exception {
        UUID id = UUID.randomUUID();
        String request = wifi(id, "aa:77:00:00:00:09", "1.5");
        jdbc.execute("""
                CREATE FUNCTION reject_v2_test_insert() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE SQLSTATE '40001' USING MESSAGE = 'Ошибка сериализации для теста';
                END;
                $$
                """);
        jdbc.execute("""
                CREATE TRIGGER reject_v2_test_insert BEFORE INSERT ON wifi_measurements
                FOR EACH ROW WHEN (NEW.bssid = 'aa:77:00:00:00:09') EXECUTE FUNCTION reject_v2_test_insert()
                """);
        try {
            assertError("wifi", request, 503, "TEMPORARY_UNAVAILABLE");
            assertThat(count("measurement_submissions", id)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER reject_v2_test_insert ON wifi_measurements");
            jdbc.execute("DROP FUNCTION reject_v2_test_insert()");
        }
        send("wifi", request, 201);
    }

    @Test
    void concurrentRequestsWaitForTheWinningTransactionAndReturnOneMeasurement() throws Exception {
        UUID id = UUID.randomUUID();
        String request = wifi(id, "aa:77:00:00:00:06", "1.5");
        try (var executor = Executors.newFixedThreadPool(2); var lock = dataSource.getConnection()) {
            lock.setAutoCommit(false);
            try (var statement = lock.createStatement()) {
                statement.execute("LOCK TABLE bssid_mapping IN ACCESS EXCLUSIVE MODE");
            }
            var first = executor.submit(() -> perform("wifi", request));
            try {
                waitForBlockedQuery("INSERT INTO wifi_measurements");
                var second = executor.submit(() -> perform("wifi", request));
                waitForBlockedQuery("INSERT INTO measurement_submissions");
                lock.commit();

                MvcResult created = first.get(10, TimeUnit.SECONDS);
                MvcResult replay = second.get(10, TimeUnit.SECONDS);
                assertThat(created.getResponse().getStatus()).isEqualTo(201);
                assertThat(replay.getResponse().getStatus()).isEqualTo(200);
                assertThat(json(created)).isEqualTo(json(replay));
            } finally {
                lock.rollback();
            }
        }
        assertThat(count("measurement_submissions", id)).isOne();
        assertThat(count("wifi_measurements", id)).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"NaN", "\"Infinity\"", "1e999", "-0.01", "10000.00001", "null", "\"1.5\""})
    void rejectsInvalidDownload(String value) throws Exception {
        assertError("wifi", wifi(UUID.randomUUID(), "aa:77:00:00:00:07", "null")
                .replace("54.12345678901234", value), 400, "INVALID_MEASUREMENT");
    }

    @Test
    void acceptsOldOfflineMeasurementsAndBoundedClockSkew() throws Exception {
        String bssid = "aa:77:00:00:00:10";
        String slightSkew = Instant.now().plusSeconds(240).truncatedTo(java.time.temporal.ChronoUnit.MILLIS).toString();
        String excessiveSkew = Instant.now().plusSeconds(360).truncatedTo(java.time.temporal.ChronoUnit.MILLIS).toString();
        send("wifi", wifi(UUID.randomUUID(), bssid, "null").replace(MEASURED_AT, slightSkew), 201);
        var id = UUID.randomUUID();
        assertError("wifi", wifi(id, bssid, "null").replace(MEASURED_AT, excessiveSkew), 400, "INVALID_MEASUREMENT");
        assertThat(count("measurement_submissions", id)).isZero();
        var room = room();
        assertError("mobile", mobile(UUID.randomUUID(), room, "null").replace(MEASURED_AT, excessiveSkew), 400,
                "INVALID_MEASUREMENT");
        String oldMeasurement = mobile(id, room, "null").replace(MEASURED_AT, "2000-01-01T00:00:00Z");
        assertThat(send("mobile", oldMeasurement, 201).path("measuredAt").asText()).isEqualTo("2000-01-01T00:00:00Z");
        send("mobile", oldMeasurement, 200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.5", "1.0", "1e0", "\"1\"", "true", "[]", "{}"})
    void rejectsNonIntegerTokensForAuditoriumAndRssi(String value) throws Exception {
        assertError("mobile", mobile(UUID.randomUUID(), 1, "null").replace("\"auditoriumId\":1", "\"auditoriumId\":" + value),
                400, "INVALID_MEASUREMENT");
        assertError("wifi", wifi(UUID.randomUUID(), "aa:77:00:00:00:11", "null").replace("-126", value),
                400, "INVALID_MEASUREMENT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"1.5\"", "\"\"", "true", "[]", "{}"})
    void rejectsNonNumericTokensForOptionalLatency(String value) throws Exception {
        assertError("wifi", wifi(UUID.randomUUID(), "aa:77:00:00:00:12", value), 400, "INVALID_MEASUREMENT");
    }

    @Test
    void rejectsMalformedJsonAndInvalidFields() throws Exception {
        String valid = wifi(UUID.randomUUID(), "aa:77:00:00:00:07", "2");
        assertError("wifi", "{", 400, "INVALID_MEASUREMENT");
        assertError("wifi", valid + " {}", 400, "INVALID_MEASUREMENT");
        assertError("wifi", valid.replace("\"bssid\":", "\"deviceHash\":\"unexpected\",\"bssid\":"), 400, "INVALID_MEASUREMENT");
        assertError("wifi", valid.replaceFirst("[0-9a-f]{8}-[0-9a-f-]{27}", "1-1-1-1-1"), 400, "INVALID_MEASUREMENT");
        assertError("wifi", valid.replace(MEASURED_AT, "2024-06-01T10:15:30.1234567Z"), 400, "INVALID_MEASUREMENT");
        assertError("wifi", valid.replace(MEASURED_AT, "2024-06-01T10:15:30+01:00"), 400, "INVALID_MEASUREMENT");
        assertError("wifi", valid.replace("-126", "-127"), 400, "INVALID_MEASUREMENT");
        assertError("wifi", valid.replace("-126", "-1.5"), 400, "INVALID_MEASUREMENT");
        assertError("wifi", valid.replace("aa:77:00:00:00:07", "02:00:00:00:00:00"), 400, "INVALID_MEASUREMENT");
        assertError("wifi", valid.replace("\"latencyMs\":2", "\"latencyMs\":10001"), 400, "INVALID_MEASUREMENT");
        assertError("mobile", mobile(UUID.randomUUID(), 1, "null").replace("  MTS  ", "  "), 400, "INVALID_MEASUREMENT");
        assertError("mobile", mobile(UUID.randomUUID(), 1, "null").replace("\"auditoriumId\":1", "\"auditoriumId\":null"),
                400, "INVALID_MEASUREMENT");
    }

    @Test
    void heatmapCombinesLegacyAndV2AtInclusiveUtcBoundaries() throws Exception {
        long room = room();
        String bssid = "aa:77:00:00:00:08";
        addMapping(bssid, room);
        String from = "2024-06-01T10:00:00";
        String to = "2024-06-01T11:00:00";

        // Историческая точка записана в локальном времени действующего legacy API.
        jdbc.update("""
                INSERT INTO wifi_measurements (bssid, auditorium_id, download_speed, upload_speed, ping, timestamp)
                VALUES (?, ?, 50, 5, 15, ?)
                """, bssid, room, java.sql.Timestamp.valueOf("2024-06-01 10:30:00"));
        send("wifi", wifi(UUID.randomUUID(), bssid, "null").replace(MEASURED_AT, from + "Z")
                .replace("54.12345678901234", "0"), 201);
        send("wifi", wifi(UUID.randomUUID(), bssid, "10.5").replace(MEASURED_AT, to + "Z")
                .replace("54.12345678901234", "10000"), 201);
        send("wifi", wifi(UUID.randomUUID(), bssid, "999").replace(MEASURED_AT, "2024-06-01T11:00:00.000001Z"), 201);
        send("wifi", wifi(UUID.randomUUID(), bssid, "999").replace(MEASURED_AT, "2024-06-01T09:59:59.999999Z"), 201);

        JsonNode entry = heatmap("wifi", room, from, to);
        assertThat(entry.path("measurementCount").asInt()).isEqualTo(3);
        assertThat(entry.path("avgPing").asDouble()).isEqualTo(12.75);
        assertThat(entry.path("avgDownloadSpeed").asDouble()).isEqualTo(3350);
    }

    @Test
    void mobileHeatmapCountsMeasurementsWithMissingLatencyAndReportsNullAverage() throws Exception {
        long room = room();
        for (int i = 0; i < 3; i++) {
            send("mobile", mobile(UUID.randomUUID(), room, "null"), 201);
        }
        JsonNode entry = heatmap("mobile", room, "2024-06-01T10:00:00", "2024-06-01T11:00:00");
        assertThat(entry.path("measurementCount").asInt()).isEqualTo(3);
        assertThat(entry.path("avgPing").isNull()).isTrue();
    }

    @Test
    void upgradesLegacyRowsAndEnforcesRegistryForeignKeysAndUniqueness() throws Exception {
        String schema = "v2_upgrade_test";
        jdbc.execute("CREATE SCHEMA " + schema);
        String url = dataSourceProperties.getUrl();
        var isolated = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,
                dataSourceProperties.getUsername(), dataSourceProperties.getPassword());
        var sql = new JdbcTemplate(isolated);
        try {
            migrate(isolated, schema, "db/changelog/changes/V1__init_schema.yaml");
            sql.update("INSERT INTO wifi_measurements (id, ping, timestamp) VALUES (456, 19, now())");
            sql.update("INSERT INTO mobile_measurements (id, ping, timestamp) VALUES (789, 25, now())");
            migrate(isolated, schema, "db/changelog/changes/V2__measurement_submissions.sql");
            UUID historicalId = UUID.randomUUID();
            sql.update("INSERT INTO measurement_submissions VALUES (?, 'WIFI', ?)", historicalId, new byte[32]);
            sql.update("""
                    INSERT INTO wifi_measurements (id, client_measurement_id, measured_at, timestamp)
                    VALUES (457, ?, now(), now())
                    """, historicalId);
            migrate(isolated, schema, "db/changelog/db.changelog-master.yaml");

            assertThat(sql.queryForMap("""
                    SELECT installation_id, accepted_at FROM measurement_submissions WHERE client_measurement_id=?
                    """, historicalId)).containsEntry("installation_id", null).containsEntry("accepted_at", null);
            assertThat(sql.queryForObject("SELECT client_measurement_id FROM wifi_measurements WHERE id=457",
                    UUID.class)).isEqualTo(historicalId);

            assertThat(sql.queryForMap("SELECT ping, client_measurement_id, measured_at, latency_ms FROM wifi_measurements WHERE id=456"))
                    .containsEntry("ping", 19).containsEntry("client_measurement_id", null)
                    .containsEntry("measured_at", null).containsEntry("latency_ms", null);
            assertThat(sql.queryForObject("SELECT ping FROM mobile_measurements WHERE id=789", Integer.class)).isEqualTo(25);
            UUID id = UUID.randomUUID();
            assertThatThrownBy(() -> sql.update("""
                    INSERT INTO wifi_measurements (client_measurement_id, measured_at, timestamp)
                    VALUES (?, now(), now())
                    """, id)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            sql.update("""
                    INSERT INTO measurement_submissions (client_measurement_id, transport, payload_hash)
                    VALUES (?, 'MOBILE', ?)
                    """, id, new byte[32]);
            String insert = "INSERT INTO mobile_measurements (client_measurement_id, measured_at, timestamp) VALUES (?, now(), now())";
            sql.update(insert, id);
            assertThatThrownBy(() -> sql.update(insert, id)).isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        } finally {
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Test
    void sharesMinuteQuotaAcrossTransportsAndReplaysEvenAtTheLimit() throws Exception {
        var time = freezeQuotaTime();
        Instant first = time.get();
        fillMinute(19);
        String mobile = mobile(UUID.randomUUID(), room(), "null");
        JsonNode accepted = send("mobile", mobile, 201);
        UUID denied = UUID.randomUUID();
        String wifi = wifi(denied, "aa:77:00:00:00:10", "null");

        time.set(first.plusMillis(1250));
        assertQuota(perform("wifi", wifi), "59");
        assertThat(count("measurement_submissions", denied)).isZero();
        assertThat(count("wifi_measurements", denied)).isZero();
        assertThat(send("mobile", mobile, 200)).isEqualTo(accepted);
        assertThat(acceptedCount(installation)).isEqualTo(20);

        UUID another = UUID.randomUUID();
        MvcResult conflict = perform("mobile", mobile, another);
        assertThat(conflict.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(conflict).path("code").asText()).isEqualTo("MEASUREMENT_ID_CONFLICT");
        assertThat(acceptedCount(another)).isZero();

        time.set(first.plusSeconds(60));
        send("wifi", wifi, 201);
    }

    @Test
    void enforcesDailyQuotaAndUsesTheLongerWaitWhenBothWindowsAreFull() throws Exception {
        var time = freezeQuotaTime();
        Instant first = time.get();
        for (int batch = 0; batch < 6; batch++) {
            time.set(first.plusSeconds(batch * 60L));
            fillMinute(20);
        }
        assertThat(acceptedCount(installation)).isEqualTo(120);
        UUID id = UUID.randomUUID();
        String request = wifi(id, "aa:77:00:00:00:10", "null");

        assertQuota(perform("wifi", request), "86100");
        time.set(first.plusSeconds(360));
        assertQuota(perform("wifi", request), "86040");
        time.set(first.plusSeconds(86_400).minusNanos(1000));
        assertQuota(perform("wifi", request), "1");
        assertThat(count("measurement_submissions", id)).isZero();
        time.set(first.plusSeconds(86_400));
        send("wifi", request, 201);
    }

    @Test
    void replayOfHistoricalV2MeasurementConflictsWithoutAssigningOwnership() throws Exception {
        UUID id = UUID.randomUUID();
        String request = wifi(id, "aa:77:00:00:00:10", "null");
        JsonNode response = send("wifi", request, 201);
        jdbc.update("""
                UPDATE measurement_submissions SET installation_id = NULL, accepted_at = NULL
                WHERE client_measurement_id = ?
                """, id);

        assertError("wifi", request, 409, "MEASUREMENT_ID_CONFLICT");
        assertThat(acceptedCount(installation)).isZero();
        assertThat(jdbc.queryForObject("SELECT id FROM wifi_measurements WHERE client_measurement_id = ?",
                Long.class, id)).isEqualTo(response.path("id").asLong());
    }

    @Test
    void concurrentRequestsShareLastSlotWithoutBlockingAnotherInstallation() throws Exception {
        freezeQuotaTime();
        fillMinute(19);
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        UUID another = UUID.randomUUID();
        long room = room();
        try (var executor = Executors.newFixedThreadPool(3); var lock = dataSource.getConnection()) {
            lock.setAutoCommit(false);
            try (var statement = lock.prepareStatement("""
                    SELECT installation_id FROM measurement_installations WHERE installation_id = ? FOR NO KEY UPDATE
                    """)) {
                statement.setObject(1, installation);
                statement.executeQuery().close();
            }
            var first = executor.submit(() -> perform("wifi", wifi(firstId, "aa:77:00:00:00:10", "null")));
            var second = executor.submit(() -> perform("mobile", mobile(secondId, room, "null")));
            try {
                await().atMost(java.time.Duration.ofSeconds(10)).until(() -> jdbc.queryForObject("""
                        SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
                        AND wait_event_type='Lock' AND query LIKE 'SELECT installation_id FROM measurement_installations%'
                        """, Long.class) == 2);
                var independent = executor.submit(() -> perform("mobile", mobile(UUID.randomUUID(), room, "null"), another));
                assertThat(independent.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(201);
                lock.commit();
                MvcResult a = first.get(10, TimeUnit.SECONDS);
                MvcResult b = second.get(10, TimeUnit.SECONDS);
                assertThat(java.util.List.of(a.getResponse().getStatus(), b.getResponse().getStatus()))
                        .containsExactlyInAnyOrder(201, 429);
                assertQuota(a.getResponse().getStatus() == 429 ? a : b, "60");
            } finally {
                lock.rollback();
            }
        }
        assertThat(acceptedCount(installation)).isEqualTo(20);
        assertThat(acceptedCount(another)).isOne();
        assertThat(count("measurement_submissions", firstId) + count("measurement_submissions", secondId)).isOne();
    }

    private AtomicReference<Instant> freezeQuotaTime() {
        var time = new AtomicReference<>(Instant.parse("2026-06-01T10:00:00Z"));
        doAnswer(invocation -> time.get()).when(submissions).quotaTime();
        return time;
    }

    private void fillMinute(int count) throws Exception {
        for (int i = 0; i < count; i++) {
            send("wifi", wifi(UUID.randomUUID(), "aa:77:00:00:00:10", "null"), 201);
        }
    }

    private long acceptedCount(UUID installationId) {
        return jdbc.queryForObject("SELECT count(*) FROM measurement_submissions WHERE installation_id = ?",
                Long.class, installationId);
    }

    private void assertQuota(MvcResult result, String retryAfter) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(429);
        assertThat(result.getResponse().getHeader("Retry-After")).isEqualTo(retryAfter);
        assertThat(json(result)).isEqualTo(mapper.createObjectNode().put("code", "MEASUREMENT_QUOTA_EXCEEDED"));
    }

    private void migrate(DataSource source, String schema, String changelog) throws Exception {
        var liquibase = new SpringLiquibase();
        liquibase.setDataSource(source);
        liquibase.setDefaultSchema(schema);
        liquibase.setChangeLog("classpath:" + changelog);
        liquibase.afterPropertiesSet();
    }

    private void waitForBlockedQuery(String prefix) {
        await().atMost(java.time.Duration.ofSeconds(10)).until(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE datname = current_database()
                AND wait_event_type = 'Lock' AND query LIKE ?)
                """, Boolean.class, prefix + "%")));
    }

    private Instant databaseTime() {
        return jdbc.queryForObject("SELECT clock_timestamp()",
                (rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant());
    }

    private long room() {
        return jdbc.queryForObject("INSERT INTO auditoriums (name) VALUES ('v2 test') RETURNING id", Long.class);
    }

    private void addMapping(String bssid, long room) {
        jdbc.update("INSERT INTO bssid_mapping (bssid, auditorium_id) VALUES (?, ?)", bssid, room);
    }

    private long count(String table, UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE client_measurement_id = ?", Long.class, id);
    }

    private JsonNode heatmap(String transport, long room, String from, String to) throws Exception {
        MvcResult result = standaloneSetup(heatmapController).build()
                .perform(get("/api/heatmap/" + transport).param("from", from).param("to", to)).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        for (JsonNode entry : json(result)) {
            if (entry.path("auditoriumId").asLong() == room) {
                assertThat(entry.has("installationId")).isFalse();
                return entry;
            }
        }
        throw new AssertionError("Аудитория отсутствует в тепловой карте: " + json(result));
    }

    private String wifi(UUID id, String bssid, String latency) {
        return """
                {"clientMeasurementId":"%s","measuredAt":"%s","downloadSpeed":54.12345678901234,
                 "uploadSpeed":7.123456789012345,"latencyMs":%s,"bssid":"%s","rssi":-126}
                """.formatted(id, MEASURED_AT, latency, bssid);
    }

    private String mobile(UUID id, long room, String latency) {
        return """
                {"clientMeasurementId":"%s","measuredAt":"%s","downloadSpeed":30.125,
                 "uploadSpeed":5.25,"latencyMs":%s,"operator":"  MTS  ","auditoriumId":%d}
                """.formatted(id, MEASURED_AT, latency, room);
    }

    private void assertError(String transport, String input, int status, String code) throws Exception {
        assertThat(send(transport, input, status)).isEqualTo(mapper.createObjectNode().put("code", code));
    }

    private JsonNode send(String transport, String input, int status) throws Exception {
        MvcResult result = perform(transport, input);
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(status);
        return json(result);
    }

    private MvcResult perform(String transport, String input) throws Exception {
        return perform(transport, input, installation);
    }

    private MvcResult perform(String transport, String input, UUID installationId) throws Exception {
        return mvc.perform(post("/api/v2/measurements/" + transport)
                .header("X-Installation-Id", installationId.toString())
                .contentType(APPLICATION_JSON).content(input)).andReturn();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsByteArray());
    }
}
