--liquibase formatted sql

--changeset maxkob:measurement-submissions-v2
CREATE TABLE measurement_submissions (
    client_measurement_id UUID PRIMARY KEY,
    transport VARCHAR(6) NOT NULL CHECK (transport IN ('WIFI', 'MOBILE')),
    payload_hash BYTEA NOT NULL CHECK (octet_length(payload_hash) = 32)
);

ALTER TABLE wifi_measurements
    ADD COLUMN client_measurement_id UUID UNIQUE REFERENCES measurement_submissions (client_measurement_id),
    ADD COLUMN measured_at TIMESTAMPTZ,
    ADD COLUMN latency_ms DOUBLE PRECISION,
    ADD CONSTRAINT wifi_measurements_v2_fields CHECK (
        (client_measurement_id IS NULL AND measured_at IS NULL AND latency_ms IS NULL)
        OR (client_measurement_id IS NOT NULL AND measured_at IS NOT NULL AND ping IS NULL
            AND (latency_ms IS NULL OR latency_ms BETWEEN 0 AND 10000))
    );

ALTER TABLE mobile_measurements
    ADD COLUMN client_measurement_id UUID UNIQUE REFERENCES measurement_submissions (client_measurement_id),
    ADD COLUMN measured_at TIMESTAMPTZ,
    ADD COLUMN latency_ms DOUBLE PRECISION,
    ADD CONSTRAINT mobile_measurements_v2_fields CHECK (
        (client_measurement_id IS NULL AND measured_at IS NULL AND latency_ms IS NULL)
        OR (client_measurement_id IS NOT NULL AND measured_at IS NOT NULL AND ping IS NULL
            AND (latency_ms IS NULL OR latency_ms BETWEEN 0 AND 10000))
    );

CREATE INDEX bssid_mapping_lower_bssid_idx ON bssid_mapping (lower(bssid));
