# W2 第四轮复查（2026-09-21）：担保资金侧又抓到三条

前三轮的判据是"每次 CAS 之后有没有第二条出账路径"。这一轮换一个方向问：
**我上一轮加的守卫，会不会把某条合法路径变成永远走不通、或者把异常抛进调度器。**
结果是：会。抓到两条在二手、一条在跑腿，都在我自己改动过的代码里。

工作树：`feige-campus-w2probe`（P0-G，基线 `5f4df8ed`）与 `feige-campus-w2errand`
（P0-H，同基线）两棵一次性 scratch 树；跑完各自 `git worktree remove`。
判据仍是真命令 + 真输出，不引用"上一轮跑过"。

---

## 1. P0-G：退款在途时，放款超时把异常抛回调度器（毒循环）

### 1a. 现场（不是推演，是探针跑出来的）

单位层探针（`w2probe` 树内 `SecondhandStateMachineTest` 临时插两段，取完证据即删）：

```
W2PROBE| A-1 在途退款 payment=REFUND_REQUESTED ticket=01a3...13c4 escrowRefundCmd=1 order=SHIPPED
W2PROBE| A-2 执行放款裁决 -> 受理
W2PROBE| A-3 裁决后状态 order=COMPLETED payment=REFUND_REQUESTED escrow=RELEASE_READY
         settle=SETTLEMENT_REQUESTED ticket=01a3...13c4
W2PROBE| A-4 卖家手工点放款 -> V2Exception: 退款在途不得生成放款命令…先放后退会两头出账
W2PROBE| A-5 到期的放款任务数 = 1
W2PROBE| A-6 调度器这一轮 -> V2Exception: 退款在途不得生成放款命令…
```

链路：已发货单被第一条裁决部分退款（30.00 在途，工单＝案号）→ 第二条裁决把钱判给卖家
→ `executeArbitration(RELEASE_ESCROW)` 一步把订单推进 `COMPLETED + SETTLEMENT_REQUESTED`
→ **`applyTimeout(SETTLEMENT_SUBMIT)` 的闸门只看结算轴**（`TradeApplicationService:634`），
于是每轮调度都拿到 `release()` 里 `escrowReleaseCommand` 抛的那条 `SETTLEMENT_NOT_ELIGIBLE`。

这就是我在 §30 P0-E 的 M5b 里刚刚写下的那件事："领域守卫兜住了钱，但每个调度周期对这条单抛一次异常"。
差别是这次是我自己造的：P0-C 那道放款守卫把"静默放毛额"变成"硬拒"时，我只补了**命令侧**的拒绝，
没补**调度侧**的跳过。同族的另外三条超时（PAYMENT/SHIPMENT/AUTO_CONFIRM/REFUND_AUTO_APPROVAL）
都成对写，唯独这条落单。

### 1b. 修法

聚合里新增一条共用判据，命令侧与调度侧同源，不再各写一遍：

```java
/** 这笔担保资金上是否已经压着一条退款的在途事实。 */
public boolean refundInFlight() {
    return paymentState == PaymentState.REFUND_REQUESTED;
}
```
* `escrowReleaseCommand` 的守卫改成 `!refundInFlight()`（语义与旧判据逐字相同，只是收敛成一条）；
* `refundClaimUnderArbitration()` / `refundApprovable()` 也改为复用它，四条判据不再互相漂移；
* `applyTimeout` 的 `SETTLEMENT_SUBMIT` 分支加 `&& !order.refundInFlight()` ⇒ **干净跳过**。

跳过不等于放弃：`completedAt` 仍在重投窗口内，退款回执一落地（工单释放、`refundedAmount` 推进），
同一个超时任务就把**扣佣后的净额**放出去——这条收敛由单位用例和真库 IT 各自钉住。

### 1c. 另一条同轴缺陷：驳回裁决把在途标记洗掉时，露出的是构造期不变量

探针 B：

