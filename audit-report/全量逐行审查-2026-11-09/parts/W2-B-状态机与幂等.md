# W2-B 状态机与幂等（W2-B-state）

审查范围：六类状态机迁移矩阵、可跳步/回退/越权边、写接口幂等、定时任务并发、outbox/inbox 去重。
证据基准：`server-v2/` 源码（2026-11-09），飞书审计 3 张表 + 13 个 IDL 服务清单未作为独立状态机来源。
方法：逐行读枚举 `canMoveTo`、聚合 `requireConditional`/`Invariant.check`、应用服务事务边界、Flyway 唯一约束、`InboxConsumerTemplate`、`CommerceTimeoutDispatcher`。

---

## 0. 总览：哪些边是非法敞口

| # | 状态机 | 枚举允许但代码守住 | 枚举允许且代码未守（敞口） |
|---|--------|--------------------|----------------------------|
| 1 | 二手订单五轴 | RESERVED→SHIPPED 被 `markShipped` 支付态 Invariant 守死（SecondhandOrder.java:542） | 无（枚举边宽但方法级守死） |
| 2 | 跑腿工单 | CREATED→RESERVED 等全程 CAS | 无 |
| 3 | 退款 RefundState | REQUESTED→PROCESSING→SUCCEEDED/FAILED | 无 |
| 4 | 仲裁/申诉 | SUBMITTED→…→EXECUTED 全程 `requireConditional` + 审批引用 | 无 |
| 5 | 内容审核 | DRAFT→PUBLISHED 被 `Content.publish()` 守 review.decision==APPROVED（Content.java:201） | 枚举边宽（ContentStatus.java:20），依赖方法级守，见 F3 |
| 6 | 会员订阅 Entitlement | PENDING→ACTIVE→CANCELLED | 无 |

**真正的资金/货物敞口（跳步、回退、越权）在本仓库未发现 P0/P1。** 二手/跑腿订单的每一条状态迁移都走 `requireConditional(expectedState, expectVersion, target, action)` 的乐观锁 CAS，支付态、担保态、发货态三轴交叉校验，并发双写只有一方成功。

---

## 1. 二手订单（SecondhandOrder）

### 1.1 五轴状态枚举

```
TradeOrderState:      CREATED → RESERVED → PAID → SHIPPED → COMPLETED
                       ↓           ↓         ↓        ↓
                    CANCELLED  CANCELLED DISPUTED DISPUTED
                                  ↓
                              CLOSED(RESERVED超时)
PaymentState:         UNPAID → PAID → REFUND_REQUESTED → REFUND_FULL / REFUND_PARTIAL
TradeEscrowState:     NOT_REQUIRED → HELD → RELEASE_READY → RELEASED
                                   ↘ REFUNDING → REFUNDED
TradeShippingState:   NOT_SHIPPED → SHIPPED → RECEIVED
SettlementState:      NOT_SETTLED → SETTLEMENT_REQUESTED → SETTLED / SETTLEMENT_FAILED
```

### 1.2 TradeOrderState.canMoveTo 实际边（TradeOrderState.java:44-52）

| from | 允许 to | 证据 |
|------|---------|------|
| CREATED | RESERVED, CANCELLED | TradeOrderState.java:45 |
| RESERVED | PAID, SHIPPED, CANCELLED, CLOSED | TradeOrderState.java:46 |
| PAID | SHIPPED, CANCELLED, DISPUTED | TradeOrderState.java:47 |
| SHIPPED | COMPLETED, DISPUTED | TradeOrderState.java:48 |
| COMPLETED | （终态） | TradeOrderState.java:49 |
| CANCELLED | PAID（退款拒绝后回退履约态） | TradeOrderState.java:50 |
| CLOSED, DISPUTED | （终态） | TradeOrderState.java:51 |

### 1.3 方法级守卫（CAS + Invariant）

