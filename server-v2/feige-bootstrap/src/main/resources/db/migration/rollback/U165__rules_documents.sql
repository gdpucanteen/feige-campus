-- =====================================================================================
-- U165 回滚：移除 V165 播种的规则中心文档（只删本迁移插入的六个 doc_key，
-- 不动 V109 的三份协议、也不动运营后续新建/编辑的任何行）。
-- =====================================================================================

DELETE FROM agreement_document
WHERE doc_key IN (
    'COMMUNITY_CONVENTION',
    'TRADING_RULES',
    'ERRAND_RULES',
    'DISPUTE_RULES',
    'MINOR_PROTECTION',
    'PLATFORM_INFO'
);
