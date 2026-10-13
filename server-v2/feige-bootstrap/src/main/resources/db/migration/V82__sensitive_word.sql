-- =====================================================================================
-- V82 本地敏感词库：发布链路的 fail-safe 内容过滤事实表
--
-- 缺口：微信 msg_sec_check 未配置（appid/secret 缺失）或调用失败时，发布主链路只能
-- "显式降级进人工队列"——队列里没有任何机器结论，审核员看到的正文没有任何本地过滤痕迹。
-- 本表给每个租户一张自维护的词表：发布/转发/编辑重扫前先做一次确定性本地匹配，
-- 命中即 RISKY（machine_reason=local-sensitive-word）留人工队列——绝不自动发布、绝不静默放行。
--
-- 设计事实：
--   * 词表按租户隔离（每所学校管自己的词）：uk 按 (tenant_id, word) 唯一，重复添加幂等跳过；
--   * enabled 支持停用而不删除：停用的词留在表里可追溯"曾经过滤过什么"，重新启用即回池；
--   * revision 乐观锁：启用/停用走 version CAS，并发管理动作后到者 409，不覆盖他人结论；
--   * 匹配语义在应用层（逐词 contains，规模小、发布频次低，不做 AC 自动机），
--     表只存词本身；词长度 2~64 与契约 AdminSensitiveWordAddRequest 同源；
--   * 词本身是管理配置事实而非用户生成内容：明文存储，不算 PII，不登记 pii_columns。
-- =====================================================================================

CREATE TABLE sensitive_word (
    id          BINARY(16)  NOT NULL,
    tenant_id   BIGINT      NOT NULL COMMENT '词表归属学校（租户敏感配置，读写一律取自可信身份上下文）',
    word        VARCHAR(64) NOT NULL COMMENT '敏感词本体（2~64 字符；匹配时忽略大小写）',
    enabled     TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '是否参与发布链路过滤（0=停用留档）',
    revision    BIGINT      NOT NULL DEFAULT 0 COMMENT '乐观锁版本：启用/停用按版本 CAS',
    created_at  DATETIME(6) NOT NULL,
    updated_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sensitive_word (tenant_id, word),
    KEY idx_sensitive_tenant (tenant_id, enabled)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED 租户敏感词库：本地 fail-safe 内容过滤的词表事实';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('sensitive_word', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'content', 'V82__sensitive_word.sql');
