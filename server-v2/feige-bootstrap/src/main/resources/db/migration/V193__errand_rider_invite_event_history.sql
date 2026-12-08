-- 跑腿定向邀约逐轮事实。V175 的邀约投影按 (tenant, order, rider) 原位更新，无法保留重邀历史。
-- 该表只允许 INSERT；同一轮次同一事件类型由唯一键确保至少一次重放不会重复记账式写入。
-- 回放顺序以 occurred_at + event_id（UUIDv7 时间有序）为准：V2 对外标识只用 UUIDv7，
-- 迁移门禁禁止任何 AUTO_INCREMENT 列，历史染色不引入数据库自增序号。
CREATE TABLE errand_rider_invite_event (
    tenant_id   BIGINT       NOT NULL COMMENT '租户',
    event_id    BINARY(16)   NOT NULL COMMENT '事件 ID（UUIDv7）',
    attempt_id  BINARY(16)   NOT NULL COMMENT '一次邀请或重邀的轮次 ID',
    invite_id   BINARY(16)   NOT NULL COMMENT '当前邀约投影 ID',
    order_id    BINARY(16)   NOT NULL COMMENT '跑腿订单 ID',
    rider_id    BINARY(16)   NOT NULL COMMENT '目标骑手 ID',
    actor_id    BINARY(16)   NULL COMMENT '执行动作的管理员/骑手；系统派生事件为空',
    event_type  VARCHAR(40)  NOT NULL COMMENT 'LEGACY_SNAPSHOT/INVITED/REINVITED/ACCEPTED/DECLINED/EXPIRED/TAKEN/ORDER_CLOSED/NOTIFICATION_*',
    occurred_at DATETIME(6)  NOT NULL COMMENT '业务事实发生时间，UTC',
    expires_at  DATETIME(6)  NOT NULL COMMENT '该轮邀约冻结的失效时间，UTC',
    PRIMARY KEY (tenant_id, event_id),
    UNIQUE KEY uk_errand_invite_event_attempt_type (tenant_id, attempt_id, event_type),
    KEY idx_errand_invite_event_history (tenant_id, invite_id, occurred_at, event_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '跑腿定向邀约 append-only 逐轮事件历史';

-- V175 旧数据只保留最后的邀约投影；以 LEGACY_SNAPSHOT 标记迁移时可证明的现状，不能伪称为首次邀约。
-- 已被覆盖的更早历史无法从原表恢复，不能伪造补齐。invite_id 作为稳定 event/attempt ID。
INSERT INTO errand_rider_invite_event
    (tenant_id, event_id, attempt_id, invite_id, order_id, rider_id, actor_id, event_type, occurred_at, expires_at)
SELECT tenant_id, invite_id, invite_id, invite_id, order_id, rider_id, invited_by, 'LEGACY_SNAPSHOT', updated_at, expires_at
FROM errand_rider_invite;

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('errand_rider_invite_event', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V193__errand_rider_invite_event_history.sql');
