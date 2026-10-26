-- =====================================================================================
-- V107 用户侧通知设置主开关列（comment/like/message/follow/announcement enabled）
--
-- 设计口径（与既有 muted_kinds 的分工）：
--   * muted_kinds（V17）= 论坛 B9 细粒度退订集合（COMMENT/REPLY/LIKE/COLLECT/REPOST/FOLLOW/MENTION），
--     由 /api/v2/notification-preferences 全量替换；本迁移新增的 5 列是用户侧设置页
--     （/api/v2/users/notification-settings）的**总开关**，粒度更粗：评论/点赞/私信/关注/系统公告。
--   * 两列并存不冲突：总开关关 = 该大类一律不投；总开关开 = 再由 muted_kinds 细粒度过滤。
--     缺失行（老用户从未写过设置页）一律按"全开"投影，与 Preference.allOn 口径一致。
--   * quiet_start / quiet_end 复用 V17 既有列，不新增；"00:00 表示关闭"由应用层判定
--     （start==end 或均为 00:00 即窗口无效），不改表结构。
--   * 5 列均 NOT NULL DEFAULT 1：老行 ALTER 时一次性回填全开，不需要应用层逐行判空。
-- =====================================================================================

ALTER TABLE notification_preference
    ADD COLUMN comment_enabled    TINYINT(1) NOT NULL DEFAULT 1 COMMENT '评论提醒总开关；0=不接收任何评论类通知' AFTER muted_kinds,
    ADD COLUMN like_enabled       TINYINT(1) NOT NULL DEFAULT 1 COMMENT '点赞提醒总开关' AFTER comment_enabled,
    ADD COLUMN message_enabled    TINYINT(1) NOT NULL DEFAULT 1 COMMENT '私信提醒总开关' AFTER like_enabled,
    ADD COLUMN follow_enabled     TINYINT(1) NOT NULL DEFAULT 1 COMMENT '关注提醒总开关' AFTER message_enabled,
    ADD COLUMN announcement_enabled TINYINT(1) NOT NULL DEFAULT 1 COMMENT '系统公告总开关' AFTER follow_enabled;