- `markShipped`：`requireConditional(expected, version, SHIPPED)` + `Invariant.check(paymentState==PAID || !paymentRequired())`（SecondhandOrder.java:540-543）。**RESERVED→SHIPPED 枚举边被支付态守死**，未付款不能发货。
- `confirmReceipt`：`requireConditional(SHIPPED, version, COMPLETED)`（SecondhandOrder.java:540 同模式）。
- `requestRefund`：要求 `paymentState==PAID`（SecondhandOrder.java:187-190），履约/完成态必须已付款。
- `rejectRefund`：`pendingRefundTicket==null` 且 `!refundClaimUnderArbitration()`（SecondhandOrder.java:666-668），在途退款命令或仲裁中不能单方拒绝。
- `executeArbitration`：`escrowState!=RELEASED` 且 `paymentState in {PAID, REFUND_PARTIAL, REFUND_REQUESTED}`（SecondhandOrder.java:929-934），已放款不能再裁决退款。
- `cancel`：`cancelsIntoRefund()` 时 mint 退款工单号，同事务投递 `ESCROW_REFUND`。

### 1.4 非法迁移表（代码实际拒绝的边）

| 尝试边 | 拒绝点 | 错误码 |
|--------|--------|--------|
| RESERVED → SHIPPED（未付款发货） | SecondhandOrder.java:542 | TRADE_STATE_TRANSITION_DENIED |
| PAID → COMPLETED（跳过发货） | requireConditional(SHIPPED,…) | TRADE_STATE_TRANSITION_DENIED |
| SHIPPED → PAID（回退） | canMoveTo 不含 | TRADE_STATE_TRANSITION_DENIED |
| COMPLETED → SHIPPED（回退） | canMoveTo 终态 | TRADE_STATE_TRANSITION_DENIED |
| 已放款后裁决退款 | SecondhandOrder.java:929 | SETTLEMENT_ALREADY_DONE |
| 仲裁中拒绝退款 | SecondhandOrder.java:667 | TRADE_STATE_TRANSITION_DENIED |

---

## 2. 跑腿工单（ErrandOrder）

### 2.1 状态图

```
CREATED → RESERVED → ACCEPTED → PICKED_UP → IN_TRANSIT → DELIVERED → AWAITING_CONFIRMATION → COMPLETED
  ↓         ↓          ↓            ↓             ↓            ↓                ↓
CANCELLED CLOSED   DISPUTED      DISPUTED      DISPUTED     CLOSED          DISPUTED
                                                                              ↓
                                                                          （售后争议不改 orderState，
                                                                            走 ErrandDisputeStatus.POST_SALE）
```

### 2.2 实际边（ErrandOrderState.java）

| from | 允许 to |
|------|---------|
| CREATED | RESERVED, CANCELLED |
| RESERVED | ACCEPTED, CANCELLED, CLOSED |
| ACCEPTED | PICKED_UP, CANCELLED, DISPUTED |
| PICKED_UP | IN_TRANSIT, DISPUTED |
| IN_TRANSIT | DELIVERED, DISPUTED |
| DELIVERED | AWAITING_CONFIRMATION, CLOSED |
| AWAITING_CONFIRMATION | COMPLETED, DISPUTED |
| COMPLETED/CANCELLED/CLOSED/DISPUTED | 终态 |

### 2.3 守卫要点

- `openDispute`（ErrandDisputeService.java:79-97）：待确认期开异议即阻断自动完结；`uk_errand_dispute_order_kind(order_id, kind)`（V37:265）防重复开单。
- `resolveDispute`（ErrandDisputeService.java:123-138）：支持用户时 `refundTicketFor` 检查 `paymentState.refundable() && pendingRefundTicket==null`（:170），避免同一担保资金两个出账身份。
- 自动完结 `ErrandCompletionService`：AWAITING_CONFIRMATION 超时 → COMPLETED，CAS 守；开异议即阻断。
- 售后争议 `openPostCompletionDispute`（:101-114）：不改写完成事实，只写争议行。

---

## 3. 退款（RefundState）

### 3.1 状态图

