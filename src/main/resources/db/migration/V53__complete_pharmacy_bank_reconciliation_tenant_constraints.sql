DO $migration$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint constraint_row
        WHERE constraint_row.conrelid = 'pharmacy_bank_statements'::regclass
          AND constraint_row.contype IN ('u', 'p')
          AND ARRAY(
              SELECT attribute_row.attname::text
              FROM unnest(constraint_row.conkey) WITH ORDINALITY AS key_column(attnum, ord)
              JOIN pg_attribute attribute_row
                ON attribute_row.attrelid = constraint_row.conrelid
               AND attribute_row.attnum = key_column.attnum
              ORDER BY key_column.ord
          ) = ARRAY['tenant_id', 'id']::text[]
    ) THEN
        ALTER TABLE pharmacy_bank_statements
            ADD CONSTRAINT uk_pharmacy_bank_statement_tenant_id UNIQUE (tenant_id, id);
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint constraint_row
        WHERE constraint_row.conrelid = 'pharmacy_supplier_payments'::regclass
          AND constraint_row.contype IN ('u', 'p')
          AND ARRAY(
              SELECT attribute_row.attname::text
              FROM unnest(constraint_row.conkey) WITH ORDINALITY AS key_column(attnum, ord)
              JOIN pg_attribute attribute_row
                ON attribute_row.attrelid = constraint_row.conrelid
               AND attribute_row.attnum = key_column.attnum
              ORDER BY key_column.ord
          ) = ARRAY['tenant_id', 'id']::text[]
    ) THEN
        ALTER TABLE pharmacy_supplier_payments
            ADD CONSTRAINT uk_pharmacy_supplier_payment_tenant_id UNIQUE (tenant_id, id);
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint constraint_row
        WHERE constraint_row.conrelid = 'pharmacy_bank_statement_lines'::regclass
          AND constraint_row.contype = 'f'
          AND constraint_row.confrelid = 'pharmacy_bank_statements'::regclass
          AND ARRAY(
              SELECT attribute_row.attname::text
              FROM unnest(constraint_row.conkey) WITH ORDINALITY AS key_column(attnum, ord)
              JOIN pg_attribute attribute_row
                ON attribute_row.attrelid = constraint_row.conrelid
               AND attribute_row.attnum = key_column.attnum
              ORDER BY key_column.ord
          ) = ARRAY['tenant_id', 'statement_id']::text[]
          AND ARRAY(
              SELECT attribute_row.attname::text
              FROM unnest(constraint_row.confkey) WITH ORDINALITY AS key_column(attnum, ord)
              JOIN pg_attribute attribute_row
                ON attribute_row.attrelid = constraint_row.confrelid
               AND attribute_row.attnum = key_column.attnum
              ORDER BY key_column.ord
          ) = ARRAY['tenant_id', 'id']::text[]
    ) THEN
        ALTER TABLE pharmacy_bank_statement_lines
            ADD CONSTRAINT fk_pharmacy_bank_statement_line_statement
            FOREIGN KEY (tenant_id, statement_id)
            REFERENCES pharmacy_bank_statements (tenant_id, id) ON DELETE CASCADE;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint constraint_row
        WHERE constraint_row.conrelid = 'pharmacy_bank_statement_lines'::regclass
          AND constraint_row.contype = 'f'
          AND constraint_row.confrelid = 'pharmacy_supplier_payments'::regclass
          AND ARRAY(
              SELECT attribute_row.attname::text
              FROM unnest(constraint_row.conkey) WITH ORDINALITY AS key_column(attnum, ord)
              JOIN pg_attribute attribute_row
                ON attribute_row.attrelid = constraint_row.conrelid
               AND attribute_row.attnum = key_column.attnum
              ORDER BY key_column.ord
          ) = ARRAY['tenant_id', 'supplier_payment_id']::text[]
          AND ARRAY(
              SELECT attribute_row.attname::text
              FROM unnest(constraint_row.confkey) WITH ORDINALITY AS key_column(attnum, ord)
              JOIN pg_attribute attribute_row
                ON attribute_row.attrelid = constraint_row.confrelid
               AND attribute_row.attnum = key_column.attnum
              ORDER BY key_column.ord
          ) = ARRAY['tenant_id', 'id']::text[]
    ) THEN
        ALTER TABLE pharmacy_bank_statement_lines
            ADD CONSTRAINT fk_pharmacy_bank_statement_line_payment
            FOREIGN KEY (tenant_id, supplier_payment_id)
            REFERENCES pharmacy_supplier_payments (tenant_id, id);
    END IF;
END
$migration$;
