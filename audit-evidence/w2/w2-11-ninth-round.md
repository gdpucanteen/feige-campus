# W2 第九轮（2026-09-21）：资金任务队列可被一个非领域异常永久卡死；顺带把 feige-money 的零调用入口一次数清

基线：主树 HEAD = `c37bb208`（本轮开工时现取），真机读数在 `.w2r9` 临时工作树（HEAD + 我名下 5 个文件）里跑。
台账记 **§64**。

---

## 1. 修掉的缺陷：`MoneyDurableJobWorker#decide` 只抓 `V2Exception`

### 1.1 事实链（每一环都在代码里核过）

| 环节 | 事实 | 出处 |
|---|---|---|
| 异常形状存在 | 渠道适配器把响应转成领域值时抛的就是**非领域**异常 | `WechatPayV3Crypto.sign:125` → `IllegalStateException("签名失败")`（发生在 HTTP **之前**，每次签名请求）；`WechatPayV3Crypto.verifyCallback:75` → `IllegalStateException("未配置微信支付平台证书公钥，无法验签")`（发生在 `requireVerifiedBody` 里，**HTTP 已发出、响应已到手之后**）；`PublicId.parse:47` 与 `Money` 的币种/溢出校验 → `IllegalArgumentException` |
| 用例层不吸收 | `PaymentApplicationService#invokeChannelCreate:253-285` 只 `catch (GatewayUnavailableException)` 与 `catch (V2Exception)` | 上面那三种异常从 `createPaymentAtChannel` 原样上抛 |
| worker 层不吸收 | `decide` 的 catch 列表原本只有 `V2Exception` 一项 | `MoneyDurableJobWorker:138-144`（修复前） |
| 于是逃出 `drain` | `drain` 的 `for (DurableJob job : claimed)` 循环被中断，`markFailed`/`markFinished` 一次都没调用 | 调用栈实测见 §3 |
| 后果 A：预算永不前进 | 真库 `markFailed` 是"读 attempts → `attempts+1>=max` 判 FAILED → 条件 UPDATE"；它没被调用 ⇒ `attempts` 恒为领取时的值，行停在 `RUNNING`，租约到期后**同一批**被同一位置重新领起 | `JooqMoneyDurableJobRepository#markFailed:162-190` |
| 后果 B：整批饿死 | 默认 `feige.v2.events.jobs.batch-size=20`、`lease=60s`（`V2MoneyConfiguration:351-352`，`application.yml:139-140`）。一次 `claimDue` 把 20 行一起标成 `RUNNING`，循环在第 1 行炸掉 ⇒ 另外 19 行的 `run_after` 永不推进，下一轮又被同一批领走、再在同一行炸掉 | 同上 |
| 后果 C：本类的自述契约不成立 | 类注释原文："预算耗尽置 FAILED，差异可见且有尽头" | `MoneyDurableJobWorker:34-38`（修复前） |

重试预算那个"8"不在 jobs 配置块里（`application.yml` 的 `max-attempts: 8` 属于 **outbox**），
它是列默认值 `durable_job.max_attempts INT NOT NULL DEFAULT 8`（`V5__outbox_inbox_jobs.sql:107`），
而 `JooqMoneyDurableJobRepository#schedule` 根本不写这一列——即"八次"由库里默认值决定，改配置改不动。

**同一仓库里已有正确做法**：平台侧的 `DurableJobRunner#runBatch:88` 抓的是 `catch (Exception ex)` ⇒ `job.fail(...)` 一定会被调用、`state` 会走 RETRY/FAILED。本轮把资金侧对齐到这个口径。

### 1.2 改法（一处，5 行）

```java
} catch (V2Exception ex) {
    return new Retry(ex.errorCode() + ": " + ex.detail(), policy.retryBackoff(job.attempt() + 1));
} catch (RuntimeException ex) {
    return new Retry(ex.getClass().getName() + ": " + ex.getMessage(),
            policy.retryBackoff(job.attempt() + 1));
}
```

