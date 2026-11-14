# W2-A 金额链路逐行审查（L2 跨文件数据流）

- 课题：W2-A-money
- 范围：计价入口 → 报价快照 → 订单应付 → 支付单 → 支付回调 → 分账 → 结算 → 退款/仲裁赔付
- 方法：只读源码逐跳核对，所有结论附 file:line；未跑测试。
- 基准：`server-v2/` HEAD（2026-11-09 工作树）。

---

## 1. 总览 ASCII 链路图

```
                       ┌─────────────────────────────────────────────────────────┐
                       │  边界契约：所有金额入参 = amountMinor(long 分) + currency │
                       │  Money.ofMinor(long,String) 直接构造，无 BigDecimal 元串  │
                       └─────────────────────────────────────────────────────────┘
                                            │
        ┌───────────────────────────────────┼───────────────────────────────────┐
        ▼                                   ▼                                   ▼
  [跑腿计价]                          [二手计价]                          [会员/充值]
  用户悬赏 feeMinor                    listing.priceMinor                  plan.priceMinor
  (V2ErrandOrderController:204)      (V2SecondhandOrderController:938)  (SecondhandMembershipApplicationService:106)
        │                                   │                                   │
        │ 建议价 quote:                    │ calculateFees:                    │
        │  base+max(0,km-1)*perKm          │  member=findActive(...)          │
        │  (ErrandFulfillmentConfigSvc:418)│  (SecondhandOrderService:664)   │
        │  clamp[min,max]                  │  SecondhandFeeCalculator.calc    │
        │  (ErrandLifecycleService:86)    │   =BigDecimal HALF_UP (B2-27)   │
        ▼                                   ▼                                   ▼
  ErrandOrder.funds.fee(Money)          SecondhandOrder.FeeSnapshot        PaymentOrder.amount(Money)
  paidAmount 回调时必须 == fee          buyerTotal=price+buyerServiceFee    = plan price
        │                                   │                                   │
        └──────────────┬────────────────────┴───────────────────────────────────┘
                       ▼
              PaymentOrder.create(amount, payeeAccount=PLATFORM_ESCROW or USER_WALLET)
                       │  ledger.post("payment:<id>:hold", 借备付金+X / 贷担保户+X)
                       ▼
              PaymentGateway 下单
                       │
                       ▼
              渠道回调 → PaymentCallbackApplicationService.decodeAndDispatch
                ① inbox.recordIfAbsent (幂等去重, :368)
                ② callback.paidAmount == order.amount (精确等值, :393)
                ③ order.paid(...) CAS 状态机 (:583)
                ④ ledger.post("payment:<id>:capture", 借担保户-X / 贷在途负债+X)
                       │
        ┌──────────────┼──────────────────────────────┐
        ▼              ▼                              ▼
   [跑腿完成]     [二手放款]                      [退款/仲裁]
   riderEarning=   SettlementLegPlanner.build    RefundApplicationService
   netOf(fee,bps)  (heldBalance→sellerWallet +   三阶段幂等键:
   =fee-floor(     platformCommission)           reserve/payout/restore
   fee*bps/10000)  ledger.post("settlement:<id>:legs")
   (ErrandServiceSupport:226)                     ledger.post(refund:<id>:*)
                       │                              │
                       └──────────────┬───────────────┘
                                      ▼
                            LedgerPosting.build（非负守卫）
                              + checkpoint_version CAS（乐观锁串行化）
                                      │
                                      ▼
                            WalletAccount 投影（firstTimeMutation 幂等）
```

---

## 2. 逐跳表：环节 | 位置 | 单位 | 转换 | 风险

