ALTER TABLE tenants
    ADD COLUMN retail_business_category VARCHAR(24);

UPDATE tenants
SET retail_business_category = 'GENERAL'
WHERE store_type = 'RETAIL';

ALTER TABLE tenants
    ADD CONSTRAINT chk_tenants_retail_business_category
    CHECK (retail_business_category IS NULL OR retail_business_category IN
        ('GENERAL', 'CLOTHING', 'ELECTRONICS', 'FURNITURE'));
