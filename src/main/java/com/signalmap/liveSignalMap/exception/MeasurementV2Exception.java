package com.signalmap.liveSignalMap.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public class MeasurementV2Exception extends RuntimeException {

    private final Code code;

    @Getter
    @RequiredArgsConstructor
    public enum Code {
        INVALID_MEASUREMENT(HttpStatus.BAD_REQUEST),
        PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE),
        AUDITORIUM_NOT_FOUND(HttpStatus.UNPROCESSABLE_ENTITY),
        MEASUREMENT_ID_CONFLICT(HttpStatus.CONFLICT),
        TEMPORARY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE);

        private final HttpStatus status;
    }
}
