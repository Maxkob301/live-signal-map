package com.signalmap.liveSignalMap.security;

import jakarta.servlet.ServletContext;

import com.querydsl.jpa.impl.JPAQueryFactory;
import com.signalmap.liveSignalMap.LiveSignalMapApplication;
import com.signalmap.liveSignalMap.controller.AuditoriumController;
import com.signalmap.liveSignalMap.controller.HeatmapController;
import com.signalmap.liveSignalMap.dto.MeasurementV2Response;
import com.signalmap.liveSignalMap.exception.MeasurementV2Exception;
import com.signalmap.liveSignalMap.repository.HeatmapQueryRepository;
import com.signalmap.liveSignalMap.repository.RobustHeatmapQueryRepository;
import com.signalmap.liveSignalMap.repository.MeasurementSubmissionRepository;
import com.signalmap.liveSignalMap.service.AuditoriumMapRegionService;
import com.signalmap.liveSignalMap.service.AuditoriumService;
import com.signalmap.liveSignalMap.service.BssidService;
import com.signalmap.liveSignalMap.service.MeasurementV2Service;
import com.signalmap.liveSignalMap.service.MobileMeasurementService;
import com.signalmap.liveSignalMap.service.WifiMeasurementService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.handler;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, classes = {LiveSignalMapApplication.class, AuditoriumSecurityTest.WebConfig.class}, properties = {
        "server.address=127.0.0.1",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "spring.config.location=file:./src/main/resources/application.properties",
        "app.security.admin.username=test-admin",
        "app.security.admin.password=$2b$10$LSopOgtkN72WU.LY7.rWYeMn6b1OVm41lrJRDhQI4vMUCKMHJ2YnW"
})
@AutoConfigureMockMvc
class AuditoriumSecurityTest {

    @Autowired private MockMvc mockMvc;
    @LocalServerPort private int port;

    @MockitoBean private JPAQueryFactory jpaQueryFactory;
    @MockitoBean private MeasurementSubmissionRepository measurementSubmissionRepository;
    @MockitoBean private AuditoriumService auditoriumService;
    @MockitoBean private AuditoriumMapRegionService auditoriumMapRegionService;
    @MockitoBean private BssidService bssidService;
    @MockitoBean private HeatmapQueryRepository heatmapRepository;
    @MockitoBean private RobustHeatmapQueryRepository robustHeatmapRepository;
    @MockitoBean private MeasurementV2Service measurementV2Service;
    @MockitoBean private WifiMeasurementService wifiMeasurementService;
    @MockitoBean private MobileMeasurementService mobileMeasurementService;

