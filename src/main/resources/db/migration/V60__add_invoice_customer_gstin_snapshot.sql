ALTER TABLE invoices
    ADD COLUMN IF NOT EXISTS customer_gstin VARCHAR(15);
