-- =====================================================================================
-- V69 内容审核 SLA / 机审事实 / 校区切换策略：
--
-- ① content 审核时效与机审事实四列：
--    review_due_at：进入 UNDER_REVIEW 时固化 now+4h（Content.REVIEW_SLA），人工审核的
--                   到期时刻；approve/reject 时清空。运营概况的"待审核/已超时"按它计数。
--    machine_decision：微信 msg_sec_check 结论（PASS=机审通过已自动发布 / RISKY=疑似转人工 /
--                      ERROR=扫描未执行或失败，显式降级进人工队列）；NULL=未接入机审能力。
--    machine_scanned_at / machine_reason：扫描事实与微信侧标签，审计可解释"当时为什么放行"。
--    三列均可空：机审能力未配置（appid/secret 缺失）时写路径跳过扫描，历史行保持 NULL。
-- ② school 会员切校策略：LOCKED = 学生绑定校区后禁止切校（产品规则：一个学校的学生
--    不应来回看别的学校）；默认 ALLOWED 保持存量行为，新建校区由管理端显式选择。
--
-- 纯 ALTER：无新表、无新密文列，schema_catalog 不需要新登记（V21/V54 口径）。
-- 未见 evidence 列变更：认证凭证仍走 student_verification.evidence_object_key + 签名 URL。
-- =====================================================================================

ALTER TABLE content
    ADD COLUMN review_due_at DATETIME(6) NULL COMMENT '人工审核到期时刻=进入 UNDER_REVIEW 的 now+4h；出审核态即清空',
    ADD COLUMN machine_decision VARCHAR(16) NULL COMMENT '机审结论 PASS/RISKY/ERROR；NULL=机审未接入',
    ADD COLUMN machine_scanned_at DATETIME(6) NULL COMMENT '机审扫描完成时刻',
    ADD COLUMN machine_reason VARCHAR(512) NULL COMMENT '机审标签/降级原因（不含正文）',
    ADD INDEX idx_content_review_due (tenant_id, state, review_due_at);

ALTER TABLE school
    ADD COLUMN member_switch_policy VARCHAR(16) NOT NULL DEFAULT 'ALLOWED' COMMENT 'ALLOWED/LOCKED：LOCKED 时非管理角色禁止切出本校';
