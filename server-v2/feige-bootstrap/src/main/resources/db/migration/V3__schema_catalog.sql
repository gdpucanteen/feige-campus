-- =====================================================================================
-- V2 Schema Catalog（主执行文档 附录A §5.1 / 附录B Task 3）
--
-- 租户归属不再靠"静态表名黑名单"推断：每张表必须在 schema_catalog 显式登记分类，
-- scripts/v2/check-schema-catalog.mjs 会解析全部迁移 SQL，逐条校验：
--   1) 每张表恰好登记一次；
--   2) TENANT_OWNED 必须有 tenant_id NOT NULL；
--   3) GLOBAL / USER_OWNED 的 tenant_id 只允许"可空 + 写明原因"，用于审计归属而非安全收窄；
--   4) append_only 表不得出现 deleted_at/updated_at；
--   5) 任何 *_ciphertext 列必须出现在 pii_columns 登记里；
--   6) 账务事实表不得出现在可删除清单中。
-- =====================================================================================

CREATE TABLE schema_catalog (
    table_name        VARCHAR(64)  NOT NULL,
    classification    VARCHAR(32)  NOT NULL COMMENT 'TENANT_OWNED/USER_OWNED/GLOBAL/CROSS_TENANT_READ_MODEL',
    tenant_column     VARCHAR(64)  NULL COMMENT '实际承载租户收窄的列名，TENANT_OWNED 必填',
    owner_column      VARCHAR(64)  NULL COMMENT 'USER_OWNED 的归属列',
    append_only       TINYINT(1)   NOT NULL DEFAULT 0,
    pii_columns       VARCHAR(512) NULL COMMENT '逗号分隔；含 PII 的列必须登记，脱敏门禁据此检查日志与响应',
    retention_days    INT          NULL COMMENT 'NULL 表示永久；审计与账务事实必须永久或按合规期限',
    tenant_nullable_reason VARCHAR(512) NULL COMMENT 'GLOBAL/USER_OWNED 出现可空 tenant_id 时必须说明用途',
    owner_team        VARCHAR(32)  NOT NULL,
    created_by_migration VARCHAR(64) NOT NULL,
    PRIMARY KEY (table_name)
) ENGINE = InnoDB COMMENT 'GLOBAL：schema 元数据自身不参与租户收窄';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
-- ---- V1 身份 / 内容 / 交易 ----
('school',                        'GLOBAL',        NULL,          NULL,             0, NULL,                                          NULL, NULL, 'identity', 'V1__v2_baseline.sql'),
('account',                       'USER_OWNED',    NULL,          'id',             0, 'phone_ciphertext,phone_hmac_index',           NULL, 'home_school_id 只表达归属，不参与查询收窄', 'identity', 'V1__v2_baseline.sql'),
('credential',                    'USER_OWNED',    NULL,          'account_id',     0, 'digest',                                    NULL, NULL, 'identity', 'V1__v2_baseline.sql'),
('tenant_membership',             'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          NULL, NULL, 'identity', 'V1__v2_baseline.sql'),
('device_session',                'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          400,  NULL, 'identity', 'V1__v2_baseline.sql'),
('student_verification',          'TENANT_OWNED',  'tenant_id',   NULL,             0, 'student_number_digest,student_number_hmac,evidence_object_key', 2555, NULL, 'identity', 'V1__v2_baseline.sql'),
('access_policy_change',          'TENANT_OWNED',  'tenant_id',   NULL,             1, NULL,                                          2555, NULL, 'identity', 'V1__v2_baseline.sql'),
('content',                       'TENANT_OWNED',  'tenant_id',   NULL,             0, 'body_ciphertext',                             NULL, NULL, 'content',  'V1__v2_baseline.sql'),
('content_media',                 'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          NULL, NULL, 'content',  'V1__v2_baseline.sql'),
('media_object',                  'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          NULL, NULL, 'platform', 'V1__v2_baseline.sql'),
('content_comment',               'TENANT_OWNED',  'tenant_id',   NULL,             0, 'body_ciphertext,mention_ciphertext',           NULL, NULL, 'social',   'V1__v2_baseline.sql'),
('content_reaction',              'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          NULL, NULL, 'social',   'V1__v2_baseline.sql'),
('favorite_folder',               'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          NULL, NULL, 'social',   'V1__v2_baseline.sql'),
('favorite_item',                 'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          NULL, NULL, 'social',   'V1__v2_baseline.sql'),
('content_report',                'TENANT_OWNED',  'tenant_id',   NULL,             0, 'detail',                                      2555, NULL, 'platform', 'V1__v2_baseline.sql'),
('conversation',                  'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          NULL, NULL, 'social',   'V1__v2_baseline.sql'),
('direct_message',                'TENANT_OWNED',  'tenant_id',   NULL,             0, 'body_ciphertext',                             365,  NULL, 'social',   'V1__v2_baseline.sql'),
('follow_fact',                   'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          NULL, NULL, 'social',   'V1__v2_baseline.sql'),
('notification',                  'TENANT_OWNED',  'tenant_id',   NULL,             0, 'title_ciphertext,body_ciphertext',            180,  NULL, 'platform', 'V1__v2_baseline.sql'),
('user_profile_privacy',          'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          NULL, NULL, 'identity', 'V1__v2_baseline.sql'),
('secondhand_listing',            'TENANT_OWNED',  'tenant_id',   NULL,             0, 'description_ciphertext',                      NULL, NULL, 'commerce', 'V1__v2_baseline.sql'),
('secondhand_order',              'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          2555, NULL, 'commerce', 'V1__v2_baseline.sql'),
('secondhand_settlement_fact',    'TENANT_OWNED',  'tenant_id',   NULL,             1, NULL,                                          2555, NULL, 'commerce', 'V1__v2_baseline.sql'),
('arbitration_case',              'TENANT_OWNED',  'tenant_id',   NULL,             0, 'evidence_json_ciphertext',                    2555, NULL, 'commerce', 'V1__v2_baseline.sql'),
('errand_order',                  'TENANT_OWNED',  'tenant_id',   NULL,             0, 'pickup_code',                                 2555, NULL, 'commerce', 'V1__v2_baseline.sql'),
('errand_rider_profile',          'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          NULL, NULL, 'commerce', 'V1__v2_baseline.sql'),
('errand_settlement_fact',        'TENANT_OWNED',  'tenant_id',   NULL,             1, NULL,                                          2555, NULL, 'commerce', 'V1__v2_baseline.sql'),
('logistics_event',               'TENANT_OWNED',  'tenant_id',   NULL,             1, 'tracking_no_ciphertext',                      730,  NULL, 'commerce', 'V1__v2_baseline.sql'),
-- ---- V2 账务 / 审计 ----
('ledger_account',                'GLOBAL',        NULL,          'owner_id',       0, NULL,                                          NULL, '平台担保池/收入户无学校归属，tenant_id 只做审计归属', 'money', 'V2__v2_money_and_audit.sql'),
('money_ledger_entry',            'GLOBAL',        NULL,          NULL,             1, NULL,                                          NULL, '分录跟随账户，平台级分录无租户；tenant_id 只做审计归属', 'money', 'V2__v2_money_and_audit.sql'),
('wallet_account',                'TENANT_OWNED',  'tenant_id',   'account_id',     0, NULL,                                          NULL, NULL, 'money', 'V2__v2_money_and_audit.sql'),
('payment_order',                 'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          2555, NULL, 'money', 'V2__v2_money_and_audit.sql'),
('refund_order',                  'TENANT_OWNED',  'tenant_id',   NULL,             0, 'reason',                                      2555, NULL, 'money', 'V2__v2_money_and_audit.sql'),
('settlement_record',             'GLOBAL',        NULL,          NULL,             0, NULL,                                          2555, '结算记录跨账户/跨校，tenant_id 只做审计归属', 'money', 'V2__v2_money_and_audit.sql'),
('compensation_case',             'GLOBAL',        NULL,          NULL,             0, 'detail_ciphertext',                           2555, '补偿工单可为平台级账户差异', 'money', 'V2__v2_money_and_audit.sql'),
('channel_statement_row',         'GLOBAL',        NULL,          NULL,             0, 'out_trade_no,channel_txn_id',                 2555, NULL, 'money', 'V2__v2_money_and_audit.sql'),
('reconciliation_run',            'GLOBAL',        NULL,          NULL,             1, NULL,                                          2555, NULL, 'money', 'V2__v2_money_and_audit.sql'),
('vip_subscription',              'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          NULL, NULL, 'money', 'V2__v2_money_and_audit.sql'),
('entitlement_grant',             'TENANT_OWNED',  'tenant_id',   NULL,             0, NULL,                                          730,  NULL, 'money', 'V2__v2_money_and_audit.sql'),
('operation_audit',               'GLOBAL',        NULL,          NULL,             1, 'before_summary_ciphertext,after_summary_ciphertext', 2555, '平台级操作无租户；tenant_id 只做审计归属', 'platform', 'V2__v2_money_and_audit.sql'),
('security_event',                'GLOBAL',        NULL,          NULL,             1, 'detail_ciphertext',                           730,  '跨租户安全事件（如伪造 schoolId）必须能落库', 'platform', 'V2__v2_money_and_audit.sql'),
('idempotency_record',            'GLOBAL',        NULL,          NULL,             0, 'response_snapshot_ciphertext',                400,  NULL, 'platform', 'V2__v2_money_and_audit.sql'),
('rate_limit_bucket',             'GLOBAL',        NULL,          NULL,             0, NULL,                                          90,   '限流按 principal 计数，tenant 仅用于分档', 'platform', 'V2__v2_money_and_audit.sql');
