package com.signalmap.liveSignalMap.repository;

import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.CaseBuilder;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.signalmap.liveSignalMap.dto.MobileHeatmapDto;
import com.signalmap.liveSignalMap.dto.WifiHeatmapDto;
import com.signalmap.liveSignalMap.entity.QAuditorium;
import com.signalmap.liveSignalMap.entity.QMobileMeasurement;
import com.signalmap.liveSignalMap.entity.QWifiMeasurement;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class HeatmapQueryRepository {

    private final JPAQueryFactory queryFactory;

    public List<WifiHeatmapDto> getWifiHeatmap(LocalDateTime from, LocalDateTime to) {
        QWifiMeasurement w = QWifiMeasurement.wifiMeasurement;
        QAuditorium a = QAuditorium.auditorium;

        return queryFactory
                .select(Projections.constructor(WifiHeatmapDto.class,
                        w.auditoriumId,
                        a.name,
                        a.building,
                        w.downloadSpeed.avg(),
                        w.uploadSpeed.avg(),
                        new CaseBuilder().when(w.measuredAt.isNotNull()).then(w.latencyMs)
                                .otherwise(w.ping.doubleValue()).avg(),
                        w.rssi.avg(),
                        w.count()
                ))
                .from(w)
                .leftJoin(a).on(a.id.eq(w.auditoriumId))
                .where(
                        w.auditoriumId.isNotNull(),
                        w.measuredAt.isNull().and(w.timestamp.between(from, to))
                                .and(w.downloadSpeed.gt(0)).and(w.downloadSpeed.lt(10000)).and(w.ping.gt(0))
                                .or(w.measuredAt.between(from.toInstant(ZoneOffset.UTC), to.toInstant(ZoneOffset.UTC))
                                        .and(w.downloadSpeed.between(0.0, 10000.0))
                                        .and(w.uploadSpeed.between(0.0, 10000.0)))
                )
                .groupBy(w.auditoriumId, a.name, a.building)
                .having(w.count().goe(3))   // минимум 3 замера для достоверности
                .fetch();
    }

    public List<MobileHeatmapDto> getMobileHeatmap(LocalDateTime from, LocalDateTime to) {
        QMobileMeasurement m = QMobileMeasurement.mobileMeasurement;
        QAuditorium a = QAuditorium.auditorium;

        return queryFactory
                .select(Projections.constructor(MobileHeatmapDto.class,
                        m.auditoriumId,
                        a.name,
                        a.building,
                        m.operator,
                        m.downloadSpeed.avg(),
                        m.uploadSpeed.avg(),
                        new CaseBuilder().when(m.measuredAt.isNotNull()).then(m.latencyMs)
                                .otherwise(m.ping.doubleValue()).avg(),
                        m.count()
                ))
                .from(m)
                .leftJoin(a).on(a.id.eq(m.auditoriumId))
                .where(
                        m.auditoriumId.isNotNull(),
                        m.operator.isNotNull(),
                        m.measuredAt.isNull().and(m.timestamp.between(from, to))
                                .and(m.downloadSpeed.gt(0)).and(m.downloadSpeed.lt(10000)).and(m.ping.gt(0))
                                .or(m.measuredAt.between(from.toInstant(ZoneOffset.UTC), to.toInstant(ZoneOffset.UTC))
                                        .and(m.downloadSpeed.between(0.0, 10000.0))
                                        .and(m.uploadSpeed.between(0.0, 10000.0)))
                )
                .groupBy(m.auditoriumId, a.name, a.building, m.operator)
                .having(m.count().goe(3))
                .fetch();
    }
}