```
W2PROBE| B-1 执行驳回裁决 -> V2Exception: 在途退款工单必须伴随退款在途付款态
W2PROBE| B-2 状态 payment=REFUND_REQUESTED ticket=01a3...ffea 在途退款命令数=1
W2PROBE| B-3 原工单回执 -> 落地
```

`CONTINUE_PERFORMANCE / DISMISS_CLAIM` 分支把 `REFUND_REQUESTED → PAID`，而 11 参 `with()`
会把 `pendingRefundTicket` 原样带过去 ⇒ 撞上 P0-F 那条构造期不变量。**拒绝方向是对的**
（命令已投出去，撤回标记等于让回执落地时无人认领），但报给运维的是一句内部不变量。
改成领域层的显式守卫，消息点名工单号并说清该等什么：

```
本单有一条在途退款命令（工单 01a3…），DISMISS_CLAIM 裁决不得撤回已投出的退款：
请等该工单的回执落地后再执行
```

配套断言**只判错误码是不够的**：抽掉这道守卫后，构造期不变量抛的是同一个
`TRADE_STATE_TRANSITION_DENIED`——这正是本轮第二次踩"断言没有区分力"。
所以用例改判 `hasMessageContaining(ticket)`，M7b 才真的转红。

---

## 2. P0-H：跑腿侧的 P0-F 原样存在（V27）

`ErrandOrder#approveRefund` 收下 `RefundTicket` 之后**把它整个丢掉**（只判付款态），
`refundCommand(ticketId, …)` 又按调用方给的 ticketId 算幂等键 ⇒ 后台"强制退款"每换一个审批引用
点一次，就对同一笔在途资金多投一条 `ESCROW_REFUND`，金额各自按 `refundable()` 的**毛额**过校验。
与二手完全同形，只是跑腿的退款更早出生（取消 / 过期 / 违约回退任一中止动作直接派生）。

修法是逐字照抄二手，不重新发明：`pendingRefundTicket` 成分 + 构造期不变量 + 审核登记 +
出账咽喉按登记值取命令 + 回执对上才清空 + `cancel/expire/declareRiderDefault` 三条中止路径
在"退款于此前者出生"时必须带工单号（`ticketForAbort`）。仓储 insert / CAS / map 三处同步，
迁移 **V27 `errand_order.pending_refund_ticket BINARY(16) NULL`**（+ `rollback/U27`）。

### 一处过度声明当场收回

V27 头部我第一版把超时侧的 `submitRemainingRefund(identifiers.nextPublicId(), …)` 写成
"调度器自己就能把担保户掏空"。**实测不成立**：`expire` 之后订单已终态，
`ACCEPTANCE_TIMEOUT` 闸门按主流程态复检，第二次 `applyTimeout` 返回空（既有
`timeoutsExpireOrdersAndReturnFunds` 就断着这条）。它的真实代价是"补投"与"再退一笔"
在幂等键上不可区分、审计看不出命令对应哪一次审核。措辞已按实测改回来。

### 为什么值得为跑腿单开一个真库 IT

这条链在本轮之前**一条真库用例都没有**：退款语义全在 `CommerceFakes` 内存替身上，
而"写进去"与"读回来"在替身里是同一个对象，压根照不出漏绑列、漏投影、被上一版 CAS 覆盖这三类错。
新增 `ErrandRefundTicketIT`（1 例，真表读回 `pending_refund_ticket` 的原始字节；
byte[] 不能用 `containsEntry` 判，会按引用相等永远不命中——单开 `pendingTicketOf()` 逐字节比）。

---

## 3. 变异矩阵（本轮 4 行，全在 scratch 树里做，跑完逐字节回写并 verify）

