# W2 第五轮复查（2026-09-21）：一条负结果 + 一条可达的输入校验缺陷

第四轮把"新加的守卫会不会堵死合法路径"过了一遍；这一轮换问题：还有哪些资金路径上的判据
其实是不等价的、或者把客户端错误报成了服务端故障。

工作树 `feige-campus-w2r5` / `feige-campus-w2r5b`（基线 `21884e6b`，一次性 scratch 树，跑完删）。

---

## 1. 负结果：P0-D（重投支付通知改写在途退款）在跑腿侧**不可达**

上轮给二手加的判据是 `PaymentState.fundsArrived()`（`capturesFunds() ∪ REFUND_REQUESTED`）。
跑腿侧对应的两处一直在用 `capturesFunds()`：

| 位置 | 代码 |
|---|---|
| `ErrandApplicationService:253` | `if (order.paymentState().capturesFunds() \|\| order.terminal()) return order;` |
| `ErrandOrder:311` | `Invariant.check(!paymentState().capturesFunds(), …, "重复支付回执：资金已确认到账")` |

按概念它们都**不对**——`REFUND_REQUESTED` 不在 `capturesFunds()` 里，重投的到账通知应当被当成
重放而不是第一笔。但实测打不出这个状态：

```
W2PROBE| 1 在途 payment=REFUND_REQUESTED ticket=01a3185c-…-4f2f13c02e3d refundCmd=1
W2PROBE| 2 重投 -> 受理(无异常)                      ← 服务闸门按 terminal() 早退
W2PROBE| 3 之后 payment=REFUND_REQUESTED ticket=01a3… 到账审计=1   ← 状态一个字没动
W2PROBE| 4 原工单回执 -> 落地
W2PROBE| 5 终态 payment=REFUNDED_FULL refunded=CNY 20.00 orderState=CANCELLED
W2PROBE| 6 领域直接调用 -> V2Exception: 支付到账 非法：CANCELLED → PAID
```

原因是一条**结构性**事实：跑腿的 `REFUND_REQUESTED` 只有三个出生点
（`cancel → CANCELLED`、`expire → EXPIRED`、`declareRiderDefault → EXPIRED`），
而 `ErrandOrderState.canMoveTo` 里 `COMPLETED, CANCELLED, EXPIRED → false`（终态吸收），
`approveRefund` 又要求付款态**已经**是在途 ⇒ **不存在"履约中且退款在途"的跑腿单**。
所以二手那条 P0-D 在跑腿侧被主流程轴表挡住了，`capturesFunds()` 这道错判据根本排不到执行。

**处置：不改这两处判据。** 把一个当前不可达的比较改成 `fundsArrived()` 属于给不会发生的场景加校验，
而且改完无法用测试证明它承重（探针 6 显示领域里先撞的是轴表）。
但把**触发条件**留在这里：

> 任何让跑腿单在**非终态**进入 `REFUND_REQUESTED` 的改动（例如"部分完成后退差额"），
> 必须同时把 `ErrandApplicationService:253` 与 `ErrandOrder:311` 的 `capturesFunds()` 换成
> `fundsArrived()`，并补一条"重投支付通知不得改写在途退款"的用例——参照二手的
> `duplicatePaymentNoticeCannotWipeRuledRefundInFlight`。否则 §30 P0-D 在跑腿侧重演。

---

## 2. 抓到一条可达的：**外币的退款金额变成 500**，而不是 400

`V2AdminOrderController#requireAmount`（`:260-265`）直接拿请求体造金额：

```java
return Money.ofMinor(body.amountMinor(), body.currency() == null ? "CNY" : body.currency());
```

于是后台"强制退款"传 `"currency":"USD"` 时，领域里**第一处碰到这个 Money 的**是
`!amount.isGreaterThan(refundable())`，而 `Money` 的同币种要求抛
`IllegalArgumentException("币种不一致: USD vs CNY")`。`RestErrorHandler:113` 的
`@ExceptionHandler(Exception.class)` 把它兜成 `INTERNAL_ERROR` ⇒

- 管理端看到 500"服务端故障"，实际上是他自己填错了币种；
- 服务端每点一次就 `log.error` 一条带堆栈的"未预期异常"（告警噪音 + 看起来像有人在打资金接口）。

探针原文（同工单号、金额换成外币，绕开上一轮的在途工单守卫）：

```
W2PROBE| 跑腿 approveRefund(USD, 同工单) -> java.lang.IllegalArgumentException: 币种不一致: USD vs CNY
W2PROBE|   是否 V2Exception: false｜命令数=1
```

### 修法：用仓库里**早就写好、但从没被调用过**的那条判据

