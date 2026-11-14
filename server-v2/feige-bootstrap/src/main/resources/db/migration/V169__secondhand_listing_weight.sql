-- V169（2026-11-09）：二手商品重量（克）。
--
-- 背景（owner 口径）：跑腿费按"几公斤以下多少钱"的档位算，买家下单时就要看到
-- "商品 ¥50 + 预估运费 ¥5 = ¥55"这一张合票。重量不落库，买家永远只能看到一个待定的钱数，
-- 所以重量是**商品事实**，和标题、价格一样在发布时确定。
--
-- 为什么是 0 而不是 NULL 作为"没填"：
--   NOT NULL DEFAULT 0 让读取侧永远不需要区分"没填"和"null"，也不会出现"NULL 被当成 0 档"
--   这种只有真库才暴露的坑；历史行由 DEFAULT 自动补 0，一条 UPDATE 都不用写。
-- 上限不在列上：1 吨的上限由聚合构造器与估算端点同口径把关（列宽 INT 足以容纳 100 万克）。
ALTER TABLE secondhand_listing
    ADD COLUMN weight_grams INT NOT NULL DEFAULT 0
        COMMENT '商品重量（克）：0=卖家没填；跑腿费按后台公斤档位取价'
        AFTER trade_mode;
