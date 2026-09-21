-- Rollback for V28__operation_audit_outcome.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：删列即丢弃"这次动作被放行还是拒绝"这一格结构化事实，
-- 11 处 audit.deny(...) 的拒绝行退回到只能靠 reason 中文文案辨认（§47.3 登记的原状），
-- 而写侧会撞 1054 Unknown column 'outcome'（两个审计写入者都从 V28 起显式绑这一列）。

ALTER TABLE operation_audit DROP COLUMN outcome;
