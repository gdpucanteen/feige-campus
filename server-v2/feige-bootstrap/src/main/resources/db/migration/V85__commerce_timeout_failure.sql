-- =====================================================================================
-- V85 超时任务的失败账（P1-4）：
--
-- CommerceTimeoutDispatcher 的 applyQuietly 只把单任务异常降级成一行 ERROR 日志，没有任何计数、
-- 退避或死信出口 ⇒ 确定性失败（数据损坏、约束冲突、领域永久拒绝）的单据**每 30s 被重扫并重试一次、
-- 永不停止**，且永久占住每轮扫描的页配额（单类单轮最多 MAX_PAGES_PER_KIND × batch-size 条），
-- 僵尸多到填满配额时正常单据再也排不进来。文档把"下一轮重扫"当容错设计，但对**永久失败**没有出口。
--
-- 本表就是那个出口：按 (超时类, 聚合类型, 聚合 ID) 记失败账，失败即 attempts+1，
-- 未达上限按退避间隔重试、达上限转 DEAD_LETTER 并按更长的间隔低频重放（**不是永久丢弃**：
-- 账户冻结/骑手封禁这类失败会在恢复后自动重新生效，不需要人介入）。
-- 调度器每批先问一次"哪些还没到重试时刻"并跳过它们——这一刀同时解决配额挤压与告警盲区。
--
-- 分类为 GLOBAL：调度器跨租户轮转，本表不参与租户收窄，故**不设 tenant_id 列**
-- （设成 TENANT_OWNED 会被租户拦截器收窄成"只看当前校"，跨校扫描当场漏单）。
-- 非 append_only：处理成功后整行删除，表内长期只留退避中/死信的行。
-- =====================================================================================

CREATE TABLE commerce_timeout_failure (
    timeout_kind      VARCHAR(32)   NOT NULL COMMENT 'ErrandApplicationService/TradeApplicationService 的 TimeoutKind.name()',
    aggregate_type    VARCHAR(32)   NOT NULL COMMENT 'errand_order / secondhand_order',
    aggregate_id      BINARY(16)    NOT NULL COMMENT '聚合 ID（订单 ID）',
    state             VARCHAR(16)   NOT NULL COMMENT 'RETRY（退避中）/DEAD_LETTER（超上限，低频重放）',
    attempts          INT           NOT NULL DEFAULT 0 COMMENT '累计失败次数；成功处理后整行删除',
    next_retry_at     DATETIME(6)   NOT NULL COMMENT '早于此刻才允许再次尝试',
    last_error_class  VARCHAR(128)  NOT NULL COMMENT '异常类名',
    last_error_code   VARCHAR(64)   NULL COMMENT '领域错误码（V2Exception 才有；基础设施异常为空）',
    last_error        VARCHAR(512)  NOT NULL COMMENT '最后一次失败信息',
    first_failed_at   DATETIME(6)   NOT NULL,
    last_failed_at    DATETIME(6)   NOT NULL,
    version           BIGINT        NOT NULL DEFAULT 1,
    PRIMARY KEY (timeout_kind, aggregate_type, aggregate_id),
    KEY idx_timeout_failure_due (state, next_retry_at)
) ENGINE = InnoDB COMMENT 'GLOBAL：超时任务失败账；退避 + 死信，死信不得静默丢弃';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('commerce_timeout_failure', 'GLOBAL', NULL, NULL, 0, NULL, NULL, NULL, 'commerce',
        'V85__commerce_timeout_failure.sql');
