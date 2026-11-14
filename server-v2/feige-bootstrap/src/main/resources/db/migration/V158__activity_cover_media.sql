-- V161：活动封面落点。契约 ActivityCreateRequest/Activity/UserActivity 已有 coverMediaId，
-- 但 activity 表此前没有列，服务端只能对非空值响亮 400。本迁移补上真实列，只存媒体 UUID；
-- 签名 URL 由客户端按 mediaId 现签，不落库（与二手/低代码素材同一口径）。
-- 可空：没有封面的活动保持 NULL，用户端不渲染封面位。
ALTER TABLE activity
    ADD COLUMN cover_media_id BINARY(16) NULL COMMENT '封面媒体 ID（media_object.id，V161）' AFTER location;
