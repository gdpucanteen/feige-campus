-- =====================================================================================
-- V180 发布《二手交易规则》《纠纷处理规则》：V179 写进去的 v0.2 正文，此刻起对 C 端可见
--
-- 为什么单独一条迁移而不是让运营在后台点 publish：
--   * 这两份规则不是普通运营文案，它们的条款与代码里的资金口径（担保交易、到账期、期内退款、
--     期后只调解、余额不足不先行赔付）是同一套，正文与实现必须同批上线，否则会出现
--     "规则说能退、系统退不了"或反过来的错位；
--   * owner 2026-11-12 拍板"继续"，要求规则协议库里就是闲鱼／转转对齐后的这套口径。
--
-- 只改状态与版本时间戳，正文、版本号 v0.2 与 V179 保持一致；C 端公开读接口只回 PUBLISHED 的行，
-- 跑完这条迁移，小程序《二手交易规则》《纠纷处理规则》页看到的就是这份正文。
-- =====================================================================================

UPDATE agreement_document
SET status = 'PUBLISHED', updated_by = 'system', updated_at = UTC_TIMESTAMP(6)
WHERE doc_key = 'TRADING_RULES';

UPDATE agreement_document
SET status = 'PUBLISHED', updated_by = 'system', updated_at = UTC_TIMESTAMP(6)
WHERE doc_key = 'DISPUTE_RULES';