    @Test
    void anonymousUserCanReadMapRegions() throws Exception {
        mockMvc.perform(get("/api/auditoriums/map-regions"))
                .andExpect(status().isOk())
                .andExpect(handler().handlerType(AuditoriumController.class))
                .andExpect(content().json("[]"));

        verify(auditoriumMapRegionService).findAll();
        verifyNoInteractions(auditoriumService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"wifi", "mobile"})
    void legacyHeatmapsAreDeniedBeforeAggregationEvenForAdmin(String network) throws Exception {
        mockMvc.perform(legacyHeatmapRequest(network))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(legacyHeatmapRequest(network).with(httpBasic("test-admin", "test-password-123")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(heatmapRepository, robustHeatmapRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"wifi", "mobile"})
    void anonymousUserCanSubmitV2Measurements(String network) throws Exception {
        UUID id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        var response = new MeasurementV2Response(id, 1L, timestamp, timestamp, 1L,
                MeasurementV2Response.MappingStatus.MAPPED);
        when(measurementV2Service.submit(any(), any())).thenReturn(new MeasurementV2Service.SubmissionResult(true, response));

        mockMvc.perform(post("/api/v2/measurements/{network}", network).header("X-Installation-Id", INSTALLATION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(measurementBody(network)))
                .andExpect(status().isCreated())
                .andExpect(handler().methodName(network))
                .andExpect(jsonPath("$.clientMeasurementId").value(id.toString()));
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /api/auditoriums, 200",
            "GET, /api/auditoriums/1, 200",
            "GET, /api/bssid, 200",
            "GET, /api/bssid/00:11:22:33:44:55, 200",
            "POST, /api/auditoriums, 201",
            "PUT, /api/auditoriums/1, 200",
            "DELETE, /api/auditoriums/1, 204",
            "POST, /api/bssid, 201",
            "DELETE, /api/bssid/1, 204"
    })
    void catalogOperationsRequireAdmin(String method, String path, int expectedStatus) throws Exception {
        mockMvc.perform(catalogRequest(method, path)).andExpect(status().isUnauthorized());
        mockMvc.perform(catalogRequest(method, path).with(user("reader").roles("USER")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(auditoriumService, bssidService);

        mockMvc.perform(catalogRequest(method, path).with(httpBasic("test-admin", "test-password-123")))
                .andExpect(status().is(expectedStatus));
    }

    private MockHttpServletRequestBuilder catalogRequest(String method, String path) {
        String body = path.equals("/api/bssid")
                ? """
                  {"bssid":"00:11:22:33:44:55","auditoriumId":1}
                  """
                : """
                  {"name":"Room 101","building":"Main","floor":1}
                  """;
        return request(HttpMethod.valueOf(method), path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @ParameterizedTest
    @ValueSource(strings = {"wifi", "mobile"})
    void legacyWritesAreDeniedEvenForAdmin(String network) throws Exception {
        mockMvc.perform(post("/api/measurements/{network}", network))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/measurements/{network}", network)
                        .with(httpBasic("test-admin", "test-password-123")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(wifiMeasurementService, mobileMeasurementService);
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /api/unknown",
            "GET, /api/heatmap/unknown",
            "GET, /api/heatmap/wifi/extra",
            "GET, /api/auditoriums/1/extra",
            "GET, /api/bssid/1/extra",
            "POST, /api/v2/measurements/unknown",
            "POST, /api/v2/measurements/wifi/extra",
            "GET, /api/v2/measurements/wifi",
            "POST, /api/heatmap/mobile",
            "HEAD, /api/heatmap/wifi",
            "OPTIONS, /api/heatmap/mobile",
            "PUT, /api/auditoriums/map-regions",
            "DELETE, /api/auditoriums/map-regions",
            "PATCH, /api/auditoriums/1",
            "PUT, /api/bssid/1",
            "HEAD, /actuator/health",
            "POST, /actuator/health",
            "GET, /actuator",
            "GET, /actuator/health/db",
            "GET, /actuator/health/test",
            "GET, /actuator/env",
            "GET, /actuator/metrics",
            "GET, /actuator/mappings",
            "GET, /swagger-ui.html",
            "GET, /swagger-ui/index.html",
            "GET, /v3/api-docs",
            "GET, /v3/api-docs/swagger-config",
            "GET, /v3/api-docs.yaml"
    })
    void requestsOutsideAllowlistAreDenied(String method, String path) throws Exception {
        mockMvc.perform(request(HttpMethod.valueOf(method), path)).andExpect(status().isUnauthorized());
        mockMvc.perform(request(HttpMethod.valueOf(method), path)
                        .with(httpBasic("test-admin", "test-password-123")))
                .andExpect(status().isForbidden());
    }

    @Test
    void healthShowsOnlyStatusForAnonymousAndAdmin() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"status":"UP"}
                        """, org.springframework.test.json.JsonCompareMode.STRICT));
        mockMvc.perform(get("/actuator/health").with(httpBasic("test-admin", "test-password-123")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"status":"UP"}
                        """, org.springframework.test.json.JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @CsvSource({"wifi, 8192, 201", "wifi, 8193, 413", "mobile, 8192, 201", "mobile, 8193, 413"})
    void measurementBodyLimitWithoutContentLength(String network, int size, int expectedStatus) throws Exception {
        String body = measurementBody(network);
        body += " ".repeat(size - body.length());
        if (expectedStatus == 201) {
            when(measurementV2Service.submit(any(), any())).thenReturn(new MeasurementV2Service.SubmissionResult(true, null));
        }

        var result = mockMvc.perform(measurementRequest(network, -1).content(body))
                .andExpect(status().is(expectedStatus));
        if (expectedStatus == 413) {
            result.andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
            verifyNoInteractions(measurementV2Service);
        } else {
            verify(measurementV2Service).submit(any(), any());
        }
    }

    @Test
    void knownOversizeIsRejectedAfterSecurity() throws Exception {
        var request = measurementRequest("wifi", 8193).content("{");
        mockMvc.perform(request.with(httpBasic("test-admin", "incorrect")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(measurementRequest("wifi", 8193).content("{"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        verifyNoInteractions(measurementV2Service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"empty", "malformed", "trailing", "duplicate"})
    void invalidMeasurementJsonStillReturnsBadRequest(String scenario) throws Exception {
        String valid = measurementBody("mobile");
        String body = switch (scenario) {
            case "empty" -> "";
            case "malformed" -> "{";
            case "trailing" -> valid + "{}";
            case "duplicate" -> valid.replace("\"operator\":", "\"operator\": \"MTS\", \"operator\":");
            default -> throw new IllegalArgumentException(scenario);
        };
        mockMvc.perform(post("/api/v2/measurements/mobile").header("X-Installation-Id", INSTALLATION_ID).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_MEASUREMENT"));
        verifyNoInteractions(measurementV2Service);
    }

    @Test
    void actualHttp11ChunkedRequestIsLimitedByTomcat() throws Exception {
        String json = measurementBody("mobile");
        byte[] firstChunk = (json + " ".repeat(4096 - json.length())).getBytes(StandardCharsets.US_ASCII);
        byte[] secondChunk = " ".repeat(4097).getBytes(StandardCharsets.US_ASCII);
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            var output = socket.getOutputStream();
            output.write(("POST /api/v2/measurements/mobile HTTP/1.1\r\n"
                    + "Host: 127.0.0.1:" + port + "\r\n"
                    + "Content-Type: application/json\r\n"
                    + "Transfer-Encoding: chunked\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            for (byte[] chunk : List.of(firstChunk, secondChunk)) {
                output.write((Integer.toHexString(chunk.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                output.write(chunk);
                output.write("\r\n".getBytes(StandardCharsets.US_ASCII));
            }
            output.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            output.flush();

            String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
            assertThat(response).startsWith("HTTP/1.1 413 ").contains("\"code\":\"PAYLOAD_TOO_LARGE\"");
        }
        verifyNoInteractions(measurementV2Service);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aggregationSlotsAreSharedAndReleased(boolean fourthFails) throws Exception {
        CountDownLatch entered = new CountDownLatch(4);
        CountDownLatch releaseFourth = new CountDownLatch(1);
        CountDownLatch releaseOthers = new CountDownLatch(1);
        LocalDateTime fourthFrom = LocalDateTime.parse("2026-01-03T00:00:00");
        LocalDateTime nextFrom = LocalDateTime.parse("2026-01-04T00:00:00");
        when(robustHeatmapRepository.getWifiHeatmap(any(), any())).thenAnswer(call -> {
            LocalDateTime from = call.getArgument(0);
            if (from.equals(nextFrom)) {
                return List.of();
            }
            entered.countDown();
            if (from.equals(fourthFrom)) {
                assertThat(releaseFourth.await(20, TimeUnit.SECONDS)).isTrue();
                if (fourthFails) {
                    throw new IllegalStateException("aggregation failed");
                }
            } else {
                assertThat(releaseOthers.await(20, TimeUnit.SECONDS)).isTrue();
            }
            return List.of();
        });
        when(robustHeatmapRepository.getMobileHeatmap(any(), any())).thenAnswer(call -> {
            entered.countDown();
            assertThat(releaseOthers.await(20, TimeUnit.SECONDS)).isTrue();
            return List.of();
        });

        try (ExecutorService executor = Executors.newFixedThreadPool(5)) {
            try {
                Future<Integer> wifi = executor.submit(() -> heatmapStatus("wifi", "2026-01-01T00:00:00"));
                Future<Integer> mobile = executor.submit(() -> heatmapStatus("mobile", "2026-01-01T00:00:00"));
                Future<Integer> otherMobile = executor.submit(() -> heatmapStatus("mobile", "2026-01-02T00:00:00"));
                Future<Integer> fourth = executor.submit(() -> heatmapStatus("wifi", fourthFrom.toString()));
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

                for (String network : List.of("wifi", "mobile")) {
                    executor.submit(() -> mockMvc.perform(heatmapRequest(network, "2026-01-05T00:00:00").accept(MediaType.TEXT_PLAIN))
                                    .andExpect(status().isServiceUnavailable())
                                    .andExpect(header().string("Retry-After", "5"))
                                    .andExpect(jsonPath("$.status").value(503))
                                    .andExpect(jsonPath("$.message").value("Heatmap aggregation is busy"))
                                    .andReturn())
                            .get(5, TimeUnit.SECONDS);
                }
                for (String network : List.of("wifi", "mobile")) {
                    mockMvc.perform(legacyHeatmapRequest(network))
                            .andExpect(status().isUnauthorized());
                    mockMvc.perform(legacyHeatmapRequest(network).with(user("admin").roles("ADMIN")))
                            .andExpect(status().isForbidden());
                }
                verifyNoInteractions(heatmapRepository);
                verify(robustHeatmapRepository, times(2)).getWifiHeatmap(any(), any());
                verify(robustHeatmapRepository, times(2)).getMobileHeatmap(any(), any());

                mockMvc.perform(get("/api/auditoriums/map-regions")).andExpect(status().isOk());
                mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
                when(measurementV2Service.submit(any(), any()))
                        .thenReturn(new MeasurementV2Service.SubmissionResult(true, null));
                mockMvc.perform(post("/api/v2/measurements/wifi").header("X-Installation-Id", INSTALLATION_ID)
                                .contentType(MediaType.APPLICATION_JSON).content(measurementBody("wifi")))
                        .andExpect(status().isCreated());

                releaseFourth.countDown();
                assertThat(fourth.get(5, TimeUnit.SECONDS)).isEqualTo(fourthFails ? 500 : 200);
                assertThat(executor.submit(() -> heatmapStatus("wifi", nextFrom.toString()))
                        .get(5, TimeUnit.SECONDS)).isEqualTo(200);

                releaseOthers.countDown();
                for (Future<Integer> pending : List.of(wifi, mobile, otherMobile)) {
                    assertThat(pending.get(5, TimeUnit.SECONDS)).isEqualTo(200);
                }
            } finally {
                releaseFourth.countDown();
                releaseOthers.countDown();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"wifi", "mobile"})
    void robustHeatmapAllowsOnlyGet(String network) throws Exception {
        mockMvc.perform(get("/api/v2/heatmap/{network}", network)
                        .param("from", "2026-01-01T00:00:00").param("to", "2026-02-01T00:00:00"))
                .andExpect(status().isOk())
                .andExpect(handler().handlerType(HeatmapController.class))
                .andExpect(content().json("[]"));
        mockMvc.perform(post("/api/v2/heatmap/{network}", network).with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden());
    }

    private int heatmapStatus(String network, String from) throws Exception {
        return mockMvc.perform(heatmapRequest(network, from)).andReturn().getResponse().getStatus();
    }

    private MockHttpServletRequestBuilder heatmapRequest(String network, String from) {
        return get("/api/v2/heatmap/{network}", network).param("from", from).param("to", "2026-02-01T00:00:00");
    }

    private MockHttpServletRequestBuilder legacyHeatmapRequest(String network) {
        return get("/api/heatmap/{network}", network)
                .param("from", "2026-01-01T00:00:00").param("to", "2026-02-01T00:00:00");
    }

    private static class MeasurementRequestBuilder extends AbstractMockHttpServletRequestBuilder<MeasurementRequestBuilder> {
        private final long length;

        MeasurementRequestBuilder(long length) {
            super(HttpMethod.POST);
            this.length = length;
        }

        @Override
        protected MockHttpServletRequest createServletRequest(ServletContext servletContext) {
            return new MockHttpServletRequest(servletContext) {
                @Override
                public long getContentLengthLong() {
                    return length;
                }
            };
        }
    }

    private static final String INSTALLATION_ID = "3a60a5c4-a219-43b7-84f4-dbd60e1d3043";

    @ParameterizedTest
    @ValueSource(strings = {"wifi", "mobile"})
    void rejectsMissingInvalidAndRepeatedInstallationHeader(String network) throws Exception {
        for (String value : List.of("", "1-1-4-8-1", INSTALLATION_ID.toUpperCase(java.util.Locale.ROOT),
                "3a60a5c4-a219-13b7-84f4-dbd60e1d3043", "3a60a5c4-a219-43b7-74f4-dbd60e1d3043")) {
            mockMvc.perform(post("/api/v2/measurements/{network}", network).contentType(MediaType.APPLICATION_JSON)
                            .header("X-Installation-Id", value).content(measurementBody(network)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INSTALLATION_ID"));
        }
        mockMvc.perform(post("/api/v2/measurements/{network}", network).contentType(MediaType.APPLICATION_JSON)
                        .content(measurementBody(network)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INSTALLATION_ID"));
        mockMvc.perform(post("/api/v2/measurements/{network}", network).contentType(MediaType.APPLICATION_JSON)
                        .header("X-Installation-Id", INSTALLATION_ID, INSTALLATION_ID).content(measurementBody(network)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INSTALLATION_ID"));
        verifyNoInteractions(measurementV2Service);
    }

    @Test
    void returnsQuotaErrorAndRetryAfter() throws Exception {
        when(measurementV2Service.submit(any(), org.mockito.ArgumentMatchers.eq(UUID.fromString(INSTALLATION_ID))))
                .thenThrow(new MeasurementV2Exception(MeasurementV2Exception.Code.MEASUREMENT_QUOTA_EXCEEDED, 86_400));
        mockMvc.perform(post("/api/v2/measurements/wifi").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Installation-Id", INSTALLATION_ID).content(measurementBody("wifi")))
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "86400"))
                .andExpect(jsonPath("$.code").value("MEASUREMENT_QUOTA_EXCEEDED"));
    }

    private MeasurementRequestBuilder measurementRequest(String network, long length) {
        return new MeasurementRequestBuilder(length)
                .uri("/api/v2/measurements/{network}", network)
                .header("X-Installation-Id", INSTALLATION_ID)
                .contentType(MediaType.APPLICATION_JSON);
    }

    private String measurementBody(String network) {
        String networkFields = network.equals("wifi")
                ? "\"bssid\": \"00:11:22:33:44:55\""
                : "\"operator\": \"MTS\", \"auditoriumId\": 1";
        return """
                {
                  "clientMeasurementId": "123e4567-e89b-12d3-a456-426614174000",
                  "measuredAt": "2026-01-01T10:00:00Z",
                  "downloadSpeed": 25.5,
                  "uploadSpeed": 5.5,
                  %s
                }
                """.formatted(networkFields);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class WebConfig {
        @Bean
        HealthIndicator testHealthIndicator() {
            return () -> Health.up().withDetail("internal", "hidden").build();
        }
    }
}
