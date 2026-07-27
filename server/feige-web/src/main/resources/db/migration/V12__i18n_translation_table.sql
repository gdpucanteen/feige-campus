-- ============================================================
-- V12: 国际化翻译表
-- 用于存储动态内容的翻译 (板块名称、公告、活动等)
-- 静态错误码翻译通过 messages_*.properties 实现，此表用于业务数据翻译
-- ============================================================

-- 国际化翻译表
CREATE TABLE IF NOT EXISTS `i18n_translation` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `entity_type`    VARCHAR(64)  NOT NULL                COMMENT '实体类型: plate, announcement, activity等',
    `entity_id`      BIGINT       NOT NULL                COMMENT '实体ID',
    `field_name`     VARCHAR(128) NOT NULL DEFAULT 'name' COMMENT '翻译字段名',
    `locale`         VARCHAR(10)  NOT NULL                COMMENT '语言代码: zh-CN, en-US, zh-TW, ja-JP',
    `translation`    TEXT         NOT NULL                COMMENT '翻译内容',
    `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `created_by`     BIGINT       DEFAULT NULL            COMMENT '创建人',
    `updated_by`     BIGINT       DEFAULT NULL            COMMENT '更新人',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_entity_field_locale` (`entity_type`, `entity_id`, `field_name`, `locale`),
    KEY `idx_entity_type_id` (`entity_type`, `entity_id`),
    KEY `idx_locale` (`locale`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='国际化翻译表';

-- 支持的语言配置表
CREATE TABLE IF NOT EXISTS `i18n_locale` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `locale_code`    VARCHAR(10)  NOT NULL                COMMENT '语言代码: zh-CN, en-US, zh-TW, ja-JP',
    `locale_name`    VARCHAR(64)  NOT NULL                COMMENT '语言名称(本地语言)',
    `locale_name_en` VARCHAR(64)  NOT NULL                COMMENT '语言名称(英文)',
    `is_enabled`     TINYINT(1)   NOT NULL DEFAULT 1      COMMENT '是否启用: 0=禁用, 1=启用',
    `sort_order`     INT          NOT NULL DEFAULT 0      COMMENT '排序',
    `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_locale_code` (`locale_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='支持的语言配置';

-- 初始化支持的语言
INSERT INTO `i18n_locale` (`locale_code`, `locale_name`, `locale_name_en`, `is_enabled`, `sort_order`) VALUES
    ('zh-CN', '简体中文', 'Simplified Chinese', 1, 1),
    ('en-US', 'English', 'English',             1, 2),
    ('zh-TW', '繁體中文', 'Traditional Chinese', 1, 3),
    ('ja-JP', '日本語',   'Japanese',            1, 4)
ON DUPLICATE KEY UPDATE `locale_name` = VALUES(`locale_name`);
