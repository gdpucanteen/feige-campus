-- U153：回滚 V153（删除二手商品人工排序列与索引）
-- rank 是 MySQL 8 保留字，标识符一律加反引号（见 V153 注释）。
ALTER TABLE secondhand_listing
    DROP KEY idx_listing_rank;

ALTER TABLE secondhand_listing
    DROP COLUMN `rank`;
