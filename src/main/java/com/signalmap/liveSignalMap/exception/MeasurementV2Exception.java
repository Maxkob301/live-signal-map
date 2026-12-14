package com.signalmap.liveSignalMap.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public class MeasurementV2Exception extends RuntimeException {

    private final Code code;
    private final long retryAfterSeconds;

    public MeasurementV2Exception(Code code) {
        this(code, 0);
    }

    @Getter
    @RequiredArgsConstructor
    public enum Code {
        INVALID_MEASUREMENT(HttpStatus.BAD_REQUEST),
        INVALID_INSTALLATION_ID(HttpStatus.BAD_REQUEST),
        MEASUREMENT_QUOTA_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS),
        PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE),
        AUDITORIUM_NOT_FOUND(HttpStatus.UNPROCESSABLE_ENTITY),
        MEASUREMENT_ID_CONFLICT(HttpStatus.CONFLICT),
        TEMPORARY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE);

        private final HttpStatus status;
    }
}
