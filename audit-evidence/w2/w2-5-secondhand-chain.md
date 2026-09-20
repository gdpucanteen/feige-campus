# W2-5 二手「退款→仲裁→强制完成→放款」真库全链路（2026-09-21，工程师 W2）

新增 `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/commerce/SecondhandArbitrationSettlementIT.java`
（5 例，真 MySQL 8.4 + Testcontainers + 生产装配 `CommerceConfiguration.productionDefaults(...).compose(15 个真 jOOQ 适配器, JooqUnitOfWork)`）。
跑一次即挖出**三个 P0**（第三轮复检又补出第 4 个，见 3c），全在主代码里，都不是内存替身能看见的形状。

## 1. 为什么必须真库

这条链此前只有 `SecondhandStateMachineTest`（13 例，`CommerceFakes` 内存台架）。内存台架不经过：
仲裁案列表的 AES-GCM 密文列、`commerce_settlement_command` 的 `business_event_id` 唯一键、
`trade_order_move` 审计、五根状态轴在同一条 CAS 上的推进。这四样恰好是全仓唯一
"错了一定静默"的地方——列/绑定/约束与领域契约不一致时，内存台架一声不响。

## 2. P0-A：案卷写密文、读明文（任何一次 CAS 写之后订单永久读不回）

`JooqSecondhandOrderRepository` 写侧把案卷加密进 `secondhand_order_arbitration.doc_ciphertext`：

```java
// 第 228 行
byte[] arbitrationsDoc = cipher.encrypt(
        ArbitrationDocCodec.toJson(next.arbitrations(), next.orderId()), aad(next.orderId()));
```

读侧（第 315 行）却把**密文容器**直接喂给 JSON 解析器：

```java
List<ArbitrationCase> arbitrations = ArbitrationDocCodec.fromJson(
        row.get(ARBITRATIONS_CIPHERTEXT), orderId);   // ← 修复前
```

后果不是"读不到案卷"，而是**任何一次 CAS 写之后，整个订单一律读不回**：`compareAndSet` 在
状态行更新成功后**无条件**重写案卷密文行（哪怕聚合里一个仲裁案都没有，`toJson(List.of())` 也要加密落库），
于是下一次 `load()` 就把密文容器喂给了 JSON 解析器。`load()` 是每个命令的第一步，
所以真实影响面不是"发过仲裁的单子"，而是**付过款的每一单**：付款通知本身是一次 CAS，
之后详情/发货/退款/放款/仲裁全部 500，且没有回退路径——买家的钱就此卡死在担保户。
（变异检验 M1 里 `preShipmentRefundClosesOnChannelReceipt` 这一路**根本没立案仲裁**，也照样炸，见第 5 节。）

修法：读侧按同一 AAD 解密，空容器（无案卷的行）保持 null 交给 codec 处理。

```java
private byte[] decryptArbitrationDoc(byte[] container, PublicId orderId) {
    if (container == null || container.length == 0) {
        return null;
    }
    return cipher.decrypt(container, aad(orderId));
}
```

## 3. P0-B：`REFUND_PARTIAL` 裁决在领域层就执行不了（死分支）

`SecondhandOrder` 构造不变量（第 138 行）原为：

```java
Invariant.check(paymentState == PAID || paymentState.refunded() || !needsPayment, …, "履约/完成态必须已完成付款");
```

而 `executeArbitration` 的 `REFUND_PARTIAL` 分支把订单**留在履约态**（`approveRuledRefund(target, orderState, …)`）
并把付款态推到 `REFUND_REQUESTED` —— 上面这条不变量不认 `REFUND_REQUESTED`，于是
"已发货 → 裁决部分退款 → 执行"必然抛 `TRADE_STATE_TRANSITION_DENIED`。
`REFUND_FULL` 分支不会撞上它，因为它把主流程轴推到 `CANCELLED`（不在不变量范围内）——
这正解释了为什么既有测试全绿：`REFUND_PARTIAL` 这个枚举值在 `feige-commerce` 的测试里
**一次都没被裁决过**（`grep -rn REFUND_PARTIAL server-v2/feige-commerce/src/test` = 0 命中）。

修法是把"资金是否还在平台手上"写进不变量，而不是绕过它：

```java
// REFUND_REQUESTED 同样是"买家已实付、钱还在平台手上"：它只能从 PAID 迁入。
Invariant.check(paymentState == PaymentState.PAID
        || paymentState == PaymentState.REFUND_REQUESTED || paymentState.refunded() || !needsPayment, …);
```

