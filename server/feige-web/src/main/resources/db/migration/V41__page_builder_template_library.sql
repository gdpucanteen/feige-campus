-- V42: 页面装修编辑器云端模板库（pm-editor P1-6）。
-- bbs_page_template 存储的是页面本体（草稿/发布/版本），不复用、不污染；
-- 可复用模板独立成表，schema 在服务边界经 canonicalSchema 校验后入库
-- （与 PageTemplateService.parsePageSchema 等价校验同一入口，≤500KB / ≤100 块 / URL 安全）。
-- 语句幂等（CREATE TABLE IF NOT EXISTS），可在升级环境重复执行。

CREATE TABLE IF NOT EXISTS `bbs_page_builder_template` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '模板ID',
    `name` VARCHAR(60) NOT NULL COMMENT '模板名称',
    `description` VARCHAR(255) NULL COMMENT '模板描述',
    `schema` MEDIUMTEXT NOT NULL COMMENT '页面 schema JSON（服务端归一化后的规范形态）',
    `thumb_url` VARCHAR(500) NULL COMMENT '缩略图 URL',
    `creator_id` VARCHAR(64) NOT NULL COMMENT '创建人（管理员账号标识）',
    `school_id` INT NOT NULL DEFAULT 0 COMMENT '所属学校，0=平台全局',
    `is_official` TINYINT NOT NULL DEFAULT 0 COMMENT '1=官方模板（跨校可见）',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0-未删除, 1-已删除',
    PRIMARY KEY (`id`),
    KEY `idx_pb_template_school_official` (`school_id`, `is_official`, `update_time` DESC),
    KEY `idx_pb_template_creator` (`creator_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='页面装修云端模板库';