| # | 环节 | 位置 | 单位 | 转换/公式 | 风险/备注 |
|---|------|------|------|-----------|-----------|
| 1 | C 端入参→Money | V2ErrandOrderController.java:204；V2SecondhandOrderController.java:938；V2PaymentController.java:154；V2WalletController.java:152 | long 分 + String 币种 | `Money.ofMinor(long, currency)` 直接构造；契约字段即 `amountMinor: long` | 无 BigDecimal/元字符串在边界出现；**未发现浮点入参** |
| 2 | 二手价校验 | V2SecondhandOrderController.java:932-938；SecondhandOrderService.createFromListing:196-202 | long 分 | `clientAmount.equals(serverListingPrice)` 精确等值，不等即 409 | 客户端报价仅用于核对，不参与计算 |
| 3 | 二手会员判定 | SecondhandOrderService.java:664 | — | `memberships.findActive(tenantId, buyerId, now).isPresent()` → boolean | **决定性证据：二手会员折扣真的作用于买家服务费+卖家佣金**（见 §4） |
| 4 | 二手费率计算 | SecondhandFeeCalculator.java:26-45 | Money(long) 进 / BigDecimal 中间 / long 出 | `buyerServiceFee = price * buyerServiceRateBps * (1 - memberDiscount) / 10000`；`setScale(0, HALF_UP)`；卖家佣金同款 | **唯一 BigDecimal 使用点，RoundingMode.HALF_UP**（B2-27） |
| 5 | 二手买方应付 | SecondhandOrderService.java:666；SecondhandFeeBreakdown.java:29-32 | long 分 | `buyerTotal = price + buyerServiceFee`（Money.add，long 加法） | 无舍入，纯加法 |
| 6 | 二手卖家到手 | SecondhandFeeSnapshot.sellerNetOn:62-67 | long 分 | `sellerNet = itemAmount - sellerCommission - buyerServiceFeeOnRefund`；部分退款按 heldBalance 比例缩 | 退款时 sellerNet 重算，见 hop 13 |
| 7 | 跑腿建议价 | ErrandFulfillmentConfigService.java:418-424, 130-133 | long 分 | `billedKm=ceil(distM/1000.0)`；`suggested=base+max(0,billedKm-1)*perKm`；`clamp[min,max]` | `ceil` 用 double（行 419,424），结果转 long；**仅影响建议价，不影响实付** |
| 8 | 跑腿实付 | ErrandOrder.java:351, 579 | Money(long) | `funds.fee = spec.fee()`（用户悬赏）；回调时 `paidAmount.equals(fee)` 精确等值 | 用户自填悬赏，被 [min,max] clamp（ErrandLifecycleService:86-93） |
| 9 | 跑腿骑手到手 | ErrandServiceSupport.java:226 → CommercePolicy.java:82-88 | long 分 | `riderEarning = fee - floor(fee * platformCommissionBps / 10000)`（整数除法截断） | **floor 截断，平台多得 <1 分/单**；与二手 HALF_UP 口径不一致 |
| 10 | 支付单创建 | PaymentApplicationService.createPayment:216-246；createReserveCommand:248-265 | Money(long) | ledger.post(`payment:<id>:hold`)：借备付金+X / 贷担保户+X | businessEventId 由 orderId 确定性派生 |
| 11 | 支付回调去重 | PaymentApplicationService.handleCallback:368 | — | `inbox.recordIfAbsent(pending)` 命中即返回 DUPLICATE | 已解码回调不重放 |
| 12 | 回调金额校验 | PaymentApplicationService.java:393 | Money(long) | `callback.paidAmount().equals(order.amount())` 精确等值 | 不等即 400，不落账 |
| 13 | 回调状态 CAS | PaymentApplicationService.java:583；JooqPaymentOrderRepository.java:199-206 | — | `UPDATE payment_order SET version=v+1 WHERE id=? AND version=v` | 并发回调只有一个赢家；输家 OPTIMISTIC_LOCK_CONFLICT → 重读 → 已 PAID → DUPLICATE |
| 14 | 回调 capture 落账 | PaymentApplicationService.java:681 | Money(long) | ledger.post(`payment:<id>:capture`)：借担保户-X / 贷在途负债+X | LedgerPosting.build 非负守卫；checkpoint_version CAS |
| 15 | 二手放款分账 | SecondhandOrderService.releaseEscrowInTx:525-533 → SettlementLegPlanner.build:53-96 | Money(long) | 借平台佣金负债 / 贷卖家钱包；金额=heldBalance | ledger.post(`settlement:<id>:legs`) |
| 16 | 跑腿骑手结算 | ErrandSettlementService：消费订单完成事件 → SettlementLegPlanner | Money(long) | 借担保户 / 贷骑手钱包；金额=riderEarningOf（hop 9） | 与二手共用 SettlementLegPlanner |
| 17 | 退款受理 | RefundApplicationService.initiateRefundInTx:215-253 | Money(long) | 币种先比对(:215)；在途退款闸(:223)；`amount<=remainingRefundable`(:228)；ledger.post(`refund:<id>:reserve`) | 资金先落：来源-X / 待退科目+X |
| 18 | 退款出金 | RefundApplicationService.confirmSuccessInTx:316-341 | Money(long) | 退款单 CAS(:323)；`order.recordRefundSettled` 累加守卫(:328)；ledger.post(`refund:<id>:payout`) | 跨退款单超付防线在 PaymentOrder.java:183-187 |
| 19 | 退款红冲 | RefundApplicationService.releaseReservationInTx:426-443 | Money(long) | ledger.reverse(`refund:<id>:reserve`, `refund:<id>:restore`) | 仅 FAILED+补偿工单可触发 |
| 20 | 仲裁赔付 | SecondhandArbitrationService.executeArbitrationInTx:124-142 | Money(long) | ruledAmount→RefundTicket→escrowRefundCommand→走 hop 17 | 金额来自仲裁案 refundAmount，受同一退款守卫约束 |
| 21 | 提现冻结 | WalletApplicationService.requestWithdrawalInTx:220-268 | Money(long) | ledger.post(`<withdrawalId>:freeze`)：AVAILABLE-X / FROZEN+X；无手续费 | 见 §6 并发分析 |
| 22 | 提现出款 | WalletApplicationService.disburseInTx → SettlementApplicationService.settlePendingOnly | Money(long) | findByBusinessEventForUpdate 行锁（JooqSettlementRepository:109-116）；ledger.post(`<id>:payout`) | 双审批闸 + PENDING-only CAS |
| 23 | DB 列类型 | V100__errand_config_quote_coefficients.sql:10-11；V116:10 | INT/BIGINT 分 | 所有 `*_minor` 列为整数分；无 DECIMAL/FLOAT 列 | 与 Money(long minor) 一致 |

