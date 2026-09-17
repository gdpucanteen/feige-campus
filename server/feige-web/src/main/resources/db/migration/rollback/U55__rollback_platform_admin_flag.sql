-- U55: 回滚 V55__platform_admin_flag.sql
-- 还原: bbs_user.isPlatformAdmin 列（守卫删列）。
--
-- 【v6-r1 修复（V6-R1-2, P1）模式】MySQL 8.4 不支持 `DROP COLUMN IF EXISTS`；
-- 统一使用 information_schema 探测 + PREPARE/EXECUTE 幂等守卫（对齐 U13/U38/U50/U54）。
--
-- 数据安全: isPlatformAdmin 为派生标记（userType>=3 且 schoolId=0/NULL 哨兵口径），
--           删列不丢失任何不可再生的业务数据；回滚后 SecurityUtils.isSuperAdmin 退回
--           纯 `schoolId=0` 哨兵判定（V3-R1-6 修复前的行为）。

-- ===== 1) bbs_user: 守卫删除 isPlatformAdmin 列 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'isPlatformAdmin');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_user` DROP COLUMN `isPlatformAdmin`',
    'SELECT ''bbs_user.isPlatformAdmin not exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
