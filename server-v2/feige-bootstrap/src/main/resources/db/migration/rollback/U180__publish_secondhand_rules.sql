-- 回滚 V180：把两份规则退回 DRAFT（C 端恢复 404，页面只显示"规则尚未发布"）。
-- 正文与版本号不动，仍停在 V179 写入的 v0.2，方便重新审定后再次发布。
UPDATE agreement_document
SET status = 'DRAFT', updated_by = 'system', updated_at = UTC_TIMESTAMP(6)
WHERE doc_key = 'TRADING_RULES';

UPDATE agreement_document
SET status = 'DRAFT', updated_by = 'system', updated_at = UTC_TIMESTAMP(6)
WHERE doc_key = 'DISPUTE_RULES';
