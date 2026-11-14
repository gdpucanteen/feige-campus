-- V178：给二手售后欠款台账补上"这笔欠款对应哪张仲裁退款工单"。
--
-- 背景（V177 遗留）：`ESCROW_REFUND` 的幂等键是 `<orderId>:ESCROW_REFUND:<ticketId>`。
-- 台账只存了 order_id，重放时拼不出这条命令 —— 于是"其他放款先抵扣欠款""人工确认抵扣"
-- 两条路都被卡住，只能等队列自己重投。工单号入表后，两边都能按原键重投/补付，
-- 运营在台账里也能直接看到"这笔欠款是哪张工单"。
--
-- 可空是刻意的：老的欠款行（V177 首批）没有工单号，回填不了；新行一律带。

ALTER TABLE secondhand_seller_debt
    ADD COLUMN refund_ticket_id BINARY(16) NULL COMMENT '对应仲裁退款工单（ESCROW_REFUND 幂等键尾段；老行可空）' AFTER reserve_case_id;
