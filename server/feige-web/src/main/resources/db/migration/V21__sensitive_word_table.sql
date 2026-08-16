-- P1-9: 敏感词管理表
-- 用于运营化管理敏感词库，替代前端硬编码词库
-- 分类: political=政治, adult=色情, violence=暴力, spam=广告, privacy=隐私, other=其他
-- 状态: 0=启用, 1=禁用

CREATE TABLE IF NOT EXISTS `bbs_sensitive_word` (
    `id`          VARCHAR(64)   NOT NULL COMMENT '主键ID',
    `word`        VARCHAR(255)  NOT NULL COMMENT '敏感词',
    `category`    VARCHAR(50)   NOT NULL DEFAULT 'other' COMMENT '分类: political/adult/violence/spam/privacy/other',
    `state`       TINYINT       NOT NULL DEFAULT 0 COMMENT '0=启用, 1=禁用',
    `create_time` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_word` (`word`),
    KEY `idx_category` (`category`),
    KEY `idx_state` (`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='敏感词管理表';

-- 插入基础敏感词库
INSERT INTO `bbs_sensitive_word` (`id`, `word`, `category`, `state`) VALUES
    (UUID(), '反动',     'political', 0),
    (UUID(), '颠覆',     'political', 0),
    (UUID(), '色情',     'adult',     0),
    (UUID(), '裸体',     'adult',     0),
    (UUID(), '一夜情',   'adult',     0),
    (UUID(), '杀人',     'violence',  0),
    (UUID(), '炸弹',     'violence',  0),
    (UUID(), '砍人',     'violence',  0),
    (UUID(), '加微信',   'spam',      0),
    (UUID(), '加QQ',     'spam',      0),
    (UUID(), '代购',     'spam',      0),
    (UUID(), '刷单',     'spam',      0),
    (UUID(), '身份证号', 'privacy',   0),
    (UUID(), '银行卡号', 'privacy',   0)
ON DUPLICATE KEY UPDATE `update_time` = NOW();

-- P1-6: 为 bbs_content 表添加 isTop 字段（置顶标记）
-- isSpecial 已存在（原意为"精华/置顶"，现拆分为独立字段）
-- isTop: 0=普通, 1=置顶
ALTER TABLE `bbs_content` ADD COLUMN `isTop` INT DEFAULT 0 COMMENT '是否置顶: 0=否 1=是' AFTER `isSpecial`;
ALTER TABLE `bbs_content` ADD INDEX `idx_isTop` (`isTop`);
