-- V98__errand_config_fee_bounds_and_schedule.sql
-- 跑腿配置中心两件事（同表一次迁移）：
--   A. 费用区间进配置：起送价 min_fee_minor / 上限 max_fee_minor——原先硬编码在
--      ErrandLifecycleService（MIN_FEE_MINOR=200 / MAX_FEE_MINOR=10_000_000），现按学校配置。
--      存量行用 DEFAULT 回填为旧常量值再撤默认，历史行为逐字不变。
--   B. 定时生效：effective_at——发布时可携带未来时刻，行落 SCHEDULED 状态，
--      到点由 ErrandConfigScheduledPublishWorker 原子切换为 PUBLISHED；
--      NULL = 随发布立即生效（与 V38 语义逐字兼容）。
--
-- 设计事实：
--   * 费用区间只在下单时对"当前发布配置"做闸门校验（费用在订单上本就是冻结值），
--     不进 V37 的订单策略快照列——快照十四格对应关系保持不动；
--   * min <= max 的依赖违规与证据依赖违规同为 422（ERRAND_FEE_POLICY_VIOLATED）；
--   * 单行不变量改为"至多一条 PUBLISHED（生效中）+ 至多一条 SCHEDULED（待生效）"，
--     发布/回滚把两类活行都退位，由唯一索引 (tenant_id, version) 做并发终审。

ALTER TABLE errand_fulfillment_config
    ADD COLUMN min_fee_minor BIGINT NOT NULL DEFAULT 200 COMMENT '跑腿费起送价（分）',
    ADD COLUMN max_fee_minor BIGINT NOT NULL DEFAULT 10000000 COMMENT '跑腿费上限（分）',
    ADD COLUMN effective_at DATETIME(6) NULL COMMENT 'SCHEDULED 行的生效时刻；NULL = 发布即生效';

ALTER TABLE errand_fulfillment_config
    ALTER COLUMN min_fee_minor DROP DEFAULT,
    ALTER COLUMN max_fee_minor DROP DEFAULT,
    MODIFY COLUMN status VARCHAR(16) NOT NULL COMMENT 'DRAFT/PUBLISHED/SUPERSEDED/SCHEDULED';