---

## 3. 跑腿计价公式（距离/重量/时段/加急）

**实际公式**（ErrandFulfillmentConfigService.java:130-133，ConfigPayload.suggestedFeeMinor）：

```
billedKm  = ceil(distanceMeters / 1000.0)          // :419，double ceil 后转 long
suggested = quoteBaseFeeMinor                       // :131
          + max(0, billedKm - 1) * quotePerKmFeeMinor  // :132
suggested = clamp(suggested, minFeeMinor, maxFeeMinor)  // :133
```

- **重量**：订单 spec 收集 packageWeightMeters（ErrandOrder spec），但 grep 全包 `weightFee|weightSurcharge` **零命中**——重量只展示，不计价。
- **时段/夜间**：grep `nightSurcharge|timeSurcharge|nightFee` **零命中**——无夜间加价。
- **加急**：grep `urgentFee|urgentSurcharge|加急费` **零命中**——`urgent` 字段存在（V2ErrandOrderController:181），但只作订单属性展示，不影响 fee。
- **四舍五入/截断**：`ceil(distM/1000.0)` 用 double（行 419,424），但结果仅作为整数计费公里数参与 `long * long` 乘法；**没有任何 money 列走浮点**。建议价是 long 分。
- **实付 ≠ 建议价**：实付是用户在 [min,max] 内自填的悬赏（ErrandLifecycleService:86-93），建议价只作 C 端引导。

---

## 4. 会员折扣是否作用到跑腿与二手（决定性证据）

### 二手：**已实现，真作用**

调用链（逐跳可复算）：

```
SecondhandOrderService.calculateFees(:656)
  → memberships.findActive(tenantId, buyerId, now).isPresent()   // :664
  → SecondhandFeeCalculator.calculate(price, member, feePolicy)  // :665
     → effectiveRate(buyerServiceRateBps, member ? memberServiceFeeDiscountBps : 0)  // :27
     → effectiveRate(sellerCommissionRateBps, member ? memberCommissionDiscountBps : 0) // :29
        → price.multiply(rateBps).multiply(BPS - discountBps).setScale(0, HALF_UP)     // :41-45
```

