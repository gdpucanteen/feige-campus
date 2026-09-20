-- =====================================================================================
-- V27 errand_order.pending_refund_ticket：跑腿侧补上"这条退款命令已经投出去了"的事实
--
-- 与 V26 是同一条缺陷（P0-F）的两个现场，本轮把二手做穿后接着做跑腿（见 §30.6 第 5 条的登记）。
-- 跑腿侧比二手更直白：`ErrandOrder#approveRefund` 收下 `RefundTicket` 之后**把它整个丢掉**
-- （只判付款态），`refundCommand(ticketId, …)` 又按调用方传进来的 ticketId 算幂等键
-- ⇒ 后台"强制退款"（V2AdminOrderController 的 errand 分支）每换一个审批引用点一次，
-- 就对同一笔在途资金投出一条新的 `ESCROW_REFUND`，金额各自按 `refundable()` 的**毛额**过校验。
-- 超时/中止侧还有一处同族写法：`ErrandApplicationService#submitRemainingRefund` 原来每次现造一个
-- 新工单号（`identifiers.nextPublicId()`），于是"给同一笔退款补投"与"再退一笔"在幂等键上完全不可区分。
-- 说清楚可达性：这条**本身不构成重复出账**——`expire`/`cancel` 之后订单已终态，超时闸门按主流程态
-- 复检，重跑那一次拿不到第二次投递（本轮实测：ACCEPTANCE_TIMEOUT 第二次 applyTimeout 返回空）。
-- 它的真实代价是崩溃窗口无法补偿、以及审计里看不出这条命令对应哪一次审核，所以一并收进登记值。
--
-- 判据与二手完全同源，不重新发明：
--   · approveRefund：已有登记值且不是同一张工单 ⇒ 拒；同工单号放行（审核"提交后投递前崩溃"的
--     人工补投靠它，队列按幂等键判 DUPLICATE，不会真的多退）；
--   · cancel / expire / declareRiderDefault：中止本身派生退款时必须登记工单（`ticketForAbort`），
--     本来就在途的单沿用原工单；
--   · refundCommand：出账咽喉，命令工单必须等于登记值；
--   · confirmRefund：回执工单必须等于登记值，落地即清空。
--
-- 可空且不回填，语义与 V26 一致：NULL = 当前没有在途退款命令。存量已投未回执的命令无法从库里
-- 反推工单号，留 NULL 让历史行可读，第一次真实回执会把状态收敛（回执容忍登记值为 NULL）。
-- 跑腿的骑手收益在完成时就固化进 `funds.riderEarning()`，不随 `heldBalance()` 现算 ⇒
-- 二手那条"退款在途不得放款"（P0-C）在跑腿侧没有对应面，本列只服务退款这一件事。
--
-- 无新表、无新 *_ciphertext 列：schema_catalog 不需要新登记（同 V13/V20/V21/V26 口径）。
-- =====================================================================================

ALTER TABLE errand_order
    ADD COLUMN pending_refund_ticket BINARY(16) NULL
        COMMENT '已投递、未收渠道回执的退款命令工单号；NULL=当前没有在途退款命令'
        AFTER refunded_minor;
