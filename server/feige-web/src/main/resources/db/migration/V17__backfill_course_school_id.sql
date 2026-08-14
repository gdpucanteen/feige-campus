-- ============================================
-- V17: T3.2 修复 — bbs_course_table 补建表 + school_id 回填
-- ============================================
-- 问题: 手动添加课程时 school_id 不落库，查询按 schoolId 过滤永远查不出
-- 修复: 1. 确保 bbs_course_table 表存在（V1 遗漏建表）
--       2. 回填存量坏数据: 通过 bbs_user.userId 关联获取 schoolId
-- ============================================

-- 1. 确保 bbs_course_table 表存在（V1 遗漏，此处补建）
-- 对齐 CourseTable.java: @TableName("bbs_course_table")，列名 snake_case
CREATE TABLE IF NOT EXISTS `bbs_course_table` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID去横线)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `course_name` VARCHAR(100) DEFAULT NULL COMMENT '课程名称',
    `course_code` VARCHAR(50) DEFAULT NULL COMMENT '课程编码',
    `teacher_name` VARCHAR(50) DEFAULT NULL COMMENT '教师姓名',
    `credits` DOUBLE DEFAULT NULL COMMENT '学分',
    `course_type` VARCHAR(50) DEFAULT NULL COMMENT '课程类型',
    `course_color` VARCHAR(20) DEFAULT NULL COMMENT '课程颜色(用于课表显示)',
    `remark` VARCHAR(500) DEFAULT NULL COMMENT '备注',
    `week_day` INT DEFAULT NULL COMMENT '星期几(1-7)',
    `section_start` INT DEFAULT NULL COMMENT '开始节次',
    `section_end` INT DEFAULT NULL COMMENT '结束节次',
    `start_week` INT DEFAULT NULL COMMENT '开始周',
    `end_week` INT DEFAULT NULL COMMENT '结束周',
    `location` VARCHAR(200) DEFAULT NULL COMMENT '上课地点',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` INT DEFAULT 0 COMMENT '逻辑删除: 0=未删除 1=已删除',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_school_id` (`school_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='课程表';

-- 2. 回填存量坏数据: school_id 为 NULL 或 0 的记录，通过 bbs_user 关联获取
-- 注意: bbs_user 使用 camelCase 列名(userId/schoolId)，bbs_course_table 使用 snake_case(user_id/school_id)
UPDATE `bbs_course_table` ct
INNER JOIN `bbs_user` u ON ct.`user_id` = u.`userId`
SET ct.`school_id` = u.`schoolId`
WHERE ct.`school_id` IS NULL OR ct.`school_id` = 0;
