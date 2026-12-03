CREATE TABLE pharmacy_stock_transfers (
    id BIGSERIAL PRIMARY KEY,
    source_tenant_id INTEGER NOT NULL REFERENCES tenants(id),
    destination_tenant_id INTEGER NOT NULL REFERENCES tenants(id),
    created_by BIGINT REFERENCES users(id),
    dispatched_by BIGINT REFERENCES users(id),
    received_by BIGINT REFERENCES users(id),
    idempotency_key VARCHAR(120) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'REQUESTED',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    dispatched_at TIMESTAMP WITH TIME ZONE,
    received_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT chk_pharmacy_transfer_different_stores CHECK (source_tenant_id <> destination_tenant_id),
    CONSTRAINT chk_pharmacy_transfer_status CHECK (status IN ('REQUESTED', 'IN_TRANSIT', 'RECEIVED', 'CANCELLED')),
    CONSTRAINT chk_pharmacy_transfer_timestamps
        CHECK ((status = 'REQUESTED' AND dispatched_at IS NULL AND received_at IS NULL)
            OR (status = 'IN_TRANSIT' AND dispatched_at IS NOT NULL AND received_at IS NULL)
            OR (status = 'RECEIVED' AND dispatched_at IS NOT NULL AND received_at IS NOT NULL)
            OR (status = 'CANCELLED' AND dispatched_at IS NULL AND received_at IS NULL)),
    CONSTRAINT uk_pharmacy_transfer_idempotency UNIQUE (source_tenant_id, idempotency_key),
    CONSTRAINT uk_pharmacy_transfer_tenant_id UNIQUE (source_tenant_id, id),
    CONSTRAINT uk_pharmacy_transfer_tenants_id
        UNIQUE (source_tenant_id, destination_tenant_id, id)
);

CREATE INDEX idx_pharmacy_transfers_source_status_created
    ON pharmacy_stock_transfers (source_tenant_id, status, created_at DESC);
CREATE INDEX idx_pharmacy_transfers_destination_status_created
    ON pharmacy_stock_transfers (destination_tenant_id, status, created_at DESC);

CREATE TABLE pharmacy_stock_transfer_items (
    id BIGSERIAL PRIMARY KEY,
    transfer_id BIGINT NOT NULL,
    source_tenant_id INTEGER NOT NULL,
    destination_tenant_id INTEGER NOT NULL,
    source_batch_id BIGINT NOT NULL,
    destination_batch_id BIGINT,
    product_sku VARCHAR(255) NOT NULL,
    product_name VARCHAR(255) NOT NULL,
    product_set_size VARCHAR(100) NOT NULL,
    batch_number VARCHAR(100) NOT NULL,
    expiry_date DATE,
    quantity INTEGER NOT NULL,
    received_quantity INTEGER NOT NULL DEFAULT 0,
    discrepancy_reason VARCHAR(300),
    CONSTRAINT fk_pharmacy_transfer_item_source_batch
        FOREIGN KEY (source_tenant_id, source_batch_id)
        REFERENCES pharmacy_batches(tenant_id, id),
    CONSTRAINT fk_pharmacy_transfer_item_destination_batch
        FOREIGN KEY (destination_tenant_id, destination_batch_id)
        REFERENCES pharmacy_batches(tenant_id, id),
    CONSTRAINT fk_pharmacy_transfer_item_transfer
        FOREIGN KEY (source_tenant_id, destination_tenant_id, transfer_id)
        REFERENCES pharmacy_stock_transfers(source_tenant_id, destination_tenant_id, id)
        ON DELETE CASCADE,
    CONSTRAINT chk_pharmacy_transfer_item_tenants CHECK (source_tenant_id <> destination_tenant_id),
    CONSTRAINT chk_pharmacy_transfer_item_quantity
        CHECK (quantity > 0 AND received_quantity >= 0 AND received_quantity <= quantity),
    CONSTRAINT chk_pharmacy_transfer_item_discrepancy
        CHECK ((received_quantity = 0 AND discrepancy_reason IS NULL)
            OR (received_quantity = quantity AND discrepancy_reason IS NULL)
            OR (received_quantity < quantity AND discrepancy_reason IS NOT NULL)),
    CONSTRAINT uk_pharmacy_transfer_item_source_batch UNIQUE (transfer_id, source_batch_id)
);

CREATE INDEX idx_pharmacy_transfer_items_destination_batch
    ON pharmacy_stock_transfer_items (destination_tenant_id, destination_batch_id)
    WHERE destination_batch_id IS NOT NULL;
