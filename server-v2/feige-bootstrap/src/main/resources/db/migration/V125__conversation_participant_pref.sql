-- =====================================================================================
-- V125 私信：会话置顶 + 单会话免打扰（按用户维度）
--
-- 设计口径：
--   * conversation 行是"两人对"的关系事实（uk_conversation_pair 一对一会话），置顶/免打扰
--     是<b>参与者个人偏好</b>而不是会话事实——A 置顶不该让 B 也置顶。因此单独建
--     conversation_participant_pref：主键 (conversation_id, participant_id)，没行 = 未置顶未免打扰。
--   * pinned_at：非空即置顶；列表排序 pinned_at 降序优先于 last_message_at 活跃序（微信/QQ 同型）。
--     重复置顶 = 更新为当前时刻（置顶按"最近一次置顶动作"排，符合微信口径）。
--   * muted_until：NULL = 未免打扰；免打扰设为远期常量（永久免打扰，与微信"消息免打扰"同型）。
--     免打扰会话：新消息仍落库、列表仍可见、未读数仍累计，但不发站内通知、不进 tabBar 红点总览。
--
-- 不做的事：
--   * 不在 conversation 行加 pinned_at/muted_until 列：那是两人共享事实，会把 A 的偏好泄漏给 B。
--   * 不做"定时免打扰"：当前只做永久开关，muted_until 留好列型将来要做"免打扰到明天 8 点"直接改值。
-- =====================================================================================

CREATE TABLE conversation_participant_pref (
    conversation_id BINARY(16)   NOT NULL,
    participant_id  BINARY(16)   NOT NULL,
    tenant_id       BIGINT      NOT NULL,
    pinned_at       DATETIME(6) NULL COMMENT '非空即置顶；列表按该列降序优先于活跃序',
    muted_until     DATETIME(6) NULL COMMENT '非空且晚于当前时刻 = 免打扰；NULL = 正常提醒',
    created_at      DATETIME(6) NOT NULL,
    updated_at      DATETIME(6) NOT NULL,
    PRIMARY KEY (conversation_id, participant_id),
    -- 我视角的列表：按参与者收敛后取 pinned_at 排序（双分支会话索引在 conversation 表，
    -- pref 表只按 participant 取我这一行的偏好，不需要 conversation 侧复合索引）。
    KEY idx_conversation_pref_participant (participant_id, tenant_id, pinned_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

-- schema_catalog：新表登记（check-schema-catalog 门禁要求建表即登记）。
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES ('conversation_participant_pref', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'platform', 'V125__conversation_participant_pref.sql');
