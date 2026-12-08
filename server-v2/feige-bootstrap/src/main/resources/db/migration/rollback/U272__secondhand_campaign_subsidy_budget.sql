-- Budget projections, reservations and entries are financial facts; do not erase them during rollback.
ALTER TABLE secondhand_campaign_subsidy_entry
    ADD CONSTRAINT chk_campaign_subsidy_entry_empty CHECK (tenant_id = 0) ENFORCED;
ALTER TABLE secondhand_campaign_subsidy_reservation
    ADD CONSTRAINT chk_campaign_subsidy_reservation_empty CHECK (tenant_id = 0) ENFORCED;
ALTER TABLE secondhand_campaign_subsidy_buyer_usage
    ADD CONSTRAINT chk_campaign_subsidy_buyer_usage_empty CHECK (tenant_id = 0) ENFORCED;
ALTER TABLE secondhand_campaign_subsidy_budget
    ADD CONSTRAINT chk_campaign_subsidy_budget_empty CHECK (tenant_id = 0) ENFORCED;

DROP TABLE IF EXISTS secondhand_campaign_subsidy_entry;
DROP TABLE IF EXISTS secondhand_campaign_subsidy_reservation;
DROP TABLE IF EXISTS secondhand_campaign_subsidy_buyer_usage;
DROP TABLE IF EXISTS secondhand_campaign_subsidy_budget;
DELETE FROM schema_catalog WHERE created_by_migration = 'V272__secondhand_campaign_subsidy_budget.sql';