`Invariant.checkSameCurrency(...)`（`feige-commerce/domain/support/Invariant.java:44`）本来就是干这个的，
全仓引用数 0 —— 判据写了没人接，正是这类缺陷的藏身处。本轮把它接到四个碰钱的位置：

| 位置 | 覆盖的入口 |
|---|---|
| `SecondhandOrder#requireRefundable` | 买家申请退款、审核通过、退款回执 |
| `SecondhandOrder#approveRuledRefund` | 仲裁裁决退款金额 |
| `SecondhandOrder#escrowRefundCommand` | **出账咽喉**（不依赖上游是否校验过） |
| `ErrandOrder#requireRefundable` | 跑腿审核 / 回执 / 中止派生退款 |

资金域是同一句比较的**第二个实例**，且那里没有 `Invariant`（不同模块），所以按域的写法显式抛：

| 位置 | 覆盖的入口 |
|---|---|
| `RefundApplicationService#initiateRefund` | 钱包/担保退款受理：`command.amount()` 与 `order.amount()` |

那句 `funding.requireCurrency(...)` 管的是**账户**币种，且排在可退余额比较之后——晚了一步，救不了
这一句比较，所以必须在比较之前对齐（探针见上表下方与 `RefundAdmissionTest` 的类注释）。

改完同一请求返回 **400 `VALIDATION_FAILED`**（`币种不一致` 的 detail 在错误消息里），
不再产生"未预期异常"日志；同币种的正常路径一字未动。
没有引出新错误码 ⇒ 契约的 `x-error-catalog` 无需变更（`check-contract-sync` 复跑见下）。

### 为什么这五处就是全集（不是"我改了顺手看到的几处"）

把两个模块里所有可能吃到**调用方金额**的比较逐条列出来核过（`grep isGreaterThan|isLessThan|
isGreaterThanOrEqual|subtract`）：

| 比较点 | 两侧来源 | 结论 |
|---|---|---|
| `SecondhandOrder:360` 放款 ≤ 在途资金 | `policy.sellerPayout(heldBalance())` | 由订单自身资金派生 ⇒ 天然同币种 |
| `ErrandOrder:371/447` 净收益 / 违约金 ≤ 跑腿费 | `policy.*` 派生自 `order.fee()` | 同上 |
| `SecondhandOrder:596` 改价只允许下调 | 请求体，但 `:595` 已判 `Money.CNY` | 已把门 |
| `PriceChange:37` | `:31` 显式比币种 | 已把门 |
| `WalletApplicationService:173` 可提现余额 | `requireWalletAccount(..., amount)` 内 `requireCurrency` 在前 | 已把门 |
| `PaymentOrder:181` 累计退款 ≤ 已收 | 唯一入口 `recordRefundSettled`，其金额出自受理时已对齐的 `RefundOrder` | 派生，且受理口本轮已把门 |
| `FourWayReconciliation:53/97` | 两侧都从库里读出的分位汇总 | 非调用方输入 |
| 其余 `subtract`（`refundable()` 两处） | 同一 `Funds` 内的两个字段 | 构造期 `:117` 已锁 CNY |

### 范围外的一条：把请求体转成 Money 的入口里，只有一个还漏

把 `feige-web` 里所有 `Money.ofMinor(请求体字段)` 逐条对着**该字段的 bean 校验**核过（`grep Money.of`
全量命中 7 处构造；跑腿开单 `V2ErrandOrderController` 的 `currency` 在到达 Money 之前就被该路由的
503 挡掉，不构成入口）：

| 入口 | `currency` 字段的约束 | 畸形串（`"usd"`/`"cn"`）会怎样 |
|---|---|---|
| `V2WalletController:147` 充值 | `@NotNull @Pattern("^[A-Z]{3}$")` + `@Valid` | 校验层 400 |
| `V2WithdrawalController:118` 提现 | 同上 | 400 |
| `V2PaymentController:188` 退款 | 同上 | 400 |
| `V2SecondhandOrderController:506` 下单核对价 | `@NotNull @Pattern(...)` | 400 |
| `V2SecondhandOrderController:240`（`money()` 在 `:462`）买家申请退款 | `@NotNull @Pattern(...)` | 400 |
| `V2ListingController:172` 商品价 | `@NotBlank @Size(min=3,max=3)` + 进 Money 前 `strip().toUpperCase(ROOT)` | 归一后 400/通过 |
| `V2AdminOrderController:264` 后台资金动作 | **无任何约束**（`OrderActionRequest.currency` 裸 `String`），`null` 被 `:264` 兜成 CNY，非 null 原样进 `Money.ofMinor` | **500** |

