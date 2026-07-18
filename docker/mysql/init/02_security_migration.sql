-- =====================================================
-- 肥哥校园 — 数据库安全迁移脚本
-- 执行顺序: 1.结构变更 → 2.数据迁移 → 3.验证
-- =====================================================

-- 1. 新增 phoneHash 列 (手机号HMAC哈希，用于等值查询)
ALTER TABLE bbs_user ADD COLUMN phoneHash VARCHAR(128) DEFAULT NULL COMMENT '手机号HMAC-SHA256哈希' AFTER phone;

-- 2. 新增 schoolId 列 (如果不存在)
-- 注意: 如果旧表已有 schoolId 列则跳过此步
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS 
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'schoolId');
SET @sql = IF(@col_exists = 0, 
    'ALTER TABLE bbs_user ADD COLUMN schoolId INT DEFAULT 0 COMMENT ''学校ID'' AFTER scores', 
    'SELECT ''schoolId column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3. 为 phoneHash 创建索引（加速手机号登录查询）
CREATE INDEX idx_user_phone_hash ON bbs_user(phoneHash);

-- =====================================================
-- 注意: phoneHash 的值需要由应用层填充
-- 应用启动后，调用管理员接口 /v1/admin/migrate-passwords 迁移密码
-- phoneHash 的填充需要在应用层通过 HMAC-SHA256 计算后回填
-- =====================================================
