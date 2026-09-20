-- =====================================================================================
-- V26 secondhand_order.pending_refund_ticket：把"这条退款命令已经投出去了"变成聚合里的事实
--
-- 缺陷（P0-F，担保资金重复出账）：退款工单号 ticketId 全程是**调用方给的关联 id**，服务端没有
-- 任何地方登记"这张工单存在、还没审核/已经审核在等回执"。而审核通道与回执通道判余额用的都是
-- `refundable() = paid_amount − refunded_minor`，`refunded_minor` 只在渠道回执时推进 ⇒
-- 同一条在途退款可以被**反复审核**：后台"强制退款"点两次（每次换一个审批引用，
-- V2AdminOrderController:100-103 把审批引用直接当工单号用）就落两条 `ESCROW_REFUND` 命令，
-- 金额各自按毛额通过校验，合计可超过担保资金。跑腿侧同形（:123），本轮先修二手。
--
-- 为什么加列而不是改判据：聚合需要区分两件此前长得完全一样的事——
--   · "买家主张要退"（requestRefund 之后，还没投命令）→ 可以再审核；
--   · "命令已投、等渠道回执"（approveRefund / 裁决执行 之后）→ 再审核就是第二次出账。
-- 两者付款态都是 REFUND_REQUESTED，`refunded_minor` 又都还是 0，**没有任何现存列能把它们分开**，
-- 所以任何不加事实的判据都只能保守过头（本轮 P0-E 的第一版就是拿"这单有仲裁在册"整体让路，
-- 代价是裁决之后买家申请退剩余部分被永久拒）。有了这一列，判据精确到"笔"：
--   · approveRefund / 裁决执行：非空即拒（回执落地清空后才能退下一笔）；
--   · escrowRefundCommand：命令工单必须等于登记值——出账咽喉，与放款侧 P0-C 同一手法；
--   · confirmRefund：回执工单必须等于登记值，落地即清空。
--
-- 可空且不回填：NULL 的语义就是"当前没有在途退款命令"。存量行里已投未回执的命令（如果有）
-- 无法从库里反推工单号——commerce_settlement_command 没有反向查询口，也不该让聚合去猜；
-- 留 NULL 使历史行可读，第一次真实回执会把状态收敛到"无在途"（confirmRefund 容忍登记值为 NULL）。
-- 沿用 V15/V21/V25 教训：新列一律 NULLable，不设非空约束，不做编造性回填。
--
-- 无新表、无新 *_ciphertext 列：schema_catalog 不需要新登记（同 V13/V20/V21 口径）。
-- 位置：AFTER refunded_minor，与"退款进度"三兄弟（refunded_minor / 本列 / payment_state）相邻。
-- =====================================================================================

ALTER TABLE secondhand_order
    ADD COLUMN pending_refund_ticket BINARY(16) NULL
        COMMENT '已投递、未收渠道回执的退款命令工单号（裁决退款存仲裁案号）；NULL=当前无在途退款命令'
        AFTER refunded_minor;
