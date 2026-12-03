ALTER TABLE products
    ADD CONSTRAINT uk_products_tenant_id_for_recall UNIQUE (tenant_id, id);

ALTER TABLE pharmacy_batches
    ADD CONSTRAINT uk_pharmacy_batches_tenant_id_for_recall UNIQUE (tenant_id, id);

CREATE TABLE pharmacy_product_recalls (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL,
    product_id BIGINT NOT NULL,
    created_by BIGINT REFERENCES users(id),
    recall_reference VARCHAR(120) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    idempotency_key VARCHAR(120) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    resolved_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT fk_pharmacy_product_recall_product
        FOREIGN KEY (tenant_id, product_id) REFERENCES products(tenant_id, id),
    CONSTRAINT chk_pharmacy_product_recall_status CHECK (status IN ('OPEN', 'RESOLVED')),
    CONSTRAINT chk_pharmacy_product_recall_completion
        CHECK ((status = 'OPEN' AND resolved_at IS NULL)
            OR (status = 'RESOLVED' AND resolved_at IS NOT NULL)),
    CONSTRAINT uk_pharmacy_product_recall_reference UNIQUE (tenant_id, recall_reference),
    CONSTRAINT uk_pharmacy_product_recall_idempotency UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT uk_pharmacy_product_recall_tenant_id UNIQUE (tenant_id, id)
);

CREATE INDEX idx_pharmacy_product_recalls_tenant_created
    ON pharmacy_product_recalls (tenant_id, created_at DESC);

CREATE TABLE pharmacy_product_recall_batches (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL,
    recall_id BIGINT NOT NULL,
    batch_id BIGINT NOT NULL,
    quantity_at_hold INTEGER NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'HELD',
    resolved_by BIGINT REFERENCES users(id),
    resolved_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT fk_pharmacy_product_recall_batch_case
        FOREIGN KEY (tenant_id, recall_id)
        REFERENCES pharmacy_product_recalls(tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_pharmacy_product_recall_batch_batch
        FOREIGN KEY (tenant_id, batch_id) REFERENCES pharmacy_batches(tenant_id, id),
    CONSTRAINT chk_pharmacy_product_recall_batch_quantity CHECK (quantity_at_hold > 0),
    CONSTRAINT chk_pharmacy_product_recall_batch_status CHECK (status IN ('HELD', 'RELEASED', 'DEPLETED')),
    CONSTRAINT chk_pharmacy_product_recall_batch_resolution
        CHECK ((status = 'HELD' AND resolved_by IS NULL AND resolved_at IS NULL)
            OR (status IN ('RELEASED', 'DEPLETED') AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL)),
    CONSTRAINT uk_pharmacy_product_recall_case_batch UNIQUE (recall_id, batch_id)
);

CREATE UNIQUE INDEX uk_pharmacy_product_recall_active_batch
    ON pharmacy_product_recall_batches (tenant_id, batch_id)
    WHERE status = 'HELD';
