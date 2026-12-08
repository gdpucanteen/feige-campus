ALTER TABLE secondhand_restock_subscription
    ADD CONSTRAINT chk_sh_restock_undo CHECK (tenant_id < 0) ENFORCED;
DROP TABLE IF EXISTS secondhand_restock_subscription;
DELETE FROM schema_catalog WHERE table_name = 'secondhand_restock_subscription';