⇒ 残留面只有一个：管理端资金动作的 `currency`。两条收口路都不属 W2 的文件：
① 给它补上与其余六处**同一个** `@Pattern("^[A-Z]{3}$")`（一行；`V2AdminOrderController` 是 W1 名下，
`4f298d75` 最后改过该文件）；② 让 `Money` 的构造校验抛 `V2Exception(VALIDATION_FAILED)`，
一次修好全仓所有"请求体转 Money"（`feige-kernel` 属基础层，会改变共享语义，需 W4/W1 定口径）。
本轮两条都不动，只登记在台账 §55。

**这一处与本节修复的分工要说清**：`"USD"` 这种**合法但错误**的币种能通过其余六处入口的校验，
所以领域/受理层的对齐判据（本轮这五处）不是冗余——例如 `POST /api/v2/payments/{id}/refund` 带
`"currency":"USD"`，`@Pattern` 放行，修复前在 `command.amount().isGreaterThan(order.remainingRefundable())`
这句话上抛 IAE ⇒ 500（M10 实测），修复后 400。边界校验管"格式"，领域判据管"这笔钱和这张单是否
同一种货币"，两层各自承重。

---

## 3. 变异与用例

| 变异 | 抽掉什么 | 结果 |
|---|---|---|
| **M9** | `feige-commerce` 四处 `Invariant.checkSameCurrency` | 两条新用例**全红**，拿到的正是 `java.lang.IllegalArgumentException: 币种不一致: USD vs CNY`——即修复前管理端看到的那个 500。用例判据是"必须是 `V2Exception` 且码为 `VALIDATION_FAILED`"，因此天然带区分力：<br>`SecondhandStateMachineTest.foreignCurrencyRefundAmountsFailAsInvalidRequests:817`<br>`ErrandSettlementIdempotencyTest.foreignCurrencyRefundAmountIsAnInvalidRequestNotAnInternalError:365` |
| **M10** | `feige-money` 受理口的币种对齐 `if` | `RefundAdmissionTest.foreignCurrencyRefundIsRejectedAsInvalidRequest:45` 红，同样是 `IllegalArgumentException: 币种不一致: USD vs CNY`；另一条（本币仍受理）保持绿 ⇒ 不是"什么都拒"的假绿 |
| 全部还原 | — | 逐字节回写 `.m9.orig` / `.m10.orig` 并当场 verify，然后重跑全绿（读数见下）|

一次真红之外的自检：M9 首跑只报了二手 1 例（`Tests run: 1`），因为 `-Dtest='A#m1+B#m2'` 的 `+` 被
surefire 当字面量——那一次不能算变异成功，改逗号重跑才是上表的 2 例。见 §5。

## 4. 门禁读数（全部在 `feige-campus-w2r5b` 现场跑，基线 `21884e6b`）

| 门禁 | 读数 |
|---|---|
| `mvn -o test -pl feige-commerce,feige-money -am` | `feige-commerce 57`、`feige-money 65`，合计 **122 例 0 失败 0 错误 0 跳过**（`SecondhandStateMachineTest` 20→21、`ErrandSettlementIdempotencyTest` 9→10、新增 `RefundAdmissionTest` 2 例）|
| `mvn -o spotbugs:check -Pci -pl feige-commerce,feige-money -am` | 两个模块各自 `BugInstance size is 0`，`BUILD SUCCESS` |
| `mvn -o -Pintegration test -pl feige-bootstrap -am` | **181 例，Failures 0 / Errors 0 / Skipped 1，BUILD SUCCESS**；那 1 例跳过是 `V2ConcurrencyGuardIT.concurrentTopUpOnOneKeyIsNotDeadlocked`，卡片 W8-E2E-P0-3（`Idempotency-Key` 100 并发重放的 `SELECT … FOR UPDATE` 死锁），非 W2 名下、本轮未动 |
| `check-contract-sync` / `check-schema-catalog` / `assert-v2-only` | 见台账 §55 与 `gates-2026-09-21.txt` 的 G 段 |

## 5. 一条测量学补记

`-Dtest='A#m1+B#m2'` **不成立**：surefire 把 `+` 当字面量，只有第一个匹配到，
于是本轮第一次跑 M9 只报了二手那 1 例红，跑腿用例压根没跑（`Tests run: 1` 而不是 2）。
跨类的用例选择必须逗号分隔：`-Dtest='A#m1,B#m2'`。这条与 §30 里"多类必须逗号"是同一件事，
本轮又踩了一次，说明"知道"和"每次照做"之间还差一层——判据：跑完先看 `Tests run` 的数量对不对。
