# W2-C 跨业务线交叉点审查报告（L2 跨模块）

> 审查范围：二手↔跑腿代取、论坛↔二手带货、会员权益↔三线、分账提现↔二手卖家/骑手、举报风控↔全域；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要

- 覆盖：5 个交叉点，逐一读源码证据；引用 wave1 已确认事实（B2/B3/B4/B5）+ 本轮新增交叉线 grep 与逐行核对
- 发现：P0 0 / P1 0 / P2 3 / P3 2；A 1 / B 3 / C 1
- 一句话判断：**五条交叉线中三条结构自洽（代取联动、钱包分账、会员仅二手），两条存在治理缺口（跑腿损坏责任与二手仲裁无桥、论坛举报成立不联动二手/跑腿权限），均不构成资损/越权硬伤，但上线前需 PM 拍板跨线责任与封禁口径。**

## 2. 交叉点逐一审定

### 交叉点 1：二手 → 跑腿"代为取送"

**设计意图**：二手订单付款后，买卖双方可叫跑腿代取货；二手交易全额退款时，收口对应的跑腿单。

**代码事实**：
- 关联结构：`ErrandOrder.ErrandSource(kind=SECONDHAND_ORDER, sourceOrderId, counterpartyId)` 挂在跑腿单聚合上（`feige-commerce/domain/errand/ErrandOrder.java`）。
- 四条不变量（`ErrandSourceLinkTest.java:48-59`）：①仅买卖双方可发起（`placeOrder` 按来源单事实读 counterparty，第三方 ACCESS_DENIED）；②仅二手 PAID 状态可叫跑腿（未付款/已发货 VALIDATION_FAILED）；③同一二手单在途跑腿单最多一张（重复 409）；④对手方不能接本单（卖家不能接买家发起的跑腿）。
- 来源失效：`SecondhandOrderService.commit()` 在 `paymentState` 从非 fullyRefunded → fullyRefunded 跳变时调用 `errandInvalidation.invalidateSource()`（`SecondhandOrderService.java:833-837`）。
- 跑腿侧收口策略（`ErrandSettlementService.java:218-256`）：
  - 未支付 / 已付未接单 → 直接关单 SOURCE_INVALIDATED，沿 `submitRemainingRefund` 全额退跑腿费；
  - 骑手已接单 → **不自动关单**，只广播 `errand.source-refunded-pending`，等人工处置；
  - 重复通知幂等（第二次返回 0，不重复投退款）。
- 双计费判定：二手商品款（`SecondhandOrder.price`）与跑腿费（`ErrandOrder.fee`）是两笔独立支付、两条独立退款链路。二手退款只退商品款；跑腿费是否退由 `invalidateSource` 按跑腿单状态决定。**不存在双计费/双退款。**
- 二手取消联动判定：端口触发条件是"全额退款"而非"取消"。CREATED/RESERVED→CANCELLED 时跑腿单尚未产生（因为只有 PAID 才能叫跑腿），边界闭合；PAID 后取消必然触发全额退款，因此会走到 `invalidateSource`。

**缺口**：
- 物品损坏责任无桥：跑腿 dispute 的原因码 `LOST_OR_DAMAGED`（`ErrandAutoCompletionBlockReason.java:15`）只阻塞跑腿自动完结，**不通知二手订单触发退款/仲裁**。跑腿说"货在我手上坏了/丢了"，二手订单不知道，买家无法据此申请二手退款。责任归属（骑手赔卖家？买家拒签？）无系统裁决路径。

**结论**：B（需 PM 决策物品损坏时二手订单是否联动退款、责任分摊口径）。无 P0/P1。

---

### 交叉点 2：论坛 → 二手"带货/求购"

**设计意图**：帖子挂商品、评论下单，绕过二手订单状态机与风控。

**代码事实**：
- `Content` 聚合无 `attachedListingId` 或任何商品卡片字段（wave1 B3 已逐行确认）。
- `Comment` 聚合无商品引用字段，评论不能直接挂商品或下单。
- `ReactionTargetType.LISTING` 枚举存在，但仅用于**举报/收藏/点赞**的可见性闸（`SecondhandListingVisibilityPort.visibleInTenant`），不用于"帖子挂商品"。
- 论坛发帖/评论无任何调用 `SecondhandOrderService.place` 或 `ReservationRepository.hold` 的代码路径。

