-- V74: 跑腿订单物品事实（物品类型 / 物品描述 / 价值声明）。
--
-- 背景：errand_order 此前只有路线事实（pickup_point/deliver_to_point）与费用事实（fee），
-- "送的是什么、值多少钱、要求什么时候送到"全靠发单人写在地点文本里——骑手接单前看不到
-- 结构化的物品信息，售后争议也没有价值声明可依。本迁移补三列：
--   * item_type        物品类型（受控词表：CATERING/DOCUMENT/FRESH/CAKE/FLOWER/DIGITAL/
--                      CLOTHING/EXPRESS/OTHER，契约同词表）；历史行为 NULL；
--   * item_description 物品描述（选填自由文本，≤120）；
--   * item_value_minor 价值声明（分，CNY，选填）——只是发单人对物品价值的声明事实，
--                      平台不提供保价服务（与产品口径一致），争议时作为参考。
-- "要求送达时间"沿用既有 service_window_end（下单时即冻结的绝对时限），不另立列。

ALTER TABLE errand_order
    ADD COLUMN item_type VARCHAR(16) NULL COMMENT '物品类型（受控词表，契约 ErrandItemType 同词表）；历史行为 NULL' AFTER deliver_to_point,
    ADD COLUMN item_description VARCHAR(120) NULL COMMENT '物品描述（选填自由文本）' AFTER item_type,
    ADD COLUMN item_value_minor BIGINT NULL COMMENT '价值声明（分，CNY，选填；仅作丢损参考，平台不提供保价）' AFTER item_description;
