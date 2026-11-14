-- V161 活动结算：CLOSED 活动在结束后由管理员封账，落 SETTLED 与真实结算时刻。
--
-- 为什么结算不是"把 state 写成 SETTLED"就算完：
--   1. 它必须发生在活动真正结束（end_at）之后，否则等于提前关掉一场仍在进行的活动；
--   2. 结算前不能还有 PENDING_PAYMENT 锁座——那些座位可能在任何时刻变成一张有效票；
--   3. 结算后名单冻结：报名/取消/签到/文案编辑都必须停止，否则"结算快照"第二天就与事实不符。
-- 本列是结算事实的持久落点；仅有 state 无法回答"什么时候结的账"。
ALTER TABLE activity
    ADD COLUMN settled_at DATETIME(6) NULL COMMENT '结算时刻（仅 state=SETTLED 有值；V161 活动封账）';
