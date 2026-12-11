ALTER TABLE customer_profiles
    ADD COLUMN IF NOT EXISTS date_of_birth DATE;

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS date_of_birth DATE;