`last_error` 列是 `VARCHAR(1024) NULL`（`V5__outbox_inbox_jobs.sql:113`），仓储侧写入前有 `truncate(reason, 1024)`，
异常类全名 + message 超长不会把 UPDATE 撑炸。类注释同步改写，把"证书在但平台公钥没配上 ⇒ 抛非领域异常"这一档
补进去（原文只写了"用例抛 503"，不涵盖这条真实路径）。

### 1.3 刻意保留的取舍（写下来，不藏）

抓 `RuntimeException` 之后，DB 抖动一类的瞬时故障也会消耗重试预算：`policy.retryBackoff` 是线性
（`MoneyPolicy.defaults()` 的基数 30s ⇒ 30/60/90…），从首次失败到第 8 次落 `FAILED` 约 14 分钟。
修复前的行为是"停在 RUNNING、每 60 秒重领一次、永远不停"。本轮选择前者，理由与类注释同源：
**可见且有尽头的差异优于不可见的停摆**。若口径要求"瞬时故障不消耗预算"，那需要一个"是否可重试"的判据，
而 `DurableJobPort#markFailed` 返回的 boolean 表达的是"这一行还在开态吗"（CAS 命中与否），
**不等于**"预算是否耗尽"——worker 因此无法在调用侧区分两者。这一条登记在 §5 的待口径清单里。

---

## 2. 用例（2 条，1 条内存 1 条真库）

| 用例 | 判据 |
|---|---|
| `MoneyDurableJobWorkerTest.rawChannelExceptionStillAdvancesBudgetAndKeepsBatchMoving` | 同一批领 2 张：第 1 张的渠道调用抛 ISE。断言 `claimed=2 / retried=1 / succeeded=1`（**同批另一张必须照常结单**）、`createCalls=2`（两张都真走到渠道）、毒单本地状态仍 `CREATED`（非领域异常≠渠道拒付）、兄弟单到 `AUTHORIZED`、重投行 `attempt=1` 且 `last_error` 含 `IllegalStateException` 与原 message |
| `MoneyJobLeaseAndTopUpIT.rawChannelExceptionExhaustsBudgetInsteadOfStoppingQueue` | 真 MySQL 8.4 容器 + 真 `JooqMoneyDurableJobRepository`。第一轮 `drain` 后按 `(job_type, business_key)` 读回该行：`state=RETRY`、`attempts=1`、`last_error` 含异常类名、`payment_order.state` 仍 `CREATED`；再把 `attempts` 推到 7 跑第二轮 ⇒ `state=FAILED`（尽头真的出现） |

真库用例的第一个版本**是红的**：我给 `StubGateway` 加了 `rawDriftOn` 字段却忘了在 `createPayment` 里抛，
断言直接拿到 `SUCCEEDED / attempts=0`。判据没有空转，是它把漏注入抓出来的。

替身配套改动：`FakePaymentGateway#failNextCreateWith(RuntimeException)`（一次性消费）与
`InMemoryPorts.Jobs#failureReason/finishedAt` 两个观测口。顺手修了假件与真库不同形的一处——
假件的 `markFailed` 走 `DurableJob#retryAt`，而 `retryAt` **不保留 `params`**（`DurableJobPort:90-93`），
真库 `markFailed` 只改 `state/attempts/run_after/last_error`，`params` 原地不动；
`IMPORT_CHANNEL_STATEMENT` 这类"payload 空、params 必有"的任务一旦重投，在假件里参数就丢了。已把假件改成
与真库同形（显式重建，保留 `params`）。

---

## 3. 变异实证

| 变异 | 结果 | 现场 |
|---|---|---|
| **M1（修复前，主树）** 内存用例 | `Tests run: 13, Errors: 1` —— 异常从 `drain` 逃出 | `MoneyDurableJobWorkerTest…:270` 抛 `IllegalStateException: 未配置微信支付平台证书公钥，无法验签` |
| **M1b（真库）** 在 `.w2r9` 里删掉新增的 `catch (RuntimeException)` 分支重跑 IT | `Tests run: 8, Errors: 1`，栈为 `StubGateway.createPayment → invokeChannelCreate:254 → createPaymentAtChannel:149 → decide:140 → drain:114 → IT:318` | 真库上完整复现"逃出 worker"，同时证明 `decide` 确实在栈上（不是被别处吸收） |
| **M2** 把新分支换成 `return new Finished()`（吞掉但不前进预算） | 内存在 `retried` 上红（`expected: 1`，line 275） | 判住的是"必须记一次失败"，不是"别再抛" |

