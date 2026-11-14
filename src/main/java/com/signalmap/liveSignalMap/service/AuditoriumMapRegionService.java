package com.signalmap.liveSignalMap.service;

import com.signalmap.liveSignalMap.dto.AuditoriumMapRegionDto;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AuditoriumMapRegionService {

    private final JdbcTemplate jdbcTemplate;

    @Transactional(readOnly = true)
    public List<AuditoriumMapRegionDto> findAll() {

        String sql = """
                SELECT
                    a.id,
                    a.room_code,
                    r.region_id
                FROM auditorium_map_regions r
                JOIN auditoriums a
                    ON a.id = r.auditorium_id
                ORDER BY a.id, r.region_id
                """;

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new AuditoriumMapRegionDto(
                        rs.getLong("id"),
                        rs.getString("room_code"),
                        rs.getString("region_id")
                )
        );
    }
}
