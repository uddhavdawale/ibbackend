CREATE TABLE gstr1_manual_entries (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    return_period VARCHAR(7) NOT NULL,
    section_key VARCHAR(40) NOT NULL,
    entry_data TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_gstr1_manual_entries_tenant_period_section
    ON gstr1_manual_entries (tenant_id, return_period, section_key, id);
