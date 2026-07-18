-- V3: 全局逻辑删除列 + bbs_comment 补 school_id 列
-- ============================================================

-- 1. 为业务表添加 deleted 列（逻辑删除标记，0=未删除, 1=已删除）
-- 使用 IF NOT EXISTS 确保可重复执行

-- 帖子/内容相关
ALTER TABLE bbs_content ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_comment ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_plate ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_inform ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';

-- 跑腿/任务相关
ALTER TABLE bbs_errand_order ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_task_order ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_task_order_applicant ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';

-- 二手交易相关
ALTER TABLE bbs_secondhand ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_secondhand_chat ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';

-- 组局相关
ALTER TABLE bbs_party ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_party_join ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_party_kind ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';

-- 抽奖相关
ALTER TABLE bbs_lottery_activity ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_lottery_prize ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_lottery_participant ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';

-- 评分相关
ALTER TABLE bbs_rating_category ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_rating_object ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
ALTER TABLE bbs_user_rating ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';

-- 报名活动
ALTER TABLE bbs_sign_up_activity ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';

-- 课表
ALTER TABLE bbs_course_table ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';

-- 悬赏
ALTER TABLE bbs_reward ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';

-- 投票
ALTER TABLE bbs_vote ADD COLUMN IF NOT EXISTS deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';

-- 2. 为 bbs_comment 补充 school_id 列（多租户隔离）
-- bbs_comment 原表无 school_id 列，需通过 contentId 关联 bbs_content.school_id 回填
ALTER TABLE bbs_comment ADD COLUMN IF NOT EXISTS school_id INT NOT NULL DEFAULT 0 COMMENT '学校ID(多租户)';

-- 回填已有评论的 school_id（通过关联 bbs_content 表）
UPDATE bbs_comment c
INNER JOIN bbs_content ct ON c.content_id = ct.content_id
SET c.school_id = ct.school_id
WHERE c.school_id = 0;

-- 添加索引以便多租户查询
CREATE INDEX IF NOT EXISTS idx_comment_school_id ON bbs_comment(school_id);

-- 3. 为关键业务表添加 deleted 索引（提升逻辑删除查询性能）
CREATE INDEX IF NOT EXISTS idx_content_deleted ON bbs_content(deleted);
CREATE INDEX IF NOT EXISTS idx_errand_deleted ON bbs_errand_order(deleted);
CREATE INDEX IF NOT EXISTS idx_secondhand_deleted ON bbs_secondhand(deleted);
CREATE INDEX IF NOT EXISTS idx_party_deleted ON bbs_party(deleted);
