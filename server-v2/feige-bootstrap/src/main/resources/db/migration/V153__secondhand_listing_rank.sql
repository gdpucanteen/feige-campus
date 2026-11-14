-- V153（小程序管理 P2-3，2026-11-07）：二手商品「人工排序位」。
-- 浏览列表原有三种排序（LATEST / PRICE_ASC / PRICE_DESC / RATING_DESC）都是"由数据自己说话"，
-- 管理员无法把一条重要商品挪到前面。这里加一个可空的排序列：NULL = 未编排（排在所有已编排之后），
-- 已编排的按 rank 升序、同 rank 按 id 升序。
-- 列可空而不是 DEFAULT 0：0 会让所有历史商品挤在同一个键上，"没编排过"和"编排到第 0 位"就分不开。
-- 索引带 tenant_id 前缀，与 ON_SALE 浏览查询的既有收口一致（跨校不会读到别校的排序位）。
-- 注意：列名 rank 是 MySQL 8 的保留字（窗口函数 RANK()），DDL 里必须加反引号，
-- 否则解析阶段就报 42000 语法错误，整条迁移失败、应用反复重启（2026-11-09 在 staging 实测踩到）。
ALTER TABLE secondhand_listing
    ADD COLUMN `rank` INT NULL COMMENT '人工排序位：NULL 未编排，升序展示';

ALTER TABLE secondhand_listing
    ADD KEY idx_listing_rank (tenant_id, `rank`);
