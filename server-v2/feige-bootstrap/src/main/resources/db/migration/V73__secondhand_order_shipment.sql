-- V73: 二手订单交付事实落库（承运方式 + 运单号）——兑现契约 SecondhandOrder.deliveryMode/trackingNo。
--
-- 背景：V1 建表时交付事实只有 shipped_at 一根时间轴；发货凭证（ShipmentProof：承运商编码 +
-- 运单号）在发货时校验后即被丢弃，只进审计与事件载荷，订单行上无列、聚合无字段，
-- 因此订单视图的 deliveryMode/trackingNo 从契约声明至今一直缺席，"当面交付/校内自取"
-- 这类无运单交付也只能 503（逼客户端填假单号等于让售后争议建立在编造的单号上）。
--
-- 本迁移补两列并与 V70 的 pickup_address 相邻：买家自取地点（谁在哪儿取）+ 交付方式
-- （怎么交）+ 运单号（快递时怎么查），二手校园场景的当面交付闭环才算落全。
-- 两列都可空：历史订单发货时未留凭证（NULL 如实表达"没有这个事实"，不编造）；
-- tracking_no 仅 EXPRESS 必填（服务端校验），无运单交付保持 NULL。

ALTER TABLE secondhand_order
    ADD COLUMN carrier_code VARCHAR(16) NULL COMMENT '交付方式快照（EXPRESS/CAMPUS_PICKUP/IN_PERSON，发货 CAS 时冻结）' AFTER pickup_address,
    ADD COLUMN tracking_no VARCHAR(64) NULL COMMENT '运单号；EXPRESS 必填，当面交付/校内自取为 NULL' AFTER carrier_code;