`UNPAID` / `AUTHORIZED` 依旧被拒（`AUTHORIZED` 是"预授权未捕获"，见同文件上一段不变量），
所以"没付钱就发货"的老路没有被放开一寸。

## 3b. P0-C：放开 P0-B 之后暴露的**双付出账**窗口（同一轮内一并堵掉）

放开 `SHIPPED + REFUND_REQUESTED` 之后，出现一条此前不可达的序列：

1. 仲裁裁决部分退款 30.00（`Money.ofCnyMinor(3_000L)`）并执行 → 命令 `ESCROW_REFUND(3000 分)` 已投，
   付款态 `REFUND_REQUESTED`，
   但 `refunded_minor` **仍是 0**（只有渠道回执 `confirmRefund` 才推进它）；
2. 买家确认收货 → 订单进 `COMPLETED / RECEIVED / RELEASE_READY`；
3. 卖家申请放款 → `release()` 算的是 `policy.sellerPayout(heldBalance())`，
   而 `heldBalance() = paidAmount − refundedAmount = 100.00`（10000 分，退款那 3000 分还没落账）；
4. 于是同一笔担保资金两头出账：买家拿回裁决的 30.00，卖家拿走 100.00 扣 2% 佣 = 98.00，
   合计 128.00 > 担保资金 100.00。

修法放在**唯一的出账咽喉**上——`SecondhandOrder#escrowReleaseCommand`（卖家申请放款、
裁决放款后的放款、`SETTLEMENT_SUBMIT` 超时重投三条路径都要经过它，
所以不依赖调用方记得检查）：

```java
Invariant.check(paymentState != PaymentState.REFUND_REQUESTED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
        "退款在途不得生成放款命令：在途金额未进 refundedAmount，先放后退会两头出账");
```

没有选择"把在途金额也从 heldBalance 里扣掉"那种算法：那会让命令金额依赖一笔**尚未成为事实**的
退款（渠道回执可能失败/被拒），资金事实必须按发生顺序排队，而不是靠预测对方结局来算净额。
IT 的 T1 因此扩成"在途被拒 → 回执落地 → 按净额 (10000−3000)×98% = 6860 分放款"，既钉住拒，也钉住放行后的金额。

**同时核过没有同类问题的地方**（避免"我以为没有"）：跑腿侧 `ErrandOrder#earningCommand` 用的是
**已固化的** `funds.riderEarning()`（`rider_income_minor` 列，完成时冻结的事实），不是
`heldBalance` 派生量，所以"在途退款改变放款基数"这条形状在跑腿不存在；取消后另有 `RIDER_DEBIT` 扣回。

## 3c. P0-D：重复的支付到账通知会把"退款在途"的订单当首投处理（第三轮复检抓到）

同一个放开动作的**第二个**下游后果，位置在入账侧而不是出账侧：

```java
// TradeApplicationService#consumePaymentSucceeded —— 修复前的闸门
if (order.paymentState().capturesFunds() || order.terminal()) { return order; }
```

`capturesFunds()` 回答的是"钱此刻还在不在账上"，而这里要问的是"这笔钱**是否已经记过一次**"。
`REFUND_REQUESTED` 不在前者之列却在后者之内 ⇒ 重投的支付通知穿过闸门进 `confirmPayment`：
`requireConditional` **容忍同态**（`if (target != orderState)` 才校验迁移），付款态
`REFUND_REQUESTED → PAID` 又是 `canMoveTo` 允许的回边，于是订单被重写成"刚付完款"，
再因预约已被消费而走 `预约已失效 → cancel` 分支——**一条重投把还在履约的订单推到 CANCELLED，
并在途中把在途退款标记抹掉一次**。P0-B 之前 `(PAID, REFUND_REQUESTED)` 不可构造，所以这条路是
我的改动打开的。

修法是把那一个概念写成一个谓词，两处共用（`PaymentState#fundsArrived` = `capturesFunds() || REFUND_REQUESTED`），
`consumePaymentSucceeded` 的早退与 `SecondhandOrder#confirmPayment` 的守卫都改用它。
安全性论证：`REFUND_REQUESTED` 只能从 `PAID`/`REFUNDED_PARTIAL` 迁入（`canMoveTo`），
而 `cancel()` 只在 `refundable()` 时才置它在途 ⇒ **"在途"必然意味着钱到过账**，
早退不会吞掉真正的首投。

