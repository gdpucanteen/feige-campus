-- V67: 二手商品留言表（契约 GET/POST /secondhand/listings/{id}/comments、
-- DELETE /secondhand/listing-comments/{id}）。
--
-- 背景：商品留言是商品页的公开问答流（"还在吗""能否包邮"），此前契约已声明但服务端
-- 没有任何落点。形状镜像 content_comment 的快照语义：正文是密文列（PII，AES-GCM 落库），
-- 作者认证快照随发言冻结（作者事后掉认证不改变历史留言的展示事实）；
-- state 只有 PUBLISHED/DELETED 两态——商品留言没有举报折叠与审核队列，
-- 作者软删是唯一的退场路径（deleted_at 记录时刻，原文保留可审计）。
-- 有 deleted_at 所以 append_only 绝不能标 1（软删是可见性事实，不是追加事实）。

CREATE TABLE secondhand_listing_comment (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT       NOT NULL,
    listing_id        BINARY(16)   NOT NULL,
    author_id         BINARY(16)   NOT NULL,
    body_ciphertext   LONGBLOB     NOT NULL COMMENT '留言正文密文（PII）：AES-GCM，AAD 绑留言 ID',
    author_verification VARCHAR(16) NULL COMMENT '发言时作者认证状态快照',
    author_verification_school_id BIGINT NULL,
    policy_version    BIGINT       NULL COMMENT '发言时的策略版本（快照口径未携带时留空）',
    anonymous         TINYINT(1)   NOT NULL DEFAULT 0,
    state             VARCHAR(16)  NOT NULL DEFAULT 'PUBLISHED' COMMENT 'PUBLISHED/DELETED',
    deleted_at        DATETIME(6)  NULL,
    created_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_sh_lc_listing (tenant_id, listing_id, state, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：商品留言，作者快照随发言冻结';

-- schema_catalog 登记：body_ciphertext 必须进 pii_columns（漏登记即 PII 脱敏门禁失效）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_listing_comment', 'TENANT_OWNED', 'tenant_id', NULL, 0, 'body_ciphertext',
     NULL, NULL, 'commerce', 'V67__secondhand_listing_comment.sql');
