# W2-G 会员付费线 专项审查报告（L2 跨文件数据流）

> 审查范围：会员付费线端到端（权益定义/发放/回收、折扣落地、运营侧、小程序端、计价、合规）
> 时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**
> 旧结论复核：wave1 B5 称"会员与付费运营侧未见实现"——**部分被推翻**（见 §7）

## 1. 结论摘要

- 覆盖：核心文件 15 个完整读（应用服务/端口/仓储/事件/控制器/前端页/配置域），grep 全仓交叉验证
- 发现：P0 0 / P1 2 / P2 3 / P3 2；A 4 / B 2 / C 1
- 一句话判断：**二手会员核心购买→支付→激活→权益闭环已成立**，但运营侧（订单查询/退款处理）和用户侧（自助退款/权益透明展示）缺口显著；跑腿线零权益。若按"二手会员"窄口径上线可做生意，若按"校园通用会员"宣传则权益不成立。

## 2. 最致命的 3 条

1. **[W2-G-P1-001] 会员费退款无发起路径**：`RefundApplicationService.java:116-120` 显式拒绝 VIP 自助退款（payee 是 VIP_LIABILITY 池化科目），全仓无 admin 端点对 VIP bizType 发起退款。`consumeRefundSucceeded`（`SecondhandMembershipApplicationService.java:228-244`）和事件路由（`TradePaymentEventHandler.java:185-189`）都已接好，但**钱退不出去**——用户买了会员想退款只能找人工线下处理，线上无入口。
2. **[W2-G-P1-002] 后台查不到会员订单**：`AdminStateVocabulary.java:221` `ORDER_BIZ_TYPE = List.of("SECONDHAND", "ERRAND")`，VIP 不在白名单。管理员在 `/api/v2/admin/orders` 看不到任何会员付费单，无法核对收入、无法定位用户投诉对应的支付单。
3. **[W2-G-P2-001] 权益（手续费减免）买了用户看不见**：API 返回 `benefits.memberServiceFeeDiscountBps/memberCommissionDiscountBps`（`V2SecondhandPolicyController.java:123-125`），但小程序会员页 `pages-trade/membership/index.vue` 模板 1-86 行**完全没有渲染 benefits 字段**——用户买会员时只看到"加成 N 件在线额度"，不知道还有手续费减免权益。

## 3. 权益定义与发放（端到端追踪）

### 3.1 权益模型

- **DB**：`secondhand_membership_entitlement` 表（`V41__secondhand_quota_membership_credit.sql:57-77`），字段：plan_code(MONTHLY/QUARTERLY/SEMESTER/YEARLY)、plan_duration_days、status(PENDING/ACTIVE/EXPIRED/CANCELLED)、price_minor、bonus_quota、starts_at/expires_at、payment_order_id、version。
- **唯一键**：`uk_entitlement_payment (payment_order_id)`（V41:75）——一个支付单至多激活一份权益。
- **领域**：`SecondhandMembershipEntitlementRepository.Entitlement`（`SecondhandMembershipEntitlementRepository.java:37-137`），状态机 PENDING→ACTIVE（支付回执），ACTIVE→CANCELLED（退款回执），到期由查询侧 `expires_at > now` 判定（不依赖后台改写）。
- **计划定义**：`SecondhandGlobalSettings.Membership.Plan`（`SecondhandGlobalSettings.java:172-188`），价格/时长/加成额度全部配置驱动，默认 4 档（月 800 分/季 2000/学期 3000/年 6800，`defaults():66-70`）。

### 3.2 购买→支付→激活链路

```
POST /api/v2/secondhand/membership/orders
  → V2SecondhandPolicyController.purchaseMembership (:162-190)
    → membership.openPurchase (幂等键占键→insert PENDING 权益→结算键，同事务 :115-141)
    → payments.createPayment (bizType=VIP, bizId=entitlementId, payee=VIP_LIABILITY)
    → membership.attachPayment (CAS PENDING→PENDING, 绑支付单 :148-168)
```

支付成功后：
```
payment.succeeded 事件
  → TradePaymentEventHandler.onPaymentSucceeded (:113-160)
    → 回查 payment_order.biz_type == VIP (:132-138)
    → membership.consumePaymentSucceeded (SecondhandMembershipApplicationService:176-196)
      → 按 paymentOrderId 找权益
      → 校验金额一致（:187-188，不一致进死信）
      → 查旧权益 expiresAt（续费叠加 :189-190）
      → activate(): starts=max(旧expiresAt, paidAt), expires=starts+durationDays (:90-100)
      → CAS compareAndSet(ACTIVATED, PENDING, version) (:193)
```

