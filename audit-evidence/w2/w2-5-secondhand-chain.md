# W2-5 二手「退款→仲裁→强制完成→放款」真库全链路（2026-09-21，工程师 W2）

新增 `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/commerce/SecondhandArbitrationSettlementIT.java`
（5 例，真 MySQL 8.4 + Testcontainers + 生产装配 `CommerceConfiguration.productionDefaults(...).compose(15 个真 jOOQ 适配器, JooqUnitOfWork)`）。
跑一次即挖出**三个 P0**，都在主代码里，都不是内存替身能看见的形状。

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

1. 仲裁裁决部分退款 3.00 并执行 → 命令 `ESCROW_REFUND(3.00)` 已投，付款态 `REFUND_REQUESTED`，
   但 `refunded_minor` **仍是 0**（只有渠道回执 `confirmRefund` 才推进它）；
2. 买家确认收货 → 订单进 `COMPLETED / RECEIVED / RELEASE_READY`；
3. 卖家申请放款 → `release()` 算的是 `policy.sellerPayout(heldBalance())`，
   而 `heldBalance() = paidAmount − refundedAmount = 10.00`；
4. 于是同一笔担保资金两头出账：买家拿回裁决的 3.00，卖家拿走 10.00 扣佣。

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

## 4. 五个用例各钉住什么

| 用例 | 钉住的事实 |
|---|---|
| `shippedOrderRefundsThroughArbitrationThenReleasesNetBalance` | 已发货绕过担保退款 = `TRADE_ALREADY_SHIPPED` 且不留命令；立案→裁决 `REFUND_PARTIAL 3.00`→执行投一条 `ESCROW_REFUND`（幂等键 `<orderId>:ESCROW_REFUND:<案号>`）；重复执行裁决被案卷封存挡住，命令仍只有 1 条；**退款在途申请放款 = `SETTLEMENT_NOT_ELIGIBLE`，且 `release()` 的 RELEASE_READY 推进随事务一并回滚**；渠道回执才把付款态落到 `REFUNDED_PARTIAL`、结算轴对退款裁决**不动**；回执之后放款成立，命令金额 `(10000−3000)×98% = 6860`；全链每步留 `trade_order_move` 审计 |
| `ruledReleaseEscrowCompletesOrderAndQueuesOneCommand` | 非管理员执行裁决 = `ACCESS_DENIED` 且订单不被改写；`RELEASE_ESCROW` 裁决必须带 `null` 金额（`Ruling.compatibleWith`）；执行＝强制完成（`COMPLETED`+`RECEIVED`+`RELEASE_READY`+`SETTLEMENT_REQUESTED` 四轴一次推进）但**不投递命令**；命令由卖家申请放款投递，金额是扣 2% 佣金后的 **8624**（不是 8800）——佣金留在担保户而不是凭空消失 |
| `preShipmentRefundClosesOnChannelReceipt` | 未发货申请退款→`CANCELLED`+`REFUND_REQUESTED`；重复申请被拒；审核只投命令不改付款态；`confirmRefund` 才落到 `REFUNDED_FULL`；同 `messageId` 重投只生效一次（`refunded_minor` 不翻两倍） |
| `buyerReceiptThenEscrowRelease` | 管理员无审批引用的强制确认收货 = `ADMIN_ACTION_REQUIRES_APPROVAL`；路人代确认 = `ACCESS_DENIED`；确认→放款命令 `PENDING`（**缺陷留档**，见 `w2-5-settlement-loop.md`）；重复申请放款返回 `DUPLICATE` 且库里仍只有 1 条；结算回执把两轴落到 `SETTLED`+`RELEASED` |
| `cancelledOrderCannotBeRevivedByReleaseRuling` | 已取消/未发货订单的放款裁决写得进案卷、执行必被拒（`SETTLEMENT_NOT_ELIGIBLE`），且**不留任何资金命令**；另钉 `CANCELLED → COMPLETED` 本身即非法迁移（终态保护不依赖上面那道守卫） |

## 5. 鉴别力自证（三处修复各自承重，逐个抽掉重跑）

工作树 `feige-campus-w2mut @ b4a7e717 + 仅 W2 的 9 个文件`（一次性 scratch 树，跑完即 `git worktree remove`；
它与验证树分开，是为了让变异态不污染门禁跑），
命令固定 `mvn -o -Pintegration test -pl feige-bootstrap -am -Dtest=SecondhandArbitrationSettlementIT`：

| 变异 | 结果 | 现场 |
|---|---|---|
| **M1** 同时抽掉 解密修复 + 不变量 + 放款在途守卫 | `Tests run: 5, Failures: 3, Errors: 2`（5 例全红） | 两处 ERROR 直接是 `JooqSecondhandOrderRepository.map:315 → 仲裁案密文解析失败: Illegal character ((CTRL-CHAR, code 1))`；三处 FAILURE 是"该给的领域错误码全部退化成了 `INTERNAL_ERROR`"：T1 期望 `TRADE_ALREADY_SHIPPED`（`:145`）、T3 期望 `TRADE_STATE_TRANSITION_DENIED`（`:266`）、T4 期望 `ADMIN_ACTION_REQUIRES_APPROVAL`（`:299`）。**T3/T4 全程没有立案仲裁也照样炸**，坐实 P0-A 的影响面是"每一次 CAS 写之后"，不是"立案之后" |
| **M2** 只抽掉领域不变量（保留解密修复与守卫） | `Tests run: 5, Failures: 0, Errors: 1` | 唯一红的正是 `shippedOrderRefundsThroughArbitrationThenReleasesNetBalance:153 ? V2 履约/完成态必须已完成付款`，落在裁决执行那一步 |
| **M3** 只抽掉 `escrowReleaseCommand` 的在途守卫 | `Tests run: 5, Failures: 0, Errors: 1` | `…:176 Expecting code to raise a throwable` —— 退款在途时**卖家申请放款不再抛错，走通了**。按 `release()` 的固定动作，走通即必定投出一条 `ESCROW_RELEASE` 命令，金额 = `sellerPayout(heldBalance) = 10000 × 98% = 9800` 分（该算法本身由 T2 实测钉住：`8800 → 8624`）；与已挂着的 `ESCROW_REFUND(3000)` 合计 **12800 分 > 担保资金 10000 分**。P0-C 不是纸面推演，"在途金额不进 refundedAmount"这条差值就是会被放出去的钱 |
| 三处都在（最终版） | `Tests run: 5, Failures: 0, Errors: 0` | 摘录末段 `BUILD SUCCESS` |

脚本 `_mutation-chain.sh` / `_gate-chain.sh` / `_head-verify.sh` 可整链复跑；
关键日志摘录（GBK → UTF-8 后逐段 grep 的原文行）留档在 **`w2-5-mutation-evidence.txt`**。

## 6. 夹具上的两条事实（写在这里省别人的时间）

1. `JooqPaymentQuery#settlementAccountOf` 按 `(kind, owner_id, currency)` 取账户并 `limit 2`，
   命中 0 条或多条一律 `RESOURCE_NOT_FOUND`。所以种一张已付款订单必须同时种**买卖双方的
   `USER_WALLET` 行**，否则放款入口报"无法复核支付事实"——第一次跑就是这四例全炸在这里。
2. `holding_account_id` 要指向租户的 `PLATFORM_ESCROW` 行而不是卖家钱包：种错不会让断言变红
   （领域只要求非空），但它把"钱在平台手上"这个事实演成了"钱已经在卖家口袋里"。
