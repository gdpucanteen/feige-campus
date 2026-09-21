# W2 第八轮复查（2026-09-21）：交易生命周期断在哪一步——把 §30.3 那格缺口重新量了一遍

第六轮用"镜像差集"量仓储测试层；这一轮把同一把尺子挪到**用例的调用点**上：
`TradeApplicationService` / `ErrandApplicationService` 每个公开用例，在 `src/main` 里有没有人调它。
量出来的东西比 §30.3 登记的要大一圈。

现场：主工作树 @ 我第七轮之后（`a772a234`），只读测量，未改任何 Java 代码。

---

## 1. 四条 grep 事实：断的不只是"结算没执行"，而是"付了钱也不会变 PAID"

命令形状（逐个方法名，跨全部 `*/src/main`，排除两个定义文件自身）：

```bash
cd server-v2 && for m in consumePaymentSucceeded recordSettlementResult dueTimeouts applyTimeout returnGoods; do
  grep -rn "$m" --include=*.java */src/main \
    | grep -v "application/\(Trade\|Errand\)ApplicationService.java"
done
```

| 用例 | `src/main` 里的调用点 | 含义 |
|---|---|---|
| `consumePaymentSucceeded` | **0**（也没有任何事件处理器接它） | 钱到账之后，**二手/跑腿订单不会从 `UNPAID` 前进**——整条交易生命周期断在第一步 |
| `recordSettlementResult` | 0 | 结算/退款回执进不来（§30.3 已登记） |
| `dueTimeouts` + `applyTimeout` | 0 驱动 | 超时关单/无人接单/自动完成/重投全不跑（§30.3 已登记一半：只写了 `dueTimeouts` 零驱动） |
| `returnGoods` | 0，**且契约里没有 `POST /secondhand/orders/{id}/return`** | `RETURNED` 装不进聚合 ⇒ `REFUNDED_FULL` 的"先退货再全额退"这条腿不是"缺真库用例"，是**根本没有入口** |

事件侧也单独查了，不是想当然：`feige-bootstrap/src/main` 里唯一接交易事件的类是
`TradeOrderNotificationHandler`，它消费的是 `secondhand.shipped/completed/refundFinal`、`errand.accepted`
**往外发通知**；没有任何处理器把 `payment.succeeded` 或 `refund.succeeded` 转给 commerce。
`EventKind.SETTLEMENT_REQUESTED` 的目的地在枚举里写着 `"money"`，而 money 侧没有对应消费者（§30.3 的零 SELECT 同一件事）。

⇒ **§30.3 那格要读成："跑着的进程里，二手/跑腿订单连付款确认都收不到"**，而不是只影响放款与退款。
这条更正写在台账 §63（取号时 60/61/62 已被并行会话连着用掉），不改写历史节。

## 2. 一个 deliberate 的不作为：不给这些缺口补"钉住现状"的测试

仓里已有的好先例是 `SecondhandArbitrationSettlementIT` 显式断言命令停在 `PENDING`——
消费者一落地就翻红，等于装了个接线报警。照那个形状，我本可以给 `consumePaymentSucceeded` 补一条
"支付订单已 PAID 而 commerce 单仍是 UNPAID"的断言。

**本轮不补**，理由记在这里：那条断言断言的是**缺陷本身**，接线之前它会一直绿，
而"全绿的守卫 + 死掉的路径"这个组合本仓已经吃过（既有测试把 bug 钉成契约）。`PENDING` 那一条之所以留，
是因为它测的是**我这轮修的在途工单事实**顺带撞到的边界，不是专门为钉 bug 而生。
真正该装的是接消费者时的红，而不是现在的绿——所以缺口用文字登记 + §30.3 的断言已经足够，
不再往测试套件里加"替 bug 背书"的用例。

## 3. 两条负结果（查过，不是漏）

1. **跑腿没有 `findForActor` 不等于越权**。二手侧每次写动作前会先 `trades.findForActor(...)`
   （`V2SecondhandOrderController:258/260/282`，注释写明"交易双方之外的人不能凭一个订单号动手"），
   而 `ErrandApplicationService` 完全没有这个用例。逐个把两侧的动作与把门点对齐后确认
   **不是缺一道检查，是位置不同**（行号为 `ErrandOrder.java` / `SecondhandOrder.java` 的 `authorize*` 调用点）：

   | 动作 | 跑腿（聚合内） | 二手（聚合内） |
   |---|---|---|
   | 接单 | `requireRider` 族 + `RiderEligibility`（`:527` "骑手只能以本人身份接单"） | 无对应 |
   | 取货 / 送达 | `authorizeRider`（`:344/:352`，只能由接单骑手或管理员） | 无对应 |
   | 完成 / 取消 | `authorizePublisherOrAdmin`（`:365/:431`） | `authorizePartyOrAdmin(buyerId, …)`（`:560/:577`） |
   | 确认收货 | 无对应 | `authorizeReceipt`（买家本人；管理员/系统还额外要 `approvalRef`，缺则 `ADMIN_ACTION_REQUIRES_APPROVAL`） |
   | 发货 / 退货登记 / 退款审核 / 改价 | 无对应 | `authorizePartyOrAdmin(sellerId, …)`（`:431/:459/:496/:589`） |
   | 申请退款 | 无（跑腿退款由取消/过期/违约派生） | `authorizePartyOrAdmin(buyerId, …)`（`:474`） |
   | 违约回退 / 过期 / 退款审核 | `authorizeAdminOrSystem`（`:453/:463/:476`，当事人自己绝不能触发） | 这一族二手没有同形态的中止/违约动作，最接近的是超时关闭走 `Supervision.bySystem` |

   两侧每一条写动作都有对应的当事人/管理员判定，位置都在聚合里（交付层那道 `findForActor`
   是二手**额外**的读侧收敛，不是权限的唯一来源）。
   跑腿也确实没有 `GET /api/v2/errand/orders/{id}` 这条契约路由——契约与后端路由逐条对齐
   （`/orders`、`/{id}/accept|pickup|deliver|complete|cancel`、`/riders/me[/eligibility]`），
   所以那是产品面少一个详情页，不是断链（`check-contract-sync` 也判未登记差异 0）。
2. **`ErrandApplicationService` 的公开面里没有仲裁/退货同类件**：跑腿没有仲裁通道，
   `fileArbitration/submitArbitrationEvidence/ruleArbitration/executeArbitration` 只在二手侧存在，
   差集在这一族上是设计如此（§30.6 第 5 条原话："跑腿没有仲裁通道，所以暴露面小于二手"）。

## 4. 用例面覆盖表（本轮实测，别当"都测到了"）

`.method(` 在 `feige-commerce/src/test` + `feige-bootstrap/src/test` 里出现的**文件数**（≥1 即有用例碰过）：

```
approveRefund 4  confirmRefund 4  releaseEscrow 2  requestRefund 2  close 3  cancel 3
confirmReceipt 2  reprice 1  ship 2  returnGoods 1  consumePaymentSucceeded 3
recordSettlementResult 3  dueTimeouts 3  applyTimeout 3  placeOrder 4  listMine 1
accept 1  complete 1  markDelivered 1  markPickedUp 1  declareRiderDefault 1
fileArbitration 2  submitArbitrationEvidence 1  ruleArbitration 2  executeArbitration 2  findForActor 1
```

读法要说清：**"有测试"指的是被测试直接调用**，而第 1 节证明其中至少 5 个用例在生产里没有调用点。
测试替一条死路径背书，比没有测试更危险——这就是第 2 节拒绝再加钉现状用例的原因。