M1b 期间还踩到一个自己的坑，值得记：那次我先跑的是 `mvn -o -Pintegration test -pl feige-bootstrap`（**不带 `-am`**），
它用的是 `~/.m2` 里上一次 install 的旧 `feige-money` 构件，于是"修复后的代码"表现出修复前的行为。
读数对不上时先看栈里的行号是不是自己文件里的行号。

---

## 4. 门禁读数（全部在 `.w2r9` = HEAD `c37bb208` + 我名下 5 文件 上跑）

| 命令 | 读数 |
|---|---|
| `mvn -o test`（server-v2 全 reactor，12 模块） | BUILD SUCCESS，**1675 例 / 0 失败 / 0 错误 / 0 跳过** |
| `mvn -o test -pl feige-money` | 66 例全绿（本轮 +1） |
| `mvn -o -Pintegration test -pl feige-bootstrap -am -Dtest=MoneyJobLeaseAndTopUpIT` | 修复后 **8/8 全绿**；M1b 变异下 8 跑 1 错 |
| `mvn -o spotbugs:check -Pci -pl feige-money -am` | feige-kernel / feige-contracts / feige-money **BugInstance size 0** |
| `node scripts/v2/check-v2-migrations.mjs` | `{"migrations":28,"rollbacks":28,"latest":"V28","problems":0}`（本轮未加迁移） |

`feige-platform` 那 2 条 HEAD 红灯（`AiApplicationService$AiUsagePage`）本轮没碰，仍按 `-Dspotbugs.failOnError=false`
读每个模块；它是 GAP-DISPATCH 的 C-2，归 W4/W3。

---

## 5. 一次数清：feige-money 应用服务的零调用入口（25 条）

量具：`w2-money-callsites.py`（临时，不入库）。做法是**类型感知**的——先在 `server-v2/**/src/main/java`（576 文件）
里按 `类型 变量名` 声明收集接收者，再统计 `变量.方法(` 出现在**声明类自身文件之外**的次数；
类内自调用单列一栏。96 个 `public` 成员（含嵌套 record）里：**有外部调用点 40**、**只有类内调用 21**、
**方法名小写且外部/内部都为零 = 25**。

第一版量具有缺陷，结论一度是反的：判据写成 `(?<![\w.])name\(`，把 `wallet.creditTopUp(` 这类**真实调用点**
全排除了，于是几乎一切都"零调用"。修正为按接收者类型收敛后才得到上面的数。
（方向性说明：假阳性只会把"零调用"漏判成"有调用"，所以下面这些零调用结论是偏保守的；
反过来我引用的每条"有调用点"都单独 grep 过真实行——`V2WithdrawalController:90/117/120/129`、
`V2PaymentController:106/121/185/186/190`、`PaymentCallbackController:52`。）

### 5.1 人工处置面：10 条用例，零调用方

| 用例 | 它在等谁 | 今天没有它会发生什么 |
|---|---|---|
| `RefundApplicationService#retryRefund` | 后台"再退一次" | 渠道抖动导致的退款失败只能等 `maxRefundAttempts=3` 自动重投，人工无法提前推 |
| `RefundApplicationService#releaseReservation` | 工单裁决"不再退" | 退款重试耗尽后资金**永久挂在待退科目**——类注释自陈这是"退款链路上唯一的资金回退通道" |
| `ReconciliationApplicationService#resolveCase` | 工单裁决 | `CompensationCase` 只能开不能结 |
| `ReconciliationApplicationService#reverseAsCompensation` | 人工红冲补偿 | 对账差异没有反向分录出口（红线要求的"只能用反向分录纠错"这一条缺执行面） |
| `WalletApplicationService#completeWithdrawal` | 提现出款 | **`POST /api/v2/withdrawals` 是真落库的**（不是 503）：AVAILABLE→FROZEN + 登记 `PENDING` 结算单，此后钱既出不去也回不来 |
| `WalletApplicationService#rejectWithdrawal` | 提现否决 | 唯一能解冻回 AVAILABLE 的路径 |
| `WalletApplicationService#riskFreezeAccount` / `#riskUnfreezeAccount` | 风控冻结/解除 | 风控没有资金面开关 |
| `WalletApplicationService#creditTopUp` | 人工/补偿入账 | **这一条是刻意的**：`V2WalletController:109` 明写充值绝不调它，`V2WalletControllerTest:153` 用 `verify(never())` 钉住。缺的是"谁来调"，不是"要不要调" |
| `SettlementApplicationService#reverseSettlement` | 结算红冲 | 出错的结算无法冲销（`State.REVERSED` 因此不可达） |