**缺口**：无。结构上未留口子——带货只能靠纯文本贴链接，绕不过二手订单的状态机与风控。

**结论**：结构自洽，无 finding。

---

### 交叉点 3：会员权益 → 二手/跑腿/论坛

**设计意图**：会员折扣、优先接单、置顶/曝光额度是否真实扣减且可退，是否可被刷。

**代码事实**：
- 会员模块仅存在于二手线：`SecondhandMembershipApplicationService`（`feige-commerce/application/`）。
  - 费率减免：`memberServiceFeeDiscountBps` / `memberCommissionDiscountBps`（万分比，作用于 `SecondhandFeeCalculator`）。
  - 发布额度加成：`bonusQuota`（`PublishDecision.memberBonusQuota`，二手在线商品额度加成）。
- 跑腿线：grep `membership|Membership|discount|Discount|coupon|Coupon` 在所有 Errand*.java 中 0 命中（wave1 B2-014 已记录）。跑腿费由买家悬赏自定，骑手结算按冻结抽成快照，**无任何折扣计算点**。
- 论坛线：grep `memberPriority|member.*exposure|member.*top|vip.*top|vip.*exposure` 在 feige-social/feige-content 主源 0 命中。置顶/加精是管理员动作（`ContentModerationNotificationHandler`），与会员无关。
- 可退性：`consumeRefundSucceeded`（`SecondhandMembershipApplicationService.java:228-244`）在退款成功时把 ACTIVE 权益 CAS 作废（REVOKED），`findActive` 立即不再命中。**可退。**
- 防刷：购买有 `Idempotency-Key` scoped 到 `actor.actorId() + ACTION_PURCHASE`，占键→insert PENDING→complete 同事务；权益与支付单一比一（`findByPaymentOrderId` + CAS）；重复领取/越权领取无路径。

**缺口**：
- 会员权益仅作用二手，跑腿与论坛无任何会员专属能力。若运营承诺"会员跑腿折扣/会员论坛置顶"，属能力缺失（wave1 B2-014 已记 B 类）。

**结论**：结构自洽（会员仅二手是设计边界，不是 bug）；跑腿/论坛会员能力缺失需 PM 拍板是否纳入。无 P0/P1。

---

### 交叉点 4：分账/提现同时服务二手卖家与跑腿骑手

**设计意图**：同一钱包、同一提现额度、同一风控，是否存在绕过路径。

**代码事实**：
- 钱包模型通用：`WalletApplicationService` 按 `ownerId + LedgerAccountType.USER_WALLET` 解析钱包（`findWalletAccount`），不区分钱来自二手卖货还是跑腿接单。
- 入账隔离：二手卖家放款走 `SettlementKind.ESCROW_RELEASE`，骑手收益走 `SettlementKind.RIDER_EARNING`（`SettlementCommand.java:52`），幂等键以前缀 `"<orderId>:<KIND>"` 隔离，不撞车。
- 提现链路统一：`requestWithdrawal` → 冻结 AVAILABLE→FROZEN → 登记 PENDING 结算单 → `completeWithdrawal` 出款。二手卖家和跑腿骑手走同一方法，无独立路径。
- 风控冻结：`riskFreezeAccount`（`WalletApplicationService.java:699`）按账户冻结，一人一钱包——冻结即同时影响二手收入与跑腿收入。无绕过路径。
- 提现额度：`money.withdrawalEnabled` 总开关同时影响两条线（wave1 B5 已确认），`money.withdrawalMinAmountMinor` 门槛同口径。

**缺口**：无。同一钱包模型下，入账按 kind 隔离、提现统一链路、风控按账户冻结，不存在绕过。

**结论**：结构自洽，无 finding。

---

### 交叉点 5：举报/风控跨线

**设计意图**：在论坛被举报的用户，其二手/跑腿权限是否联动；一处封禁是否全域生效。

