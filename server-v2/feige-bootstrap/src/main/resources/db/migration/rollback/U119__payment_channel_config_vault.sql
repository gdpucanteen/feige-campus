-- U119：回滚 V119（支付渠道凭据保险柜）。
-- 运行时注册表随进程重启回到环境变量装配，删表即回到 V118 形态。
DELETE FROM schema_catalog WHERE table_name = 'payment_channel_config';
DROP TABLE IF EXISTS `payment_channel_config`;
