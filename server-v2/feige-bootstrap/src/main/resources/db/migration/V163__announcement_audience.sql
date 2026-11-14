-- V163：公告受众落库。
-- 契约 AnnouncementCreateRequest 早就声明了 audience，但 announcement 表没有对应列，
-- 管理端选了也只会在服务端被静默丢弃。这里补真列：
--   ALL          全校可见（历史行按 DEFAULT 'ALL' 回填）
--   VERIFIED_ONLY 仅已认证学生可见，读路径按 ViewerAccess.verified() 过滤
-- 没有 board 级成员关系事实，因此不落 BOARD_ONLY / board_id；不给没有投递落点的选项。
ALTER TABLE announcement
    ADD COLUMN audience VARCHAR(16) NOT NULL DEFAULT 'ALL' AFTER body_ciphertext,
    ADD KEY idx_announcement_audience (tenant_id, state, audience, publish_at);
