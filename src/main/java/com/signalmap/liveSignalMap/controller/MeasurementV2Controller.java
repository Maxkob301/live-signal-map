package com.signalmap.liveSignalMap.controller;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.signalmap.liveSignalMap.dto.MeasurementV2Request;
import com.signalmap.liveSignalMap.dto.MeasurementV2Response;
import com.signalmap.liveSignalMap.exception.MeasurementV2Exception;
import com.signalmap.liveSignalMap.service.MeasurementV2Service;
import jakarta.validation.Validator;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;

import static com.signalmap.liveSignalMap.config.MeasurementBodyLimitFilter.BODY_ATTRIBUTE;
import static com.signalmap.liveSignalMap.exception.MeasurementV2Exception.Code.INVALID_MEASUREMENT;

@RestController
@RequestMapping(path = "/api/v2/measurements", consumes = MediaType.APPLICATION_JSON_VALUE)
public class MeasurementV2Controller {

    private final MeasurementV2Service service;
    private final Validator validator;
    private final ObjectReader wifiReader;
    private final ObjectReader mobileReader;

    public MeasurementV2Controller(MeasurementV2Service service, Validator validator, ObjectMapper mapper) {
        this.service = service;
        this.validator = validator;
        // Строгий разбор действует только для v2 и не меняет поведение существующих API.
        ObjectMapper strict = mapper.copy()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        strict.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        strict.coercionConfigFor(LogicalType.Integer)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail);
        strict.coercionConfigFor(LogicalType.Float)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail);
        wifiReader = strict.readerFor(MeasurementV2Request.Wifi.class);
        mobileReader = strict.readerFor(MeasurementV2Request.Mobile.class);
    }

    @PostMapping("/wifi")
    public ResponseEntity<MeasurementV2Response> wifi(@RequestAttribute(BODY_ATTRIBUTE) byte[] body) {
        return submit(body, wifiReader);
    }

    @PostMapping("/mobile")
    public ResponseEntity<MeasurementV2Response> mobile(@RequestAttribute(BODY_ATTRIBUTE) byte[] body) {
        return submit(body, mobileReader);
    }

    private ResponseEntity<MeasurementV2Response> submit(byte[] body, ObjectReader reader) {
        MeasurementV2Request request;
        try {
            request = reader.readValue(body);
        } catch (IOException e) {
            throw new MeasurementV2Exception(INVALID_MEASUREMENT);
        }
        if (request == null || !validator.validate(request).isEmpty()) {
            throw new MeasurementV2Exception(INVALID_MEASUREMENT);
        }
        var result = service.submit(request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.response());
    }
}
