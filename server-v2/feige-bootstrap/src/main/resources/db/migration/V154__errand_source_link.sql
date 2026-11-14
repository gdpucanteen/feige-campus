-- V154__errand_source_link.sql
-- 跑腿来源事实（2026-11-07 PM 审查）：二手闲置成交后，"叫跑腿送货"此前只能让用户重新手填一张
-- 通用跑腿单——没有任何来源事实，后台无法把跑腿单与二手订单对上，交易对手方还能接自己这笔交易的
-- 跑腿单（自买自送刷单的第二形态）。
--
-- 三列全是"来源声明"，不参与资金与状态机：
--   * source_kind / source_order_id：来源业务类型与业务单 ID（当前只允许 SECONDHAND_ORDER）；
--   * source_counterparty_id：来源交易的对手方账号。接单时聚合直接拒绝"对手方接自己这笔交易"，
--     与既有的"发布人不能接自己发布的单"同一条反作弊不变量。
-- 直接发单的三列全 NULL（历史单同形，不做回填、不编造来源）。
-- 索引服务于"同一来源只允许一张进行中的跑腿单"的下单去重查询。

ALTER TABLE errand_order
    ADD COLUMN source_kind VARCHAR(32) NULL COMMENT '来源业务类型（SECONDHAND_ORDER）；直接发单为 NULL',
    ADD COLUMN source_order_id BINARY(16) NULL COMMENT '来源业务单 ID（二手订单）；直接发单为 NULL',
    ADD COLUMN source_counterparty_id BINARY(16) NULL COMMENT '来源交易对手方账号（禁止其接本单）';

CREATE INDEX idx_errand_source
    ON errand_order (tenant_id, source_kind, source_order_id);
