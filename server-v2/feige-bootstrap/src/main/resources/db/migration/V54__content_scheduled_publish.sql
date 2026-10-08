-- V54: 定时发布（过审持有模型）——content 增加两个可空事实列：
--   scheduled_at：作者在创建时声明的期望发布时刻（仅 requireReview 类型可带；创建时校验未来且 ≤30 天）。
--   publish_at：生效发布时刻 = 审批通过时的 max(审批时刻, scheduled_at)。
-- 审批流不变：approve() 命中未来 scheduled_at 时**保持 UNDER_REVIEW**（自然不可见，读路径零改动），
-- 仅登记 review_outcome=APPROVED 与 publish_at；到点由
-- ContentScheduledPublishDispatcher（@Scheduled 扫描）经 publishIfDue 的 CAS 翻 PUBLISHED。
-- 多副本安全：扫描条件含 status/review_outcome/publish_at，落轮条件不满足即干净跳过，
-- 状态翻转由仓储 update 的 lockVersion 条件更新裁决。
--
-- 纯 ALTER：无新表、无新 *_ciphertext 列，schema_catalog 不需要新登记（V21 口径）。
ALTER TABLE content
    ADD COLUMN scheduled_at DATETIME(6) NULL COMMENT '作者声明的期望发布时刻（定时发布）',
    ADD COLUMN publish_at DATETIME(6) NULL COMMENT '生效发布时刻=审批通过时的 max(审批时刻, scheduled_at)；到点由调度扫描翻 PUBLISHED',
    ADD INDEX idx_content_scheduled_publish (publish_at);
