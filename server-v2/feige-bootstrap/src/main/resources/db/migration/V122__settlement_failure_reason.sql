-- =====================================================================================
-- V122 结算失败/驳回原因落库（settlement_record.failure_reason）
--
-- 背景：SettlementRecord 聚合早就携带 failureReason，rejectWithdrawal / persistPostingFailure
-- 也把真实原因写进聚合；但表上没有承载列、仓储 map 硬编码 null，导致：
--   * 管理端提现队列 failureReason 恒为空；
--   * 用户端 WithdrawalOrder.reviewNote（驳回原因）永远缺席；
--   * FAILED 单事后无法从数据面追溯原因（只剩加密审计里的一句 detail）。
--
-- 口径：
--   * 只有 FAILED/REJECTED 类状态才有值，其余状态保持 NULL。
--   * 列宽 500 与契约 reviewNote.maxLength=500 对齐；超长由领域层 reason 校验先挡。
--   * 不进 schema_catalog：settlement_record 已在 V2 登记，本迁移只加列。
-- =====================================================================================
ALTER TABLE settlement_record
    ADD COLUMN failure_reason VARCHAR(500) NULL
        COMMENT 'FAILED 时的失败/驳回原因（提现驳回、放款失败等）；其余状态为 NULL'
    AFTER applied_at;
