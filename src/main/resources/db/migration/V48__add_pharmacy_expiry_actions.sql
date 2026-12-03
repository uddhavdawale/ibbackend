CREATE TABLE pharmacy_expiry_actions (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    batch_id BIGINT NOT NULL REFERENCES pharmacy_batches(id),
    assigned_user_id BIGINT REFERENCES users(id),
    created_by BIGINT NOT NULL REFERENCES users(id),
    updated_by BIGINT NOT NULL REFERENCES users(id),
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    due_date DATE NOT NULL,
    note VARCHAR(500) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMP WITH TIME ZONE,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_pharmacy_expiry_action_status
        CHECK (status IN ('OPEN', 'IN_PROGRESS', 'REVIEWED', 'CANCELLED')),
    CONSTRAINT chk_pharmacy_expiry_action_completion
        CHECK ((status IN ('OPEN', 'IN_PROGRESS') AND completed_at IS NULL)
            OR (status IN ('REVIEWED', 'CANCELLED') AND completed_at IS NOT NULL))
);

CREATE INDEX idx_pharmacy_expiry_actions_tenant_status_due
    ON pharmacy_expiry_actions (tenant_id, status, due_date, id);

CREATE INDEX idx_pharmacy_expiry_actions_tenant_assignee_due
    ON pharmacy_expiry_actions (tenant_id, assigned_user_id, status, due_date, id);

CREATE UNIQUE INDEX uk_pharmacy_expiry_actions_active_batch
    ON pharmacy_expiry_actions (tenant_id, batch_id)
    WHERE status IN ('OPEN', 'IN_PROGRESS');
