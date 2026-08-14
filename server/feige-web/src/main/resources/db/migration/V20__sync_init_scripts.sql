-- ============================================
-- V20: 补全 init 脚本中的表和列定义 (G-7修复)
-- ============================================
-- G-7修复: docker/mysql/init/ 中的 SQL 脚本在 MySQL 容器首次初始化时执行
-- 但对于已有数据库（MySQL 数据卷已存在）或通过 Flyway 管理的新环境，
-- init 脚本不会再次执行，导致以下表/列缺失：
--   1. bbs_page_template 表 (由 03_page_builder_migration.sql 创建)
--   2. bbs_announcement 表 (由 05_announcement_migration.sql 创建)
--   3. bbs_content.topicTags 列 (由 06_topic_tags_migration.sql 创建)
--   4. bbs_content.idx_content_topic_tags 索引
-- 本迁移确保 Flyway 迁移链完整，不依赖 docker init 脚本
-- G-7兼容性修复: Flyway 不支持 DELIMITER 语法，改用 MySQL 8.x 原生幂等语法
-- ============================================

-- ===== 1. 页面编辑器模板表 (幂等) =====
CREATE TABLE IF NOT EXISTS `bbs_page_template` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `page_name`   VARCHAR(100) NOT NULL COMMENT '页面名称',
    `page_key`    VARCHAR(100) NOT NULL COMMENT '页面唯一标识',
    `page_type`   TINYINT      NOT NULL DEFAULT 1 COMMENT '页面类型: 0-首页, 1-自定义页, 2-活动页',
    `schema`      LONGTEXT     NULL     COMMENT '页面JSON Schema (组件树)',
    `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态: 0-草稿, 1-已发布',
    `create_by`   VARCHAR(64)  NULL     COMMENT '创建人ID',
    `update_by`   VARCHAR(64)  NULL     COMMENT '更新人ID',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0-未删除, 1-已删除',
    `version`     INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_page_key` (`page_key`),
    KEY `idx_status` (`status`),
    KEY `idx_page_type` (`page_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='DIY页面模板表';

-- 插入默认首页模板（幂等：仅当 home 不存在时插入）
INSERT INTO `bbs_page_template` (`page_name`, `page_key`, `page_type`, `schema`, `status`, `create_by`)
SELECT '首页', 'home', 0, '[
  {"id":"block_1","type":"search-bar","props":{"placeholder":"搜索帖子、商品...","bgColor":"#f5f5f5","textColor":"#999999","borderRadius":20}},
  {"id":"block_2","type":"carousel","props":{"images":[],"height":160,"borderRadius":8,"interval":3000,"autoplay":true}},
  {"id":"block_3","type":"grid","props":{"columns":4,"items":[{"icon":"🎒","text":"跑腿","url":"/package_errand/pages/errand-list/index"},{"icon":"🎉","text":"组局","url":"/package_trade/pages/party-list/index"},{"icon":"🛍️","text":"二手","url":"/package_trade/pages/secondhand/index"},{"icon":"📝","text":"发帖","url":"/pages/publish/index"}],"bgColor":"#ffffff"}},
  {"id":"block_4","type":"notice","props":{"text":"欢迎使用肥哥校园！","bgColor":"#fff7e6","textColor":"#fa8c16","icon":"📢"}},
  {"id":"block_5","type":"tab-bar","props":{"tabs":["最新","热门","关注"],"activeColor":"#4f46e5","inactiveColor":"#999999"}},
  {"id":"block_6","type":"post-list","props":{"plateId":"","pageSize":10,"layout":"waterfall","showAuthor":true,"showStats":true}}
]', 1, 'system'
WHERE NOT EXISTS (SELECT 1 FROM `bbs_page_template` WHERE `page_key` = 'home');

-- ===== 2. 公告表 (幂等) =====
CREATE TABLE IF NOT EXISTS `bbs_announcement` (
    `id`          VARCHAR(32)  NOT NULL COMMENT '主键ID(UUID)',
    `title`       VARCHAR(200) NOT NULL COMMENT '标题',
    `content`     TEXT         NULL     COMMENT '内容',
    `type`        INT          NOT NULL DEFAULT 1 COMMENT '公告类型: 1=系统公告 2=活动公告 3=维护通知',
    `schoolId`    INT          NOT NULL DEFAULT 0 COMMENT '学校ID，0=全局公告',
    `state`       INT          NOT NULL DEFAULT 0 COMMENT '状态: 0=草稿 1=已发布 2=已下架',
    `sortWeight`  INT          NOT NULL DEFAULT 0 COMMENT '排序权重，越大越靠前',
    `createBy`    VARCHAR(32)  NULL     COMMENT '创建人ID',
    `createTime`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0-未删除 1-已删除',
    PRIMARY KEY (`id`),
    INDEX `idx_school_state` (`schoolId`, `state`),
    INDEX `idx_type_state` (`type`, `state`),
    INDEX `idx_create_time` (`createTime` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='公告表 — ARCH-008 独立表';

-- ===== 3. bbs_content.topicTags 列 (幂等) =====
-- Flyway 不支持 DELIMITER 语法，改用 MySQL 8.x 的 ADD COLUMN IF NOT EXISTS
-- MySQL 8.x 支持 ALTER TABLE ... ADD COLUMN IF NOT EXISTS 语法（从 8.0.29 开始）
-- 但为兼容更早版本，使用 prepared statement 检查列是否存在

-- 检查 topicTags 列是否存在
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS 
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND COLUMN_NAME = 'topicTags');

-- 如果列不存在，执行 ALTER TABLE ADD COLUMN
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_content` ADD COLUMN `topicTags` VARCHAR(120) DEFAULT NULL COMMENT ''话题标签(逗号分隔)'' AFTER `mediaType`',
    'SELECT ''topicTags column already exists'' AS info');

PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 检查索引是否存在
SET @idx_exists = (SELECT COUNT(*) FROM information_schema.STATISTICS 
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_topic_tags');

-- 如果索引不存在，创建索引
SET @sql = IF(@idx_exists = 0,
    'CREATE INDEX `idx_content_topic_tags` ON `bbs_content` (`topicTags`)',
    'SELECT ''idx_content_topic_tags index already exists'' AS info');

PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
