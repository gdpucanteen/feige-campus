-- =====================================================
-- 肥哥校园 — 数据库安全迁移脚本
-- 执行顺序: 1.结构变更 → 2.数据迁移 → 3.验证
-- G-7修复: 幂等化处理，避免在空数据库（表不存在）时报错
-- MySQL docker-entrypoint-initdb.d 在容器首次启动时执行
-- 此时核心表可能尚未创建（由 Flyway V1 创建），需要幂等处理
-- =====================================================

-- 1. 新增 phoneHash 列 (手机号HMAC哈希，用于等值查询)
-- G-7修复: 使用存储过程检查列是否存在，避免 ALTER TABLE 在表不存在时报错
DROP PROCEDURE IF EXISTS `add_phone_hash_column`;
DELIMITER //
CREATE PROCEDURE `add_phone_hash_column`()
BEGIN
    -- 检查表是否存在
    IF EXISTS (SELECT 1 FROM information_schema.TABLES 
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user') THEN
        -- 检查列是否已存在
        IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS 
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'phoneHash') THEN
-- P3-9修复: phoneHash 从 VARCHAR(128) 缩小到 VARCHAR(64)。
-- HMAC-SHA256 的 Base64 编码固定 44 字符，VARCHAR(64) 足够且节省索引空间。
ALTER TABLE bbs_user ADD COLUMN phoneHash VARCHAR(64) DEFAULT NULL COMMENT '手机号HMAC-SHA256哈希' AFTER phone;
            SELECT 'phoneHash column added' AS info;
        ELSE
            SELECT 'phoneHash column already exists' AS info;
        END IF;
    ELSE
        -- 表不存在（新数据库，Flyway 尚未运行），跳过
        SELECT 'bbs_user table not found, skipping (Flyway will create it)' AS info;
    END IF;
END //
DELIMITER ;
CALL `add_phone_hash_column`();
DROP PROCEDURE IF EXISTS `add_phone_hash_column`;

-- 2. 新增 schoolId 列 (如果不存在)
-- G-7修复: 幂等处理
DROP PROCEDURE IF EXISTS `add_school_id_column`;
DELIMITER //
CREATE PROCEDURE `add_school_id_column`()
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.TABLES 
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user') THEN
        IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS 
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'schoolId') THEN
-- P3-10修复: 添加 CHECK 约束确保 schoolId >= 0，防止负值跨校数据泄露
            ALTER TABLE bbs_user ADD COLUMN schoolId INT DEFAULT 0 COMMENT '学校ID' AFTER scores;
            SELECT 'schoolId column added' AS info;
        ELSE
            SELECT 'schoolId column already exists' AS info;
        END IF;
        -- P3-10修复: 添加 CHECK 约束确保 schoolId >= 0
        IF NOT EXISTS (SELECT 1 FROM information_schema.TABLE_CONSTRAINTS
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND CONSTRAINT_NAME = 'chk_school_id_nonneg') THEN
            ALTER TABLE bbs_user ADD CONSTRAINT chk_school_id_nonneg CHECK (schoolId >= 0);
            SELECT 'schoolId CHECK constraint added' AS info;
        ELSE
            SELECT 'schoolId CHECK constraint already exists' AS info;
        END IF;
    ELSE
        SELECT 'bbs_user table not found, skipping (Flyway will create it)' AS info;
    END IF;
END //
DELIMITER ;
CALL `add_school_id_column`();
DROP PROCEDURE IF EXISTS `add_school_id_column`;

-- 3. 为 phoneHash 创建索引（加速手机号登录查询）
-- G-7修复: 使用存储过程检查索引是否存在
DROP PROCEDURE IF EXISTS `add_phone_hash_index`;
DELIMITER //
CREATE PROCEDURE `add_phone_hash_index`()
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.TABLES 
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user') THEN
        IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS 
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND INDEX_NAME = 'idx_user_phone_hash') THEN
            CREATE INDEX idx_user_phone_hash ON bbs_user(phoneHash);
            SELECT 'idx_user_phone_hash index created' AS info;
        ELSE
            SELECT 'idx_user_phone_hash index already exists' AS info;
        END IF;
    ELSE
        SELECT 'bbs_user table not found, skipping index creation' AS info;
    END IF;
END //
DELIMITER ;
CALL `add_phone_hash_index`();
DROP PROCEDURE IF EXISTS `add_phone_hash_index`;

-- =====================================================
-- 注意: phoneHash 的值需要由应用层填充
-- 应用启动后，调用管理员接口 /v1/admin/migrate-passwords 迁移密码
-- phoneHash 的填充需要在应用层通过 HMAC-SHA256 计算后回填
-- =====================================================