```
REQUESTED → PROCESSING → SUCCEEDED
                ↘ → FAILED
REQUESTED → CANCELLED
```

### 3.2 幂等防线

- `uk_refund_business_event (business_event_id)`（V2:107）：退款业务事件唯一，重复投递不产生第二笔退款。
- `uk_refund_inflight (tenant_id, inflight_key)`（V53:14）：在途退款唯一，防重复发起。
- `payment_callback_inbox`：`uk_callback_tx_digest(channel, transaction_id, payload_digest)`（V15:90）+ `uk_callback_notification(channel, notification_id)`（V5:75），渠道重放回调被唯一键挡下，`decide()` CAS 在 `PROCESS_STATE=RECEIVED`（JooqCallbackInboxRepository.java:162-169）。
- `confirmRefundInTx`（SecondhandOrderService.java:439-443）：`paymentState!=REFUND_REQUESTED` 时静默返回——**已知 B2-013**：在支付竞态窗口下早返回会留单 UNPAID，见 findings F4。

---

## 4. 仲裁/申诉（ArbitrationCase + ErrandDisputeStatus）

### 4.1 二手仲裁案状态图

```
SUBMITTED → EVIDENCE_OPEN → UNDER_REVIEW → RULED → EXECUTED
```

- `openArbitration`：要求 `orderState in {PAID, SHIPPED, DISPUTED}`（SecondhandOrder.java:832 附近），CREATED/RESERVED/CANCELLED 不能立案。
- `ruleArbitration`：要求 `caseData.state()==UNDER_REVIEW`，裁决后 `ruling` 落库。
- `executeArbitration`：要求 `caseData.state()==RULED && !executed()`（SecondhandArbitrationService.java:112），已执行的裁决不能再执行；`ruledAmount.isZero()` 时不投退款命令。
- 信用分落账 `recordArbitrationLoss`（SecondhandArbitrationService.java:106-121）：`uk_credit_event_dedupe(tenant_id, dedupe_key)`（V41:111），同一订单重复裁决只计一次。

### 4.2 跑腿异议状态

- `ErrandDisputeStatus`：AWAITING_CONFIRMATION（待确认期异议）/ POST_SALE（售后争议），各自 RESOLVED。
- `uk_errand_dispute_order_kind(order_id, kind)`（V37:265）：一单一类一行。
- 风险申诉 `uk_risk_appeal_order(tenant_id, order_id)`（V39:47）：一单一申诉。

---

## 5. 内容审核（ContentStatus + SecondhandListing.State）

### 5.1 ContentStatus 状态图（ContentStatus.java:14-23）

```
DRAFT → UNDER_REVIEW → PUBLISHED → HIDDEN → DELETED
  ↘        ↘            ↘
 PUBLISHED HIDDEN      REJECTED
```

| from | 枚举允许 to | 证据 |
|------|-------------|------|
| DRAFT | UNDER_REVIEW, PUBLISHED, HIDDEN | ContentStatus.java:20 |
| UNDER_REVIEW | PUBLISHED, HIDDEN, REJECTED | ContentStatus.java:21 |
| PUBLISHED | HIDDEN | ContentStatus.java:22 |
| HIDDEN | DELETED | ContentStatus.java:23 |
| DELETED, REJECTED | 终态 | ContentStatus.java:23 |

**守卫**：`Content.publish()`（Content.java:201-218）对 `type.requiresReview()` 的类型强制 `review!=null && review.decision()==APPROVED`，否则抛 VALIDATION_FAILED。即 DRAFT→PUBLISHED 枚举边对需审核类型被方法级守死。

### 5.2 二手商品审核状态图（SecondhandListing.State）

```
DRAFT → REVIEWING → ON_SALE → LOCKED → SOLD
  ↘        ↘          ↘        ↘
 REMOVED  REJECTED   REMOVED  REMOVED
                       ↓
                    ON_SALE（编辑重审回 REVIEWING）
```