`close()` 那条同样的"没捕获资金才让关"判据**没有**改：`PAID → CLOSED`、`SHIPPED → CLOSED` 在主流程
迁移表里本来就非法，兜底已在轴上。这条不是推断——`ruledRefundInFlightOrderCannotBeClosedInsteadOfRefunded`
把它钉成了用例。跑腿侧同理不需要改：它的 `REFUND_REQUESTED` 只出现在终态 `CANCELLED` 上，
`order.terminal()` 已经拦住。

**改完之后仍然没解决的那一半**：修的是"重投不该改状态"，不是"双重扣款该被发现"。
同一笔交易订单出现第二条已支付的支付订单时，交易侧现在只是安静地按重放返回；
money 侧的 `CHANNEL_REFUND_LATE_PAYMENT` 只管"**关单后**仍收款"（`PaymentApplicationService:398`），
对账比的是渠道账单 ↔ `payment_order`——两条都真实存在的支付订单不会产生差异。
⇒ **"一单被付两次"目前没有任何一侧会报**。要补的判据在 money 侧
（同一 `biz_type + biz_id` 出现多条 `PAID`），属资金口径不属交易侧，登记在 §30.6。

### 复检过程中的一次自我更正（记下来，因为它差点让这条缺陷漏网）

第一版用例断的是"`paymentState` 仍是 `REFUND_REQUESTED`"——**它当场就绿了**，因为
`confirmPayment` 先把标记洗成 `PAID`、紧接着 `cancel()` 又按 `refundable()` 把它派生成
`REFUND_REQUESTED`：断言测的是被覆盖之后重新推导出来的值，等于没测。
换成有判别力的断言（`orderState` 必须留在 `PAID` + `secondhand.payment-consumed` 审计只能有一条）
立刻红：**`expected: PAID but was: CANCELLED`**（摘录在 `w2-5-mutation-evidence.txt` 的 M4 段；`*.log` 在 .gitignore 第 57 行，原始日志不入库）。
修完再绿。教训与 §"断言消息超出所种数据的判别力同样空转"同源：**先证明用例会为这个 bug 红，再谈修好了。**

## 3d. P0-E：仲裁接管的退款与审核通道**重复出账**（第三轮复检抓到，M5 三连）

还是同一处差值的第三个下游后果，这次在出账侧：

```java
// SecondhandOrder#refundable() —— 只看已落账的退款
Money refundable() { return paidAmount.subtract(refundedAmount); }   // refundedAmount 只由渠道回执推进
```

审核通道（`approveRefund`：卖家同意 / 管理员强制退款）与仲裁通道（`executeArbitration` 的退款裁决）
各自 `requireRefundable(...)` 一次，两遍都对着**毛额**判，于是两条 `ESCROW_REFUND` 命令同时挂在队列里。
实测两条可构造路径（`w2-5-mutation-evidence.txt` 的 M5c 段）：

| 路径 | 现场 | 出账合计 |
|---|---|---|
| 裁决 `REFUND_PARTIAL 30.00` 已执行 → 卖家未响应超时自动审核再跑 | 命令数 `expected: 1 but was: 2` | 30.00 + **100.00**（自动审核按工单金额退毛额）= 130.00，而担保资金只有 100.00 |
| 买家申请退款后立刻立案，案件还在 `FILED` 时自动审核先跑 → 管理员随后裁决并执行 | 命令数 `expected: 0 but was: 1`（第一步就先把毛额退了出去） | 同样是 100.00 + 30.00 |

这条窗口在 P0-B 修复之前**落不进来**（`REFUND_PARTIAL` 是死分支，裁决执行必炸 ⇒ 没有第一条命令），
和 P0-D 一样是我这轮放开不变量之后打开的下游后果，不是存量缺陷。

暴露面不是纸面的：`V2AdminOrderController:101 → trades.approveRefund(...)` 就是后台那个"同意退款"按钮，
管理员在仲裁进行中点一下即可命中。

**两处修，各自承重（缺一个都不行）**：

1. `SecondhandOrder#refundClaimUnderArbitration()` = `paymentState == REFUND_REQUESTED
   && 有任一仲裁案未执行，或已执行但裁决要求退款`；`approveRefund` 用它把人工通道拒掉。
