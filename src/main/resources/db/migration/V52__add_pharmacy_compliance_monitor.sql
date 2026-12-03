CREATE TABLE pharmacy_compliance_source_state (
    source_key VARCHAR(64) PRIMARY KEY,
    last_content_hash VARCHAR(64),
    last_checked_at TIMESTAMP WITH TIME ZONE,
    last_http_status INTEGER,
    last_error VARCHAR(500),
    etag VARCHAR(512),
    last_modified_header VARCHAR(256),
    last_changed_at TIMESTAMP WITH TIME ZONE
);

INSERT INTO pharmacy_compliance_source_state (source_key) VALUES
    ('CDSCO_ACTS_RULES'),
    ('MAHARASHTRA_FDA'),
    ('MAHARASHTRA_FDA_NSQ'),
    ('INDIA_GAZETTE'),
    ('NPPA'),
    ('CBIC_GST');

CREATE TABLE pharmacy_compliance_alerts (
    id BIGSERIAL PRIMARY KEY,
    source_key VARCHAR(64) NOT NULL
        REFERENCES pharmacy_compliance_source_state(source_key),
    alert_type VARCHAR(24) NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    review_guidance VARCHAR(1000) NOT NULL,
    detected_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_pharmacy_compliance_alert_type
        CHECK (alert_type IN ('INITIAL_REVIEW', 'PAGE_CHANGED'))
);

CREATE INDEX idx_pharmacy_compliance_alerts_source_detected
    ON pharmacy_compliance_alerts (source_key, detected_at DESC);
CREATE INDEX idx_pharmacy_compliance_alerts_detected
    ON pharmacy_compliance_alerts (detected_at DESC, id DESC);

CREATE TABLE pharmacy_compliance_reviews (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    alert_id BIGINT NOT NULL REFERENCES pharmacy_compliance_alerts(id),
    reviewed_by BIGINT NOT NULL REFERENCES users(id),
    review_status VARCHAR(24) NOT NULL,
    review_note VARCHAR(1000) NOT NULL,
    reviewed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_pharmacy_compliance_review_status
        CHECK (review_status IN ('ACTION_REQUIRED', 'IMPLEMENTED', 'NO_CHANGE', 'NOT_APPLICABLE'))
);

CREATE INDEX idx_pharmacy_compliance_reviews_tenant_alert
    ON pharmacy_compliance_reviews (tenant_id, alert_id, id DESC);
