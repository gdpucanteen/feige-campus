-- U169：撤回 V169 加的商品重量列。
-- 回滚即"重量不再是商品事实"，之后的发布与详情回到"没有重量"的旧行为；历史商品行本来就没有这个值，
-- 所以直接丢列不会丢任何业务事实（跑腿费的取价口在估算端点，不依赖本列存在）。
ALTER TABLE secondhand_listing DROP COLUMN weight_grams;