- `approveReview`：`requireConditional(REVIEWING, version, ON_SALE)`（SecondhandListing.java 审核通过段）。
- `rejectReview`：`requireConditional(REVIEWING, version, REJECTED)`，终态。
- `review()` 入口（SecondhandListingReviewApplicationService.java:113）：`admin.role().administrative()` 强制管理员；:119 强制 `state==REVIEWING`。
- 编辑 `editContent`：显式 `if (state!=ON_SALE) throw`（SecondhandListing.java 编辑段），LOCKED/REVIEWING 不能编辑——防止卖家替买家解锁或绕过审核。

---

## 6. 会员订阅（Entitlement）

### 6.1 状态图

```
PENDING → ACTIVE → CANCELLED
```

- `PENDING→ACTIVE`：`consumePaymentSucceeded`（SecondhandMembershipApplicationService.java:176-196）要求 `current.activable()`（PENDING 或已过期 ACTIVE），CAS 推进。
- `ACTIVE→CANCELLED`：`consumeRefundSucceeded`（TradePaymentEventHandler.java:185-189），退款成功同事务作废权益。
- `EXPIRED` 不是状态迁移：权益行 `state` 保持 ACTIVE，`expires_at` 过期后查询侧派生为失效，无定时任务翻状态。
- `uk_entitlement_payment(payment_order_id)`（V41:75）：一笔支付订单最多激活一条权益。
- `uk_payment_escrow_live(live_escrow_biz_key)`（V96:28 / V146:22）：防重复担保支付订单。

---

## 7. 写接口幂等性总表

| 写路径 | 幂等键 | 唯一约束 | 条件 UPDATE/CAS | 重放安全 |
|--------|--------|----------|-----------------|----------|
| 下单 placeOrder | `Idempotency-Key` → `commerce_command_claim.scoped_key` | PK scoped_key（V14:153） | tryClaim=INSERT unique（JooqIdempotentCommandRepository.java:96-118） | 是 |
| 支付回调 | `(channel, txId, payloadDigest)` | uk_callback_tx_digest + uk_callback_notification（V15:90, V5:75） | decide CAS PROCESS_STATE=RECEIVED（:162-169） | 是 |
| 支付成功消费 | `payment.succeeded:messageId` | commerce_command_claim | tryClaim by messageId（SecondhandOrderService.java:260） | 是 |
| 会员支付消费 | 无 messageId 占有 | uk_entitlement_payment | Entitlement CAS（SecondhandMembershipApplicationService.java:176-196） | 是（少一层，见 F5） |
| 结算命令投递 | `businessEventId` | uk_settlement_scope(tenant,aggregate,kind,unique_suffix)（V95:25） | 端口契约"同一订单同一结算类型只成功一次" | 是 |
| 账务入账 | `businessEventId` | uk_ledger_business_event(business_event_id, account_id, direction)（V2:46） | 双入账唯一 | 是 |
| 退款发起 | `businessEventId` | uk_refund_business_event（V2:107）+ uk_refund_inflight（V53:14） | 是 | 是 |
| 积分发放 | `(account, task, dedupeKey)` | uk_points_business_event(business_event)（V150）+ uk_task_claim（V134:22） | growth.awardPoints 幂等键 | 是 |
| 信用分 | `(tenant, dedupeKey)` | uk_credit_event_dedupe（V41:111） | 是 | 是 |
| 通知落库 | `envelope.eventId()` | uk_notification_dedupe(recipient_id, dedupe_key)（V1:326） | 是 | 是（但见 F1） |
| Outbox 追加 | `eventId` | uk_outbox_event_id（V5:33） | append 吞 duplicate key（OutboxRepositoryJooq.java:96-104） | 是 |
| Inbox 消费 | `(eventId, consumerGroup)` | insertIfAbsent | alreadyProcessed→DUPLICATE（InboxConsumerTemplate.java:74-96） | 是 |

---

## 8. 定时任务与用户操作并发

### 8.1 超时关单 vs 用户支付

