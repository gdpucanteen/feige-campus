-- =====================================================================================
-- V12 内容上下文的持久化补齐（交接文档 §1 步骤 1：content_fact / share_grant + 镜像表）
--
-- 起因：feige-content 的 12 个端口里，ContentFactRepository（阅读/点赞/收藏/转发事实）
-- 与 ShareGrantRepository（分享令牌）在 V1~V11 没有任何落点——V1 只有 content_reaction
-- （LIKE/FAVORITE/REPOST/THANKS 反应表，无 VIEW/DENIED_READ/SHARE 语义、无 counted 标志、
-- 无事实 ID），塞不进 ContentFact 聚合；分享令牌则完全没有表。
-- 本迁移同时补上 Content 聚合（23 字段，交接文档标注风险最高）缺的四组列：
-- repostNote / lostAndFound / review / revision（+ collapsed / deleted_by）。
--
-- 设计选择：
--   * content_fact 以 scoped_idempotency_key 唯一索引承载"并发重复提交第二条返回 empty"
--     的幂等语义（端口 javadoc 明确要求），计数一律 tally(content_id, kind, counted=1) 推导；
--   * share_grant 的 token 与 grantId 都是 BINARY(16) 随机 ID：令牌字符串不编码 contentId，
--     token→content 映射只存服务端；
--   * content_notification_mirror 是 NotificationMirrorPort 的本地直连落点：
--     V1 的 notification 表以 (recipient_id, dedupe_key) 为主键且 recipient_id NOT NULL，
--     而 MirroredContent 是"存在一条新内容"的无收件人镜像事实，硬塞会伪造幽灵通知；
--     主键 (content_id, policy_version) 与端口 evict(contentId, policyVersion) 精确对齐，
--     safe_preview 只存"最严格公开读者"可见的预览（闸门生效时即占位文案），正文永不入库；
--   * content / content_media 只补列不重建：历史行的新列全部可空，
--     正文/附言/失物招领事实沿用 *_ciphertext 套路（AES-256-GCM，AAD 绑内容 ID），
--     审核结论照 content_report.detail 先例存明文审计列（可追责字段，不加密才能对账）。
-- =====================================================================================

