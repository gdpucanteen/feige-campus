-- V175（定向邀约，2026-11-11）：后台可以把一张跑腿单**指定**给某位骑手，而不是只在接单广场等人抢。
--
-- 为什么是"邀约"而不是"直接指派"：
--   1. 接单是骑手的动作，必须由骑手本人在线同意（并完成定位授权与资质校验）。后台单方面把
--      rider_id 写上去，等于替骑手做了接单决定：他不去、没看手机、当天配额满了，单子就卡在
--      一个人身上，发布者还等着——这比"没人接"更难解释。
--   2. 于是本表只记"我请了他"，不碰订单的接单状态机（rider_id / ACCEPTED 仍只由
--      POST /errand/orders/{id}/accept 在持骑手档案行锁后写入，并发抢单裁决完全不变）。
--   3. 骑手接单成功后，邀约自然失效：列表按"订单已有骑手"过滤，不需要回写状态。
--
-- 状态只有两个值：PENDING（等回应）/ DECLINED（他点了"这次不接"）。
--   过期不写状态列：EXPIRED 由 expires_at 与服务端当前时间比较得出（读时判定）。
--   理由同上一句——时间到点不是一次"写操作"，没有事件源，写进去反而要定时任务去修，
--   而定时任务一旦漏跑就出现"明明过期了还显示待处理"。
--
-- 唯一键 (tenant_id, order_id, rider_id)：同一单对同一骑手只有一行，重复邀约走 UPDATE
-- （刷新 expires_at 并把 DECLINED 改回 PENDING），不新增行也不留历史噪音。
-- 审计里仍能看到每一次邀约（operation_audit），所以表里不需要多版本。

CREATE TABLE errand_rider_invite (
    tenant_id   BIGINT      NOT NULL COMMENT '租户',
    invite_id   BINARY(16)  NOT NULL COMMENT '邀约 ID（UUIDv7）',
    order_id    BINARY(16)  NOT NULL COMMENT '被邀约的跑腿单',
    rider_id    BINARY(16)  NOT NULL COMMENT '被指定的骑手账号',
    status      VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING=待回应；DECLINED=骑手点了我这次不接（过期由 expires_at 读时判定，不落库）',
    expires_at  DATETIME(6) NOT NULL COMMENT '邀约失效时间（UTC）；到点后不再出现在骑手待处理里',
    invited_by  BINARY(16)  NOT NULL COMMENT '发起邀约的管理员账号',
    created_at  DATETIME(6) NOT NULL COMMENT '首次邀约时间（UTC）',
    updated_at  DATETIME(6) NOT NULL COMMENT '最后更新时间（UTC），重复邀约时刷新',
    PRIMARY KEY (tenant_id, invite_id),
    UNIQUE KEY uk_rider_invite_order_rider (tenant_id, order_id, rider_id),
    KEY idx_rider_invite_inbox (tenant_id, rider_id, status, expires_at),
    KEY idx_rider_invite_order (tenant_id, order_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '跑腿单定向邀约（后台点名请某位骑手接单）';

-- schema 目录登记与建表必须同一条迁移（目录门禁核对 created_by_migration 与真正建表的那条 V）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('errand_rider_invite', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V175__errand_rider_invite.sql');
