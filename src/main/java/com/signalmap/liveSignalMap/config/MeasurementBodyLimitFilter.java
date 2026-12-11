package com.signalmap.liveSignalMap.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.signalmap.liveSignalMap.exception.MeasurementV2Exception.Code;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;

public final class MeasurementBodyLimitFilter extends OncePerRequestFilter {

    public static final String BODY_ATTRIBUTE = "com.signalmap.liveSignalMap.measurementBody";

    private final RequestMatcher routes = new OrRequestMatcher(
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v2/measurements/wifi"),
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v2/measurements/mobile"));
    private final int maxBodyBytes;
    private final ObjectMapper objectMapper;

    public MeasurementBodyLimitFilter(RequestLimitsProperties limits, ObjectMapper objectMapper) {
        this.maxBodyBytes = limits.measurementMaxBodyBytes();
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !routes.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > maxBodyBytes) {
            reject(response, Code.PAYLOAD_TOO_LARGE);
            return;
        }

        byte[] body;
        try {
            // The extra byte distinguishes an exact fit from overflow without reading the rest.
            body = request.getInputStream().readNBytes(maxBodyBytes + 1);
        } catch (IOException e) {
            reject(response, Code.INVALID_MEASUREMENT);
            return;
        }
        if (body.length > maxBodyBytes) {
            reject(response, Code.PAYLOAD_TOO_LARGE);
            return;
        }

        request.setAttribute(BODY_ATTRIBUTE, body);
        chain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response, Code code) throws IOException {
        response.setStatus(code.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), Map.of("code", code.name()));
    }
}