-- ---------------------------------------------------------------- content_fact
CREATE TABLE content_fact (
    fact_id                BINARY(16)   NOT NULL COMMENT '事实自身 ID（PublicId/UUIDv7），不是计数器行',
    tenant_id              BIGINT       NOT NULL,
    content_id             BINARY(16)   NOT NULL,
    actor_id               BINARY(16)   NOT NULL COMMENT '匿名读者存稳定别名 ID，真实 userId 不进事实表',
    kind                   VARCHAR(16)  NOT NULL COMMENT 'VIEW/LIKE/COLLECT/REPOST/COMMENT/DENIED_READ/SHARE',
    scoped_idempotency_key VARCHAR(160) NOT NULL COMMENT '(actor,kind,content) 作用域幂等键：并发重复提交第二条被本索引挡下',
    counted                TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '被策略拒绝的读取留痕记 0，不参与任何计数',
    occurred_at            DATETIME(6)  NOT NULL,
    PRIMARY KEY (fact_id),
    UNIQUE KEY uk_content_fact_idempotency (scoped_idempotency_key),
    KEY idx_content_fact_tally (tenant_id, content_id, kind, counted)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：计数一律由事实表推导，Redis 只做加速';

-- ---------------------------------------------------------------- share_grant
CREATE TABLE share_grant (
    grant_id               BINARY(16)  NOT NULL,
    token                  BINARY(16)  NOT NULL COMMENT '不透明随机令牌：本身不编码 contentId，映射只存本表',
    tenant_id              BIGINT      NOT NULL,
    content_id             BINARY(16)  NOT NULL,
    created_by             BINARY(16)  NOT NULL,
    policy_version_at_issue BIGINT     NOT NULL COMMENT '签发时的学校策略版本：策略一变即可整体作废旧链接',
    issued_at              DATETIME(6) NOT NULL,
    expires_at             DATETIME(6) NOT NULL COMMENT '有效期不得超过 30 天（聚合不变式）',
    revoked_at             DATETIME(6) NULL,
    PRIMARY KEY (grant_id),
    UNIQUE KEY uk_share_grant_token (token),
    KEY idx_share_grant_content (tenant_id, content_id, revoked_at),
    KEY idx_share_grant_policy (tenant_id, policy_version_at_issue)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：兑换时仍会再过一次策略，令牌只回答链接指向哪条内容';

-- ---------------------------------------------------- content_notification_mirror
CREATE TABLE content_notification_mirror (
    content_id        BINARY(16)   NOT NULL,
    policy_version    BIGINT       NOT NULL COMMENT '镜像生成时的策略版本：evict(contentId, policyVersion) 按它精确定位',
    tenant_id         BIGINT       NOT NULL,
    exposed_author_id BINARY(16)   NOT NULL COMMENT '公开作者标识：匿名时是稳定别名，绝不写真实 author_id',
    status            VARCHAR(24)  NOT NULL COMMENT '镜像时的内容状态',
    safe_preview      VARCHAR(512) NOT NULL COMMENT '按最严格公开读者生成的预览；闸门生效时必须就是占位文案，正文永不进通知存储',
    mirrored_at       DATETIME(6)  NOT NULL,
    PRIMARY KEY (content_id, policy_version),
    KEY idx_content_mirror_tenant (tenant_id, mirrored_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：内容侧镜像"存在一条新内容"，平台通知事实的输入，非收件人通知';

-- ---------------------------------------------------------------- content 补列
-- 来源标注：以下列的语义来自 feige-content 的 ContentRecord 聚合（交接文档 §1 步骤 6 点名的
-- 四组缺口）。全部可空或带默认值：V1~V11 期间入库的行不需要回填即可继续读取（读不到即"无此事实"）。
ALTER TABLE content
    ADD COLUMN repost_note_ciphertext     LONGBLOB     NULL COMMENT '转发附言密文（AES-256-GCM，AAD 绑 content id）；来源 ContentRecord.repostNote' AFTER body_ciphertext,
    ADD COLUMN lost_found_ciphertext      LONGBLOB     NULL COMMENT '失物招领事实 JSON 密文（orientation/itemCategory/description/locationBoardId/occurredAt/resolved*）；来源 LostAndFoundInfo' AFTER repost_note_ciphertext,
    ADD COLUMN lost_found_orientation     VARCHAR(8)   NULL COMMENT 'LOST/FOUND 明文维度（列表过滤用），细节在密文列' AFTER lost_found_ciphertext,
    ADD COLUMN review_reviewer_id         BINARY(16)   NULL COMMENT '审核人；来源 ReviewRecord.reviewerId' AFTER lost_found_orientation,
    ADD COLUMN review_outcome             VARCHAR(16)  NULL COMMENT 'APPROVED/REJECTED；来源 ReviewRecord.outcome' AFTER review_reviewer_id,
    ADD COLUMN review_reviewed_at         DATETIME(6)  NULL COMMENT '来源 ReviewRecord.reviewedAt' AFTER review_outcome,
    ADD COLUMN review_reason              VARCHAR(512) NULL COMMENT '审核原因（审计必填事实，照 content_report.detail 先例存明文）；来源 ReviewRecord.reason' AFTER review_reviewed_at,
    ADD COLUMN review_evidence_type       VARCHAR(24)  NULL COMMENT 'MANUAL/AUTO_MODEL/ADMIN_CONFIRMED；来源 ReviewRecord.evidenceType' AFTER review_reason,
    ADD COLUMN review_policy_version      BIGINT       NULL COMMENT '审核时的策略版本；来源 ReviewRecord.policyVersion' AFTER review_evidence_type,
    ADD COLUMN revision                   BIGINT       NOT NULL DEFAULT 1 COMMENT '编辑版本号：正文/媒体/话题每次编辑 +1；来源 ContentRecord.revision' AFTER review_policy_version,
    ADD COLUMN collapsed                  TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '举报联动折叠：只影响排序权重不改状态；来源 ContentRecord.collapsed' AFTER pinned,
    ADD COLUMN deleted_by                 BINARY(16)   NULL COMMENT '软删执行人：删除事实必须可追责；来源 ContentRecord.deletedBy' AFTER deleted_at;

ALTER TABLE content_media
    ADD COLUMN media_kind       VARCHAR(16) NULL COMMENT 'IMAGE/VIDEO/AUDIO/FILE；来源 MediaRef.Kind（重建 MediaRef 必需）',
    ADD COLUMN size_bytes       BIGINT      NULL COMMENT '来源 MediaRef.sizeBytes（聚合不变式要求为正）',
    ADD COLUMN duration_seconds INT         NULL COMMENT '音视频时长；来源 MediaRef.durationSeconds（音视频必填）';

-- ---------------------------------------------------------------- schema catalog 同步
-- 规则：任何 *_ciphertext 列必须登记进 pii_columns；登记了但表里没有也算违规。
UPDATE schema_catalog SET pii_columns = 'body_ciphertext,repost_note_ciphertext,lost_found_ciphertext'
    WHERE table_name = 'content';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
                            retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
('content_fact', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'content',
     'V12__content_facts_shares_mirror.sql'),
('share_grant', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'content',
     'V12__content_facts_shares_mirror.sql'),
('content_notification_mirror', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'content',
     'V12__content_facts_shares_mirror.sql');