- 证据文件：`SecondhandOrderService.java:664-665`、`SecondhandFeeCalculator.java:26-45`、`SecondhandGlobalSettings.java:105-125`（两个 discountBps 配置项）。
- 会员折扣 = 买家服务费费率 × (1 − memberServiceFeeDiscountBps/10000)，卖家佣金费率同理。折扣是**费率折扣**，不是金额直减。

### 跑腿：**未实现，零调用**

- 在 `feige-commerce/.../domain/errand/` 与 `application/Errand*.java` 全包 grep `member|Member|discount|Discount|vip|Vip|VIP` **零命中**（grep 结果中所有 member 命中都在 trade/policy/application config，无一在 errand 路径）。
- ErrandOrder.funds.fee 直接来自 spec.fee()（ErrandOrder:351），无任何折扣入参。
- 骑手到手 = netOf(fee, platformCommissionBps)（ErrandServiceSupport:226），fee 本身不打折。

**结论：wave1 的"未见实现"怀疑在跑腿侧被证实；二手侧已实现。** 这是产品口径问题（会员权益仅二手费率折扣，跑腿不打折），还是漏实现——需要产品确认；代码层面无 bug，但与"会员全场折扣"的直觉不符。

### 优惠券：**系统不存在**

全包 grep `coupon|Coupon|promo|Promo|voucher|Voucher` 在 `src/main/java` 下零命中（仅 test 与 AddressBook/ActivitySignup 等无关命名）。**无优惠券叠加逻辑可审。**

---

## 5. 退款超付 / 部分退款累加 / 重复退款

### 5.1 退款金额是否可能超过原支付

- **受理闸**：RefundApplicationService.java:228 `command.amount().isGreaterThan(order.remainingRefundable())` → 抛 REFUND_EXCEEDS_PAID。
- **领域不变量**：PaymentOrder.recordRefundSettled（PaymentOrder.java:183-187）`refundedAmount + amount <= amount`，否则抛 REFUND_EXCEEDS_PAID。
- **跑腿侧**：ErrandOrder.confirmRefund:1136-1138 `prospective = refundedAmount.add(amount); !prospective.isGreaterThan(paidAmount)`。
- **二手侧**：SecondhandOrder.releaseEscrowInTx:506-511 按 refund 比例缩 sellerNet。

### 5.2 部分退款累加是否可能超额

- 跨退款单累加靠 `recordRefundOnPaymentOrder` CAS 重试循环（RefundApplicationService:488-502，最多 5 次）：每次冲突重读最新 order，在最新 refundedAmount 上重算守卫。
- **但有一个在途闸**：RefundApplicationService:223-227 `findInFlight(order.orderId())` 命中即拒——**同一支付单同一时刻只允许一笔在途退款**。这意味着部分退款不能并发，只能串行；前一笔 SUCCEEDED/FAILED(已红冲) 后才能发起下一笔。
- 跑腿侧 ErrandOrder 有 `refundedAmount` 累加字段（:92），confirmRefund 每次 add。

### 5.3 能否重复退款（幂等键）

三层幂等：

| 层 | 位置 | 键 |
|----|------|----|
| 命令幂等 | RefundApplicationService:189-209 | `idempotencyKey.scopedTo(requestedBy,"create-refund")` + requestDigest(paymentOrderId\|amount\|fundingAccount) |
| 分录幂等 | LedgerApplicationService.post | `refund:<id>:reserve` / `refund:<id>:payout` / `refund:<id>:restore`（RefundOrder.java:80,82,84） |
| 状态 CAS | RefundApplicationService:323-325 | refundOrder.version 乐观锁 |

同键重放返回既有退款单（:196-197）；不同键并发被在途闸（:223）挡住。

---

## 6. 并发：支付回调 / 提现 / 余额扣减

### 6.1 同一订单两次支付回调

- `inbox.recordIfAbsent`（PaymentApplicationService:368）：已解码回调直接 DUPLICATE。
- 若绕过 inbox（重试 worker），:583 `orders.save(order.paid(...), order.expectedVersion())` CAS——第二个事务 `UPDATE ... WHERE version=v` 影响 0 行 → OPTIMISTIC_LOCK_CONFLICT（JooqPaymentOrderRepository:199-206）。
- 捕获分录 businessEventId = `payment:<id>:capture`，ledger 唯一键兜底。
- **结论：并发回调安全，不会重复入账。**

