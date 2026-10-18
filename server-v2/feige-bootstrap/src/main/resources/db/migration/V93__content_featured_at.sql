-- =====================================================================================
-- V93 内容精华标记列（content.featured_at）
--
-- 设计口径（与 pinned/collapsed 同属"分发权重"事实，不改状态机）：
--   * 加精/取消精华 = 管理端 Moderation.FEATURED/UNFEATURED：FEATURED 写 featured_at=now，
--     UNFEATURED 清空为 NULL。与置顶（pinned TINYINT）不同，这里用可空时刻而不是布尔——
--     "何时加精"是运营追责事实，列表/筛选可按它排序；NULL = 非精华。
--   * featured_at 不进 PII 目录，也不影响内容状态机：HIDE/ARCHIVE/DELETED 等终态照旧由
--     state 列裁决，精华只是分发权重。
-- =====================================================================================

ALTER TABLE content
    ADD COLUMN featured_at DATETIME(6) NULL COMMENT '精华标记时刻（UTC）；NULL=非精华，FEATURED 写 now，UNFEATURED 清空' AFTER machine_reason;
