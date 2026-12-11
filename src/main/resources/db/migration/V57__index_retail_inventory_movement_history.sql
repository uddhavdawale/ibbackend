CREATE INDEX IF NOT EXISTS idx_inventory_movements_tenant_created_id
    ON inventory_movements (tenant_id, created_at DESC, id DESC);
