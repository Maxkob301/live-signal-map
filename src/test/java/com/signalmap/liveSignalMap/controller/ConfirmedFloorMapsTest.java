package com.signalmap.liveSignalMap.controller;

import com.signalmap.liveSignalMap.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@Transactional
class ConfirmedFloorMapsTest extends AbstractIntegrationTest {
    @Autowired private MockMvc api;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private HeatmapController heatmapController;

    @Test
    void servesConfirmedAuditoriumsAndAllTheirRegionBindings() throws Exception {
        api.perform(get("/api/auditoriums").with(httpBasic("test-admin", "test-password-123")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.floor == 2)]", hasSize(101)))
                .andExpect(jsonPath("$[?(@.floor == 3)]", hasSize(96)))
                .andExpect(jsonPath("$[?(@.floor == 4)]", hasSize(57)))
                .andExpect(jsonPath("$[?(@.roomCode == 'STR20-F2-R-1x9')].name",
                        containsInAnyOrder("220, 220а")));
        api.perform(get("/api/auditoriums/map-regions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(43 + 316)))
                .andExpect(jsonPath("$[?(@.roomCode == 'STR20-F2-R-1xs')].regionId",
                        containsInAnyOrder("str20-f2-1xs", "str20-f2-1z0", "str20-f2-1zf")))
                .andExpect(jsonPath("$[?(@.roomCode == 'STR20-F2-R-1xs')].auditoriumId",
                        containsInAnyOrder(auditoriumId(), auditoriumId(), auditoriumId())));
    }

    @Test
    void countsMeasurementsOnceForAnAuditoriumWithThreeRegions() throws Exception {
        var id = auditoriumId();
        jdbc.update("""
                INSERT INTO wifi_measurements (auditorium_id, bssid, download_speed, upload_speed, ping, rssi, timestamp)
                VALUES (?, '02:00:00:00:00:01', 40, 10, 12, -55, '2026-01-15T12:00:00Z'),
                       (?, '02:00:00:00:00:01', 80, 20, 14, -54, '2026-01-15T12:15:00Z'),
                       (?, '02:00:00:00:00:01', 60, 15, 13, -54, '2026-01-15T12:30:00Z')
                """, id, id, id);
        jdbc.update("""
                INSERT INTO mobile_measurements (auditorium_id, operator, download_speed, upload_speed, ping, timestamp)
                VALUES (?, 'Synthetic', 40, 10, 12, '2026-01-15T12:00:00Z'),
                       (?, 'Synthetic', 80, 20, 14, '2026-01-15T12:15:00Z'),
                       (?, 'Synthetic', 60, 15, 13, '2026-01-15T12:30:00Z')
                """, id, id, id);
        var legacyHeatmap = standaloneSetup(heatmapController).build();
        for (String transport : List.of("wifi", "mobile")) {
            legacyHeatmap.perform(get("/api/heatmap/" + transport)
                            .param("from", "2026-01-01T00:00:00Z").param("to", "2026-02-01T00:00:00Z"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(1)))
                    .andExpect(jsonPath("$[0].auditoriumId").value(id))
                    .andExpect(jsonPath("$[0].auditoriumName").value("№6"))
                    .andExpect(jsonPath("$[0].avgDownloadSpeed").value(60.0))
                    .andExpect(jsonPath("$[0].measurementCount").value(3));
        }
    }

    private int auditoriumId() {
        return jdbc.queryForObject("SELECT id FROM auditoriums WHERE room_code = 'STR20-F2-R-1xs'", Integer.class);
    }
}
