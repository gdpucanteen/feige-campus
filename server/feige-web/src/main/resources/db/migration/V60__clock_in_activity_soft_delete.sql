-- V60: 打卡活动软删列（审计 P1 修复配套）
-- 背景: deleteActivity 此前物理删除 bbs_clock_in_activity，已付费用户的打卡记录
-- (bbs_clock_in_record.activity_id) 与支付记录(pay_record) 失去关联主体，且 CLOCK_IN
-- 退款被规则一刀切禁止——"钱已收、服务未履约、退款被拒"。实体加 @TableLogic 后
-- MyBatis-Plus 的 deleteById 自动转为 UPDATE deleted=1，历史数据可恢复、可对账。
-- 守卫式幂等迁移，回滚见 rollback/U60__clock_in_activity_soft_delete.sql。

SET @col_exists := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_clock_in_activity'
      AND COLUMN_NAME = 'deleted'
);
SET @add_sql := IF(@col_exists = 0,
    'ALTER TABLE `bbs_clock_in_activity` ADD COLUMN `deleted` INT NOT NULL DEFAULT 0 COMMENT ''软删标记: 0=正常, 1=已删除(审计P1修复, 原物理删除改软删)''',
    'SELECT 1');
PREPARE add_stmt FROM @add_sql;
EXECUTE add_stmt;
DEALLOCATE PREPARE add_stmt;
