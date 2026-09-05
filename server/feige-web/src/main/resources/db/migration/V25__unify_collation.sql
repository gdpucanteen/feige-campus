-- ROBUST-09修复: 统一数据库排序规则为 utf8mb4_0900_ai_ci
-- 问题: 同库不同表排序规则不一致 (utf8mb4_unicode_ci vs utf8mb4_0900_ai_ci)，JOIN 时可能冲突
-- 修复: 将所有 utf8mb4_unicode_ci 表转换为 utf8mb4_0900_ai_ci (MySQL 8.0+ 默认排序规则)

-- 注意: ALTER TABLE ... CONVERT TO CHARACTER SET 会锁表，请在低峰期执行
-- 对于大表，建议使用 pt-online-schema-change 或 gh-ost 在线DDL工具

-- 生成动态 SQL 批量转换所有不匹配的表
-- 此脚本会查找所有使用 utf8mb4_unicode_ci 的表并转换为 utf8mb4_0900_ai_ci
DELIMITER $$
DROP PROCEDURE IF EXISTS `feige_unify_collation`$$
CREATE PROCEDURE `feige_unify_collation`()
BEGIN
    DECLARE done INT DEFAULT FALSE;
    DECLARE tbl_name VARCHAR(255);
    DECLARE cur CURSOR FOR
        SELECT TABLE_NAME
        FROM INFORMATION_SCHEMA.TABLES
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_COLLATION = 'utf8mb4_unicode_ci';
    DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = TRUE;
    
    OPEN cur;
    read_loop: LOOP
        FETCH cur INTO tbl_name;
        IF done THEN
            LEAVE read_loop;
        END IF;
        SET @sql = CONCAT('ALTER TABLE `', tbl_name, '` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci');
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END LOOP;
    CLOSE cur;
END$$
CALL `feige_unify_collation`()$$
DROP PROCEDURE `feige_unify_collation`$$
DELIMITER ;

-- 同时统一数据库默认排序规则
ALTER DATABASE CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
