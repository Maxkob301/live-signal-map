package com.signalmap.liveSignalMap.exception;

import com.signalmap.liveSignalMap.controller.MeasurementV2Controller;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Set;

import static com.signalmap.liveSignalMap.exception.MeasurementV2Exception.Code.*;

@Slf4j
@Order(0)
@RestControllerAdvice(assignableTypes = MeasurementV2Controller.class)
public class MeasurementV2ExceptionHandler {

    private static final Set<String> TEMPORARY_SQL_STATES = Set.of(
            "08001", "08003", "08006", "53300", "57P01", "57P02", "57P03", "40001", "40P01");

    @ExceptionHandler(MeasurementV2Exception.class)
    public ResponseEntity<Error> contractError(MeasurementV2Exception exception) {
        var code = exception.getCode();
        if (code == MEASUREMENT_QUOTA_EXCEEDED) {
            return ResponseEntity.status(code.getStatus())
                    .header(HttpHeaders.RETRY_AFTER, Long.toString(exception.getRetryAfterSeconds()))
                    .body(new Error(code.name()));
        }
        return response(code);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Error> unreadable() {
        return response(INVALID_MEASUREMENT);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Error> unexpected(Exception exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLTransientConnectionException
                    || cause instanceof SQLException sql && sql.getSQLState() != null
                    && TEMPORARY_SQL_STATES.contains(sql.getSQLState())) {
                log.warn("Временная недоступность при сохранении измерения v2 ({})", cause.getClass().getSimpleName());
                return response(TEMPORARY_UNAVAILABLE);
            }
        }
        log.error("Ошибка сохранения измерения v2 ({})", exception.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(new Error("INTERNAL_ERROR"));
    }

    private ResponseEntity<Error> response(MeasurementV2Exception.Code code) {
        return ResponseEntity.status(code.getStatus()).body(new Error(code.name()));
    }

    public record Error(String code) {}
}
