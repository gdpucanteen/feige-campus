-- V47: 收藏夹（多文件夹收藏）
-- 用户可将帖子收藏到自定义文件夹；唯一键防止重复添加。
CREATE TABLE IF NOT EXISTS `bbs_collect_folder` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(雪花)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '所属用户ID',
    `name` VARCHAR(50) NOT NULL COMMENT '文件夹名称',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除(0正常/1删除)',
    PRIMARY KEY (`id`),
    KEY `idx_collect_folder_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='收藏夹文件夹表';

CREATE TABLE IF NOT EXISTS `bbs_collect_folder_item` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(雪花)',
    `folder_id` VARCHAR(32) NOT NULL COMMENT '文件夹ID(bbs_collect_folder.id)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '所属用户ID(冗余,加速归属校验)',
    `content_id` VARCHAR(32) NOT NULL COMMENT '帖子ID(bbs_content.contentId)',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '加入时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_collect_folder_item` (`folder_id`, `content_id`),
    KEY `idx_collect_folder_item_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='收藏夹内容关联表';
