-- =====================================================================================
-- V126 运营推送任务表（admin_push_task）：管理后台"消息推送"页的异步分发事实
--
-- 设计口径：
--   * 一行 = 一次运营推送（标题+正文+目标范围）。站内信是必达出口：worker 逐收件人走
--     NotificationApplicationService（kind=SYSTEM_ANNOUNCEMENT），事实落 notification 表；
--     订阅/服务号外部通道按 notification_channel_config 三路开关与用户授权尽力而为——
--     通道开关关闭或模板未配置时渠道适配器 fail-closed 降级，绝不假装送达。
--   * 状态机 PENDING → RUNNING → DONE/FAILED，与 admin_export_job 同一形状：
--     RUNNING 带 lease_token + running_at 做 CAS，崩溃后按 running_at 陈旧回收重排队。
--     cursor_account 是分批游标（最后已处理账号 id）：worker 每批推进，重跑从游标续传，
--     不重复已落库的收件人（notification 表 (recipient_id, dedupe_key) 唯一键兜底二次幂等）。
--   * 统计三列 delivered/skipped/failed 如实累计：delivered=站内信事实成功落库的收件人数；
--     skipped=用户退订（announcement_enabled=0）/单日超频上限/幂等重复；failed=异常未落库。
--     外部渠道（订阅/服务号）的成败不计入这三列——它是 best-effort 投影，站内信才是必达事实。
--   * tenant_id 可空：校级管理员发起 = 本校 id；平台管理员跨校推送 = NULL，与
--     admin_export_job 同一审计口径（GLOBAL，跨校运营动作必须留痕）。
--
-- 防滥用：
--   * 内容长度：title <= 120、body <= 2000（与 notification 事实标题上限一致），由应用层校验。
--   * 频率：单用户每日最多 3 条运营推送；worker 投递前按 notification.event_id LIKE
--     'admin-push:%' 统计当日已发数，超限即 skip（计入 skipped_count）。
--
-- 不做的事：
--   * 不建收件人明细表：送达统计三列就够运营页看"成功/失败/跳过"，逐人明细查 notification
--     表（dedupe_key = system:ADMIN_PUSH:PUSH_TASK:<taskId>），避免翻倍写放大。
--   * 不做定时发送：本期只有"立即发送（异步分发）"，定时列留将来加。
-- =====================================================================================

CREATE TABLE admin_push_task (
    id              BINARY(16)    NOT NULL,
    tenant_id       BIGINT       NULL COMMENT '发起管理员所属学校；NULL=平台管理员跨校推送（GLOBAL 审计口径）',
    requested_by    BINARY(16)    NOT NULL,
    title           VARCHAR(120)  NOT NULL COMMENT '推送标题（站内信标题，<=120 与通知事实一致）',
    body            VARCHAR(2000) NOT NULL COMMENT '推送正文（站内信正文，<=2000）',
    target_type     VARCHAR(16)   NOT NULL COMMENT 'ALL=全部 / SCHOOLS=按校区(学校) / TIER=按活跃度分层',
    target_scope    VARCHAR(512)  NOT NULL COMMENT 'JSON：SCHOOLS 时 {"schoolIds":[1,2]}；TIER 时 {"tiers":["NEW","ACTIVE","LOYAL"]}；ALL 时 {}',
    state           VARCHAR(16)   NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/DONE/FAILED',
    cursor_account  BINARY(16)    NULL COMMENT '分批游标：最后已处理账号 id；重跑从这里续传',
    total_targets   BIGINT        NOT NULL DEFAULT 0 COMMENT '目标收件人匹配数（创建时估算）',
    delivered_count BIGINT        NOT NULL DEFAULT 0 COMMENT '成功：站内信事实已落库的收件人数',
    skipped_count   BIGINT        NOT NULL DEFAULT 0 COMMENT '跳过：用户退订/当日超频/幂等重复',
    failed_count    BIGINT        NOT NULL DEFAULT 0 COMMENT '失败：站内信事实异常未落库',
    lease_token     VARCHAR(64)   NULL COMMENT 'RUNNING 租约令牌：回收重领 ABA 防线',
    running_at      DATETIME(6)   NULL COMMENT '进入 RUNNING 的时刻；陈旧回收按此判定',
    failure_reason  VARCHAR(512)  NULL,
    started_at      DATETIME(6)   NULL,
    finished_at     DATETIME(6)   NULL,
    created_at      DATETIME(6)   NOT NULL,
    updated_at      DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_admin_push_task_state CHECK (state IN ('PENDING', 'RUNNING', 'DONE', 'FAILED')),
    CONSTRAINT ck_admin_push_task_target CHECK (target_type IN ('ALL', 'SCHOOLS', 'TIER')),
    KEY idx_admin_push_task_state (state, created_at)
) ENGINE = InnoDB COMMENT 'GLOBAL：运营推送任务（跨校运营动作必须留审计）';

-- schema_catalog 登记：GLOBAL 表，跨校运营推送允许 NULL tenant_id；正文是运营自填文案，
-- 不含用户 PII（收件人明细在 notification 表）。
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES ('admin_push_task', 'GLOBAL', NULL, NULL, 0, NULL, NULL,
        '平台级运营推送允许跨校（tenant_id NULL），与 admin_export_job 同一审计口径',
        'platform', 'V126__admin_push_task.sql');
