package com.signalmap.liveSignalMap.security;

import com.querydsl.jpa.impl.JPAQueryFactory;
import com.signalmap.liveSignalMap.LiveSignalMapApplication;
import com.signalmap.liveSignalMap.controller.AuditoriumController;
import com.signalmap.liveSignalMap.controller.HeatmapController;
import com.signalmap.liveSignalMap.dto.MeasurementV2Response;
import com.signalmap.liveSignalMap.repository.HeatmapQueryRepository;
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
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = {LiveSignalMapApplication.class, AuditoriumSecurityTest.WebConfig.class}, properties = {
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "spring.config.location=file:./src/main/resources/application.properties",
        "app.security.admin.username=test-admin",
        "app.security.admin.password=$2b$10$LSopOgtkN72WU.LY7.rWYeMn6b1OVm41lrJRDhQI4vMUCKMHJ2YnW"
})
@AutoConfigureMockMvc
class AuditoriumSecurityTest {

    @Autowired private MockMvc mockMvc;

    @MockitoBean private JPAQueryFactory jpaQueryFactory;
    @MockitoBean private MeasurementSubmissionRepository measurementSubmissionRepository;
    @MockitoBean private AuditoriumService auditoriumService;
    @MockitoBean private AuditoriumMapRegionService auditoriumMapRegionService;
    @MockitoBean private BssidService bssidService;
    @MockitoBean private HeatmapQueryRepository heatmapRepository;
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
    void anonymousUserCanReadHeatmaps(String network) throws Exception {
        mockMvc.perform(get("/api/heatmap/{network}", network)
                        .param("from", "2026-01-01T00:00:00")
                        .param("to", "2026-01-02T00:00:00"))
                .andExpect(status().isOk())
                .andExpect(handler().handlerType(HeatmapController.class))
                .andExpect(content().json("[]"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"wifi", "mobile"})
    void anonymousUserCanSubmitV2Measurements(String network) throws Exception {
        String networkFields = network.equals("wifi")
                ? "\"bssid\": \"00:11:22:33:44:55\""
                : "\"operator\": \"MTS\", \"auditoriumId\": 1";
        UUID id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        var response = new MeasurementV2Response(id, 1L, timestamp, timestamp, 1L,
                MeasurementV2Response.MappingStatus.MAPPED);
        when(measurementV2Service.submit(any())).thenReturn(new MeasurementV2Service.SubmissionResult(true, response));

        mockMvc.perform(post("/api/v2/measurements/{network}", network)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "clientMeasurementId": "%s",
                                  "measuredAt": "%s",
                                  "downloadSpeed": 25.5,
                                  "uploadSpeed": 5.5,
                                  %s
                                }
                                """.formatted(id, timestamp, networkFields)))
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

    @TestConfiguration(proxyBeanMethods = false)
    static class WebConfig {
        @Bean
        HealthIndicator testHealthIndicator() {
            return () -> Health.up().withDetail("internal", "hidden").build();
        }
    }
}
