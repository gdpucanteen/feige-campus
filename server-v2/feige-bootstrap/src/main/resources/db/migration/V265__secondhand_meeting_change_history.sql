CREATE TABLE secondhand_order_meetup_negotiation (
    tenant_id           BIGINT          NOT NULL,
    order_id            BINARY(16)      NOT NULL,
    version             BIGINT          NOT NULL,
    event_id            BINARY(16)      NOT NULL,
    actor_id            BINARY(16)      NOT NULL,
    action              VARCHAR(16)     NOT NULL,
    status              VARCHAR(16)     NOT NULL,
    intent_ciphertext   VARBINARY(4096) NULL,
    event_at            DATETIME(6)     NOT NULL,
    PRIMARY KEY (tenant_id, order_id, version),
    UNIQUE KEY uk_secondhand_meetup_negotiation_event (tenant_id, event_id),
    CONSTRAINT fk_secondhand_meetup_negotiation_order FOREIGN KEY (tenant_id, order_id)
        REFERENCES secondhand_order (tenant_id, id),
    CONSTRAINT ck_secondhand_meetup_negotiation_version CHECK (version > 0),
    CONSTRAINT ck_secondhand_meetup_negotiation_action CHECK (action IN ('BASELINE', 'PROPOSE', 'ACCEPT', 'REJECT')),
    CONSTRAINT ck_secondhand_meetup_negotiation_status CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED')),
    CONSTRAINT ck_secondhand_meetup_negotiation_intent CHECK (
        (action IN ('BASELINE', 'PROPOSE') AND intent_ciphertext IS NOT NULL)
        OR (action IN ('ACCEPT', 'REJECT') AND intent_ciphertext IS NULL)
    )
) ENGINE = InnoDB COMMENT = '面交预约双方协商记录。地点与私人信息字段级加密，按订单追加';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES ('secondhand_order_meetup_negotiation', 'TENANT_OWNED', 'tenant_id', NULL, 1,
        'intent_ciphertext', NULL, NULL, 'commerce', 'V265__secondhand_meeting_change_history.sql');

ALTER TABLE secondhand_order_meetup ADD COLUMN meeting_revision BIGINT NOT NULL DEFAULT 1;