**幂等证据**：
- 库层：`uk_entitlement_payment` 挡住同一支付单激活两份权益
- 应用层：`consumePaymentSucceeded` 先查 `activable()`（仅 PENDING），已 ACTIVE 重放幂等吸收（:183-186）
- CAS：`compareAndSet` where id+status+version（`JooqSecondhandMembershipEntitlementRepository.java:111-126`）
- V146：`uk_payment_escrow_live` 生成列扩进 VIP bizType，防止"createPayment 成功与 attachPayment 之间崩溃导致重复建单"窗口（`V146__payment_live_unique_vip.sql:9-22`）

### 3.3 退款→回收链路

```
refund.succeeded 事件
  → TradePaymentEventHandler.onRefundSucceeded (:177-192)
    → 回查 biz_type == VIP (:185)
    → 同事务 membershipRefunds.consumeRefundSucceeded (:186-188)
      → ACTIVE → revoked() → CAS → CANCELLED (:235-240)
      → CANCELLED 重放幂等吸收 (:241)
      → PENDING/EXPIRED 不写历史 (:242)
```

**关键缺口**：退款链路的"消费端"完整，但"发起端"缺失。见 §5。

### 3.4 到期/降级

- 到期不依赖后台任务改写状态：`findActive` SQL 条件 `status=ACTIVE AND expires_at > now`（`JooqSecondhandMembershipEntitlementRepository.java:142-155`），过期即不命中。
- 到期后超额商品处理：`SecondhandQuotaGuardApplicationService` + `SecondhandQuotaGuardWorker`，按配置 `KEEP_ALL`（默认，保留在架、停止新发）或 `DELIST_OLDEST`（从旧到新下架至额度内）。
- 到期预览：`GET /api/v2/secondhand/membership/expiry-preview`（`V2SecondhandPolicyController.java:198-205`），返回受影响商品清单（上限 20 条）。

## 4. 折扣落地：逐条权益 vs 商品/服务

| 权益 | 定义位置 | 落地位置 | 状态 |
|------|---------|---------|------|
| 在线商品加成额度 | `Plan.bonusQuota`（V41:66） | `PublishDecision.evaluate:40-41` `memberBonus = membership.bonusQuota()`，`effectiveQuota = freeQuota + memberBonus` | ✅ 已落地 |
| 买家服务费减免 | `FeePolicy.memberServiceFeeDiscountBps`（`SecondhandGlobalSettings.java:105`） | `SecondhandFeeCalculator.calculate:26-27` `member ? discountBps : 0`；调用点 `SecondhandOrderService.java:664-665` | ✅ 已落地（按**买家**会员身份） |
| 卖家佣金减免 | `FeePolicy.memberCommissionDiscountBps`（`:106`） | `SecondhandFeeCalculator:28-29`；同一 `member` 布尔值（买家会员） | ⚠️ 按买家身份减免卖家佣金——是否产品意图需 PM 确认 |
| 跑腿服务费/跑腿价优惠 | — | `ErrandApplicationService.java` grep `entitlement|membership|VIP` 命中 0 | ❌ 未实现 |
| 论坛/社区权益 | — | 无任何 membership 引用 | ❌ 未实现 |
| 其他商品/服务优惠 | — | 无优惠券/促销码系统（grep `coupon|promoCode` 命中 0） | ❌ 不适用 |

**计价坑检查**：
- 会员价与普通价共用同一计价路径：`SecondhandOrderService.calculateFees:656-666` 每次下单都查 `memberships.findActive(tenantId, buyerId, now)`，传入 `member` 布尔给同一个 `SecondhandFeeCalculator.calculate`。会员价不是独立计价路径，是同一计算器的参数化分支——**无"会员价被优惠券二次打折"风险（无优惠券系统）**。
- 会员退款按原价退：`consumeRefundSucceeded` 只做权益作废，不涉及退款金额计算。退款金额由资金域 `RefundApplicationService` 决定，当前无 VIP 退款发起路径（见 §5）。
- 费用快照：下单时 `SecondhandFeeSnapshot.of(tenantId, orderId, fees, now)` 冻结费率快照（`SecondhandOrderService:668-680`），后续退款/放款按快照计算，不随配置变更漂移。

## 5. 运营侧盘点

