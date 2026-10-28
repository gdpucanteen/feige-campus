-- =====================================================================================
-- V124 搜索行为日志（search_log）
--
-- 背景：聚合搜索（/api/v2/search）此前没有任何行为落地——用户搜了什么、哪些词高频，
-- 既无法驱动热搜词榜单，也无法做搜索召回质量复盘。本表是热搜词（近 7 天 TOP）与
-- 搜索行为审计的唯一事实源。
--
-- 设计口径：
--   * TENANT_OWNED：搜索必然落在当前登录租户（tenant_id 由服务端身份上下文签发，
--     不信任请求体）；account_id 是发起搜索的账号 PublicId（BINARY(16)）。
--   * 幂等合并：同一账号、同一归一化搜索词、落在同一 10 分钟桶内的重复搜索合并为
--     一行，hits+1（INSERT ... ON DUPLICATE KEY UPDATE）。桶由 bucket_minute
--     （搜索时刻按 10 分钟对齐的 epoch 分钟数）承担——短时间内反复搜同一词不刷屏，
--     热搜词按 SUM(hits) 聚合仍能反映真实热度。
--   * keyword 归一化在交付层完成（trim + 折叠空白 + 截断 64 码点）；入库的就是
--     参与唯一键与聚合的那一格。
--   * append_only=0：幂等合并要 UPDATE hits/updated_at，不是不可变资金事实，
--     因此不登记 append_only。
--   * 无 *_ciphertext 列：keyword 是公开搜索词，不含手机号/身份证等 PII；
--     account_id 是内部主体标识，不向外回显（热搜词接口只下发 keyword + hitCount）。
-- =====================================================================================
CREATE TABLE search_log
(
    id            BINARY(16)      NOT NULL COMMENT '行主键（PublicId，UUIDv7 字节序=时间序）',
    tenant_id     BIGINT          NOT NULL COMMENT '归属租户（服务端身份上下文签发，不信任请求体）',
    account_id    BINARY(16)      NOT NULL COMMENT '发起搜索的账号 PublicId（不向外回显）',
    keyword       VARCHAR(64)     NOT NULL COMMENT '归一化搜索词（trim/折叠空白/截断 64 码点）',
    hits          INT             NOT NULL DEFAULT 1 COMMENT '幂等桶内合并次数（同账号同词 10 分钟窗内 +1）',
    bucket_minute BIGINT          NOT NULL COMMENT '幂等合并键分量：搜索时刻按 10 分钟对齐的 epoch 分钟数',
    created_at    DATETIME(6)     NOT NULL COMMENT '首次命中本桶的入库时刻',
    updated_at    DATETIME(6)     NOT NULL COMMENT '最近一次幂等合并时刻',
    PRIMARY KEY (id),
    UNIQUE KEY uk_search_log_idem (tenant_id, account_id, keyword, bucket_minute),
    KEY idx_search_log_hot (tenant_id, created_at)
) ENGINE = InnoDB COMMENT = '聚合搜索行为日志（幂等合并写；热搜词按 SUM(hits) 近 7 天聚合）';

-- schema_catalog 登记：TENANT_OWNED 表，tenant_id 为租户列；append_only=0（幂等合并要 UPDATE）；
-- 无 *_ciphertext 列；owner_team=content（聚合搜索归属内容域）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('search_log', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'content', 'V124__search_log.sql');
