-- =====================================================================================
-- V17 运营/通知/AI/课程平台端口适配器（feige-infrastructure db/platform 第二批）落地缺口
--
-- 与 V16 同源的教训：端口契约要求的并发控制与事实载体，建表时漏了列。缺列的后果不是报错
-- 而是静默失真：CAS 无处落谓词、批次重放无法判定、投递回执无处落。
-- 本迁移**不新建任何业务事实表**（feedback_ticket / announcement / ad_slot / page_* /
-- ai_* / course* / teacher / question_bank_item / notification / operation_audit /
-- stats_counter / cross_tenant_analytics_view / admin_export_job 均已在 V1/V2/V6/V7 建齐），
-- 只补四处列缺口（含评价可见性快照）并新建一张用户偏好表（V1~V16 无任何退订/免打扰/推送 token 的落点）。
--
-- 逐条说明：
-- (1) ai_usage_record.version
--     AiUsageRecord 端口 updateUsage(record, expectedVersion) 以 version CAS 推进
--     CHARGED → REFUND_PENDING → FAILED_REFUNDED；V7 建表漏了 version 列，
--     没有它"重放两次失败"就会产生第二次回补。
-- (2) course_session.batch_key / imported_at / superseded_at
--     ScheduleRepository.replaceTerm 以 batchKey 为幂等单位、按 term_code 整体替换但
--     "保留历史事实"：旧批次转历史（superseded_at 非空）而不是 DELETE。没有这三列，
--     生效批次与历史批次无法区分，重放判定与 historicalSessions 都没有落点。
-- (3) notification.delivered_channels
--     NotificationFactGateway.markDelivered(notificationId, channel) 的回执事实；
--     V1 表只有用户已读（read_at），渠道回执无处落。
-- (4) course_rating 的可见性快照列
--     CourseRatingRepository.insert(rating, visibility) 要求"写入时固化的可见性快照"随行持久化
--     （详情与列表共用同一份，杜绝"列表挡得住、详情挡不住"），V7 表只有评价事实列、没有快照列。
--     快照字段全部加 snapshot_ 前缀以示"固化事实，不随作者状态变化"。
-- (5) notification_preference（新表）
--     NotificationPreferenceGateway 的用户级事实：退订 kind、免打扰时段（用户本地时区）、
--     短信/推送总开关、设备推送 token（密文）。V1~V16 没有任何落点；缺失行 = 全部开启。
-- =====================================================================================

ALTER TABLE ai_usage_record
    ADD COLUMN version BIGINT NOT NULL DEFAULT 1 COMMENT '行版本号：CHARGED→REFUND_PENDING→FAILED_REFUNDED 状态迁移 CAS 用' AFTER created_at;

ALTER TABLE course_rating
    ADD COLUMN snapshot_policy_version BIGINT NOT NULL DEFAULT 1 COMMENT '评价写入时固化的学校策略版本（immutable visibility snapshot）' AFTER version,
    ADD COLUMN snapshot_author_verification VARCHAR(16) NULL COMMENT '快照：作者认证状态（UNVERIFIED/PENDING/VERIFIED/...）' AFTER snapshot_policy_version,
    ADD COLUMN snapshot_author_verification_school_id BIGINT NULL COMMENT '快照：作者认证所属学校' AFTER snapshot_author_verification,
    ADD COLUMN snapshot_anonymous TINYINT(1) NOT NULL DEFAULT 0 COMMENT '快照：是否匿名发布' AFTER snapshot_author_verification_school_id,
    ADD COLUMN snapshot_pseudonym_id BINARY(16) NULL COMMENT '快照：匿名对外稳定别名' AFTER snapshot_anonymous,
    ADD COLUMN snapshot_visibility VARCHAR(16) NOT NULL DEFAULT 'SCHOOL_ONLY' COMMENT '快照：PUBLIC/SCHOOL_ONLY/PRIVATE/FRIENDS_ONLY' AFTER snapshot_pseudonym_id;

ALTER TABLE course_session
    ADD COLUMN batch_key VARCHAR(64) NULL COMMENT '教务导入批次幂等键；replaceTerm 以它判重放' AFTER semester_start_date,
    ADD COLUMN imported_at DATETIME(6) NULL COMMENT '导入时刻' AFTER batch_key,
    ADD COLUMN superseded_at DATETIME(6) NULL COMMENT '被替换转入历史的时刻；NULL = 当前生效批次。历史行永不删除' AFTER imported_at,
    ADD KEY idx_session_term_batch (tenant_id, term_code, superseded_at);

ALTER TABLE notification
    ADD COLUMN delivered_channels VARCHAR(64) NULL COMMENT '已成功投递的渠道（CSV，如 WEBSOCKET,PUSH）；markDelivered 回执，与用户已读 read_at 无关' AFTER read_at;

CREATE TABLE notification_preference (
    account_id           BINARY(16)     NOT NULL,
    tenant_id            BIGINT         NULL COMMENT '注册归属审计；USER_OWNED 一律按归属列 account_id 收窄，本列不参与租户拦截',
    muted_kinds          VARCHAR(512)   NULL COMMENT '已退订的通知类型 CSV；NULL/空 = 全部接收',
    quiet_start          TIME           NULL COMMENT '免打扰开始（含），用户本地时区',
    quiet_end            TIME           NULL COMMENT '免打扰结束（不含）；start > end 表示跨零点',
    quiet_zone           VARCHAR(32)    NOT NULL DEFAULT 'UTC' COMMENT '免打扰判定时区，绝不允许按服务器时区判定',
    sms_disabled         TINYINT(1)     NOT NULL DEFAULT 0,
    push_disabled        TINYINT(1)     NOT NULL DEFAULT 0,
    push_token_ciphertext VARBINARY(512) NULL COMMENT '设备通道 token 密文；缺失表示推送渠道不可用，调用方降级',
    updated_at           DATETIME(6)    NOT NULL,
    PRIMARY KEY (account_id),
    KEY idx_preference_tenant (tenant_id)
) ENGINE = InnoDB COMMENT 'USER_OWNED：退订与免打扰的用户级事实；缺失行 = 未配置 = 全部渠道默认开启';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('notification_preference', 'USER_OWNED', NULL, 'account_id', 0, 'push_token_ciphertext',
     NULL, 'tenant_id 仅表达注册归属审计，查询一律按 account_id 收窄', 'platform',
     'V17__platform_adapter_fact_columns.sql');
