-- =====================================================
-- U40: 回滚 V40（跑腿取送凭证照片列）
-- 幂等: 经 information_schema 检查后再 DROP（列不存在时跳过）
-- 注意: DROP 会丢失已上传的凭证 URL（文件本体在 OSS，不受影响）。
--       仅在维护窗口执行；回滚后骑手上传凭证接口将因列缺失报错，
--       需同步回滚应用版本。
-- =====================================================

-- ===== ① bbs_errand_order.pickup_photo_url =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND COLUMN_NAME = 'pickup_photo_url');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_errand_order` DROP COLUMN `pickup_photo_url`',
    'SELECT ''pickup_photo_url column not exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② bbs_errand_order.deliver_photo_url =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND COLUMN_NAME = 'deliver_photo_url');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_errand_order` DROP COLUMN `deliver_photo_url`',
    'SELECT ''deliver_photo_url column not exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