2. `TradeApplicationService#applyTimeout` 的 `REFUND_AUTO_APPROVAL` 分支加同一条判据，让超时任务
   **干净跳过**（返回空结论）而不是撞第 1 条守卫。

为什么两道而不是只留领域守卫——**M5b**（只抽超时判据）：`applyTimeout` 把领域异常原样抛给调度器，
两个用例全 `ERROR`，等于每个调度周期对这条单抛一次异常（毒循环）；**M5a**（只抽领域守卫）：
超时侧仍绿，人工通道那条 `assertDenied` 红 ⇒ 审核按钮照样能重复出账。

**两道守卫的最终分工**（写在这里，因为第一版把它们塞进了一条判据）：
`refundClaimUnderArbitration()` 只管"案子还没结"——那时钱的去向由裁决决定，审核通道（人工与超时）让路；
"裁决已执行、命令在等回执"那一半由 §3e 新增的 `pendingRefundTicket` 精确承担。
第一版的判据是 `!c.executed() || c.ruling().requiresRefund()`，两件事混在一起，代价是**裁决部分退款之后
买家再申请退剩余部分时，审核通道对该单永久关闭**（聚合当时没有任何事实能说明"这一笔 `REFUND_REQUESTED`
是谁"）。§3e 补上那条事实之后判据收回成"只看未结案件"，误拒面随之消失——
`inFlightRefundCannotBeApprovedAgainUnderAnotherTicket` 最后一句钉的就是"回执落地即释放"。

## 3e. P0-F：同一笔在途退款可以被**换个工单号重复审核**（第三次复检追到根因后当场修）

P0-E 的两道守卫只是把三条通道里"仲裁 vs 审核"这一对钉住了；顺着同一处差值往回追，
真正的根因是**审核通道自己就能重复通过**，与仲裁无关：

- `RefundTicket.ticketId` 全程是**调用方给的关联 id**，服务端没有任何"这张工单存在、还没审"的登记；
  后台那个按钮更直接——`V2AdminOrderController:100-103` 把审批引用 `requireApproval(body)` 原样当工单号用。
- 审核通道判余额用的是 `refundable() = paid_amount − refunded_minor`，而 `refunded_minor` 只在渠道回执时推进。

⇒ 同一笔 `REFUND_REQUESTED` 可以被审核两次（第二次换个工单号即可），每次投一条 `ESCROW_REFUND`，
命令幂等键 `orderId:ESCROW_REFUND:<工单>` 因为工单不同而**各自成立**。单位实测：`expected: 1 but was: 2`，
两条各 100.00，担保资金只有 100.00。跑腿侧同形（`ErrandOrder#approveRefund` 同样不消费在途事实）。

**修法：把"命令已投、回执未落"变成聚合里的一条持久事实**（不是再加一条判据）。

- 新列 `secondhand_order.pending_refund_ticket BINARY(16) NULL`（**V26** + `U26`）＝聚合分量
  `pendingRefundTicket`，语义唯一：这张工单的退款命令已投，等渠道回执。
- 四道把门，共用这一条事实：
  | 位置 | 规则 | 为什么 |
  |---|---|---|
  | `approveRefund` | 已有在途工单且**不是同一张** ⇒ 拒 | 换工单号重复审核就是第二次出账 |
  | `approveRefund` | 同一张工单 ⇒ **放行** | 这是"审核已提交、命令未投递"崩溃窗口的人工补偿：命令幂等键相同，队列天然去重（`Outcome.DUPLICATE`）。把它一并堵死等于删掉唯一的补救路径 |
  | `approveRuledRefund`（裁决执行） | 已有在途工单 ⇒ 拒 | 裁决也是"投一条命令"，不享有绕过在途标记的特权 |
  | `escrowRefundCommand` | 命令工单必须等于登记值 | **出账咽喉**，与 P0-C 的放款守卫同一手法：不依赖任何调用方记得检查 |
  | `confirmRefund` | 回执工单必须等于登记值，落地即清空 | 无关回执不能替别人认账；清空之后才有资格退下一笔 |
- `cancel` 新增 `refundTicketId` 入参：取消派生的退款没有人工审核那一步，工单在迁移时一并登记，
  命令由 `submitRefundOfRegisteredTicket` 按登记值投。顺带修掉一条同族的旧缺口——
  **支付通知里"预约已失效转退款"那一步（`consumePaymentSucceeded`）以前只翻标记、不投命令**，
  钱就此卡在担保户；现在登记工单并投命令，与 `cancel`/`cancelTimeout` 三条路径一致。
