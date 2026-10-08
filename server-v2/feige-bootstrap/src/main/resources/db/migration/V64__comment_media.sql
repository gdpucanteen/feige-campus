-- V64: 评论配图——comment_media 引用表（镜像 content_media 的形状与索引口径）。
--
-- 背景：契约 Comment.mediaIds / CommentCreateRequest.mediaIds 早已声明，但评论聚合此前
-- 不持有媒体引用，服务端对携带 mediaIds 的评论/回复显式 503（CAPABILITY_NOT_CONFIGURED）。
-- 本迁移补上持久化事实：评论与其媒体按入参顺序多对多，读侧按 position 还原顺序。
-- 校验口径复用内容媒体（存在、归属作者、AVAILABLE、仅图片、去重、≤9），
-- 上传用途沿用 purpose=CONTENT_IMAGE（媒体子系统不按 purpose 分叉行为）。
-- 软删评论不释放媒体：软删是可见性事实，原文与配图保留可审计（与正文同口径）。

CREATE TABLE comment_media (
    comment_id        BINARY(16)   NOT NULL,
    tenant_id         BIGINT       NOT NULL,
    media_id          BINARY(16)   NOT NULL,
    position          INT          NOT NULL,
    PRIMARY KEY (comment_id, media_id),
    KEY idx_comment_media_tenant (tenant_id, comment_id),
    KEY idx_comment_media_media (media_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

-- schema_catalog 登记：与 content_media 同分类（评论配图是内容配图的社会化延伸）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('comment_media', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'social', 'V64__comment_media.sql');
