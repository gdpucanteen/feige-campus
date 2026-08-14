-- 话题/标签系统迁移 (BUG-P2-5)
-- 为 bbs_content 表添加 topicTags 字段
-- 逗号分隔字符串，如 "考研,实习,交友"，最多5个标签，每个标签最多20字符
-- G-7修复: 幂等化处理，避免在空数据库（表不存在）时报错
-- MySQL docker-entrypoint-initdb.d 在容器首次启动时执行
-- 此时核心表可能尚未创建（由 Flyway V1 创建），需要幂等处理

-- G-7修复: 使用存储过程检查表和列是否存在
DROP PROCEDURE IF EXISTS `add_topic_tags_column`;
DELIMITER //
CREATE PROCEDURE `add_topic_tags_column`()
BEGIN
    -- 检查表是否存在
    IF EXISTS (SELECT 1 FROM information_schema.TABLES 
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content') THEN
        -- 检查列是否已存在
        IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS 
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND COLUMN_NAME = 'topicTags') THEN
            ALTER TABLE bbs_content ADD COLUMN topicTags VARCHAR(120) DEFAULT NULL COMMENT '话题标签(逗号分隔)' AFTER mediaType;
            SELECT 'topicTags column added' AS info;
        ELSE
            SELECT 'topicTags column already exists' AS info;
        END IF;
        -- 检查索引是否已存在
        IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS 
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_topic_tags') THEN
            -- MySQL 8.4 支持 WHERE 子句的函数索引，但此处使用普通索引确保兼容
            CREATE INDEX idx_content_topic_tags ON bbs_content (topicTags);
            SELECT 'idx_content_topic_tags index created' AS info;
        ELSE
            SELECT 'idx_content_topic_tags index already exists' AS info;
        END IF;
    ELSE
        -- 表不存在（新数据库，Flyway 尚未运行），跳过
        SELECT 'bbs_content table not found, skipping (Flyway will create it)' AS info;
    END IF;
END //
DELIMITER ;
CALL `add_topic_tags_column`();
DROP PROCEDURE IF EXISTS `add_topic_tags_column`;
