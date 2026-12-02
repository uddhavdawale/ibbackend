ALTER TABLE inventory_movements
    DROP CONSTRAINT IF EXISTS inventory_movements_movement_type_check;

ALTER TABLE inventory_movements
    ADD CONSTRAINT inventory_movements_movement_type_check
        CHECK (movement_type IN (
            'SALE',
            'SALE_CANCEL',
            'ADJUSTMENT',
            'WRITE_OFF',
            'UPLOAD',
            'RETURN',
            'EXCHANGE',
            'RECEIPT'
        ));
