-- =====================================================
-- 03_page_builder_migration.sql
-- 页面编辑器 — DIY页面模板表
-- 适配 MySQL 8.4 LTS
-- SQL-03-01修复: 默认首页模板 JSON 使用标准 INSERT INTO ... VALUES 配合转义，提升可读性
-- =====================================================

-- 使用 IF NOT EXISTS 避免重复创建
CREATE TABLE IF NOT EXISTS `bbs_page_template` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `page_name`   VARCHAR(100) NOT NULL COMMENT '页面名称',
    `page_key`    VARCHAR(100) NOT NULL COMMENT '页面唯一标识',
    `page_type`   TINYINT      NOT NULL DEFAULT 1 COMMENT '页面类型: 0-首页, 1-自定义页, 2-活动页',
    `school_id`   INT          NOT NULL DEFAULT 0 COMMENT '所属学校，0=全局模板',
    `schema`      LONGTEXT     NULL     COMMENT '页面JSON Schema (组件树)',
    `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态: 0-草稿, 1-已发布',
    `create_by`   VARCHAR(64)  NULL     COMMENT '创建人ID',
    `update_by`   VARCHAR(64)  NULL     COMMENT '更新人ID',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0-未删除, 1-已删除',
    `version`     INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_page_school_key` (`school_id`,`page_key`),
    KEY `idx_status` (`status`),
    KEY `idx_page_type` (`page_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='DIY页面模板表';

-- SQL-03-01修复: 使用标准 INSERT INTO ... SELECT ... WHERE NOT EXISTS 配合 JSON 转义
-- 原实现中 JSON 内部使用单引号包裹双引号字符串，可读性差且容易出错
-- 改为使用 JSON_UNQUOTE 或直接使用双引号包裹 JSON 字符串，内部双引号用 \" 转义
INSERT INTO `bbs_page_template` (`page_name`, `page_key`, `page_type`, `schema`, `status`, `create_by`)
SELECT '首页', 'home', 0,
    JSON_ARRAY(
        JSON_OBJECT('id', 'block_1', 'type', 'search-bar', 'props', JSON_OBJECT('placeholder', '搜索帖子、商品...', 'bgColor', '#f5f5f5', 'textColor', '#999999', 'borderRadius', 20)),
        JSON_OBJECT('id', 'block_2', 'type', 'carousel', 'props', JSON_OBJECT('images', JSON_ARRAY(), 'height', 160, 'borderRadius', 8, 'interval', 3000, 'autoplay', true)),
        JSON_OBJECT('id', 'block_3', 'type', 'grid', 'props', JSON_OBJECT('columns', 4, 'items', JSON_ARRAY(
            JSON_OBJECT('icon', '🎒', 'text', '跑腿', 'url', '/package_errand/pages/errand-list/index'),
            JSON_OBJECT('icon', '🎉', 'text', '组局', 'url', '/package_trade/pages/party-list/index'),
            JSON_OBJECT('icon', '🛍️', 'text', '二手', 'url', '/package_trade/pages/secondhand/index'),
            JSON_OBJECT('icon', '📝', 'text', '发帖', 'url', '/pages/publish/index')
        ), 'bgColor', '#ffffff')),
        JSON_OBJECT('id', 'block_4', 'type', 'notice', 'props', JSON_OBJECT('text', '欢迎使用肥哥校园！', 'bgColor', '#fff7e6', 'textColor', '#fa8c16', 'icon', '📢')),
        JSON_OBJECT('id', 'block_5', 'type', 'tab-bar', 'props', JSON_OBJECT('tabs', JSON_ARRAY('最新', '热门', '关注'), 'activeColor', '#4f46e5', 'inactiveColor', '#999999')),
        JSON_OBJECT('id', 'block_6', 'type', 'post-list', 'props', JSON_OBJECT('plateId', '', 'pageSize', 10, 'layout', 'waterfall', 'showAuthor', true, 'showStats', true))
    ),
    1, 'system'
WHERE NOT EXISTS (SELECT 1 FROM `bbs_page_template` WHERE `page_key` = 'home');