- 超时通道的判据收成一条 `refundApprovable()`：`REFUND_REQUESTED && 无在途工单 && 无未结仲裁案`。

**为什么必须落库（这条是本轮最贵的教训）**：只在内存判等于没判。每个命令都是独立事务、独立 `load()`，
`M6a`（仓储读侧不映射该列）与 `M6b`（CAS 写侧不绑该列）都让真库用例
`repeatApprovalUnderAnotherTicketQueuesNoSecondCommand` 变红，而**单位层全绿**——
单位台架的假仓储把聚合原对象存回去，内存态天然"在"。这是 P0-A 的同一课，只是这次在动手前就摆成了用例。

**没有一并修的**：跑腿侧同形缺陷（`errand_order` 需要同一列 + `ErrandOrder#approveRefund/confirmRefund/
refundCommand` 三处），以及"命令消费后把 `refunded_minor` 推进"的闭环——后者属 §30.3 那条需要跨上下文
决定的缺口。登记在 §30.6。

## 4. 六个真库用例各钉住什么

| 用例 | 钉住的事实 |
|---|---|
| `shippedOrderRefundsThroughArbitrationThenReleasesNetBalance` | 已发货绕过担保退款 = `TRADE_ALREADY_SHIPPED` 且不留命令；立案→裁决 `REFUND_PARTIAL 30.00`→执行投一条 `ESCROW_REFUND`（幂等键 `<orderId>:ESCROW_REFUND:<案号>`）；重复执行裁决被案卷封存挡住，命令仍只有 1 条；**退款在途申请放款 = `SETTLEMENT_NOT_ELIGIBLE`，且 `release()` 的 RELEASE_READY 推进随事务一并回滚**；渠道回执才把付款态落到 `REFUNDED_PARTIAL`、结算轴对退款裁决**不动**；回执之后放款成立，命令金额 `(10000−3000)×98% = 6860`；全链每步留 `trade_order_move` 审计 |
| `ruledReleaseEscrowCompletesOrderAndQueuesOneCommand` | 非管理员执行裁决 = `ACCESS_DENIED` 且订单不被改写；`RELEASE_ESCROW` 裁决必须带 `null` 金额（`Ruling.compatibleWith`）；执行＝强制完成（`COMPLETED`+`RECEIVED`+`RELEASE_READY`+`SETTLEMENT_REQUESTED` 四轴一次推进）但**不投递命令**；命令由卖家申请放款投递，金额是扣 2% 佣金后的 **8624**（不是 8800）——佣金留在担保户而不是凭空消失 |
| `preShipmentRefundClosesOnChannelReceipt` | 未发货申请退款→`CANCELLED`+`REFUND_REQUESTED`；重复申请被拒；审核只投命令不改付款态；`confirmRefund` 才落到 `REFUNDED_FULL`；同 `messageId` 重投只生效一次（`refunded_minor` 不翻两倍） |
| `buyerReceiptThenEscrowRelease` | 管理员无审批引用的强制确认收货 = `ADMIN_ACTION_REQUIRES_APPROVAL`；路人代确认 = `ACCESS_DENIED`；确认→放款命令 `PENDING`（**缺陷留档**，见 `w2-5-settlement-loop.md`）；重复申请放款返回 `DUPLICATE` 且库里仍只有 1 条；结算回执把两轴落到 `SETTLED`+`RELEASED` |
| `cancelledOrderCannotBeRevivedByReleaseRuling` | 已取消/未发货订单的放款裁决写得进案卷、执行必被拒（`SETTLEMENT_NOT_ELIGIBLE`），且**不留任何资金命令**；另钉 `CANCELLED → COMPLETED` 本身即非法迁移（终态保护不依赖上面那道守卫） |
| `repeatApprovalUnderAnotherTicketQueuesNoSecondCommand` | P0-F 的真库面：申请→审核投一条命令之后，**换个工单号再审核必须被拒**（`TRADE_STATE_TRANSITION_DENIED`），`commerce_settlement_command` 里仍只有 1 条；对不上号的回执也被拒，对上之后才落到 `REFUNDED_FULL`+`refunded_minor=7000`。这一例是 `pending_refund_ticket` 是否真的往返于库的鉴别器（M6a/M6b 都只在这里翻红） |

