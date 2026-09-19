-- =====================================================================================
-- V20 money 收口两处"算出来的事实没有落点"：
--
--   A. durable_job.params_json：IMPORT_CHANNEL_STATEMENT / RECONCILE_PAYMENT_ORDER 的
--      任务参数（渠道 / 商户号 / 账单日）。此前任务只有 subjectId 一个定位维度，
--      "对账要账单日期、导入要商户与日期"两类参数无处可放——这正是这两类任务
--      一直没有领域出口的原因之一（HANDOFF §15.5.1）。列可空：聚合型任务
--      （CHANNEL_* / CLOSE_*）的主体由 payload_ciphertext（subjectId）承载，不碰本列。
--   B. payment_order.checkout_params：CheckoutTicket.clientParams 的落点。渠道下单成功
--      后收银台参数（appId/prepayId/signType…）此前只活在 worker 的栈帧里，
--      订单一落库即丢——客户端轮询详情永远拿不到调起参数，收银台调不起来
--      （HANDOFF §15.5.2）。列可空：AUTHORIZED 之前本就没有参数；
--      历史行读回空 Map，不做非空校验（V15 补列未回填的教训，见 HANDOFF §12.6）。
--
-- 两列都只追加不修改既有列；无新表，schema_catalog 不需要新登记。
-- =====================================================================================

ALTER TABLE durable_job
    ADD COLUMN params_json TEXT NULL COMMENT '任务参数 JSON（IMPORT/RECONCILE 类：渠道/商户号/账单日）；聚合型任务为 NULL';

ALTER TABLE payment_order
    ADD COLUMN checkout_params TEXT NULL COMMENT '渠道收银台调起参数 JSON（AUTHORIZED 后回读给客户端）；下单前为 NULL';
