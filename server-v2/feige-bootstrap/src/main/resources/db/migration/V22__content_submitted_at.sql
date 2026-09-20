-- =====================================================================================
-- V22 内容送审时刻落点：
--
-- AdminContentRecord 契约必填 submittedAt（审核队列排序/时效展示的事实源），
-- 而内容表此前只有 created_at/published_at——"作者何时把内容送进审核队列"无列可存。
-- 可空列：仅进入 UNDER_REVIEW 的内容有值；历史行回读 NULL（映射层按"无事实省略"处理，
-- 不做非空校验——V15 补列未回填的教训，见 HANDOFF §12.6）。
-- 写路径：Content.create（requiresReview 类型初始即 UNDER_REVIEW）/ submitForReview /
--         编辑把已发布内容打回审核（edit 内 requiresReview 分支）三处回填。
-- =====================================================================================

ALTER TABLE content
    ADD COLUMN submitted_at DATETIME(6) NULL COMMENT '作者送审时刻（进入 UNDER_REVIEW 的事实时间）';
