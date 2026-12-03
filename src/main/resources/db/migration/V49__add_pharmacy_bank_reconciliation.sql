CREATE TABLE pharmacy_bank_statements (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    created_by BIGINT REFERENCES users(id),
    statement_reference VARCHAR(120),
    period_start DATE NOT NULL,
    period_end DATE NOT NULL,
    idempotency_key VARCHAR(120) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    reconciled_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT chk_pharmacy_bank_statement_period CHECK (period_start <= period_end),
    CONSTRAINT chk_pharmacy_bank_statement_status CHECK (status IN ('OPEN', 'RECONCILED')),
    CONSTRAINT chk_pharmacy_bank_statement_completion
        CHECK ((status = 'OPEN' AND reconciled_at IS NULL)
            OR (status = 'RECONCILED' AND reconciled_at IS NOT NULL)),
    CONSTRAINT uk_pharmacy_bank_statement_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uk_pharmacy_bank_statement_idempotency UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX idx_pharmacy_bank_statements_tenant_created
    ON pharmacy_bank_statements (tenant_id, created_at DESC);

ALTER TABLE pharmacy_supplier_payments
    ADD CONSTRAINT uk_pharmacy_supplier_payment_tenant_id UNIQUE (tenant_id, id);

CREATE TABLE pharmacy_bank_statement_lines (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL,
    statement_id BIGINT NOT NULL,
    supplier_payment_id BIGINT,
    reviewed_by BIGINT REFERENCES users(id),
    line_number INTEGER NOT NULL,
    transaction_date DATE NOT NULL,
    amount NUMERIC(12,2) NOT NULL,
    direction VARCHAR(8) NOT NULL,
    external_reference VARCHAR(255),
    status VARCHAR(16) NOT NULL DEFAULT 'UNMATCHED',
    review_note VARCHAR(300),
    reviewed_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT chk_pharmacy_bank_statement_line_number CHECK (line_number > 0),
    CONSTRAINT chk_pharmacy_bank_statement_line_amount CHECK (amount > 0),
    CONSTRAINT chk_pharmacy_bank_statement_line_direction CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT chk_pharmacy_bank_statement_line_status CHECK (status IN ('UNMATCHED', 'MATCHED', 'IGNORED')),
    CONSTRAINT chk_pharmacy_bank_statement_line_review
        CHECK ((status = 'UNMATCHED' AND supplier_payment_id IS NULL AND review_note IS NULL)
            OR (status = 'MATCHED' AND supplier_payment_id IS NOT NULL AND review_note IS NULL)
            OR (status = 'IGNORED' AND supplier_payment_id IS NULL AND review_note IS NOT NULL)),
    CONSTRAINT fk_pharmacy_bank_statement_line_statement
        FOREIGN KEY (tenant_id, statement_id)
        REFERENCES pharmacy_bank_statements(tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_pharmacy_bank_statement_line_payment
        FOREIGN KEY (tenant_id, supplier_payment_id)
        REFERENCES pharmacy_supplier_payments(tenant_id, id),
    CONSTRAINT uk_pharmacy_bank_statement_payment UNIQUE (supplier_payment_id),
    CONSTRAINT uk_pharmacy_bank_statement_line_number UNIQUE (statement_id, line_number)
);

CREATE INDEX idx_pharmacy_bank_statement_lines_statement_status
    ON pharmacy_bank_statement_lines (statement_id, status, line_number);
