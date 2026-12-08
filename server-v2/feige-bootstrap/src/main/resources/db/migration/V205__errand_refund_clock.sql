CREATE TABLE errand_refund_clock (
    business_event_id VARCHAR(160) NOT NULL,
    tenant_id BIGINT NOT NULL,
    order_id BINARY(16) NOT NULL,
    requested_at DATETIME(6) NULL,
    first_rejected_at DATETIME(6) NULL,
    observed_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, order_id, business_event_id)
) ENGINE=InnoDB COMMENT='Exact ticket recovery timestamps independent of the settlement queue';

-- Only the currently pending ticket is relevant. A missing command has no verified request time.
INSERT INTO errand_refund_clock
    (tenant_id, order_id, business_event_id, requested_at, first_rejected_at, observed_at)
SELECT o.tenant_id, o.id, CONCAT(BIN_TO_UUID(o.id), ':ESCROW_REFUND:', BIN_TO_UUID(o.pending_refund_ticket)),
       c.requested_at, c.first_rejected_at, UTC_TIMESTAMP(6)
FROM errand_order o LEFT JOIN commerce_settlement_command c
    ON c.tenant_id=o.tenant_id AND c.aggregate_id=o.id AND c.kind='ESCROW_REFUND'
    AND c.business_event_id=CONCAT(BIN_TO_UUID(o.id), ':ESCROW_REFUND:', BIN_TO_UUID(o.pending_refund_ticket))
WHERE o.pending_refund_ticket IS NOT NULL AND o.payment_state='REFUND_REQUESTED';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES ('errand_refund_clock', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'commerce', 'V205__errand_refund_clock.sql');