**代码事实**：
- 举报裁决 `ReportApplicationService.decideInTx`（`ReportApplicationService.java:215-244`）：
  - `foldTarget` 对 `LISTING`/`COURSE`/`USER` 均返回 `false`（`:336-347`）——即举报成立后，社交层不折叠二手商品、不通知二手下架商品、不限制被举报用户的二手/跑腿权限。
  - 仅 `CONTENT`（折叠帖子）和 `COMMENT`（折叠评论）有实际联动。
- 骑手停用：`RiderApplicationService.suspend`（`RiderApplicationService.java:426`）落 `suspendedUntil`，只影响跑腿接单资格（`RiderEligibility` 判定），**不影响二手买卖权限**。
- 二手线：无用户级"禁售/禁买"状态机（`SecondhandListing` 有 REVIEWING/REJECTED 状态，但那是商品级，不是用户级）。
- 论坛线：无用户级封禁状态机（举报成立只折叠内容，不禁言用户发帖/评论）。

**缺口**：
- 论坛举报 USER 成立后，被举报用户仍可在二手线发商品、在跑腿线接单。一处封禁（无论论坛还是二手）不全域生效。
- 举报 LISTING 成立后，二手商品**不自动下架**（wave1 B3-P2-005 已记录为 P2），需管理员手动去二手后台下架。

**结论**：P2（B 类，需 PM 决策是否需要跨线封禁联动、以及 LISTING 举报成立是否自动下架商品）。不构成资损/越权硬伤，但治理闭环不完整。

## 3. findings 汇总

| ID | 级别 | 处置 | 位置 | 一句话 |
|---|---|---|---|---|
| W2-C-P2-001 | P2 | B | `feige-commerce/domain/errand/ErrandAutoCompletionBlockReason.java:15` | 跑腿 dispute 标记 LOST_OR_DAMAGED 后不联动二手订单退款/仲裁，物品损坏责任无系统桥 |
| W2-C-P2-002 | P2 | B | `feige-social/application/ReportApplicationService.java:336-347` | 举报 USER 成立后不联动二手/跑腿权限，一处封禁不全域生效 |
| W2-C-P2-003 | P2 | B | `feige-social/application/ReportApplicationService.java:345` | 举报 LISTING 成立后二手商品不自动下架（wave1 B3-P2-005 交叉确认） |
| W2-C-P3-001 | P3 | A | `feige-commerce/application/SecondhandMembershipApplicationService.java` 全文 | 会员权益仅作用二手费率/发布额度，跑腿与论坛无会员能力（设计边界，非 bug） |
| W2-C-P3-002 | P3 | C | `feige-money/application/WalletApplicationService.java:699` | riskFreezeAccount 按账户冻结同时影响二手+跑腿收入，跨线风控口径需真库验证 |

## 4. 结构上未留口子/未实现的交叉点（明确记录，不报 bug）

1. **论坛帖子挂商品卡片**：Content 无 attachedListingId 字段，无实现。
2. **评论直接下单**：Comment 无商品引用，无调用 SecondhandOrderService.place 的路径，无实现。
3. **会员跑腿折扣**：Errand*.java 无 discount/membership 引用，无实现。
4. **会员论坛置顶/曝光**：social/content 无会员额度扣减逻辑，无实现。
5. **二手订单取消（非退款）触发跑腿联动**：端口触发条件是全额退款，非取消；但取消时跑腿单尚未产生（只有 PAID 才能叫跑腿），边界闭合，无口子。

## 5. 自检

- 抽 3 条 finding 回读：
  1. W2-C-P2-001 → `ErrandAutoCompletionBlockReason.java:15` 原文 `LOST_OR_DAMAGED,` ✅
  2. W2-C-P2-002 → `ReportApplicationService.java:345` 原文 `case LISTING, COURSE, USER -> false;` ✅
  3. W2-C-P3-001 → grep 证据：`bonusQuota` 仅出现在 `PublishDecision.java:40` 与二手发布额度相关 ✅
- 未跑测试/门禁（只读审查，按规范不执行）。
- 旧结论复核：wave1 B2-014（跑腿会员折扣缺口）、B3-P2-005（举报 LISTING 不通知二手下架）在本轮交叉线审查中**成立**，未被推翻。
