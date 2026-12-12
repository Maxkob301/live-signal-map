--liquibase formatted sql

--changeset maxkob:measurement-installation-quota-v3
CREATE TABLE measurement_installations (
    installation_id UUID PRIMARY KEY
);

ALTER TABLE measurement_submissions
    ADD COLUMN installation_id UUID REFERENCES measurement_installations (installation_id),
    ADD COLUMN accepted_at TIMESTAMPTZ,
    ADD CONSTRAINT measurement_submissions_installation_fields CHECK (
        (installation_id IS NULL) = (accepted_at IS NULL)
    );

CREATE INDEX measurement_submissions_installation_accepted_idx
    ON measurement_submissions (installation_id, accepted_at DESC)
    WHERE installation_id IS NOT NULL;