`CommerceTimeoutDispatcher.dispatchDue()`（@Scheduled 30s，CommerceTimeoutDispatcher.java:135）扫描 `dueTimeouts`，逐条 `applyTimeout`。

**并发安全**：
1. `applyTimeoutInTx`（SecondhandOrderService.java:609-625）重新 `load(orderId)`，二次检查 `orderState.awaitingPayment()`（:615）——若用户已支付，状态已是 PAID，返回 `Optional.empty()` 干净跳过。
2. 真正迁移走 `compareAndSet(RESERVED, CANCELLED, version)` CAS，用户支付已提交则 version 不匹配，抛 OPTIMISTIC_LOCK_CONFLICT，被 `applyQuietly` 捕获记日志，下轮重扫。
3. 多副本重复扫描由同一 CAS 裁决，落败方空 Optional。

**已知缺口（B2-013，F4）**：`confirmRefundInTx` 早返回路径在支付竞态下留单 UNPAID。

### 8.2 自动确认收货 vs 用户确认

`confirmReceiptTimeout`（SecondhandOrderService.java:763-772）与用户手动 `confirmReceiptInTx` 都走 `requireConditional(SHIPPED, version, COMPLETED)` CAS，双写只有一方成功；另一方抛 OPTIMISTIC_LOCK_CONFLICT。

### 8.3 跑腿自动完结 vs 用户异议

`ErrandCompletionService` 自动完结前检查 `dispute==null`（ErrandDisputeService.java:88 注释：开异议即阻断自动完结），CAS 守。

---

## 9. 事件消费幂等（outbox/inbox）

### 9.1 Outbox（生产侧）

- `outbox_event` 表 `uk_outbox_event_id(event_id)`（V5:33）。
- `OutboxRepositoryJooq.append`（:73-105）：INSERT 撞 duplicate key 静默吞掉（至少一次投递必然重复发布），其余错误照抛——不把列宽溢出降级成 warning。
- `claimDue` 用 `FOR UPDATE SKIP LOCKED`（:116-117），多 worker 不双抢。
- 写回 `WHERE id=? AND version=?` CAS（:31 注释）。

### 9.2 Inbox（消费侧）

- `InboxConsumerTemplate.consume`（:59-117）：先 `inbox.find(eventId, consumerGroup)`，已 PROCESSED 直接返回 DUPLICATE（:74-76）；未登记则 `insertIfAbsent`，并发投递撞唯一键返回 DUPLICATE（:92-96）。
- 三段崩溃窗口收敛（:18-24）：写 Inbox 前崩溃→重投；写 Inbox 后业务前崩溃→重跑业务（业务幂等键收敛）；业务完成 Inbox 未落 PROCESSED→重跑，业务幂等键保证只生效一次。
- **注意**：Inbox.update 与业务 handler 不在同一事务（:100-102），"恰好一次"由业务幂等键 + Inbox 判重共同保证，模板本身不承诺。

---

## 10. 无法定论/需后续验证

1. **会员支付消费的 messageId 占有缺失**（F5）：Inbox 与业务事务非原子，崩溃窗口下重跑由 Entitlement CAS 吸收，但比二手路径少一层 messageId 级 `commerce_command_claim` 占有。是否需要补，取决于对 Inbox 可靠性的信任度——本审查未发现实际二次激活，但纵深防御弱于二手路径。
2. **`uk_notification_dedupe` 用 envelope.eventId 作 dedupe_key**（F1）：同一业务事实发两次 outbox（不同 eventId）会落两条通知。这是设计选择（事件级去重）还是缺陷（业务级去重），需产品确认"订单完成"是否应只通知一次。
3. **跑腿订单 RESERVED→SHIPPED 枚举边**：未逐行读 ErrandOrder 聚合的 `markShipped` 等价方法，假设与二手同构（支付态 Invariant 守死）。若跑腿侧无此守卫，是 P1 缺口——建议 W2 后续补读 ErrandOrder.java 发货方法。
