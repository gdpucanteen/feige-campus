-- P2-11: 用户等级体系 — 成长值与等级表
-- 成长值独立于积分(scores)，由发帖/评论/被赞/签到/在线时长等加权累计
-- 等级头衔参考贴吧1-18级体系，校园场景精简为10级

CREATE TABLE IF NOT EXISTS `bbs_user_level` (
    `user_id`       VARCHAR(32)   NOT NULL COMMENT '用户ID',
    `growth_value`  INT           NOT NULL DEFAULT 0 COMMENT '成长值',
    `level`         INT           NOT NULL DEFAULT 1 COMMENT '当前等级 1-10',
    `total_posts`   INT           NOT NULL DEFAULT 0 COMMENT '累计发帖数',
    `total_comments` INT          NOT NULL DEFAULT 0 COMMENT '累计评论数',
    `total_liked`   INT           NOT NULL DEFAULT 0 COMMENT '累计被赞数',
    `total_signin_days` INT       NOT NULL DEFAULT 0 COMMENT '累计签到天数',
    `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`user_id`),
    KEY `idx_level` (`level`),
    KEY `idx_growth` (`growth_value`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户等级表';

-- P2-12: 勋章系统
CREATE TABLE IF NOT EXISTS `bbs_badge` (
    `id`            VARCHAR(64)   NOT NULL COMMENT '勋章ID',
    `name`          VARCHAR(100)  NOT NULL COMMENT '勋章名称',
    `description`   VARCHAR(500)  DEFAULT NULL COMMENT '勋章描述',
    `icon_url`      VARCHAR(512)  DEFAULT NULL COMMENT '勋章图标URL',
    `category`      VARCHAR(50)   NOT NULL DEFAULT 'achievement' COMMENT '分类: newcomer/active/quality/social/event',
    `condition_type` VARCHAR(50)  NOT NULL COMMENT '获得条件类型: post_count/comment_count/liked_count/signin_days/manual',
    `condition_value` INT        NOT NULL DEFAULT 0 COMMENT '获得条件阈值',
    `state`         TINYINT       NOT NULL DEFAULT 0 COMMENT '0=启用 1=禁用',
    `sort_order`    INT           NOT NULL DEFAULT 0 COMMENT '排序权重',
    `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_category` (`category`),
    KEY `idx_state` (`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='勋章定义表';

CREATE TABLE IF NOT EXISTS `bbs_user_badge` (
    `id`            VARCHAR(64)   NOT NULL COMMENT '记录ID',
    `user_id`       VARCHAR(32)   NOT NULL COMMENT '用户ID',
    `badge_id`      VARCHAR(64)   NOT NULL COMMENT '勋章ID',
    `awarded_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '获得时间',
    `awarded_by`    VARCHAR(32)   DEFAULT NULL COMMENT '颁发人(manual时)',
    `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_badge` (`user_id`, `badge_id`),
    KEY `idx_user` (`user_id`),
    KEY `idx_badge` (`badge_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户勋章关系表';

-- 插入首批勋章定义
INSERT INTO `bbs_badge` (`id`, `name`, `description`, `category`, `condition_type`, `condition_value`, `state`, `sort_order`) VALUES
    (UUID(), '新人报道',    '注册并完成首次发帖',         'newcomer',   'post_count',      1,   0,  1),
    (UUID(), '活跃分子',    '累计发帖10篇',               'active',     'post_count',      10,  0,  2),
    (UUID(), '高产作者',    '累计发帖50篇',               'active',     'post_count',      50,  0,  3),
    (UUID(), '评论达人',    '累计评论100条',              'active',     'comment_count',   100, 0,  4),
    (UUID(), '人气之星',    '累计被赞50次',               'quality',    'liked_count',     50,  0,  5),
    (UUID(), '精华作者',    '累计被赞200次',               'quality',    'liked_count',     200, 0,  6),
    (UUID(), '坚持签到7天',  '连续签到7天',                'active',     'signin_days',     7,   0,  7),
    (UUID(), '坚持签到30天', '累计签到30天',               'active',     'signin_days',     30,  0,  8),
    (UUID(), '校园活动勋章', '参与校园活动',              'event',      'manual',          0,   0,  9)
ON DUPLICATE KEY UPDATE `update_time` = NOW();

-- P2-16: 版主体系 — 利用现有 bbs_plate.userId 字段作为版主
-- 无需额外DDL，Plate.userId 即为板块版主
-- 版主权限由 PlateModeratorService 校验，支持删帖/置顶/加精/折叠
