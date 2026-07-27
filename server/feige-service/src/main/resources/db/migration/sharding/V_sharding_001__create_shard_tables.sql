-- ============================================================
-- 肥哥校园 — 分库分表迁移脚本
-- 按限界上下文创建 8 个独立数据库及分表
-- ============================================================

-- ===== 1. 创建 8 个独立数据库 =====
CREATE DATABASE IF NOT EXISTS feige_user       DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_content    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_social     DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_trade      DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_errand     DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_payment    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_operation  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS feige_course     DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

-- ===== 2. 授权 feige_app 用户访问所有库 =====
GRANT ALL PRIVILEGES ON feige_user.*       TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_content.*    TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_social.*     TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_trade.*      TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_errand.*     TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_payment.*    TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_operation.*  TO 'feige_app'@'%';
GRANT ALL PRIVILEGES ON feige_course.*     TO 'feige_app'@'%';
FLUSH PRIVILEGES;

-- ===== 3. feige_content 库: content 分 16 表 =====
USE feige_content;

-- content_0 ~ content_15
-- 使用存储过程批量创建分表
DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_content_shard_tables()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 16 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS content_', i, ' LIKE content');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_content_shard_tables();
DROP PROCEDURE IF EXISTS create_content_shard_tables;

-- comment_0 ~ comment_31
DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_comment_shard_tables()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 32 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS comment_', i, ' LIKE comment');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_comment_shard_tables();
DROP PROCEDURE IF EXISTS create_comment_shard_tables;

-- ===== 4. feige_social 库: chat 分 64 表 =====
USE feige_social;

DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_chat_shard_tables()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 64 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS chat_', i, ' LIKE chat');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_chat_shard_tables();
DROP PROCEDURE IF EXISTS create_chat_shard_tables;

-- ===== 5. feige_user 库: login_record 分 8 表 =====
USE feige_user;

DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_login_record_shard_tables()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 8 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS login_record_', i, ' LIKE login_record');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_login_record_shard_tables();
DROP PROCEDURE IF EXISTS create_login_record_shard_tables;

-- ===== 6. feige_errand 库: errand_order 分 8 表 =====
USE feige_errand;

DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_errand_order_shard_tables()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 8 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS errand_order_', i, ' LIKE errand_order');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_errand_order_shard_tables();
DROP PROCEDURE IF EXISTS create_errand_order_shard_tables;

-- ===== 7. feige_payment 库: pay_record 分 8 表 =====
USE feige_payment;

DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_pay_record_shard_tables()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 8 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS pay_record_', i, ' LIKE pay_record');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_pay_record_shard_tables();
DROP PROCEDURE IF EXISTS create_pay_record_shard_tables;

-- ===== 8. 验证 =====
SELECT 'content shards' AS item, COUNT(*) AS cnt FROM information_schema.tables WHERE table_schema='feige_content' AND table_name LIKE 'content_%' AND table_name NOT LIKE 'comment_%'
UNION ALL
SELECT 'comment shards', COUNT(*) FROM information_schema.tables WHERE table_schema='feige_content' AND table_name LIKE 'comment_%'
UNION ALL
SELECT 'chat shards', COUNT(*) FROM information_schema.tables WHERE table_schema='feige_social' AND table_name LIKE 'chat_%'
UNION ALL
SELECT 'login_record shards', COUNT(*) FROM information_schema.tables WHERE table_schema='feige_user' AND table_name LIKE 'login_record_%'
UNION ALL
SELECT 'errand_order shards', COUNT(*) FROM information_schema.tables WHERE table_schema='feige_errand' AND table_name LIKE 'errand_order_%'
UNION ALL
SELECT 'pay_record shards', COUNT(*) FROM information_schema.tables WHERE table_schema='feige_payment' AND table_name LIKE 'pay_record_%';
