-- =====================================================================================
-- V36 feedback_ticket 回复落点 + 提交幂等键：
--
-- 起因：契约 Feedback.reply/repliedAt 两格自 V2 起就在响应形状里，但表上从来没有对应列——
-- POST /admin/feedback 的 reply 被 @NotBlank 校验后直接丢弃（代码注释自认"契约的 reply 没有落点"），
-- 管理员回了什么、什么时候回的，库里没有任何痕迹；用户侧也没有提交入口，工单无从产生。
-- 本次一并给 POST /api/v2/feedback 的提交幂等（契约协议规则 3：写操作必须携带 Idempotency-Key，
-- 重放返回首次结果）落一个唯一键。
--
-- 三列各自的事实语义：
--   * reply_ciphertext VARBINARY(1024) NULL：管理员回复，AES-GCM 密文，AAD 绑
--     feedback_ticket:<id>:reply（与 detail/contact 同一口径：字段级加密，密文搬出本行解不开）。
--     可空：OPEN 且从未被回复的工单没有这一格的事实。
--   * replied_at DATETIME(6) NULL：最近一次写入回复的动作时刻（受理携带回复 = 受理时刻；
--     结单补充回复 = 结单时刻）。可空，不回填：本列存在之前写入的行，"没回过"与"不可考"
--     在这里都唯一表现为 NULL（工单不是审计事实，无需区分两种 NULL）。
--   * idempotency_key VARCHAR(320) NULL：提交幂等键（交付层按"操作者 + 动作 + 键值"收窄后的
--     最终键串）。可空：V36 之前与无幂等通道的内部写入没有这一格；MySQL 唯一索引对 NULL
--     不判重，历史行互不冲突。
-- 索引：uk_feedback_idem (tenant_id, account_id, idempotency_key)——重放判定的唯一仲裁，
--   先读后写挡不住并发双击；作用域带 account_id，甲的键不消耗乙的重放。
-- =====================================================================================

ALTER TABLE feedback_ticket
    ADD COLUMN reply_ciphertext VARBINARY(1024) NULL
        COMMENT '管理员回复密文（AAD 绑 feedback_ticket:<id>:reply）；NULL = 从未回复' AFTER contact_ciphertext,
    ADD COLUMN replied_at DATETIME(6) NULL
        COMMENT '最近一次回复时刻；NULL = 从未回复' AFTER reply_ciphertext,
    ADD COLUMN idempotency_key VARCHAR(320) NULL
        COMMENT '提交幂等键（操作者+动作收窄后）；NULL = 无幂等通道的历史行' AFTER account_id,
    ADD UNIQUE KEY uk_feedback_idem (tenant_id, account_id, idempotency_key);

-- PII 登记补齐：reply_ciphertext 是 *_ciphertext 密文列，不登记进 pii_columns 脱敏门禁就会漏检
-- （V15 的同款 ALTER + 配套 UPDATE 口径；V2MigrationRehearsalIT 按 information_schema 逐列对账）。
UPDATE schema_catalog SET pii_columns = 'detail_ciphertext,contact_ciphertext,reply_ciphertext'
    WHERE table_name = 'feedback_ticket';
