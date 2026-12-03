CREATE TABLE pharmacy_stocktakes (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    reason VARCHAR(500) NOT NULL,
    idempotency_key VARCHAR(120) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    created_by BIGINT REFERENCES users(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_pharmacy_stocktake_idempotency UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX idx_pharmacy_stocktakes_tenant_created
    ON pharmacy_stocktakes (tenant_id, created_at DESC);

CREATE TABLE pharmacy_stocktake_items (
    id BIGSERIAL PRIMARY KEY,
    stocktake_id BIGINT NOT NULL REFERENCES pharmacy_stocktakes(id) ON DELETE CASCADE,
    batch_id BIGINT NOT NULL REFERENCES pharmacy_batches(id),
    before_quantity INTEGER NOT NULL,
    counted_quantity INTEGER NOT NULL,
    delta_quantity INTEGER NOT NULL,
    CONSTRAINT chk_pharmacy_stocktake_quantities
        CHECK (before_quantity >= 0 AND counted_quantity >= 0
            AND delta_quantity = counted_quantity - before_quantity),
    CONSTRAINT uk_pharmacy_stocktake_batch UNIQUE (stocktake_id, batch_id)
);

CREATE INDEX idx_pharmacy_stocktake_items_batch
    ON pharmacy_stocktake_items (batch_id, stocktake_id);
