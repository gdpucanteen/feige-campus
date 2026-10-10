-- =====================================================================================
-- V75 搜索镜像补可见性列：
--
-- search_document_content 之前不带 visibility，镜像查询的 content-gate 只能用
-- author_school_id（认证闸标记）表达"被闸文档"。学校策略 OFF 时闸条件为空，
-- PRIVATE / FRIENDS_ONLY / V69 的 VERIFIED_ONLY 文档会带着占位摘要进搜索召回——
-- 正文不漏，但"命中了 N 条你看不到的内容"本身就是存在性探针（SearchPolicyFilter
-- 的 javadoc 明令禁止）。补列后镜像查询可以按文档可见性精确放行：
--   VERIFIED_ONLY + 已认证读者 → 可召回；其余被闸文档 → 一律排除。
-- 可空列：V75 之前写入的历史行回读 NULL，按"非 VERIFIED_ONLY"处理（行为不变，保守排除）。
-- 全量重建镜像（管理端检索重建任务）会回填该列。
-- =====================================================================================

ALTER TABLE search_document_content
    ADD COLUMN visibility VARCHAR(24) NULL COMMENT '写入时固化的帖级可见性；历史行为 NULL（按非 VERIFIED_ONLY 处理）';
