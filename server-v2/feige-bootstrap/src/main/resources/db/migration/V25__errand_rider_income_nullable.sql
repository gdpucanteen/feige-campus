-- =====================================================================================
-- V25 errand_order.rider_income_minor 改为可空：把"未固化骑手收益"从 0 元事实里分出来
--
-- 缺陷（P0，跑腿单整条读写链路在真 MySQL 上是死的）：
--   领域侧 riderEarning 是**可空**金额，语义是"收益尚未固化"——ErrandOrder.checkInvariants
--   要求「riderEarning != null ⇒ orderState == COMPLETED」，且完成态必须是正值。
--   而 V1 建表把该列写成 NOT NULL DEFAULT 0（V1__v2_baseline.sql:430），V14 补列时也没动它。
--   两侧一旦对上真库就同时坏两头：
--     · 写：JooqErrandOrderRepository.insert(:164)/compareAndSet(:199) 对未固化收益绑 NULL，
--       严格模式下 1048 "Column cannot be null"——新建一张非完成态跑腿单直接失败；
--     · 读：JooqErrandOrderRepository.minor(:368) 只把 NULL 折成 riderEarning=null，
--       非 NULL（含列默认值 0）一律折成 Money 事实，随后 checkInvariants 抛
--       "只有完成订单可以固化骑手收益"——任何非完成态行都读不回来，
--       findById/findByOrderNo/findPageByParty/四个超时扫描全在这一条上炸。
--   证据：CommercePartyPagingCursorIT.errandPartyPagingWalksCursorWithoutDupOrLoss
--   自 2026-09-20 起挂起，@Disabled 文案点名的就是这一列；本迁移解除其挂起根因。
--
-- 为什么改列而不是改映射：把 0 当"未固化"的哨兵值需要读取方先看 order_state 才能解释金额，
-- 且"骑手这一单挣 0 元"与"还没结算"在数据上不可区分——领域已经把可空表达得很清楚，
-- 让 schema 去贴合领域，而不是反过来用哨兵值压缩事实。
--
-- 回填：非完成态的 0 值一律改 NULL（那从来不是"0 元收益"，而是列默认值替没发生的事实填的数）。
--   完成态的 0 值**不动**：领域要求完成态收益必须为正，0 是坏数据而不是"未固化"，
--   把它一起洗成 NULL 等于用迁移掩盖一条资金异常，留着让读路径继续报警。
--   V2 尚无生产流量，回填影响面只有开发库与测试容器；不触碰 secondhand_order（其
--   rider/收益列语义不同，且 already NOT NULL 一致）。
-- =====================================================================================

ALTER TABLE errand_order
    MODIFY COLUMN rider_income_minor BIGINT NULL COMMENT '骑手收益固化金额；NULL=尚未固化（订单未完成），完成态必须为正值';

UPDATE errand_order
   SET rider_income_minor = NULL
 WHERE order_state <> 'COMPLETED'
   AND rider_income_minor = 0;
