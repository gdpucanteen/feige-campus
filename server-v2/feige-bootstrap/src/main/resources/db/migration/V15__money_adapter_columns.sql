-- =====================================================================================
-- V15 资金上下文适配器补列（feige-infrastructure db/money 与 channel 适配器落地）
--
-- 为什么集中一次 ALTER：V2 的账务表是按"文档里的最小演示面"建的，真正把 13 个端口接到
-- jOOQ 时暴露了一批聚合字段没有落点。原则：
--   * 只加列、不改建表语义；新列全部 NULLable 或带与域初始值一致的 DEFAULT，
--     使 V2~V11 时代的历史行（如有）保持可读；
--   * 唯一索引只加在"域端口明确声明为幂等防线"的组合上；
--   * 新表只有一张：wallet_projection_receipt（钱包投影回执），它没有可复用的既有表——
--     money_ledger_entry 的唯一键是 (business_event_id, account_id, direction)，
--     表达的是"账本事实"，而投影回执表达的是"该事实已推进过某个钱包读模型"，
--     两者生命周期不同（追加成功后投影仍可能失败重试），混用会把两件事各算各的。
-- =====================================================================================

-- ---- 账本：分录槽位与批内序号 --------------------------------------------------------
-- slot：AVAILABLE/FROZEN 两条独立的余额链；没有它，balance_after 无法说明属于哪条链。
-- sequence_no：同一 business_event_id 内的腿序号（LedgerPosting.build 的 leg index），
-- 幂等重放重建分录顺序（ofStored）必需。
ALTER TABLE money_ledger_entry
    ADD COLUMN slot        VARCHAR(16) NOT NULL DEFAULT 'AVAILABLE' COMMENT '余额槽位：AVAILABLE/FROZEN',
    ADD COLUMN sequence_no INT         NOT NULL DEFAULT 0 COMMENT '同一业务事件内的腿序号';

-- ---- 账本账户：账户性质 --------------------------------------------------------------
-- nature：ASSET/LIABILITY/REVENUE。同 kind 的平台科目可按性质开两户
-- （如 USER_WALLET/ASSET 的平台备付金池 与 USER_WALLET/LIABILITY 的用户钱包），
-- findPlatformAccount(tenant, type, nature) 必须按它过滤，因此必须落库而不是按 kind 推导。
ALTER TABLE ledger_account
    ADD COLUMN account_nature VARCHAR(16) NOT NULL DEFAULT 'LIABILITY' COMMENT '账户性质：ASSET/LIABILITY/REVENUE';

-- 历史行按 kind 的默认性质回填，与 LedgerAccountType.defaultNature() 一致。
UPDATE ledger_account SET account_nature = 'ASSET'     WHERE kind IN ('AI_TOKEN', 'SCORE');
UPDATE ledger_account SET account_nature = 'REVENUE'   WHERE kind = 'PLATFORM_REVENUE';
UPDATE ledger_account SET account_nature = 'LIABILITY' WHERE kind IN ('USER_WALLET', 'PLATFORM_ESCROW',
    'RIDER_EARNING', 'REFUND_SUSPENSE', 'VIP_LIABILITY');

-- ---- 钱包读模型：最后投影的业务事件 --------------------------------------------------
ALTER TABLE wallet_account
    ADD COLUMN last_business_event_id VARCHAR(160) NULL COMMENT '最后一次推进本投影的业务事件（诊断用）';

-- ---- 支付订单：聚合字段补落点 --------------------------------------------------------
-- business_type/business_id：V2 资金上下文的支付订单不承载业务侧关联（业务经由结算命令
-- 与事件回流），列改为可空而不是写假值。
ALTER TABLE payment_order
    MODIFY COLUMN business_type VARCHAR(32) NULL COMMENT 'V2 资金上下文不承载业务关联，可空',
    MODIFY COLUMN business_id   BINARY(16) NULL,
    ADD COLUMN wallet_account_id      BINARY(16) NULL COMMENT '用户钱包账户（充值到账/余额退款来源）',
    ADD COLUMN payee_account_id       BINARY(16) NULL COMMENT 'capture 分录入账账户（钱包或担保户）',
    ADD COLUMN refunded_amount_minor  BIGINT     NOT NULL DEFAULT 0 COMMENT '累计已退金额，退款事实确认后单调递增',
    ADD COLUMN trace_id               VARCHAR(64) NULL;

-- ---- 退款单：聚合字段补落点 ----------------------------------------------------------
-- requested_by：域聚合没有"申请人"字段（人工发起经由幂等命令与审计留痕），列改为可空。
ALTER TABLE refund_order
    MODIFY COLUMN requested_by BINARY(16) NULL COMMENT 'V2 域聚合无申请人字段，可空',
    ADD COLUMN funding_account_id     BINARY(16) NULL COMMENT '资金当前所在账户（钱包或担保户）',
    ADD COLUMN channel                VARCHAR(24) NULL COMMENT '退款渠道，聚合必填',
    ADD COLUMN merchant_id            VARCHAR(64) NULL,
    ADD COLUMN attempts               INT         NOT NULL DEFAULT 0 COMMENT '渠道提交尝试次数',
    ADD COLUMN compensation_case_id   BINARY(16)  NULL COMMENT '重试耗尽后接管的补偿工单',
    ADD COLUMN trace_id               VARCHAR(64) NULL,
    ADD COLUMN updated_at             DATETIME(6) NULL;

