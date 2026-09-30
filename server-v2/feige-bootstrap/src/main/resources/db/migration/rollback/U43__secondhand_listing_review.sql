-- Rollback for V43__secondhand_listing_review.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：删表即丢弃审核决策历史；
-- 审核开关在 settings_json 配置组里（无 DDL 需要回滚），删除配置组由配置更新完成（不在此改数据）。
-- 审核中的商品在删除本表后仍保持 REVIEWING 状态——状态语义在聚合里，写侧自 V43 起依赖本表
-- 落决策行，回滚后审核动作会撞 Unknown table，即本迁移之前的形态（开关关闭=发布即上架）。

DROP TABLE IF EXISTS `secondhand_listing_review`;
