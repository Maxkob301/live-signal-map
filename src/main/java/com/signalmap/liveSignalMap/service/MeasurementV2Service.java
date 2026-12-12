package com.signalmap.liveSignalMap.service;

import com.signalmap.liveSignalMap.config.MeasurementQuotaProperties;
import com.signalmap.liveSignalMap.dto.MeasurementV2Request;
import com.signalmap.liveSignalMap.dto.MeasurementV2Response;
import com.signalmap.liveSignalMap.exception.MeasurementV2Exception;
import com.signalmap.liveSignalMap.repository.MeasurementSubmissionRepository;
import com.signalmap.liveSignalMap.repository.MeasurementSubmissionRepository.Metrics;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static com.signalmap.liveSignalMap.exception.MeasurementV2Exception.Code.*;

@Service
@RequiredArgsConstructor
public class MeasurementV2Service {

    private static final Duration DAY = Duration.ofHours(24);
    private static final Duration MINUTE = Duration.ofSeconds(60);
    private static final Duration MAX_FUTURE_SKEW = Duration.ofMinutes(5);
    private static final Set<String> INVALID_BSSIDS = Set.of(
            "00:00:00:00:00:00", "02:00:00:00:00:00", "ff:ff:ff:ff:ff:ff");

    private final MeasurementSubmissionRepository repository;
    private final MeasurementQuotaProperties quota;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SubmissionResult submit(MeasurementV2Request request, UUID installationId) {
        UUID id = UUID.fromString(request.clientMeasurementId());
        var metrics = new Metrics(measurementTime(request.measuredAt()), metric(request.downloadSpeed()),
                metric(request.uploadSpeed()), request.latencyMs() == null ? null : metric(request.latencyMs()));

        return switch (request) {
            case MeasurementV2Request.Wifi wifi -> {
                String bssid = wifi.bssid().toLowerCase(Locale.ROOT);
                if (INVALID_BSSIDS.contains(bssid)) {
                    throw new MeasurementV2Exception(INVALID_MEASUREMENT);
                }
                byte[] hash = fingerprint(metrics, bssid, String.valueOf(wifi.rssi()));
                if (!repository.reserve(id, "WIFI", hash)) {
                    yield replay(id, "WIFI", hash, installationId);
                }
                validateNewMeasurementTime(metrics.measuredAt());
                enforceQuota(id, installationId);
                yield new SubmissionResult(true, repository.insertWifi(id, metrics, bssid, wifi.rssi()));
            }
            case MeasurementV2Request.Mobile mobile -> {
                String operator = mobile.operator().strip();
                if (operator.isEmpty() || operator.length() > 64 || operator.codePoints().anyMatch(
                        c -> Character.isISOControl(c) || c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE)) {
                    throw new MeasurementV2Exception(INVALID_MEASUREMENT);
                }
                byte[] hash = fingerprint(metrics, operator, mobile.auditoriumId().toString());
                if (!repository.reserve(id, "MOBILE", hash)) {
                    yield replay(id, "MOBILE", hash, installationId);
                }
                validateNewMeasurementTime(metrics.measuredAt());
                enforceQuota(id, installationId);
                if (!repository.lockAuditorium(mobile.auditoriumId())) {
                    throw new MeasurementV2Exception(AUDITORIUM_NOT_FOUND);
                }
                yield new SubmissionResult(true, repository.insertMobile(id, metrics, operator, mobile.auditoriumId()));
            }
        };
    }

    private void enforceQuota(UUID id, UUID installationId) {
        // Lock order: measurement UUID, installation row, then the measurement's foreign keys.
        repository.lockInstallation(installationId);
        Instant now = repository.quotaTime();
        long retryAfter = Math.max(waitSeconds(installationId, now, DAY, quota.dailyLimit()),
                waitSeconds(installationId, now, MINUTE, quota.minuteLimit()));
        if (retryAfter > 0) {
            throw new MeasurementV2Exception(MEASUREMENT_QUOTA_EXCEEDED, retryAfter);
        }
        repository.markAccepted(id, installationId, now);
    }

    private long waitSeconds(UUID installationId, Instant now, Duration window, int limit) {
        return repository.quotaThreshold(installationId, now.minus(window), limit)
                .map(acceptedAt -> {
                    Duration wait = Duration.between(now, acceptedAt.plus(window));
                    return wait.getSeconds() + (wait.getNano() == 0 ? 0 : 1);
                }).orElse(0L);
    }

    private SubmissionResult replay(UUID id, String transport, byte[] hash, UUID installationId) {
        // Отдельный SELECT видит победившую транзакцию после ожидания в INSERT при READ COMMITTED.
        var existing = repository.findSubmission(id);
        if (!installationId.equals(existing.installationId()) || !existing.transport().equals(transport)
                || !MessageDigest.isEqual(existing.hash(), hash)) {
            throw new MeasurementV2Exception(MEASUREMENT_ID_CONFLICT);
        }
        return new SubmissionResult(false, repository.findMeasurement(id, transport));
    }

    private static void validateNewMeasurementTime(Instant measuredAt) {
        // Старые измерения могут оставаться в офлайн-очереди без ограничения по возрасту.
        if (measuredAt.isAfter(Instant.now().plus(MAX_FUTURE_SKEW))) {
            throw new MeasurementV2Exception(INVALID_MEASUREMENT);
        }
    }

    private static Instant measurementTime(String value) {
        try {
            OffsetDateTime date = OffsetDateTime.parse(value);
            // PostgreSQL хранит микросекунды. Отклоняем лишнюю точность вместо округления.
            if (date.getYear() < 1 || date.getNano() % 1000 != 0) {
                throw new MeasurementV2Exception(INVALID_MEASUREMENT);
            }
            return date.toInstant();
        } catch (DateTimeParseException e) {
            throw new MeasurementV2Exception(INVALID_MEASUREMENT);
        }
    }

    private static double metric(double number) {
        if (!Double.isFinite(number) || number < 0 || number > 10_000) {
            throw new MeasurementV2Exception(INVALID_MEASUREMENT);
        }
        return number == 0 ? 0.0 : number;
    }

    private static byte[] fingerprint(Metrics metrics, String network, String networkDetail) {
        String canonical = String.join("\n", "v2", metrics.measuredAt().toString(),
                Double.toHexString(metrics.download()), Double.toHexString(metrics.upload()),
                metrics.latency() == null ? "null" : Double.toHexString(metrics.latency()),
                network, networkDetail);
        try {
            return MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }

    public record SubmissionResult(boolean created, MeasurementV2Response response) {}
}