### 4b. 五条配套的单位钉子（`SecondhandStateMachineTest`，随 P0-C/D/E/F 一起补）

| 用例 | 钉住的事实 |
|---|---|
| `ruledRefundInFlightOrderCannotBeClosedInsteadOfRefunded` | 未发货订单被裁决部分退款后停在 `PAID + 在途`；此时 `close()`（"没捕获资金才让关"）必须被拒，且拒它的是**主流程迁移表**而不是那条判据——把"轴才是兜底"这件事钉成用例，免得以后有人只改判据就以为堵住了 |
| `duplicatePaymentNoticeCannotWipeRuledRefundInFlight` | 同一条支付事实按新 `messageId` 重投：订单**留在 `PAID`**、标记不被洗回、`secondhand.payment-consumed` 审计**只有一条**，随后的退款回执照样落到 `REFUNDED_PARTIAL` |
| `ruledRefundMustNotBeAutoApprovedAgainBySellerTimeout` | 裁决 30.00 已执行 ⇒ 超时自动审核**干净跳过**（`applyTimeout` 返回空）且 `ESCROW_REFUND` 命令**只有 1 条**；后台"同意退款"按钮（`approveRefund`）同态被拒；回执落地后余额收敛到 70.00 可退 |
| `autoApprovalMustWaitForAnOpenArbitrationCase` | 仲裁案还在 `FILED` 时到期：超时任务一条命令都不投（否则裁决之前先把毛额 100.00 退掉），随后裁决 30.00 走仲裁通道出账，全程仍只有 1 条命令 |
| `inFlightRefundCannotBeApprovedAgainUnderAnotherTicket` | 审核过的退款带上工单号；换号再审被拒且队列仍只有 1 条命令；**同号重放放行并返回 `DUPLICATE`**（崩溃补偿路径不能堵）；对不上号的回执被拒；`escrowRefundCommand` 拿别的 id 直接拒（出账咽喉）；回执落地后 `pendingRefundTicket` 归 NULL，余额收敛到 0 |

## 5. 鉴别力自证（六处修复各自承重，逐个抽掉重跑）

工作树：M1–M4 用 `feige-campus-w2mut @ b4a7e717`（P0-A/B/C/D 那一批）；
**M5（终版）与 M6 全部改用 `feige-campus-w2head3 @ 5beb3767 + 仅 W2 的 9 个文件`**——一次性 scratch 树，
被变异文件先备份、跑完逐字节复原并 `verify` 比对，命令固定：

- 单位层 `mvn -o test -pl feige-commerce -am -Dtest=SecondhandStateMachineTest`
- 真库层 `mvn -o test -Pintegration -pl feige-bootstrap -am -Dtest=SecondhandArbitrationSettlementIT`