| 变异 | 层 | 结果 | 现场 |
|---|---|---|---|
| **M7a** 抽掉 `SETTLEMENT_SUBMIT` 闸门的 `!refundInFlight()` | 单位 | 1 红 | `? V2Exception: 退款在途不得生成放款命令…` 从 `applyTimeout` 抛进用例（毒循环原样复现） |
| **M7a** 同上 | 真库 | 1 红 | `SecondhandArbitrationSettlementIT.settlementSubmitTimeoutYieldsToInFlightRefundAgainstRealTable:431` 同一句异常 |
| **M7b** 抽掉驳回分支的新守卫 | 单位 | 1 红 | `dismissRulingCannotWithdrawAnInFlightRefundCommand:795` `hasMessageContaining(ticket)` 不成立（错误码仍然是同一个 ⇒ 只判码的用例会假绿） |
| **M8a** 抽掉跑腿 `approveRefund` 的工单守卫 | 单位 + 真库 | 各 1 红 | 单位 `assertDenied:478 Expecting actual not to be null`；IT `:133 Expecting code to raise a throwable`（重复审核真的走通了） |
| **M8b** 抽掉跑腿 `refundCommand` 出账咽喉 | 单位 | 1 红 | `:336 assertDenied` 拿到 null（换个工单号就拿到第二条命令） |
| 全部还原后 | 单位 + 真库 | 绿 | `ErrandOrder.java` 还原 `sha256=bc329b7a5598` 且 byte-identical=True |

---

## 4. 本轮门禁（跑在各自 scratch 树，基线 `5f4df8ed`）

| 门禁 | 读数 |
|---|---|
| `mvn -o test -pl feige-commerce -am` | P0-G 树 54 例（`SecondhandStateMachineTest` 18→20）；跑腿树 53 例（`ErrandSettlementIdempotencyTest` 8→9） |
| `mvn -o test -pl feige-infrastructure -am` | 642 例，1 红 = `JooqAiRecordStoreTest.usageByBusinessEvent`（V24 `conversation_id`，W3 名下，pristine 树复现，非本轮引入） |
| `mvn -o -Pintegration test -pl feige-bootstrap -am` | 156 例 / 3 红：`SearchDegradedReadIT` 2 条 + `V2ContentSocialE2EIT.policyDeniedReaderGetsExcerptOnly`。**在没有任何我改动的 pristine `5f4df8ed` 树上同样这 3 条红**（同一份日志：`pristine-it.log`），且此刻主工作树里这两个文件正被 W3 改着（`git status` 可见） |
| 新增/改动的 IT | `SecondhandArbitrationSettlementIT` 7/7（含 T7）、`ErrandRefundTicketIT` 1/1 |
| `mvn -o spotbugs:check -Pci -pl feige-commerce -am` | BugInstance size 0 ×3 模块 |
| `check-contract-sync` / `assert-v2-only` | 未登记差异 0 / hits=0（响应体本轮未动） |
| 迁移 | V22…V27 连续，每个最新版本都有 `rollback/U*` |

---

## 5. 本轮的三条自伤，全部记下来免得下一个人重踩

1. **同一棵工作树里并发跑两个 Maven**：我在后台起全量 IT 的同时前台复跑单测，前台报
   `程序包 com.feige.v2.commerce.application.ErrandApplicationService 不存在`——那个类明明在源码里。
   真因是两个 JVM 互相洗 `target/classes`。判据：一棵树同一时刻只允许一个 maven；
   要并行就再开一棵 worktree（本轮就是这么做的，只是中途手滑了一次）。
2. **变异脚本自己崩掉时的"绿"**：一次注入里 `open(p,'wb').write(raw)` 传了 str 抛 TypeError，
   变异根本没写进去，测试对着原始代码全绿。从此每条变异后面固定跟一句 `diff`，
   确认目标行真的消失了再开跑（本轮 M7a/M8a/M8b 都留了 diff 输出）。
3. **用 `git show HEAD:file | sha1sum` 和 `sha1sum < file` 比身份会假报"脏"**：
   Windows 上 `core.autocrlf` 让两者只差行尾。比对必须先 `tr -d '\r'`（本轮就是这么误判了一次
   "我的文件被别人改了"，实际 `git status` 干净）。
