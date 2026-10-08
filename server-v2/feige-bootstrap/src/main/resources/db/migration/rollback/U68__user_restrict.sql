-- Rollback V68：移除用户限制关系表。
-- 写侧自 V68 起依赖 user_restrict（发送链通知闸、会话列表 EXISTS 过滤），
-- 回滚后写路径会撞 Unknown column，须先回退对应版本的应用。
DROP TABLE IF EXISTS `user_restrict`;
