ALTER TABLE products
    ADD COLUMN inventory_unit VARCHAR(32) NOT NULL DEFAULT 'unit',
    ADD COLUMN purchase_unit VARCHAR(32) NOT NULL DEFAULT 'unit',
    ADD COLUMN units_per_purchase_unit INTEGER NOT NULL DEFAULT 1,
    ADD CONSTRAINT chk_products_units_per_purchase_unit
        CHECK (units_per_purchase_unit BETWEEN 1 AND 1000000),
    ADD CONSTRAINT chk_products_inventory_unit
        CHECK (length(trim(inventory_unit)) BETWEEN 1 AND 32),
    ADD CONSTRAINT chk_products_purchase_unit
        CHECK (length(trim(purchase_unit)) BETWEEN 1 AND 32),
    ADD CONSTRAINT chk_products_same_unit_ratio
        CHECK (lower(trim(inventory_unit)) <> lower(trim(purchase_unit))
            OR units_per_purchase_unit = 1);

ALTER TABLE pharmacy_purchase_order_items
    ADD COLUMN ordered_unit VARCHAR(32) NOT NULL DEFAULT 'unit',
    ADD COLUMN inventory_unit VARCHAR(32) NOT NULL DEFAULT 'unit',
    ADD COLUMN units_per_order_unit INTEGER NOT NULL DEFAULT 1,
    ADD COLUMN received_inventory_quantity INTEGER NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_pharmacy_purchase_item_units_per_order_unit
        CHECK (units_per_order_unit BETWEEN 1 AND 1000000),
    ADD CONSTRAINT chk_pharmacy_purchase_item_ordered_unit
        CHECK (length(trim(ordered_unit)) BETWEEN 1 AND 32),
    ADD CONSTRAINT chk_pharmacy_purchase_item_inventory_unit
        CHECK (length(trim(inventory_unit)) BETWEEN 1 AND 32);

UPDATE pharmacy_purchase_order_items
SET received_inventory_quantity = received_quantity;

ALTER TABLE pharmacy_purchase_order_items
    DROP CONSTRAINT chk_pharmacy_purchase_item_quantities,
    ADD CONSTRAINT chk_pharmacy_purchase_item_quantities
        CHECK (ordered_quantity > 0 AND received_quantity >= 0
            AND received_quantity <= ordered_quantity
            AND returned_quantity >= 0
            AND returned_quantity <= received_inventory_quantity
            AND received_inventory_quantity >= 0);

ALTER TABLE pharmacy_purchase_receipt_items
    ADD COLUMN inventory_quantity INTEGER NOT NULL DEFAULT 0;

UPDATE pharmacy_purchase_receipt_items
SET inventory_quantity = quantity;

ALTER TABLE pharmacy_purchase_receipt_items
    ADD CONSTRAINT chk_pharmacy_purchase_receipt_inventory_quantity
        CHECK (inventory_quantity > 0);

ALTER TABLE invoice_items
    ADD COLUMN quantity_unit VARCHAR(32) NOT NULL DEFAULT 'unit';

ALTER TABLE non_gst_invoice_items
    ADD COLUMN quantity_unit VARCHAR(32) NOT NULL DEFAULT 'unit';
