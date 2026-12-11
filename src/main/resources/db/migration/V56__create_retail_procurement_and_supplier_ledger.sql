CREATE TABLE IF NOT EXISTS retail_suppliers (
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

CREATE UNIQUE INDEX IF NOT EXISTS uk_retail_suppliers_tenant_gstin
    ON retail_suppliers (tenant_id, gstin) WHERE gstin IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_retail_suppliers_tenant_name
    ON retail_suppliers (tenant_id, name);

CREATE TABLE IF NOT EXISTS retail_purchase_orders (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    supplier_id BIGINT NOT NULL REFERENCES retail_suppliers(id),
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
    CONSTRAINT chk_retail_purchase_order_status
        CHECK (status IN ('ORDERED', 'PARTIALLY_RECEIVED', 'RECEIVED', 'CANCELLED')),
    CONSTRAINT chk_retail_purchase_order_invoice_amount
        CHECK (invoice_amount IS NULL OR invoice_amount > 0),
    CONSTRAINT uk_retail_purchase_order_number UNIQUE (tenant_id, purchase_order_number),
    CONSTRAINT uk_retail_purchase_order_supplier_invoice
        UNIQUE (tenant_id, supplier_id, supplier_invoice_number)
);

CREATE INDEX IF NOT EXISTS idx_retail_purchase_orders_tenant_created
    ON retail_purchase_orders (tenant_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_retail_purchase_orders_supplier
    ON retail_purchase_orders (tenant_id, supplier_id, created_at DESC);

CREATE TABLE IF NOT EXISTS retail_purchase_order_items (
    id BIGSERIAL PRIMARY KEY,
    purchase_order_id BIGINT NOT NULL REFERENCES retail_purchase_orders(id) ON DELETE CASCADE,
    product_id BIGINT NOT NULL REFERENCES products(id),
    ordered_quantity INTEGER NOT NULL,
    received_quantity INTEGER NOT NULL DEFAULT 0,
    received_inventory_quantity INTEGER NOT NULL DEFAULT 0,
    returned_inventory_quantity INTEGER NOT NULL DEFAULT 0,
    ordered_unit VARCHAR(32) NOT NULL DEFAULT 'unit',
    inventory_unit VARCHAR(32) NOT NULL DEFAULT 'unit',
    units_per_order_unit INTEGER NOT NULL DEFAULT 1,
    unit_cost NUMERIC(12,2) NOT NULL,
    tax_rate NUMERIC(5,2) NOT NULL DEFAULT 0,
    CONSTRAINT chk_retail_purchase_item_quantities
        CHECK (ordered_quantity > 0 AND received_quantity >= 0
            AND received_quantity <= ordered_quantity
            AND received_inventory_quantity >= 0
            AND received_inventory_quantity =
                received_quantity::BIGINT * units_per_order_unit
            AND returned_inventory_quantity >= 0
            AND returned_inventory_quantity <= received_inventory_quantity),
    CONSTRAINT chk_retail_purchase_item_unit_factor
        CHECK (units_per_order_unit BETWEEN 1 AND 1000000),
    CONSTRAINT chk_retail_purchase_item_unit_names
        CHECK (length(trim(ordered_unit)) BETWEEN 1 AND 32
            AND length(trim(inventory_unit)) BETWEEN 1 AND 32),
    CONSTRAINT chk_retail_purchase_item_same_unit_factor
        CHECK (lower(trim(ordered_unit)) <> lower(trim(inventory_unit))
            OR units_per_order_unit = 1),
    CONSTRAINT chk_retail_purchase_item_cost CHECK (unit_cost >= 0),
    CONSTRAINT chk_retail_purchase_item_tax CHECK (tax_rate >= 0 AND tax_rate <= 100)
);

CREATE INDEX IF NOT EXISTS idx_retail_purchase_items_order ON retail_purchase_order_items (purchase_order_id);

CREATE TABLE IF NOT EXISTS retail_purchase_receipts (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    purchase_order_id BIGINT NOT NULL REFERENCES retail_purchase_orders(id),
    grn_number VARCHAR(80) NOT NULL,
    supplier_delivery_reference VARCHAR(120),
    idempotency_key VARCHAR(120) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    received_by BIGINT REFERENCES users(id),
    received_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_retail_grn_number UNIQUE (tenant_id, grn_number),
    CONSTRAINT uk_retail_grn_idempotency UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_retail_purchase_receipts_order
    ON retail_purchase_receipts (tenant_id, purchase_order_id, received_at DESC);

CREATE TABLE IF NOT EXISTS retail_purchase_receipt_items (
    id BIGSERIAL PRIMARY KEY,
    receipt_id BIGINT NOT NULL REFERENCES retail_purchase_receipts(id) ON DELETE CASCADE,
    purchase_order_item_id BIGINT NOT NULL REFERENCES retail_purchase_order_items(id),
    quantity INTEGER NOT NULL,
    inventory_quantity INTEGER NOT NULL,
    CONSTRAINT chk_retail_receipt_item_quantities CHECK (quantity > 0 AND inventory_quantity > 0)
);

CREATE INDEX IF NOT EXISTS idx_retail_receipt_items_order_item ON retail_purchase_receipt_items (purchase_order_item_id);

CREATE TABLE IF NOT EXISTS retail_supplier_payments (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    purchase_order_id BIGINT NOT NULL REFERENCES retail_purchase_orders(id),
    amount NUMERIC(12,2) NOT NULL,
    method VARCHAR(30) NOT NULL,
    reference_no VARCHAR(255),
    idempotency_key VARCHAR(120) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    paid_by BIGINT REFERENCES users(id),
    paid_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_retail_supplier_payment_amount CHECK (amount > 0),
    CONSTRAINT uk_retail_supplier_payment_idempotency UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_retail_supplier_payments_order
    ON retail_supplier_payments (tenant_id, purchase_order_id, paid_at DESC);

CREATE TABLE IF NOT EXISTS retail_supplier_returns (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    purchase_order_id BIGINT NOT NULL REFERENCES retail_purchase_orders(id),
    credit_note_number VARCHAR(120) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    idempotency_key VARCHAR(120) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    created_by BIGINT REFERENCES users(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_retail_supplier_return_credit UNIQUE (tenant_id, credit_note_number),
    CONSTRAINT uk_retail_supplier_return_idempotency UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_retail_supplier_returns_order
    ON retail_supplier_returns (tenant_id, purchase_order_id, created_at DESC);

CREATE TABLE IF NOT EXISTS retail_supplier_return_items (
    id BIGSERIAL PRIMARY KEY,
    supplier_return_id BIGINT NOT NULL REFERENCES retail_supplier_returns(id) ON DELETE CASCADE,
    purchase_order_item_id BIGINT NOT NULL REFERENCES retail_purchase_order_items(id),
    product_id BIGINT NOT NULL REFERENCES products(id),
    quantity INTEGER NOT NULL,
    credit_amount NUMERIC(12,2) NOT NULL,
    CONSTRAINT chk_retail_supplier_return_item_quantity CHECK (quantity > 0),
    CONSTRAINT chk_retail_supplier_return_item_credit CHECK (credit_amount >= 0)
);

CREATE INDEX IF NOT EXISTS idx_retail_supplier_return_items_order_item
    ON retail_supplier_return_items (purchase_order_item_id);

CREATE TABLE IF NOT EXISTS retail_supplier_ledger_entries (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    supplier_id BIGINT NOT NULL REFERENCES retail_suppliers(id),
    entry_type VARCHAR(24) NOT NULL,
    transaction_date DATE NOT NULL,
    balance_delta NUMERIC(12,2) NOT NULL,
    description VARCHAR(500) NOT NULL,
    source_type VARCHAR(32) NOT NULL,
    source_id BIGINT NOT NULL,
    created_by BIGINT REFERENCES users(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_retail_supplier_ledger_entry_type
        CHECK (entry_type IN ('OPENING_BALANCE', 'SUPPLIER_BILL', 'PAYMENT', 'SUPPLIER_RETURN')),
    CONSTRAINT chk_retail_supplier_ledger_source_type
        CHECK (source_type IN ('SUPPLIER', 'PURCHASE_ORDER', 'PAYMENT', 'SUPPLIER_RETURN')),
    CONSTRAINT uk_retail_supplier_ledger_source
        UNIQUE (tenant_id, supplier_id, source_type, source_id)
);

ALTER TABLE retail_suppliers ALTER COLUMN active SET DEFAULT TRUE;
ALTER TABLE retail_suppliers ALTER COLUMN created_at SET DEFAULT NOW();
ALTER TABLE retail_purchase_orders ALTER COLUMN status SET DEFAULT 'ORDERED';
ALTER TABLE retail_purchase_orders ALTER COLUMN created_at SET DEFAULT NOW();
ALTER TABLE retail_purchase_orders ALTER COLUMN updated_at SET DEFAULT NOW();
ALTER TABLE retail_purchase_order_items ALTER COLUMN received_quantity SET DEFAULT 0;
ALTER TABLE retail_purchase_order_items ALTER COLUMN received_inventory_quantity SET DEFAULT 0;
ALTER TABLE retail_purchase_order_items ALTER COLUMN returned_inventory_quantity SET DEFAULT 0;
ALTER TABLE retail_purchase_order_items ALTER COLUMN ordered_unit SET DEFAULT 'unit';
ALTER TABLE retail_purchase_order_items ALTER COLUMN inventory_unit SET DEFAULT 'unit';
ALTER TABLE retail_purchase_order_items ALTER COLUMN units_per_order_unit SET DEFAULT 1;
ALTER TABLE retail_purchase_order_items ALTER COLUMN tax_rate SET DEFAULT 0;
ALTER TABLE retail_purchase_receipts ALTER COLUMN received_at SET DEFAULT NOW();
ALTER TABLE retail_supplier_payments ALTER COLUMN paid_at SET DEFAULT NOW();
ALTER TABLE retail_supplier_returns ALTER COLUMN created_at SET DEFAULT NOW();
ALTER TABLE retail_supplier_ledger_entries ALTER COLUMN created_at SET DEFAULT NOW();

DO $$
DECLARE
    constraint_spec RECORD;
BEGIN
    FOR constraint_spec IN
        SELECT * FROM (VALUES
            ('retail_purchase_orders', 'chk_retail_purchase_order_status',
             'CHECK (status IN (''ORDERED'', ''PARTIALLY_RECEIVED'', ''RECEIVED'', ''CANCELLED''))'),
            ('retail_purchase_orders', 'chk_retail_purchase_order_invoice_amount',
             'CHECK (invoice_amount IS NULL OR invoice_amount > 0)'),
            ('retail_purchase_orders', 'uk_retail_purchase_order_number',
             'UNIQUE (tenant_id, purchase_order_number)'),
            ('retail_purchase_orders', 'uk_retail_purchase_order_supplier_invoice',
             'UNIQUE (tenant_id, supplier_id, supplier_invoice_number)'),
            ('retail_purchase_order_items', 'chk_retail_purchase_item_quantities',
             'CHECK (ordered_quantity > 0 AND received_quantity >= 0 AND received_quantity <= ordered_quantity '
                 'AND received_inventory_quantity >= 0 AND received_inventory_quantity = '
                 'received_quantity::BIGINT * units_per_order_unit AND returned_inventory_quantity >= 0 '
                 'AND returned_inventory_quantity <= received_inventory_quantity)'),
            ('retail_purchase_order_items', 'chk_retail_purchase_item_unit_factor',
             'CHECK (units_per_order_unit BETWEEN 1 AND 1000000)'),
            ('retail_purchase_order_items', 'chk_retail_purchase_item_unit_names',
             'CHECK (length(trim(ordered_unit)) BETWEEN 1 AND 32 '
                 'AND length(trim(inventory_unit)) BETWEEN 1 AND 32)'),
            ('retail_purchase_order_items', 'chk_retail_purchase_item_same_unit_factor',
             'CHECK (lower(trim(ordered_unit)) <> lower(trim(inventory_unit)) '
                 'OR units_per_order_unit = 1)'),
            ('retail_purchase_order_items', 'chk_retail_purchase_item_cost',
             'CHECK (unit_cost >= 0)'),
            ('retail_purchase_order_items', 'chk_retail_purchase_item_tax',
             'CHECK (tax_rate >= 0 AND tax_rate <= 100)'),
            ('retail_purchase_receipts', 'uk_retail_grn_number',
             'UNIQUE (tenant_id, grn_number)'),
            ('retail_purchase_receipts', 'uk_retail_grn_idempotency',
             'UNIQUE (tenant_id, idempotency_key)'),
            ('retail_purchase_receipt_items', 'chk_retail_receipt_item_quantities',
             'CHECK (quantity > 0 AND inventory_quantity > 0)'),
            ('retail_supplier_payments', 'chk_retail_supplier_payment_amount',
             'CHECK (amount > 0)'),
            ('retail_supplier_payments', 'uk_retail_supplier_payment_idempotency',
             'UNIQUE (tenant_id, idempotency_key)'),
            ('retail_supplier_returns', 'uk_retail_supplier_return_credit',
             'UNIQUE (tenant_id, credit_note_number)'),
            ('retail_supplier_returns', 'uk_retail_supplier_return_idempotency',
             'UNIQUE (tenant_id, idempotency_key)'),
            ('retail_supplier_return_items', 'chk_retail_supplier_return_item_quantity',
             'CHECK (quantity > 0)'),
            ('retail_supplier_return_items', 'chk_retail_supplier_return_item_credit',
             'CHECK (credit_amount >= 0)'),
            ('retail_supplier_ledger_entries', 'chk_retail_supplier_ledger_entry_type',
             'CHECK (entry_type IN (''OPENING_BALANCE'', ''SUPPLIER_BILL'', ''PAYMENT'', ''SUPPLIER_RETURN''))'),
            ('retail_supplier_ledger_entries', 'chk_retail_supplier_ledger_source_type',
             'CHECK (source_type IN (''SUPPLIER'', ''PURCHASE_ORDER'', ''PAYMENT'', ''SUPPLIER_RETURN''))'),
            ('retail_supplier_ledger_entries', 'uk_retail_supplier_ledger_source',
             'UNIQUE (tenant_id, supplier_id, source_type, source_id)')
        ) AS requested(table_name, constraint_name, definition)
    LOOP
        IF NOT EXISTS (
            SELECT 1
            FROM pg_constraint
            WHERE conrelid = to_regclass(format('%I.%I', current_schema(), constraint_spec.table_name))
              AND conname = constraint_spec.constraint_name
        ) THEN
            EXECUTE format('ALTER TABLE %I.%I ADD CONSTRAINT %I %s',
                current_schema(), constraint_spec.table_name,
                constraint_spec.constraint_name, constraint_spec.definition);
        END IF;
    END LOOP;
END $$;

CREATE INDEX IF NOT EXISTS idx_retail_supplier_ledger_history
    ON retail_supplier_ledger_entries (tenant_id, supplier_id, transaction_date, id);
