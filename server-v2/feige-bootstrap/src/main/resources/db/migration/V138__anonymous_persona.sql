-- V138 匿名 persona（执行文档 §4.1）：content 与 content_comment 各加 persona 两列。
-- NULL = 未分配：存量行读侧按 pseudonymId 确定性派生兜底（D10），不回填。
-- 帖主身份由发布链 assign（幂等：仅 anon_alias IS NULL 才写）；评论者身份在评论写链生成/复用。
ALTER TABLE content
  ADD COLUMN anon_alias VARCHAR(48) NULL COMMENT '匿名展示昵称；帖内稳定、跨帖重随机，服务端生成，客户端不可选（TENANT_OWNED）',
  ADD COLUMN anon_avatar_key VARCHAR(24) NULL COMMENT '匿名头像预设 key（16 枚举），服务端生成';

ALTER TABLE content_comment
  ADD COLUMN anon_alias VARCHAR(48) NULL COMMENT '同 content.anon_alias，评论者在本帖的固定身份',
  ADD COLUMN anon_avatar_key VARCHAR(24) NULL COMMENT '匿名头像预设 key（16 枚举），服务端生成';
