-- ============================================
-- V19: 性能优化索引 — 高频查询场景覆盖
-- S1: 为高频查询路径添加复合索引，减少全表扫描
-- ============================================

-- 内容表: 首页推荐按 板块+时间 排序
ALTER TABLE `bbs_content` ADD INDEX IF NOT EXISTS `idx_content_plate_createTime` (`plateId`, `createTime`);
-- 内容表: 用户帖子列表按 userId+时间
ALTER TABLE `bbs_content` ADD INDEX IF NOT EXISTS `idx_content_userId_createTime` (`userId`, `createTime`);
-- 内容表: 按点赞数排序（热门推荐）
ALTER TABLE `bbs_content` ADD INDEX IF NOT EXISTS `idx_content_upNum_createTime` (`upNum`, `createTime`);
-- 内容表: 按状态+创建时间（管理后台审核列表）
ALTER TABLE `bbs_content` ADD INDEX IF NOT EXISTS `idx_content_state_createTime` (`contentState`, `createTime`);

-- 评论表: 按内容ID+是否主评论（评论列表查询）
ALTER TABLE `bbs_comment` ADD INDEX IF NOT EXISTS `idx_comment_contentId_isMain` (`contentId`, `isMain`, `commentState`);
-- 评论表: 按用户ID+时间（用户评论列表）
ALTER TABLE `bbs_comment` ADD INDEX IF NOT EXISTS `idx_comment_userId_createTime` (`userId`, `createTime`);

-- 聊天消息表: 按发送者+接收者+时间（聊天记录分页）
ALTER TABLE `bbs_chat` ADD INDEX IF NOT EXISTS `idx_chat_sender_receiver_time` (`senderId`, `receiverId`, `createTime`);
-- 聊天消息表: 按接收者+已读状态（未读消息统计）
ALTER TABLE `bbs_chat` ADD INDEX IF NOT EXISTS `idx_chat_receiver_isRead` (`receiverId`, `isRead`);

-- 点赞记录表: 按用户+内容（查重）
ALTER TABLE `bbs_like_record` ADD INDEX IF NOT EXISTS `idx_like_user_content` (`userId`, `contentId`);

-- 提醒表: 按接收者+类型+已读（消息中心分页）
ALTER TABLE `bbs_remind` ADD INDEX IF NOT EXISTS `idx_remind_receiver_type_read` (`receiverId`, `type`, `isRead`);

-- 用户表: 按昵称搜索（模糊查询优化）
ALTER TABLE `bbs_user` ADD INDEX IF NOT EXISTS `idx_user_nickName` (`nickName`);

-- 收藏表: 按用户+内容（查重+用户收藏列表）
ALTER TABLE `bbs_collect` ADD INDEX IF NOT EXISTS `idx_collect_userId_contentId` (`userId`, `contentId`);
