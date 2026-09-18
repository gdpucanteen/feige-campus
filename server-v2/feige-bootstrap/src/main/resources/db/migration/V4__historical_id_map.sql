-- =====================================================================================
-- V4 一次性历史数据映射与导入簿记（主执行文档 附录B Task 3 / Task 14）
--
-- historical_id_map 只服务于 ETL 审计与争议追溯：V2 在线业务不得查询该表，也不得因
-- 历史 ID 形态产生运行期分支。校验差异一律落 import_variance，不允许人工修改中间结果。
-- =====================================================================================

CREATE TABLE import_batch (
    id                    BINARY(16)     NOT NULL,
    source_system         VARCHAR(32)    NOT NULL COMMENT '固定 v1_legacy；未来归档源必须新增取值',
    snapshot_checksum     CHAR(64)       NOT NULL COMMENT '源快照文件级 SHA-256',
    binlog_position       VARCHAR(128)   NULL COMMENT '冻结写入时的 GTID/binlog 位点',
    frozen_at             DATETIME(6)    NULL,
    state                 VARCHAR(24)    NOT NULL COMMENT 'PRECHECK/RUNNING/VERIFYING/SUCCEEDED/FAILED/ROLLED_BACK',
    operator_id           BINARY(16)     NOT NULL,
    started_at            DATETIME(6)    NOT NULL,
    finished_at           DATETIME(6)    NULL,
    notes                 VARCHAR(1024)  NULL,
    PRIMARY KEY (id),
    KEY idx_import_batch_state (state, started_at)
) ENGINE = InnoDB COMMENT 'GLOBAL：导入批次只追加，失败批次不得覆盖重跑，必须新开批次';

CREATE TABLE historical_id_map (
    source_system         VARCHAR(32)    NOT NULL,
    source_type           VARCHAR(48)    NOT NULL COMMENT 'user/content/order/pay_record/...',
    source_id             VARCHAR(64)    NOT NULL COMMENT '旧系统主键，仅作为映射输入',
    v2_id                 BINARY(16)     NOT NULL,
    v2_tenant_id          BIGINT     NULL,
    row_checksum          CHAR(64)       NOT NULL COMMENT '逐行内容 checksum，用于导入后比对',
    batch_id             BINARY(16)      NOT NULL,
    mapped_at             DATETIME(6)    NOT NULL,
    PRIMARY KEY (source_system, source_type, source_id),
    UNIQUE KEY uk_history_v2_id (v2_id),
    KEY idx_history_batch (batch_id, source_type)
) ENGINE = InnoDB COMMENT 'GLOBAL append-only：仅供审计与争议核验，禁止在线查询依赖';

CREATE TABLE import_table_checkpoint (
    batch_id              BINARY(16)     NOT NULL,
    table_name            VARCHAR(64)    NOT NULL,
    phase                 VARCHAR(16)    NOT NULL COMMENT 'EXPORT/TRANSFORM/LOAD/INDEX',
    last_source_key       VARCHAR(128)   NULL COMMENT '可暂停批处理的游标',
    rows_expected         BIGINT         NULL,
    rows_loaded           BIGINT         NOT NULL DEFAULT 0,
    state                 VARCHAR(16)    NOT NULL COMMENT 'PENDING/RUNNING/DONE/FAILED',
    updated_at            DATETIME(6)    NOT NULL,
    PRIMARY KEY (batch_id, table_name, phase)
) ENGINE = InnoDB COMMENT 'GLOBAL：ETL 断点续跑游标，不含业务事实';

CREATE TABLE import_variance (
    id                    BINARY(16)     NOT NULL,
    batch_id              BINARY(16)     NOT NULL,
    table_name            VARCHAR(64)    NOT NULL,
    kind                  VARCHAR(32)    NOT NULL COMMENT 'ROW_COUNT/PK_MAPPING/AMOUNT_SUM/LEDGER_BALANCE/STATUS_DIST/PII_MASK/ORPHAN/FK',
    expected_value        VARCHAR(128)   NOT NULL,
    actual_value          VARCHAR(128)   NOT NULL,
    reason                VARCHAR(1024)  NOT NULL,
    owner                 VARCHAR(64)    NOT NULL,
    state                 VARCHAR(16)    NOT NULL COMMENT 'OPEN/SIGNED_OFF/BLOCKING',
    signoff_actor_id      BINARY(16)     NULL,
    signoff_at            DATETIME(6)    NULL,
    opened_at             DATETIME(6)    NOT NULL,
    PRIMARY KEY (id),
    KEY idx_variance_batch (batch_id, state, kind)
) ENGINE = InnoDB COMMENT 'GLOBAL append-only：任一差异未关闭不得切换；禁止带病切换';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
('import_batch',            'GLOBAL', NULL, NULL, 0, 'notes',                 2555, '导入簿记跨全租户，无收窄语义', 'dba', 'V4__historical_id_map.sql'),
('historical_id_map',       'GLOBAL', NULL, NULL, 1, 'source_id',             2555, '历史 ID 只用于审计追溯',        'dba', 'V4__historical_id_map.sql'),
('import_table_checkpoint', 'GLOBAL', NULL, NULL, 0, NULL,                    400,  NULL,                            'dba', 'V4__historical_id_map.sql'),
('import_variance',         'GLOBAL', NULL, NULL, 1, 'reason',                2555, '差异结论必须永久留痕',          'dba', 'V4__historical_id_map.sql');
