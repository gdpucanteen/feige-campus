-- V24: P2/P3 性能优化索引 — 补充新字段索引

-- P3-19: 转发帖查询 — contentType 索引
ALTER TABLE `bbs_content` ADD INDEX IF NOT EXISTS `idx_content_type` (`contentType`);

-- P3-19: 转发数排序索引
ALTER TABLE `bbs_content` ADD INDEX IF NOT EXISTS `idx_content_forwardNum` (`forwardNum`);

-- P3-20: 已解决帖子知识库查询 — 复合索引(schoolId + isSolved + contentState)
ALTER TABLE `bbs_content` ADD INDEX IF NOT EXISTS `idx_content_school_solved_state` (`schoolId`, `isSolved`, `contentState`);

-- P2-15: @提及用户昵称查询（已有 idx_user_nickName, 补充精确匹配索引）
-- 已在 V19 中创建 idx_user_nickName, 无需重复

-- P3-18: 表情回应 — reaction_type 复合索引(优化按表情类型统计)
ALTER TABLE `bbs_admire` ADD INDEX IF NOT EXISTS `idx_admire_contentId_reaction` (`contentId`, `reaction_type`);

-- P2-12: 勋章查询 — 按分类+状态索引
ALTER TABLE `bbs_badge` ADD INDEX IF NOT EXISTS `idx_badge_category_state` (`category`, `state`);

-- P2-12: 用户勋章 — 按用户ID+勋章ID复合索引(已有唯一键, 无需重复)

-- P3-21: 话题帖数排序已有 idx_official, 补充按状态+帖数复合索引
ALTER TABLE `bbs_topic` ADD INDEX IF NOT EXISTS `idx_topic_state_postCount` (`state`, `postCount`);
