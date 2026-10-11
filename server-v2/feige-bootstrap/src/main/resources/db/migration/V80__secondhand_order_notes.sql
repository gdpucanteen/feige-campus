-- =====================================================================================
-- V80 二手订单交接留言落库（买家下单留言 remark + 卖家发货留言 ship_note）：
--
-- 缺口：契约 SecondhandOrderCreateRequest.remark 与 SecondhandShipRequest.note 一直是
-- "收下即丢弃"——控制器注释自陈"remark 仍只是留言通道不落库""note 在领域里没有落点"。
-- 但 mini-program 订单页两侧都**真的渲染了输入框**（"给卖家留言（选填，可约定交接时间）"
-- 与 "发货留言（选填）"），用户填完以为对方看得到，实际两端都读不到 —— 典型
-- "用户以为送达其实没送达"。二手自提场景里这条留言常常就是交接时间/地点，丢掉即沟通断裂。
--
-- 两列都仿 V70 pickup_address 的"文本快照"口径：下单/发货那一刻冻结，之后不改写；
-- 空白折叠成 NULL（空串与"没填"必须是同一种状态），未填即 NULL、视图按 non_null 缺席。

ALTER TABLE secondhand_order
    ADD COLUMN remark VARCHAR(200) NULL COMMENT '买家下单留言快照（给卖家的交接约定，下单时冻结）' AFTER pickup_address,
    ADD COLUMN ship_note VARCHAR(200) NULL COMMENT '卖家发货留言快照（给买家的交接说明，发货 CAS 时冻结）' AFTER tracking_no;
