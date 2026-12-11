CREATE TABLE IF NOT EXISTS promotion_offers (
    id BIGSERIAL PRIMARY KEY,
    tenant_id INTEGER NOT NULL REFERENCES tenants(id),
    product_id BIGINT REFERENCES products(id) ON DELETE SET NULL,
    product_name VARCHAR(255) NOT NULL,
    offer_name VARCHAR(128) NOT NULL,
    code VARCHAR(32) NOT NULL,
    normalized_code VARCHAR(32) NOT NULL,
    discount_type VARCHAR(16) NOT NULL CHECK (discount_type IN ('PERCENTAGE', 'FIXED_AMOUNT')),
    discount_value NUMERIC(12, 2) NOT NULL CHECK (discount_value > 0),
    original_price NUMERIC(12, 2) NOT NULL CHECK (original_price > 0),
    starts_on DATE NOT NULL,
    ends_on DATE NOT NULL,
    max_redemptions INTEGER CHECK (max_redemptions IS NULL OR max_redemptions > 0),
    redemption_count INTEGER NOT NULL DEFAULT 0 CHECK (redemption_count >= 0),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_by BIGINT REFERENCES users(id),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_promotion_offers_tenant_code UNIQUE (tenant_id, normalized_code),
    CONSTRAINT ck_promotion_offers_dates CHECK (ends_on >= starts_on)
);

CREATE INDEX IF NOT EXISTS idx_promotion_offers_tenant_created
    ON promotion_offers (tenant_id, created_at DESC);

ALTER TABLE invoices
    ADD COLUMN IF NOT EXISTS promo_offer_id BIGINT REFERENCES promotion_offers(id),
    ADD COLUMN IF NOT EXISTS promo_code VARCHAR(32),
    ADD COLUMN IF NOT EXISTS promo_discount_amount NUMERIC(12, 2) NOT NULL DEFAULT 0;

ALTER TABLE non_gst_invoices
    ADD COLUMN IF NOT EXISTS promo_offer_id BIGINT REFERENCES promotion_offers(id),
    ADD COLUMN IF NOT EXISTS promo_code VARCHAR(32),
    ADD COLUMN IF NOT EXISTS promo_discount_amount NUMERIC(12, 2) NOT NULL DEFAULT 0;
