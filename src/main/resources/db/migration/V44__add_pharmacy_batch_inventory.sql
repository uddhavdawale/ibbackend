ALTER TABLE tenants
    ADD COLUMN store_type VARCHAR(16) NOT NULL DEFAULT 'RETAIL',
    ADD CONSTRAINT chk_tenants_store_type
        CHECK (store_type IN ('RETAIL', 'MEDICAL', 'PHARMACY'));

CREATE TABLE pharmacy_batches (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    product_id BIGINT NOT NULL REFERENCES products(id),
    batch_number VARCHAR(100) NOT NULL,
    expiry_date DATE,
    available_quantity INTEGER NOT NULL DEFAULT 0,
    purchase_price NUMERIC(12,2),
    supplier_reference VARCHAR(120),
    saleable BOOLEAN NOT NULL DEFAULT TRUE,
    legacy_batch BOOLEAN NOT NULL DEFAULT FALSE,
    received_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_pharmacy_batches_quantity CHECK (available_quantity >= 0),
    CONSTRAINT chk_pharmacy_batches_purchase_price CHECK (purchase_price IS NULL OR purchase_price >= 0),
    CONSTRAINT uk_pharmacy_batches_tenant_product_batch UNIQUE (tenant_id, product_id, batch_number)
);

CREATE INDEX idx_pharmacy_batches_fefo
    ON pharmacy_batches (tenant_id, product_id, expiry_date, received_at, id)
    WHERE available_quantity > 0 AND saleable = TRUE;
CREATE INDEX idx_pharmacy_batches_tenant_expiry
    ON pharmacy_batches (tenant_id, expiry_date, received_at)
    WHERE available_quantity > 0;

CREATE TABLE pharmacy_batch_movements (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    product_id BIGINT NOT NULL REFERENCES products(id),
    batch_id BIGINT NOT NULL REFERENCES pharmacy_batches(id),
    user_id BIGINT REFERENCES users(id),
    movement_type VARCHAR(32) NOT NULL,
    delta_quantity INTEGER NOT NULL,
    before_quantity INTEGER NOT NULL,
    after_quantity INTEGER NOT NULL,
    reference_type VARCHAR(40),
    reference_id VARCHAR(120),
    idempotency_key VARCHAR(120),
    request_hash VARCHAR(64),
    note VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_pharmacy_batch_movements_quantities
        CHECK (before_quantity >= 0 AND after_quantity >= 0 AND after_quantity = before_quantity + delta_quantity)
);

CREATE INDEX idx_pharmacy_batch_movements_tenant_product_created
    ON pharmacy_batch_movements (tenant_id, product_id, created_at DESC);
CREATE INDEX idx_pharmacy_batch_movements_tenant_created
    ON pharmacy_batch_movements (tenant_id, created_at DESC);
CREATE INDEX idx_pharmacy_batch_movements_reference
    ON pharmacy_batch_movements (tenant_id, reference_type, reference_id);
CREATE UNIQUE INDEX uk_pharmacy_batch_receipt_idempotency
    ON pharmacy_batch_movements (tenant_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;