-- ---- 结算记录：版本 CAS 与唯一键 ------------------------------------------------------
-- version：SettlementRepository.save 的乐观锁必需；域初始版本为 0。
-- uk_settlement_unique_key：端口契约"同一订单同一结算类型只能成功一次"的数据库兜底
-- （此前只有普通索引，读检查挡不住并发）。
ALTER TABLE settlement_record
    ADD COLUMN version     BIGINT     NOT NULL DEFAULT 0 COMMENT '乐观锁版本，域初始为 0',
    ADD COLUMN operator_id BINARY(16) NULL,
    ADD UNIQUE KEY uk_settlement_unique_key (tenant_id, aggregate_id, kind);

-- ---- 补偿工单：去重键与裁决字段 ------------------------------------------------------
-- dedupe_key = kind:subjectId，端口 openIfAbsent 的幂等防线；此前每日对账重跑会刷重复工单。
ALTER TABLE compensation_case
    ADD COLUMN dedupe_key VARCHAR(196) NULL COMMENT '去重键 kind:subjectId',
    ADD UNIQUE KEY uk_compensation_dedupe (dedupe_key),
    ADD COLUMN opened_by   BINARY(16)  NULL,
    ADD COLUMN trace_id    VARCHAR(64) NULL,
    ADD COLUMN updated_at  DATETIME(6) NULL;

-- ---- 支付回调收件箱：租户归属与三元组幂等 --------------------------------------------
-- uk_callback_tx_digest：端口契约 (channel, channelTransactionId, payloadDigest) 的幂等防线；
-- uk_callback_notification(channel, notification_id) 保留，notification_id 由收件方取
-- payloadDigest（同一报文重放必然同摘要）。
ALTER TABLE payment_callback_inbox
    ADD COLUMN tenant_id      BIGINT      NULL COMMENT '回调归属租户（商户号映射），审计归属',
    ADD COLUMN payload_digest VARCHAR(64) NULL COMMENT '规范化报文摘要，三元组判重',
    ADD COLUMN raw_state      VARCHAR(48) NULL COMMENT '渠道申报的原始状态',
    ADD COLUMN note           VARCHAR(256) NULL COMMENT '判定说明',
    ADD UNIQUE KEY uk_callback_tx_digest (channel, transaction_id, payload_digest);

-- ---- 渠道账单行：商户号与收款事实 ----------------------------------------------------
ALTER TABLE channel_statement_row
    ADD COLUMN merchant_id        VARCHAR(64) NULL,
    ADD COLUMN paid               TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '账单行是否代表成功收款',
    ADD COLUMN channel_notified_at DATETIME(6) NULL;

-- ---- 幂等命令：请求体指纹原文与完成时刻 ----------------------------------------------
-- request_hash 只存 SHA-256，"同键同请求体重放返回首次结果"需要能取回原文比对/返回，
-- 因此另存密文；completed_at 支撑 CommandRecord.completed() 语义。
ALTER TABLE idempotency_record
    ADD COLUMN actor_id                  BINARY(16) NULL,
    ADD COLUMN request_digest_ciphertext LONGBLOB   NULL COMMENT '请求体指纹原文密文（AAD 绑 scoped_key）',
    ADD COLUMN completed_at              DATETIME(6) NULL;

-- PII 登记补齐（Agent E 2026-09-22）：request_digest_ciphertext 是 *_ciphertext 密文列，
-- 不登记进 pii_columns 脱敏门禁就会漏检。V9/V10/V12 的同款 ALTER 都带了配套 UPDATE，
-- 唯独本迁移漏了——由"information_schema 逐列对账"的 V2MigrationRehearsalIT 抓出。
UPDATE schema_catalog SET pii_columns = 'response_snapshot_ciphertext,request_digest_ciphertext'
    WHERE table_name = 'idempotency_record';

-- ---- 新表：钱包投影回执 --------------------------------------------------------------
-- (account_id, business_event_id) 主键 = WalletRepository.firstTimeMutation 的幂等事实。
CREATE TABLE wallet_projection_receipt (
    account_id        BINARY(16)   NOT NULL COMMENT '钱包读模型账户 = ledger_account 主键',
    business_event_id VARCHAR(160) NOT NULL COMMENT '已推进该钱包的业务事实',
    tenant_id         BIGINT   NULL,
    operation         VARCHAR(16)  NOT NULL COMMENT 'CREDIT/DEBIT/FREEZE/UNFREEZE',
    amount_minor      BIGINT       NOT NULL,
    currency          CHAR(3)      NOT NULL,
    applied_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (account_id, business_event_id),
    KEY idx_wallet_receipt_tenant (tenant_id)
) ENGINE = InnoDB COMMENT '钱包投影回执：同一业务事实对同一钱包只投影一次';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
('wallet_projection_receipt', 'GLOBAL', NULL, 'account_id', 1, NULL, 2555, '回执跟随钱包账户，tenant_id 只做审计归属', 'money', 'V15__money_adapter_columns.sql');
