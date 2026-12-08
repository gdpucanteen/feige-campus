CREATE TABLE secondhand_meetup_policy (
    tenant_id     BIGINT       NOT NULL,
    version       BIGINT       NOT NULL,
    enabled       BOOLEAN      NOT NULL,
    time_zone     VARCHAR(64)  NOT NULL,
    places_json   JSON         NOT NULL,
    updated_by    BINARY(16)   NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (tenant_id),
    CONSTRAINT ck_sh_meetup_policy_version CHECK (version > 0)
) ENGINE = InnoDB COMMENT = '学校公共面交地点和开放时段';

CREATE TABLE secondhand_order_meetup (
    tenant_id      BIGINT          NOT NULL,
    order_id       BINARY(16)      NOT NULL,
    place_code     VARCHAR(32)     NOT NULL,
    campus         VARCHAR(36)     NOT NULL,
    place_name     VARCHAR(64)     NOT NULL,
    location_text  VARCHAR(120)    NOT NULL,
    time_zone      VARCHAR(64)     NOT NULL,
    meeting_at     DATETIME(6)     NOT NULL,
    policy_version BIGINT          NOT NULL,
    PRIMARY KEY (tenant_id, order_id),
    CONSTRAINT fk_sh_meetup_order FOREIGN KEY (tenant_id, order_id) REFERENCES secondhand_order (tenant_id, id),
    CONSTRAINT ck_sh_meetup_order_policy CHECK (policy_version > 0)
) ENGINE = InnoDB COMMENT = '下单时选择的公共面交地点及时段';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_meetup_policy', 'TENANT_OWNED', 'tenant_id', NULL, 0, 'updated_by', NULL, NULL,
     'commerce', 'V261__secondhand_public_meeting.sql'),
    ('secondhand_order_meetup', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL, NULL, NULL,
     'commerce', 'V261__secondhand_public_meeting.sql');
