-- =====================================================================================
-- V6 搜索文档与读模型（主执行文档 附录A §5.2 / 附录B Task 3）
--
-- 搜索只允许存"可检索的脱敏字段"：正文密文不得进入索引，摘要必须已过访问策略。
-- 读模型不承载业务事实，任何写路径都不得直接改读模型。
-- =====================================================================================

CREATE TABLE search_document_content (
    content_id            BINARY(16)     NOT NULL,
    tenant_id             BIGINT     NOT NULL,
    author_id             BINARY(16)     NOT NULL,
    author_verification   VARCHAR(16)    NOT NULL,
    author_school_id      BIGINT     NULL,
    policy_version        BIGINT         NOT NULL COMMENT 'ES query filter 必带，策略变更后必须重索引',
    anonymous             TINYINT(1)     NOT NULL DEFAULT 0,
    searchable_text       VARCHAR(2048)  NOT NULL COMMENT '仅标题 + 允许检索的脱敏摘要',
    excerpt_if_denied     VARCHAR(128)   NOT NULL COMMENT '被策略拒绝时展示的占位文案',
    board_id              BINARY(16)     NULL,
    topic_ids             VARCHAR(512)   NULL,
    state                 VARCHAR(24)    NOT NULL,
    engagement_score      BIGINT         NOT NULL DEFAULT 0,
    published_at          DATETIME(6)    NULL,
    indexed_at            DATETIME(6)    NOT NULL,
    PRIMARY KEY (content_id),
    KEY idx_search_tenant (tenant_id, state, published_at),
    KEY idx_search_policy (policy_version)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：MySQL 侧索引镜像，ES 可从此全量重建';

CREATE TABLE search_index_build_run (
    id                    BINARY(16)     NOT NULL,
    index_name            VARCHAR(64)    NOT NULL,
    alias_name            VARCHAR(64)    NOT NULL,
    mapping_version       INT            NOT NULL,
    phase                 VARCHAR(24)    NOT NULL COMMENT 'REBUILD/CATCH_UP/VERIFY/SWAP',
    state                 VARCHAR(16)    NOT NULL COMMENT 'RUNNING/SUCCEEDED/FAILED',
    cursor_content_id     BINARY(16)     NULL,
    docs_expected         BIGINT         NULL,
    docs_indexed          BIGINT         NOT NULL DEFAULT 0,
    docs_mismatched       BIGINT         NOT NULL DEFAULT 0,
    started_at            DATETIME(6)    NOT NULL,
    finished_at           DATETIME(6)    NULL,
    operator_id           BINARY(16)     NULL,
    PRIMARY KEY (id),
    KEY idx_build_run (index_name, started_at)
) ENGINE = InnoDB COMMENT 'GLOBAL：索引模板/别名/重建/校验/追平的执行记录';

CREATE TABLE search_hot_word (
    id                    BINARY(16)     NOT NULL,
    tenant_id             BIGINT     NOT NULL,
    word                  VARCHAR(64)    NOT NULL,
    bucket_date           DATE           NOT NULL,
    hits                  BIGINT         NOT NULL DEFAULT 0,
    blocked               TINYINT(1)     NOT NULL DEFAULT 0 COMMENT '运营屏蔽位',
    updated_at            DATETIME(6)    NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_hot_word (tenant_id, word, bucket_date),
    KEY idx_hot_word_rank (tenant_id, bucket_date, hits)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：私密内容不得进入热词统计';

CREATE TABLE feed_rank_bucket (
    tenant_id             BIGINT     NOT NULL,
    bucket                VARCHAR(24)    NOT NULL COMMENT 'HOT/NEW/FOLLOWING/BOARD',
    bucket_key            VARCHAR(64)    NOT NULL,
    content_id            BINARY(16)     NOT NULL,
    score                 BIGINT         NOT NULL,
    policy_version        BIGINT         NOT NULL,
    refreshed_at          DATETIME(6)    NOT NULL,
    PRIMARY KEY (tenant_id, bucket, bucket_key, content_id),
    KEY idx_feed_score (tenant_id, bucket, bucket_key, score)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：首页榜单读模型，key 必含 policyVersion + viewerVerificationClass';

CREATE TABLE stats_counter (
    tenant_id             BIGINT     NOT NULL,
    subject_type          VARCHAR(24)    NOT NULL COMMENT 'CONTENT/USER/BOARD/ORDER/MEDIA',
    subject_id            BINARY(16)     NOT NULL,
    metric                VARCHAR(32)    NOT NULL,
    value                 BIGINT         NOT NULL DEFAULT 0,
    updated_at            DATETIME(6)    NOT NULL,
    PRIMARY KEY (tenant_id, subject_id, metric),
    KEY idx_stats_subject (subject_type, subject_id, metric)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：计数由事实表异步对账派生，禁止读改写';

CREATE TABLE admin_export_job (
    id                    BINARY(16)     NOT NULL,
    tenant_id             BIGINT     NULL COMMENT 'NULL 仅平台管理员，且必须落 operation_audit',
    requested_by          BINARY(16)     NOT NULL,
    scope                 VARCHAR(64)    NOT NULL,
    filter_ciphertext     LONGBLOB       NULL,
    row_count             BIGINT         NULL,
    masked_columns        VARCHAR(512)   NULL COMMENT '导出必须登记被脱敏列，PII 门禁据此校验',
    state                 VARCHAR(16)    NOT NULL COMMENT 'PENDING/RUNNING/DONE/FAILED/EXPIRED',
    download_url_expires_at DATETIME(6)  NULL,
    created_at            DATETIME(6)    NOT NULL,
    finished_at           DATETIME(6)    NULL,
    PRIMARY KEY (id),
    KEY idx_export_state (state, created_at)
) ENGINE = InnoDB COMMENT 'GLOBAL：导出是跨校风险最高的读路径，必须留审计';

CREATE TABLE cross_tenant_analytics_view (
    id                    BINARY(16)     NOT NULL,
    metric_date           DATE           NOT NULL,
    tenant_id             BIGINT     NOT NULL COMMENT '被聚合的学校，显式列而非收窄条件',
    metric                VARCHAR(48)    NOT NULL,
    value                 DECIMAL(20,4)  NOT NULL,
    refreshed_at          DATETIME(6)    NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_cross_view (metric_date, tenant_id, metric)
) ENGINE = InnoDB COMMENT 'CROSS_TENANT_READ_MODEL：只读，专用查询接口 + 显式授权';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
('search_document_content',   'TENANT_OWNED', 'tenant_id', NULL, 0, 'searchable_text,excerpt_if_denied', 400,  NULL, 'platform', 'V6__search_and_read_models.sql'),
('search_index_build_run',    'GLOBAL',       NULL,        NULL, 0, NULL,                                400,  '索引构建是平台级运维记录', 'platform', 'V6__search_and_read_models.sql'),
('search_hot_word',           'TENANT_OWNED', 'tenant_id', NULL, 0, 'word',                              90,   NULL, 'platform', 'V6__search_and_read_models.sql'),
('feed_rank_bucket',          'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,                                30,   NULL, 'content',  'V6__search_and_read_models.sql'),
('stats_counter',             'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,                                NULL, NULL, 'platform', 'V6__search_and_read_models.sql'),
('admin_export_job',          'GLOBAL',       NULL,        NULL, 0, 'filter_ciphertext,masked_columns',  400,  '平台级导出允许跨校，必须走审计与脱敏登记', 'platform', 'V6__search_and_read_models.sql'),
('cross_tenant_analytics_view','CROSS_TENANT_READ_MODEL', 'tenant_id', NULL, 0, NULL,                   730,  NULL, 'platform', 'V6__search_and_read_models.sql');
