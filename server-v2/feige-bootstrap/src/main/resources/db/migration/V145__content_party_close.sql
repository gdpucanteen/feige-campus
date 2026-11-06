-- V145（组局生命周期 P0-4/8，2026-11-06）：组局关闭事实。
-- 组织者关闭报名后：join 恒 CLOSED（409），quit 仍放行（成员去留自由），
-- 关闭是组局行的终态事实（不可逆、幂等空操作），与内容状态解耦——
-- 帖子仍 PUBLISHED，成员名册仍可读（组织者核到场），只是不再进新成员。
ALTER TABLE content_party
    ADD COLUMN closed_at DATETIME(6) NULL COMMENT '组局关闭时刻：组织者关闭报名的终态事实；NULL = 报名开放' AFTER signed_up_count;

ALTER TABLE content_party
    ADD INDEX idx_party_closed (closed_at);
