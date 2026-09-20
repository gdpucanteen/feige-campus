# 担保资金闭环缺一半：`commerce_settlement_command` 有写无读（W2-5 取证登记，2026-09-21）

**一句话**：二手/跑腿的放款与退款命令在跑着的进程里**永远不会被执行**——队列表有人写、没人读，
回执入口有人实现、没人调。**钱不会动，也不会有任何告警说它没动。**
这不是推测，是下面六条 grep 的结论。

## 1. 六条取证（全部 `server-v2` 主干源码，命令可直接复跑）

| # | 断言 | 取证 |
|---|---|---|
| 1 | `commerce_settlement_command` 全仓**只有写入方** | `grep -rn "commerce_settlement_command" server-v2 --include=*.java \| grep /src/main/java/` → 代码命中只有 `JooqSettlementCommandQueue` 自己（1 处 INSERT + 1 处 `REJECTED→PENDING` 复位 UPDATE），另有两处 **javadoc 提及**（见第 6 行）。**零处 SELECT。** |
| 2 | 资金侧的结算用例确实存在，但只被"提现"和"AI 扣费"调用 | `grep -rn "\.settle(" server-v2/*/src/main/java` → `WalletApplicationService:199`（提现出账）、`AiApplicationService:378`（走 `SettlementGateway`，另一条接口）。**交易域的四类结算（`ESCROW_RELEASE/ESCROW_REFUND/RIDER_EARNING/RIDER_DEBIT`）无人调用。** |
| 3 | 回执入口 `recordSettlementResult` **零生产调用方** | `grep -rn "recordSettlementResult" server-v2 --include=*.java` → 定义 2 处（Trade/Errand）+ 测试 5 处（`SecondhandStateMachineTest`/`ErrandSettlementIdempotencyTest`/我的 IT）。**main 里没有任何调用点**，MQ 消费侧、HTTP、job 都没有。 |
| 4 | 兜底重投的超时扫描同样**没人跑** | `grep -rn "dueTimeouts" server-v2/*/src/main/java` → 只有两处定义。`@Scheduled` 的生产 worker 只有 `OutboxDispatcher`/`MoneyJobDispatcher`/`PlatformJobDispatcher`/`EventBacklogGauges`，其中 `PlatformJobDispatcher` 的 handlers 表在 `V2PlatformConfiguration:469` 里只登记了 `notification.retry` 一类。`TimeoutKind.SETTLEMENT_SUBMIT` 的排产路径存在、无驱动。 |
| 5 | 退款到账的**回执入口本身也没有生产调用方** | `grep -rn "confirmRefund(" server-v2 --include=*.java`（排除测试与领域方法）→ 只有 `TradeApplicationService:416` / `ErrandApplicationService:483` 两处定义；`grep -rln "RefundReceipt" feige-web/src/main feige-bootstrap/src/main` → **零命中**。也就是说即便渠道真退了款，也没有任何东西会把它写回订单。（`V2EventBusinessHandlerConfiguration:86` 注册的是 `SECONDHAND_REFUND_FINAL` 的**出站**消费方，不是回执入口。） |
| 6 | 装配注释把愿望写成事实 | `V2CommerceConfiguration:56`："{@link JooqSettlementCommandQueue} 只写 `commerce_settlement_command` 队列表**由资金侧消费**"；`CommerceConfiguration:41` 同调。全仓没有那个消费者。注释属 bootstrap/CommerceConfiguration（不在 W2 名下文件），本轮不跨人改，登记在此并请下一轮把"由资金侧消费"改成"当前无消费方，见 audit-evidence/w2/w2-5-settlement-loop.md"。 |

## 2. 后果（按订单轴读，不是按"报错"读）

- 卖家点"申请放款"：订单四根轴全部推进（`COMPLETED`/`RECEIVED`/`RELEASE_READY`/`SETTLEMENT_REQUESTED`），
  命令落 `PENDING`，**然后就没有然后了**。钱包余额不变，账本没有分录，`settlement_record` 里查不到这笔。
- 买家退款：`ESCROW_REFUND` 命令同样停在 `PENDING`，而订单在审核通过那一刻已经是 `REFUND_REQUESTED`；
  只有 `confirmRefund` 的回执会把钱真正退掉，而回执的唯一来源就是那条没人执行的命令。
  ⇒ **退款永远不到账，`refunded_minor` 永远是 0**。
- 对账抓不到：`ReconciliationApplicationService` 比的是渠道账单 ↔ `payment_order`。
  担保放款/退款不经过渠道，压根不在它的比对面上 ⇒ 库里既没有差异事件，也没有 backlog 指标会响。
- 唯一"看得见"的地方是 `commerce_settlement_command` 里持续累积的 `PENDING` 行——
  今天没有任何查询、指标或告警读它。

## 3. 为什么本轮不顺手实现

补上这条链要同时动三处，任何一处单独做都会造成新的假象：

1. 一个领取器：`SELECT … FOR UPDATE SKIP LOCKED` 领 `PENDING` 行 → 调 `SettlementApplicationService.settle`
   → 回填 `APPLIED/REJECTED`。它是**多副本**的，必须带租约（`durable_job` 已有那套，但队列表不是 `durable_job`）。
2. 一次跨上下文回调：结算成功后要把订单推到 `SETTLED`，即调 `TradeApplicationService.recordSettlementResult`。
   money 不得 import commerce（§15 门禁），所以只能由 bootstrap 侧的协调器持有两边用例，
   或把回执做成 outbox 事件由消费侧落地——**这是一次边界决策，不是补一段代码**。
3. 事务边界：命令回填与订单推进不在同一工作单元时，会出现"钱动了、订单还写着 `SETTLEMENT_REQUESTED`"
   的窗口；这恰好是 §16.2 规则表要回答的问题。

在共享工作树里、在一轮会话的尾部，落一个**第一次启动就会真搬钱**的 worker，风险远高于收益：
写错一处就是真实资金差异，而上面第 2、3 点还悬而未决。因此本轮只交付**可数的事实**：
IT 显式断言命令停在 `PENDING`（`buyerReceiptThenEscrowRelease`），并把类注释写成
"这是缺陷现场留档，不是设计意图"——消费者落地那天，这些断言会第一时间翻红，逼改动连带更新本文件。

## 4. 需要谁拍板

- 边界口径（谁调 `recordSettlementResult`）：需与 §15/§16 的规则表负责人确认，属 Task 12/13 口径，**不是 W2 单方面能定的**。
- 若同意"队列表改为并入 `durable_job` 排产"（复用现成租约/退避/可观测面，比再造一个领取器小），
  需要一次迁移与一次装配改动，我可以按该口径在下一轮落地——先要这个决定。
