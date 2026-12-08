CREATE TABLE agreement_action_policy (
    action_key    VARCHAR(64) NOT NULL,
    edit_revision BIGINT      NOT NULL,
    updated_by    VARCHAR(64) NULL,
    updated_at    DATETIME(6) NULL,
    PRIMARY KEY (action_key),
    CONSTRAINT ck_agreement_action_policy_revision CHECK (edit_revision >= 0)
) ENGINE = InnoDB COMMENT = '业务动作适用规则配置及并发修订号';

CREATE TABLE agreement_action_policy_clause (
    action_key                 VARCHAR(64)  NOT NULL,
    doc_key                    VARCHAR(64)  NOT NULL,
    explicit_consent_required  TINYINT(1)   NOT NULL,
    sort_order                 SMALLINT     NOT NULL,
    PRIMARY KEY (action_key, doc_key),
    KEY idx_agreement_action_clause_order (action_key, sort_order),
    CONSTRAINT fk_agreement_action_clause_policy FOREIGN KEY (action_key)
        REFERENCES agreement_action_policy (action_key),
    CONSTRAINT fk_agreement_action_clause_document FOREIGN KEY (doc_key)
        REFERENCES agreement_document (doc_key),
    CONSTRAINT ck_agreement_action_clause_consent CHECK (explicit_consent_required IN (0, 1)),
    CONSTRAINT ck_agreement_action_clause_sort CHECK (sort_order >= 0)
) ENGINE = InnoDB COMMENT = '适用规则及是否要求用户在对应业务动作明确同意';

INSERT INTO agreement_action_policy (action_key, edit_revision, updated_by, updated_at)
VALUES ('SECONDHAND_ORDER_CREATE', 1, 'system:migration', UTC_TIMESTAMP(6));

INSERT INTO agreement_action_policy_clause (action_key, doc_key, explicit_consent_required, sort_order)
VALUES ('SECONDHAND_ORDER_CREATE', 'TRADING_RULES', 0, 0);

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('agreement_action_policy', 'GLOBAL', NULL, NULL, 0, NULL, NULL,
     '平台管理员维护的业务动作适用规则策略', 'platform', 'V239__agreement_action_policy.sql'),
    ('agreement_action_policy_clause', 'GLOBAL', NULL, NULL, 0, NULL, NULL,
     '平台管理员维护的业务动作适用规则条目', 'platform', 'V239__agreement_action_policy.sql');