| 变异 | 结果 | 现场与结论 |
|---|---|---|
| **M1** 同时抽掉 解密修复 + 不变量 + 放款在途守卫 | `Tests run: 5, Failures: 3, Errors: 2`（5 例全红） | 两处 ERROR 是 `JooqSecondhandOrderRepository.map:315 → 仲裁案密文解析失败: Illegal character ((CTRL-CHAR, code 1))`；三处 FAILURE 是"该给的领域错误码全部退化成 `INTERNAL_ERROR`"（T1 `:145`、T3 `:266`、T4 `:299`）。**T3/T4 全程没立案仲裁也炸** ⇒ P0-A 的影响面是"每一次 CAS 写之后" |
| **M2** 只抽掉领域不变量 | `5 / 0F / 1E` | 唯一红在 `shippedOrderRefundsThroughArbitration…:153 ? V2 履约/完成态必须已完成付款`，落在裁决执行那一步 |
| **M3** 只抽掉 `escrowReleaseCommand` 的在途守卫 | `5 / 0F / 1E` | `:176 Expecting code to raise a throwable`——退款在途时卖家申请放款**走通了**；走通即投出 `ESCROW_RELEASE = 10000 × 98% = 9800` 分，与挂着的 `ESCROW_REFUND(3000)` 合计 **12800 > 10000** |
| **M4**（P0-D）只回退 `fundsArrived` 判据 | 1 红 | `expected: PAID / but was: CANCELLED`——重投的支付通知把在履约的订单推成取消（摘录在 `w2-5-mutation-evidence.txt` 的 M4 段；`*.log` 在 .gitignore 第 57 行，原始日志不入库）。修完当时该类 15 例 / 模块 49 例全绿；P0-E、P0-F 之后是 18 例 / 52 例全绿。M4 未随后两轮重跑——那两轮都没碰 `fundsArrived` 这条判据 |
| **M5a**（P0-E）只抽掉 `approveRefund` 的仲裁守卫 | `52 / 1F` | 红的是 `autoApprovalMustWaitForAnOpenArbitrationCase`：后台人工审核抢在裁决之前把毛额退掉。**这条红点是被补出来的**——第一版用例只测超时通道，M5a 当场"绿"，说明那道守卫当时没人看着 |
| **M5b**（P0-E）只抽掉 `applyTimeout` 的 `refundApprovable` 判据 | `52 / 2E` | 两个仲裁用例都 `ERROR`：`V2Exception 退款在途由仲裁案件推进…` 从 `approveRefundTimeout:751 → applyTimeout:632` 抛给调度器——领域守卫兜住了钱，但**每个调度周期对这条单抛一次异常**（毒循环）。这就是"干净跳过"那道判据存在的理由 |
| **M5c**（P0-E）两道一起抽掉 | `52 / 1F 1E` | 同上两条通道各红一处 |
| **M6c**（P0-F）只抽掉 `approveRefund` 的"换工单号"守卫 | `52 / 2F` | `inFlightRefundCannotBeApprovedAgainUnderAnotherTicket:681->assertDenied` `Expecting actual not to be null`——同一笔在途退款投出第二条命令；另红在裁决用例的人工审核那一处 |
| **M6d**（P0-F）只抽掉 `escrowRefundCommand` 的工单核对 | `52 / 1F` | 出账咽喉失守：调用方换一个 id 就能拿出一条新命令（P0-C 同一条手法在这儿同样成立） |
| **M6a**（P0-F）仓储**读侧**不映射 `pending_refund_ticket` | 真库 `6 / 1F` | `repeatApprovalUnderAnotherTicketQueuesNoSecondCommand:302 Expecting code to raise a throwable`；**单位层 52 例全绿**——内存假仓储把聚合原样存回去，判不了库。与 P0-A 同一课 |
| **M6b**（P0-F）仓储**写侧** CAS 不绑这一列 | 真库 `6 / 1F` | 同一条 IT 红在同一行；`class sha ba34b01dbec193e7`（变异态）↔ `ac17510968d48851`（复原态）自证加载的确实是被变异构件 |
| 全部守卫在位（最终版） | `52`（commerce）/ `63`（money）/ 真库 `38` 例 9 支 IT 全绿 / spotbugs `BugInstance size is 0` ×3 | `BUILD SUCCESS`；`V2SchemaInstallIT 5/5` 同时证明 **V26 在空库上装得起来** |

两条测量学教训（都付了学费）：
1. **`~/.m2` 是共享的**：`-pl feige-bootstrap`（不带 `-am`）用的是仓库里上一次 install 的构件，
   第一次跑 M6a 就是这样"绿"的——别的会话刚把 WIP 的 `feige-platform` jar 装了进去，
   我的变异根本没进 classpath。改为 `-am` 源码直建 + 比对 `.class` sha 之后才拿到红点。
2. **`-Dtest=A+B+C` 是静默空跑**：surefire 匹配不到任何类，加上 `-Dsurefire.failIfNoSpecifiedTests=false`
   就报 `BUILD SUCCESS / Tests run` 为零。多类必须用逗号。


脚本 `_mutation-chain.sh` / `_gate-chain.sh` / `_head-verify.sh` 可整链复跑；
关键日志摘录（GBK → UTF-8 后逐段 grep 的原文行）留档在 **`w2-5-mutation-evidence.txt`**。

## 6. 夹具上的两条事实（写在这里省别人的时间）

1. `JooqPaymentQuery#settlementAccountOf` 按 `(kind, owner_id, currency)` 取账户并 `limit 2`，
   命中 0 条或多条一律 `RESOURCE_NOT_FOUND`。所以种一张已付款订单必须同时种**买卖双方的
   `USER_WALLET` 行**，否则放款入口报"无法复核支付事实"——第一次跑就是这四例全炸在这里。
2. `holding_account_id` 要指向租户的 `PLATFORM_ESCROW` 行而不是卖家钱包：种错不会让断言变红
   （领域只要求非空），但它把"钱在平台手上"这个事实演成了"钱已经在卖家口袋里"。