配套的两个硬事实，说明这不是"补个控制器就行"：

1. **`DurableJobPort.Kind` 的 8 类任务里没有任何一类与提现出款有关**（`DurableJobPort:97-114`），
   所以 worker 侧也没有承接点；
2. **契约枚举 `WithdrawalStatus = [REQUESTED, APPROVED, PAID, REJECTED, FAILED]`，而领域
   `SettlementRecord.State = PENDING/SETTLED/FAILED/REVERSED`**。`V2WithdrawalController#statusOf:165-172`
   已经把词汇差写明了（`APPROVED` 无对应阶段、REJECTED 与红冲都并成一档），但它没说出口的结论是：
   **`PAID` 在今天的装配下不可达**——只有 `completeWithdrawal` 会把 `kind=WITHDRAWAL` 的单推到 `SETTLED`。
   该控制器另有一处诚实处理：`status` 谓词筛选直接显式 503，不按一个不可达枚举做筛选。

### 5.2 其余 15 条：读口与门面

`RefundApplicationService#{requireRefund, refundsOfOrder, refundedTotal, findInFlight}`、
`SettlementApplicationService#{findForTenant, settlementsOfOrder}`、
`LedgerApplicationService#{accountOfOwner, entriesOf}`、`PaymentApplicationService#requireOrder`、
`WalletApplicationService#{requireWallet, walletInTenant, freeze, unfreeze}`、
`ReconciliationApplicationService#{reconcileBatch, requireClean}`。

其中两处值得单独点名，不是"删掉就好"：

- `refundedTotal(orderId)` 是"已退金额"的**第二种推导**（对 `RefundState.SUCCEEDED` 的退款行求和），
  而超付守卫读的是 `payment_order.refunded_amount` 那一列（渠道收据驱动、P0-F 一族）。
  两条路径今天**没有任何互校点**：受理中与失败的退款两边都不计，看着恒等；但"退款行的状态"与"订单上的列"
  是两个事实，一旦因缺陷分叉（列的 CAS 回滚而行落了，或反之），没有任何代码会发现。零调用＝今天没人误用，
  留着它，下一个人做对账时很可能就近拿它当真相。要么写成显式对账口径（与列比对并出差异），要么删。
- `freeze/unfreeze` 是槽位双式转移的 public 门面，而提现/退款链路都绕开它们直接 `ledger.post(freezeLegs(...))`。
  门面与真实路径并存，就是"看起来有个开关，实际没人接"的那种结构。

### 5.3 为什么本轮只登记不动手

补这 10 条出口要同时动 `packages/api-contract/openapi.yaml`（现在正被并行会话改写）、生成类型、
`apps/admin` 页面与管理端角色门禁（`V2AdminRequests` 是 `rest.admin` 的包内工具），
按 §24.1 属跨人文件；把它改成显式 503 又是产品口径（要不要暂时关闭学生提现）。
需要三选一的决策：**(a)** 补管理端出口（提现审核 + 工单裁决 + 退款释放/重投，含契约与页面）；
**(b)** 在出口建好之前，让 `POST /api/v2/withdrawals` 显式 503，别把用户的钱冻进一个没有终点的状态；
**(c)** 保持受理，但在 `Kind` 里加提现出款任务类型并接渠道——这需要真渠道的打款接口，属 GAP-DISPATCH B-1 那一族。
本轮我倾向 (b) 作为默认，因为它符合既有口径"外部能力缺席 = 显式拒绝，绝不返回看起来成功的空结果"，
但这是资金可用性策略，不擅自替产品定。
