-- =====================================================
-- V40: 跑腿取送凭证照片 — 对标 pm-social-errand.md P2-1
-- 背景: 此前跑腿 accept/finish 均无凭证上传（表上仅有时间戳），
--       骑手履约无"取件/送达"照片留痕，发布者确认完成前无从核对。
-- 内容: bbs_errand_order 幂等补列:
--   ① pickup_photo_url  VARCHAR(512) — 取件凭证照片URL
--       （骑手接单后上传；服务端只存 URL，文件走既有 /v1/upload/image 安全控制）
--   ② deliver_photo_url VARCHAR(512) — 送达凭证照片URL
--       （送达时上传；confirmFinish 前后均可补传）
-- 安全约束（服务层实施）: 仅本单骑手(applicantId)可上传；
--       URL 必须为 https 且 ≤512 字符；详情接口对非双方查看者置空（复用 F1 脱敏）。
-- 双向评价说明: 无需 DDL — bbs_errand_rating 本为 rater_id/ratee_id 对称设计
--       （V16 建表，uk_order_rater(order_id, rater_id) 保证每评价人每单一条），
--       骑手评发布者复用同表插入 rater=骑手/ratee=发布者 的记录即可。
-- 幂等性: 补列经 information_schema 检查后用 PREPARE/EXECUTE 执行
--         （V32/V34/V37 同款模式），可重复执行。
-- 回滚: rollback/U40__rollback_errand_evidence_photos.sql
-- =====================================================

-- ===== ① bbs_errand_order.pickup_photo_url — 取件凭证照片 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND COLUMN_NAME = 'pickup_photo_url');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_errand_order` ADD COLUMN `pickup_photo_url` VARCHAR(512) DEFAULT NULL COMMENT ''取件凭证照片URL(骑手上传,https,≤512)'' AFTER `finish_time`',
    'SELECT ''pickup_photo_url column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② bbs_errand_order.deliver_photo_url — 送达凭证照片 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND COLUMN_NAME = 'deliver_photo_url');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_errand_order` ADD COLUMN `deliver_photo_url` VARCHAR(512) DEFAULT NULL COMMENT ''送达凭证照片URL(骑手上传,https,≤512)'' AFTER `pickup_photo_url`',
    'SELECT ''deliver_photo_url column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- =====================================================
-- 说明:
-- 1. 存量数据不回填: 历史订单无凭证可补，两列保持 NULL，前端按"未上传"展示。
-- 2. 允许重传覆盖: 骑手传错可重传（UPDATE 同列），最后一次上传为准；
--    状态 CAS（WHERE order_state IN 接单后状态）防止订单终结后被改写。
-- 3. 上传文件本体不经本表: 复用 OssController(/v1/upload/image) 既有安全控制，
--    此处只持久化 https URL。
-- =====================================================
