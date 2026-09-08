-- ============================================
-- V_sharding_001: 分表 DDL 自动创建脚本
-- INFRA-054: ShardingSphere 分表结构自动初始化
-- 执行方式: ShardingFlywayConfig 自动执行（不再需要手动运行）
-- ============================================

-- ===== 1. content 表: 16 张分表 (feige_content.content_0 ~ content_15) =====
DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_content_shards()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 16 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS feige_content.content_', i, ' LIKE bbs_feige.bbs_content');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_content_shards();
DROP PROCEDURE IF EXISTS create_content_shards;

-- ===== 2. comment 表: 32 张分表 (feige_content.comment_0 ~ comment_31) =====
DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_comment_shards()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 32 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS feige_content.comment_', i, ' LIKE bbs_feige.bbs_comment');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_comment_shards();
DROP PROCEDURE IF EXISTS create_comment_shards;

-- ===== 3. chat 表: 64 张分表 (feige_social.chat_0 ~ chat_63) =====
-- SHARD-004: 分片列为 senderId
DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_chat_shards()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 64 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS feige_social.chat_', i, ' LIKE bbs_feige.bbs_chat');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_chat_shards();
DROP PROCEDURE IF EXISTS create_chat_shards;

-- ===== 4. login_record 表: 8 张分表 (feige_user.login_record_0 ~ login_record_7) =====
-- R05待办修复: 实体真实表为 bbs_loginrecord（LoginRecord.java @TableName），
-- 原 LIKE bbs_login_record 引用不存在的表导致分表创建失败
DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_login_record_shards()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 8 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS feige_user.login_record_', i, ' LIKE bbs_feige.bbs_loginrecord');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_login_record_shards();
DROP PROCEDURE IF EXISTS create_login_record_shards;

-- ===== 5. errand_order 表: 8 张分表 (feige_errand.errand_order_0 ~ errand_order_7) =====
DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_errand_order_shards()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 8 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS feige_errand.errand_order_', i, ' LIKE bbs_feige.bbs_errand_order');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_errand_order_shards();
DROP PROCEDURE IF EXISTS create_errand_order_shards;

-- ===== 6. pay_record 表: 8 张分表 (feige_payment.pay_record_0 ~ pay_record_7) =====
DELIMITER $$
CREATE PROCEDURE IF NOT EXISTS create_pay_record_shards()
BEGIN
    DECLARE i INT DEFAULT 0;
    WHILE i < 8 DO
        SET @sql = CONCAT('CREATE TABLE IF NOT EXISTS feige_payment.pay_record_', i, ' LIKE bbs_feige.bbs_pay_record');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
        SET i = i + 1;
    END WHILE;
END$$
DELIMITER ;
CALL create_pay_record_shards();
DROP PROCEDURE IF EXISTS create_pay_record_shards;
