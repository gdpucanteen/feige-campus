-- Rollback for V91__security_alert_thresholds_and_rider_training.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
-- 回滚后：JooqRiderProfileRepository 的 COLUMNS 投影引用不存在的 training_passed_at 列，
-- 骑手档案读路径在真 MySQL 上会 1054 Unknown column；security_policy 两条阈值键被删除。
-- 回滚前必须确认没有骑手提交考试成绩 / 管理端读取告警阈值的流量在库上。

DELETE FROM security_policy
 WHERE policy_key IN ('alert_abnormal_order_threshold', 'alert_dispute_rate_threshold');

ALTER TABLE errand_rider_profile DROP COLUMN training_passed_at;
