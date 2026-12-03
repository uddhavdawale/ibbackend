CREATE TABLE pharmacy_suppliers (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    name VARCHAR(160) NOT NULL,
    contact_name VARCHAR(120),
    phone VARCHAR(32),
    email VARCHAR(255),
    gstin VARCHAR(15),
    address VARCHAR(500),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX uk_pharmacy_suppliers_tenant_gstin
    ON pharmacy_suppliers (tenant_id, gstin)
    WHERE gstin IS NOT NULL;
CREATE INDEX idx_pharmacy_suppliers_tenant_name
    ON pharmacy_suppliers (tenant_id, name);

CREATE TABLE pharmacy_purchase_orders (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    supplier_id BIGINT NOT NULL REFERENCES pharmacy_suppliers(id),
    purchase_order_number VARCHAR(80) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'ORDERED',
    supplier_invoice_number VARCHAR(120),
    invoice_date DATE,
    due_date DATE,
    invoice_amount NUMERIC(12,2),
    notes VARCHAR(500),
    created_by BIGINT REFERENCES users(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_pharmacy_purchase_order_status
        CHECK (status IN ('ORDERED', 'PARTIALLY_RECEIVED', 'RECEIVED', 'CANCELLED')),
    CONSTRAINT chk_pharmacy_purchase_order_invoice_amount
        CHECK (invoice_amount IS NULL OR invoice_amount > 0),
    CONSTRAINT uk_pharmacy_purchase_order_number
        UNIQUE (tenant_id, purchase_order_number),
    CONSTRAINT uk_pharmacy_purchase_order_supplier_invoice
        UNIQUE (tenant_id, supplier_id, supplier_invoice_number)
);

CREATE INDEX idx_pharmacy_purchase_orders_tenant_created
    ON pharmacy_purchase_orders (tenant_id, created_at DESC);
CREATE INDEX idx_pharmacy_purchase_orders_supplier
    ON pharmacy_purchase_orders (tenant_id, supplier_id, created_at DESC);

CREATE TABLE pharmacy_purchase_order_items (
    id BIGSERIAL PRIMARY KEY,
    purchase_order_id BIGINT NOT NULL REFERENCES pharmacy_purchase_orders(id) ON DELETE CASCADE,
    product_id BIGINT NOT NULL REFERENCES products(id),
    ordered_quantity INTEGER NOT NULL,
    received_quantity INTEGER NOT NULL DEFAULT 0,
    returned_quantity INTEGER NOT NULL DEFAULT 0,
    unit_cost NUMERIC(12,2) NOT NULL,
    tax_rate NUMERIC(5,2) NOT NULL DEFAULT 0,
    CONSTRAINT chk_pharmacy_purchase_item_quantities
        CHECK (ordered_quantity > 0 AND received_quantity >= 0
            AND returned_quantity >= 0
            AND returned_quantity <= received_quantity
            AND received_quantity <= ordered_quantity),
    CONSTRAINT chk_pharmacy_purchase_item_cost CHECK (unit_cost >= 0),
    CONSTRAINT chk_pharmacy_purchase_item_tax CHECK (tax_rate >= 0 AND tax_rate <= 100)
);

CREATE INDEX idx_pharmacy_purchase_items_order ON pharmacy_purchase_order_items (purchase_order_id);

CREATE TABLE pharmacy_purchase_receipts (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    purchase_order_id BIGINT NOT NULL REFERENCES pharmacy_purchase_orders(id),
    grn_number VARCHAR(80) NOT NULL,
    supplier_delivery_reference VARCHAR(120),
    idempotency_key VARCHAR(120) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    received_by BIGINT REFERENCES users(id),
    received_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_pharmacy_grn_number UNIQUE (tenant_id, grn_number),
    CONSTRAINT uk_pharmacy_grn_idempotency UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX idx_pharmacy_purchase_receipts_order
    ON pharmacy_purchase_receipts (tenant_id, purchase_order_id, received_at DESC);

CREATE TABLE pharmacy_purchase_receipt_items (
    id BIGSERIAL PRIMARY KEY,
    receipt_id BIGINT NOT NULL REFERENCES pharmacy_purchase_receipts(id) ON DELETE CASCADE,
    purchase_order_item_id BIGINT NOT NULL REFERENCES pharmacy_purchase_order_items(id),
    batch_id BIGINT NOT NULL REFERENCES pharmacy_batches(id),
    quantity INTEGER NOT NULL,
    CONSTRAINT chk_pharmacy_purchase_receipt_item_quantity CHECK (quantity > 0)
);

CREATE INDEX idx_pharmacy_receipt_items_order_item
    ON pharmacy_purchase_receipt_items (purchase_order_item_id, batch_id);

CREATE TABLE pharmacy_supplier_payments (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    purchase_order_id BIGINT NOT NULL REFERENCES pharmacy_purchase_orders(id),
    amount NUMERIC(12,2) NOT NULL,
    method VARCHAR(30) NOT NULL,
    reference_no VARCHAR(255),
    idempotency_key VARCHAR(120) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    paid_by BIGINT REFERENCES users(id),
    paid_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_pharmacy_supplier_payment_amount CHECK (amount > 0),
    CONSTRAINT uk_pharmacy_supplier_payment_idempotency UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX idx_pharmacy_supplier_payments_order
    ON pharmacy_supplier_payments (tenant_id, purchase_order_id, paid_at DESC);

CREATE TABLE pharmacy_supplier_returns (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    purchase_order_id BIGINT NOT NULL REFERENCES pharmacy_purchase_orders(id),
    credit_note_number VARCHAR(120) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    idempotency_key VARCHAR(120) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    created_by BIGINT REFERENCES users(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_pharmacy_supplier_return_credit
        UNIQUE (tenant_id, credit_note_number),
    CONSTRAINT uk_pharmacy_supplier_return_idempotency UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX idx_pharmacy_supplier_returns_order
    ON pharmacy_supplier_returns (tenant_id, purchase_order_id, created_at DESC);

CREATE TABLE pharmacy_supplier_return_items (
    id BIGSERIAL PRIMARY KEY,
    supplier_return_id BIGINT NOT NULL REFERENCES pharmacy_supplier_returns(id) ON DELETE CASCADE,
    purchase_order_item_id BIGINT NOT NULL REFERENCES pharmacy_purchase_order_items(id),
    batch_id BIGINT NOT NULL REFERENCES pharmacy_batches(id),
    quantity INTEGER NOT NULL,
    credit_amount NUMERIC(12,2) NOT NULL,
    CONSTRAINT chk_pharmacy_supplier_return_item_quantity CHECK (quantity > 0),
    CONSTRAINT chk_pharmacy_supplier_return_item_credit CHECK (credit_amount >= 0)
);

CREATE INDEX idx_pharmacy_supplier_return_items_order_item
    ON pharmacy_supplier_return_items (purchase_order_item_id, batch_id);
