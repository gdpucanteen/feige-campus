-- ARCH-008: 独立公告表，不再复用 SignUpActivity 表
-- 公告表 bbs_announcement

CREATE TABLE IF NOT EXISTS `bbs_announcement` (
    `id`          VARCHAR(32)  NOT NULL COMMENT '主键ID(UUID)',
    `title`       VARCHAR(200) NOT NULL COMMENT '标题',
    `content`     MEDIUMTEXT   NULL     COMMENT '内容', -- SQL-05-01修复: TEXT(64KB) 改为 MEDIUMTEXT(16MB)，防止长公告截断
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
