-- Rollback for V15__money_adapter_columns.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：按逆序撤销 V15 的全部补列与新表。
-- 注意 settlement_record / compensation_case / payment_callback_inbox 的唯一索引
-- 一旦生产已依赖（重复结算/重复工单已被它挡下），回滚前必须先确认无在途写入。

DROP TABLE IF EXISTS `wallet_projection_receipt`;

ALTER TABLE idempotency_record
    DROP COLUMN completed_at,
    DROP COLUMN request_digest_ciphertext,
    DROP COLUMN actor_id;

ALTER TABLE channel_statement_row
    DROP COLUMN channel_notified_at,
    DROP COLUMN paid,
    DROP COLUMN merchant_id;

ALTER TABLE payment_callback_inbox
    DROP INDEX uk_callback_tx_digest,
    DROP COLUMN note,
    DROP COLUMN raw_state,
    DROP COLUMN payload_digest,
    DROP COLUMN tenant_id;

ALTER TABLE compensation_case
    DROP COLUMN updated_at,
    DROP COLUMN trace_id,
    DROP COLUMN opened_by,
    DROP INDEX uk_compensation_dedupe,
    DROP COLUMN dedupe_key;

ALTER TABLE settlement_record
    DROP INDEX uk_settlement_unique_key,
    DROP COLUMN operator_id,
    DROP COLUMN version;

ALTER TABLE refund_order
    DROP COLUMN updated_at,
    DROP COLUMN trace_id,
    DROP COLUMN compensation_case_id,
    DROP COLUMN attempts,
    DROP COLUMN merchant_id,
    DROP COLUMN channel,
    DROP COLUMN funding_account_id;

ALTER TABLE payment_order
    DROP COLUMN trace_id,
    DROP COLUMN refunded_amount_minor,
    DROP COLUMN payee_account_id,
    DROP COLUMN wallet_account_id,
    MODIFY COLUMN business_id   BINARY(16) NOT NULL,
    MODIFY COLUMN business_type VARCHAR(32) NOT NULL COMMENT 'TOP_UP/VIP/AI_TOKEN/SECONDHAND/ERRAND/ACTIVITY/TIP/SCORE_REDEEM';

ALTER TABLE wallet_account
    DROP COLUMN last_business_event_id;

ALTER TABLE ledger_account
    DROP COLUMN account_nature;

ALTER TABLE money_ledger_entry
    DROP COLUMN sequence_no,
    DROP COLUMN slot;

DELETE FROM schema_catalog WHERE table_name = 'wallet_projection_receipt';

-- 幂等命令补列的回滚同步收回 PII 登记（与 V15 的 UPDATE 配对；对照 U9 的同款处理）。
UPDATE schema_catalog SET pii_columns = 'response_snapshot_ciphertext'
    WHERE table_name = 'idempotency_record';
