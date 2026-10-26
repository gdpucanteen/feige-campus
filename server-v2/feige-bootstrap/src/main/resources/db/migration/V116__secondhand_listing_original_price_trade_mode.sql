-- V116：二手商品列表排序（P1 游标口径）与两个新展示字段（P2-3 原价/划线价、P2-8 交易方式）。
--
-- original_price_minor：选填划线价（分，与 price_minor 同币种 CNY）。非空时必须 > price_minor
-- （由聚合构造器不变式在写入口钉死；这里只存值，不做跨列 CHECK——MySQL 8.4 的列级 CHECK 无法
-- 感知"原价可空"语义，跨列约束交给应用不变式）。NULL=未设置历史行。
--
-- trade_mode：交易方式 F2F（面交）/ EXPRESS（快递运费自理）/ EXPRESS_PAID（包邮）。
-- NULL=未指定（历史行）；写入口枚举白名单，读侧遇非法值报错而非静默放行。
--
-- P1 的排序不加列：最新序复用 UUIDv7 主键序；价格排序走 price_minor 现有索引，好评排序走
-- 评价表 AVG 聚合的租户级派生表（一个学校的卖家数，不在全表 join）。故本次只加两个展示列。

ALTER TABLE secondhand_listing
    ADD COLUMN original_price_minor BIGINT NULL COMMENT '原价/划线价（分，CNY；选填；非空时必须大于 price_minor）' AFTER price_minor,
    ADD COLUMN trade_mode VARCHAR(16) NULL COMMENT '交易方式：F2F=面交 / EXPRESS=快递运费自理 / EXPRESS_PAID=包邮；NULL=未指定（历史行）' AFTER original_price_minor;
