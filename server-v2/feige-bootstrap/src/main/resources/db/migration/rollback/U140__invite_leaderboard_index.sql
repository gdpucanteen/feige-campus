-- Rollback for V140__invite_leaderboard_index.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
ALTER TABLE invite_redemption DROP INDEX idx_invite_redemption_rank;