| 能力 | 后端端点 | 后台 UI | 状态 |
|------|---------|---------|------|
| 会员商品/价格/权益配置 | `PUT /api/v2/admin/secondhand/settings`（含 membership.plans + feePolicy） | `apps/admin/src/v2/views/secondhand/settings.vue`（plans 表格 + feePolicy 4 个输入框） | ✅ 已实现 |
| 会员订单查询 | ❌ 无（`ORDER_BIZ_TYPE` 仅 SECONDHAND/ERRAND，`AdminStateVocabulary.java:221`） | ❌ 无 | ❌ 未实现 |
| 会员退款处理 | ❌ 无 admin 端点对 VIP 发起退款；自助退款被 `refundableByOwner` 拒绝（`RefundApplicationService.java:116-120`） | ❌ 无 | ❌ 未实现（消费端已接，发起端缺失） |
| 会员对账 | 通用账本有 `VIP_LIABILITY` 科目（`LedgerAccountType.java:25-26`），但无会员专属对账报表 | ❌ 无 | ⚠️ 半成品（账在但无报表） |

## 6. 小程序端盘点

| 能力 | 位置 | 状态 |
|------|------|------|
| 会员中心页 | `apps/mini-program/src/v2/pages-trade/membership/index.vue`（359 行） | ✅ 已实现 |
| 入口 | `pages/profile/index.vue:166` 跳转 `/v2/pages-trade/membership/index` | ✅ 已实现 |
| 权益说明（当前会员状态+到期时间） | 模板 :13-20 | ✅ 已实现 |
| 权益说明（手续费减免） | API 返回 `benefits`（:123-125），**Vue 模板未渲染** | ❌ 缺失 |
| 续费入口 | 同页 plan 列表 + 购买按钮（:64-81） | ✅ 已实现（续费叠加逻辑在 activate:95-96） |
| 到期预告 | :23-39（expiryPreview） | ✅ 已实现 |
| 退款/取消会员 | ❌ 无 | ❌ 未实现 |
| 发票/凭证 | ❌ 无（全仓 grep `invoice|发票` 无业务命中） | ❌ 未实现 |

## 7. 合规检查

- **自动续费/连续包月**：全仓 grep `autoRenew|continuousMonthly|recurring` 命中 0。会员是一次性购买（买 30 天就 30 天，到期不自动扣）。**不涉及自动续费合规问题**。
- **会员协议**：`AgreementService.java:38` 登记了 `KEY_MEMBERSHIP_AGREEMENT` 文档键，支持发布/下线状态机。协议内容由后台配置发布。
- **宣传与实际一致性**：会员页宣传"在线商品加成额度"（`bonusQuota`）——与 `PublishDecision` 实际生效一致。手续费减免权益 API 返回但前端不展示——**不构成虚假宣传，但用户知情权缺失**（P2）。

## 8. 三张清单

### 8.1 已闭环

| # | 能力 | file:line |
|---|------|-----------|
| 1 | 权益表 + 状态机（PENDING/ACTIVE/CANCELLED） | V41:57-77; SecondhandMembershipEntitlementRepository.java:63-137 |
| 2 | 购买建单 + 幂等键 | SecondhandMembershipApplicationService.java:98-142 |
| 3 | 支付成功激活 + 金额校验 + 续费叠加 | SecondhandMembershipApplicationService.java:176-196; Entitlement.activate:90-100 |
| 4 | 退款成功回收权益 | SecondhandMembershipApplicationService.java:228-244; TradePaymentEventHandler.java:185-189 |
| 5 | 库层幂等（uk_entitlement_payment + uk_payment_escrow_live 扩 VIP） | V41:75; V146:9-22 |
| 6 | CAS 并发控制 | JooqSecondhandMembershipEntitlementRepository.java:111-126 |
| 7 | 后台配置会员产品（价格/时长/加成/开关） | V2AdminSecondhandSettingsController.java:67-115; settings.vue:43-78 |
| 8 | 后台配置手续费减免比例 | V2AdminSecondhandSettingsController.java:98-102; settings.vue:86-96 |
| 9 | 在线商品加成额度落地 | PublishDecision.java:40-41 |
| 10 | 二手买家服务费减免落地 | SecondhandOrderService.java:664-665; SecondhandFeeCalculator.java:26-27 |
| 11 | 到期预览（提前通知） | V2SecondhandPolicyController.java:198-205; policy.expiryPreview:107-132 |
| 12 | 到期超额商品处理守卫 | SecondhandQuotaGuardApplicationService + Worker |
| 13 | 小程序会员中心页 + 购买流程 | membership/index.vue（359 行） |
| 14 | VIP 负债科目入账 | V2SecondhandPolicyController.java:234-239; LedgerAccountType.VIP_LIABILITY |

