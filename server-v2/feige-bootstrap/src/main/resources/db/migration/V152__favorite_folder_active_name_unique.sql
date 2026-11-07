-- V152（论坛审查 P2 收尾，2026-11-07）：收藏夹同名竞态的唯一键兜底。
-- 服务层 create 的"同名重放"语义（trim 后逐字相等）是顺序判重——并发创建同名夹时
-- COUNT-then-INSERT 窗口里两个 INSERT 都能成功，造出两个同名夹。唯一键把并发压回
-- 1062，服务层转重放读回（与顺序路径同语义）；rename 撞键维持既有 409。
-- 函数键部分：deleted_at IS NULL 时取 name（ACTIVE 唯一），软删行取 NULL（MySQL 唯一索引
-- 对 NULL 不判重 → 软删夹不限同名重建，与 ownedBy 未删过滤的既有语义一致）。
-- ⚠ 函数唯一键要求 MySQL 8.0.13+（基线 8.4 ✓）。存量同名 ACTIVE 行会让本迁移失败：
--    上线前若存在历史脏数据需先人工去重（staging 当前无生产数据，登记为发布检查项）。
ALTER TABLE favorite_folder
    ADD UNIQUE KEY uk_folder_active_name (tenant_id, account_id, (IF(deleted_at IS NULL, name, NULL)));
