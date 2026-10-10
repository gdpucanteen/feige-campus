-- V76: 二手商品交易地点（卖家声明的校内交易/自提参考点）。
--
-- 背景：二手闲置的地址选择器此前只在买家下单侧（secondhand_order.pickup_address，V70）——
-- 买家能声明"我去哪儿取"，商品本身却表达不了"卖家希望在哪交"。校园当面交易是主路径，
-- 本迁移给 secondhand_listing 补一列 trade_location（≤120，选填）：
-- 卖家发布/编辑时从地址簿带入或手填，商品详情对买家展示，下单时作为自取地点参考。
-- 与保价/物流无关，只是地点声明事实；历史行 NULL 如实保留。

ALTER TABLE secondhand_listing
    ADD COLUMN trade_location VARCHAR(120) NULL COMMENT '卖家声明的校内交易/自提地点（选填，地址簿带入或手填）' AFTER category;