### 8.2 半成品

| # | 能力 | 问题 | file:line |
|---|------|------|-----------|
| 1 | 会员退款 | 消费端（退款→作废权益）已接好，但**无发起路径**：自助退款被 refundableByOwner 拒绝，无 admin 退款端点 | RefundApplicationService.java:116-120; 全仓无 VIP 退款发起调用 |
| 2 | 后台订单查询 | VIP 不在 ORDER_BIZ_TYPE 白名单，管理员看不到会员订单 | AdminStateVocabulary.java:221 |
| 3 | 权益透明度 | API 返回手续费减免 bps，但小程序会员页不渲染——用户不知道买会员能省手续费 | V2SecondhandPolicyController.java:123-125; membership/index.vue 模板无 benefits 渲染 |
| 4 | 卖家佣金减免按买家身份 | member 布尔来自 buyerId 的权益，但减免同时作用于 sellerCommission——是否"买家是会员则卖家也减佣"需 PM 确认 | SecondhandOrderService.java:664; SecondhandFeeCalculator.java:28-29 |
| 5 | 会员对账 | VIP_LIABILITY 科目存在，但无会员专属收入/对账报表 | LedgerAccountType.java:25-26 |

### 8.3 未实现

| # | 能力 | 影响 | file:line |
|---|------|------|-----------|
| 1 | 跑腿服务费/跑腿价会员优惠 | 跑腿线零 membership/entitlement 引用 | ErrandApplicationService.java grep 命中 0 |
| 2 | 自动续费/连续包月 | 不存在（非缺陷，若产品要此功能需新建） | 全仓 grep autoRenew 命中 0 |
| 3 | 用户自助退款/取消会员 | 用户买错/不想用了无线上退款入口 | 无端点 |
| 4 | 发票/电子凭证 | 会员费无开票能力 | 全仓 grep invoice 无业务命中 |
| 5 | 后台会员退款处理 UI | 客服/运营无法为用户办理会员退款 | 无 UI |

## 9. 上线阻断判断

**按"二手会员"窄口径**（代码实际定位：表名 `secondhand_membership_entitlement`，控制器 `/api/v2/secondhand/`）：
- 核心交易闭环（买→付→激活→权益使用→到期）✅ 可上线做生意
- **上线前必须补**：① 会员退款发起路径（P1，否则客诉无法闭环）；② 后台会员订单可见（P1，否则运营盲飞）
- P2 项（权益透明度、卖家佣金口径）不阻断上线但影响转化和用户预期管理

**按"校园通用会员"口径**（四条线同时上线的宣传口径）：
- 跑腿线零权益 = 权益不成立 = **上线阻断（P0）**。用户在会员中心买了"会员"，跑腿下单不享受任何优惠，宣传与实际不一致。
- 需 PM 明确：会员到底是"二手会员"还是"校园通用会员"。若是后者，跑腿权益落地是 P0 阻断项。

## 10. 旧结论复核

- wave1 B5 §6 称"会员与付费运营侧未见实现，套餐/权益/会员订单/退款/开票口径在本切片无代码"——**被推翻**。
  - 推翻原因：B5 只审了 `feige-platform` 模块，会员代码在 `feige-commerce` 模块（`SecondhandMembershipApplicationService` 等 6 个生产文件 + 完整事件链路）。权益定义、发放、回收、配置、小程序购买均已实现。
  - B5 说对的部分：运营侧（订单查询/退款处理 UI/对账报表）确实未实现——本报告 §8.2/§8.3 已逐条证实。

## 11. 自检

抽 3 条 finding 回读：
1. W2-G-P1-001（退款无发起路径）：回读 `RefundApplicationService.java:116-120` `refundableByOwner` 仅允许 USER_WALLET payee；grep 全仓 `initiateRefund.*VIP` 命中 0——成立。
2. W2-G-P1-002（后台查不到 VIP 订单）：回读 `AdminStateVocabulary.java:221` `ORDER_BIZ_TYPE = List.of("SECONDHAND", "ERRAND")`——成立。
3. W2-G-P2-001（benefits 前端不渲染）：回读 membership/index.vue 模板 1-86 行，grep `benefits|discount|服务费|佣金` 命中 0——成立。