### 6.2 提现并发

- 申请闸：WalletApplicationService:249 `view.available().isLessThan(amount)` 是 read-then-check（非行锁），但真正冻结走 ledger.post（:255）。
- ledger.post 内 LedgerAccountCas.advanceCheckpoints（LedgerAccountCas:106-112）`UPDATE ... SET version=v+1, available=available-X, frozen=frozen+X WHERE account_id=? AND slot=? AND version=v`——**checkpoint 版本乐观锁串行化**。
- 第二个并发提现 CAS 冲突 → OPTIMISTIC_LOCK_CONFLICT → LedgerApplicationService:230 重试循环重读余额 → AVAILABLE 已不足 → LEDGER_INSUFFICIENT_BALANCE。
- 出款阶段：JooqSettlementRepository.findByBusinessEventForUpdate:109-116 用 `FOR UPDATE` 行锁（settlePendingOnly）。
- **结论：并发提现安全，无重复出款。**

### 6.3 余额扣减事务边界

- 所有资金动作都在 `unitOfWork.inTransaction(...)` 内（PaymentApplicationService:299、RefundApplicationService:152、SettlementApplicationService:84、WalletApplicationService:216）。
- LedgerPosting.build（domain 层）在写入前校验 `debit >= 0`，拒绝负余额。
- **未发现跨事务裸扣余额的路径。**

---

## 7. 金额类 finding 清单（详见 W2-A-findings.csv）

| ID | 级别 | 类 | 标题 |
|----|------|----|------|
| W2-A-001 | P2 | C | 跑腿骑手到手用 long floor 截断，与二手 BigDecimal HALF_UP 口径不一致 |
| W2-A-002 | P2 | C | 跑腿计价无重量/时段/加急加价公式（产品期望 vs 实现差距） |
| W2-A-003 | P2 | C | 会员折扣不作用于跑腿 fee（代码零调用，需产品确认是否漏实现） |
| W2-A-004 | P3 | C | 系统无优惠券模块（全包零命中） |
| W2-A-005 | P3 | C | 提现无手续费（freeze 全额，产品口径待确认） |
| W2-A-006 | P3 | B | 跑腿建议价用 double ceil 转 long（未污染 money，但属浮点边界） |
| W2-A-007 | P3 | C | 骑手违约扣款 RoundingMode.CEILING，与骑手到手 floor 方向相反 |
| W2-A-008 | P3 | B | 二手部分退款 sellerNet 重算依赖 heldBalance 快照，跨比例累加未做对账断言 |

---

## 8. 本次审不出结论（缺什么）

1. **支付网关真实回调金额是否可能与 order.amount 出现分位差异**：渠道（微信/支付宝）回调金额一般到分，但网关 adapter 在 `PaymentCallbackApplicationService.decodeAndDispatch` 之上还有一层 channel adapter，本 wave 未读 `PaymentGatewayPort` 的实现（fake/stub vs 真实 SDK）。若真实网关回调返回 BigDecimal 元字符串再转 minor，存在 HALF_UP 未指定风险。**缺：真实 channel adapter 源码或契约样本。**
2. **二手 fee snapshot 与实际结算 legs 的金额对账**：releaseEscrowInTx:525 调 SettlementLegPlanner.build 时传入 heldBalance，未在同一事务内 assert `heldBalance == snapshot.sellerNetOn(heldBalance)`。若 snapshot 行被并发改（理论上不可变），可能漂移。**缺：JooqSecondhandFeeSnapshotRepository 是否有 version/CAS。**
3. **跑腿骑手到手金额是否真的落进骑手钱包**：ErrandSettlementService 消费完成事件后调 SettlementApplicationService.settle，我读了 SettlementApplicationService 但未逐行读 ErrandSettlementService 的 leg 构造（payeeAccount 是否真的解析到骑手 USER_WALLET）。**缺：ErrandSettlementService.java 完整 leg build 段。**
4. **提现手续费产品口径**：代码无手续费，但是否产品要求收 0.1% 之类——需产品文档确认，不是代码 bug。
