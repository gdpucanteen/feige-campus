-- Rollback for V14__commerce_state_machine_persistence.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
-- 生产不得回滚本文件：trade_order_move 是"发货后为什么被退款"的唯一可答事实源，
-- commerce_settlement_command 删掉会让已受理未应用的放款/退款命令凭空消失（资金对账断链）。
SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS `commerce_order_counter`;
DROP TABLE IF EXISTS `commerce_command_claim`;
DROP TABLE IF EXISTS `commerce_settlement_command`;
DROP TABLE IF EXISTS `secondhand_listing_reservation`;
DROP TABLE IF EXISTS `secondhand_listing_stock`;
DROP TABLE IF EXISTS `secondhand_order_arbitration`;
DROP TABLE IF EXISTS `trade_order_move`;
SET FOREIGN_KEY_CHECKS = 1;

ALTER TABLE secondhand_order
    DROP KEY uk_sh_order_no,
    DROP COLUMN order_no,
    DROP COLUMN item_title,
    DROP COLUMN paid_minor,
    DROP COLUMN payer_account_id,
    DROP COLUMN holding_account_id,
    DROP COLUMN paid_at,
    DROP COLUMN completed_at,
    DROP COLUMN cancelled_at,
    DROP COLUMN closed_at;

ALTER TABLE errand_order
    DROP KEY uk_errand_order_no,
    DROP COLUMN order_no,
    DROP COLUMN campus_id,
    DROP COLUMN required_rider_tier,
    DROP COLUMN distance_meters,
    DROP COLUMN service_window_start,
    DROP COLUMN service_window_end,
    DROP COLUMN pickup_point,
    DROP COLUMN deliver_to_point,
    DROP COLUMN paid_minor,
    DROP COLUMN refunded_minor,
    DROP COLUMN payer_account_id,
    DROP COLUMN holding_account_id,
    DROP COLUMN rider_debit_minor,
    DROP COLUMN accepted_at,
    DROP COLUMN picked_up_at,
    DROP COLUMN delivered_at,
    DROP COLUMN completed_at,
    DROP COLUMN cancelled_at;

DELETE FROM schema_catalog WHERE table_name IN (
    'trade_order_move',
    'secondhand_order_arbitration',
    'secondhand_listing_stock',
    'secondhand_listing_reservation',
    'commerce_settlement_command',
    'commerce_command_claim',
    'commerce_order_counter'
);
