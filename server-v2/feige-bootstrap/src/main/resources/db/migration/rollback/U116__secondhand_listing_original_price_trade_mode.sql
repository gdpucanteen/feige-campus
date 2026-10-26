-- U116：回滚 V116（secondhand_listing.original_price_minor / trade_mode 两列）。
-- 回滚是演练口径：DROP COLUMN 会丢掉已填写的原价/交易方式事实——仅在 V116 需要整体撤销时执行，
-- 正常运行周期不执行。

ALTER TABLE secondhand_listing
    DROP COLUMN trade_mode,
    DROP COLUMN original_price_minor;
