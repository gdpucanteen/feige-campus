# W2 第六轮复查（2026-09-21）：两份镜像仓储测试的对称性，与两条"追到底发现已经登记过"的账

第四、五轮问的是"判据对不对、报成什么码"；这一轮问的是：**同一套机制在二手侧和跑腿侧各有一份测试，
两边是不是仍然等价？** 跑腿是二手的一对一镜像（V26/V27 同一列、同一族守卫），镜像最容易漏的就是测试。

工作树 `feige-campus-w2r6`（基线 `63117d2e`，一次性 scratch 树，跑完删）。

---

## 1. 方法名差集：跑腿仓储测试少三条

把两个仓储测试的用例名做差集（`comm -23` 排序后的方法清单）：

| 二手有、跑腿没有 | 是不是真缺口 |
|---|---|
| `pendingRefundTicketRoundTripsThroughTheColumn` | **是**：V27 那一列只有真库 IT 覆盖，快套件里"读回聚合"这条没人钉 |
| `findByOrderNoUsesTenantScopedUniqueKey` | **是**：`findByOrderNo(tenantId, orderNo)` 在跑腿仓储里存在，测试零命中 |
| `arbitrationDocRoundTrips` / `insertRejectsNonFreshVersion` / `casConflictWritesNothingElse` / `casBindsExpectedStateAndVersion` / `awaitingPaymentScanBindsPredicateAndCursor` | 不是：跑腿没有仲裁槽位；版本与 CAS 冲突由 `insertClassifiesOnlyRealDuplicateKeys` 与 `casForRiderAcceptanceBindsPredicates`（含 `updateCount=0` 分支）覆盖；`awaitingPayment` 扫描在 `otherScansLockTheirOwnPredicates` 里 |

差集之外还扫到一条：**`countAcceptedBetween`（骑手当日接单量的唯一来源）在仓储测试里零命中**——
它是"接单—取消—再接单能不能刷穿配额"的唯一事实口，半开区间写错一位（`<` 变 `<=`）不会有任何快套件翻红。

补的三条（`JooqErrandOrderRepositoryTest` 7→10 例）：

| 用例 | 钉住的事实 |
|---|---|
| `pendingRefundTicketRoundTripsThroughTheColumn` | 列必须读回聚合；回执落地的 CAS 把它清成 NULL |
| `findByOrderNoUsesTenantScopedUniqueKey` | `order_no` 只在租户内唯一 ⇒ 谓词必须带 `tenant_id` |
| `riderQuotaCountsInsideHalfOpenWindow` | 计数窗口是 `[from, to)`，且**显式断言 SQL 里不出现 `accepted_at <= ?`**；count 原样返回 |

顺带钉出一个读路径事实（第一版用例就是这么炸出来的）：`ErrandOrder` 的构造不变量要求
**中止态必须带 `cancelled_at`**（`"中止态缺少取消/过期时间"`），所以任何把跑腿单写成
`CANCELLED/EXPIRED` 而不落 `cancelled_at` 的路径，在**下一次读回时**就会抛——不是静默错值。

## 2. 变异：三条新用例都带区分力

| 变异 | 抽掉什么 | 结果 |
|---|---|---|
| **M11** | `JooqErrandOrderRepository.map` 里 `id(row.get(PENDING_REFUND_TICKET))` → `null` | 只有 `pendingRefundTicketRoundTripsThroughTheColumn` 红：`expected 01a0c27d-… but was: null`（10 跑 1 红）|
| **M12** | `findByOrderNo` 丢掉 `TENANT_ID.eq(tenantId)` | 只有该用例红（`wherePart` 不含 `` `tenant_id` = ? ``）⇒ 这条谓词此前**没有任何快套件守过**，删掉它等于把"按订单号跨校查到别人的单"放出去 |
| **M13** | `ACCEPTED_AT.lt(to)` → `.le(to)`（半开改闭） | 只有配额用例红（`doesNotContain("accepted_at <= ?")` 命中） |

M12+M13 是同时注入的一次跑：10 跑 2 红，红的恰好是这两条，其余 8 条不受影响 ⇒ 三条用例各自只承重一件事。
每次变异后都 `grep` 断言注入串真进了文件（`M12|ACCEPTED_AT.le` 命中 2 处）才跑测试，还原用
`.m11.orig` / `.m1213.orig` 逐字节回写并 `git diff --numstat` 确认 `src/main` 归零。

## 3. 追到一半发现已经登记过的两条（把这一步写下来，免得下一轮再追一遍）

**① "被拒的在途退款命令永远不会重投"** —— 判据链是真的：
`SecondhandOrder#refundApprovable()` 要求 `pendingRefundTicket == null`（`:334-336`），所以工单一登记，
`REFUND_AUTO_APPROVAL` 扫描就永久干净跳过；而 `submitRemainingRefund` 只在 `cancel/expire/timeout`
那一次迁移里跑，那三个态都是终态、再也不会被任何扫描命中 ⇒ **命令被拒 = 这笔钱没有任何自动恢复路径**。
跑腿侧同形。

但继续往下查消费者，发现这条今天**被一个更大的已登记缺口包住**：
`commerce_settlement_command` 全仓只有写入方（`JooqSettlementCommandQueue` 一处），
没有任何资金侧读取方 ⇒ 见 §30.6 第 1、4 条与 §42 第 7 条（都在台账里，未修，需要 W4 的边界口径）。
所以本轮不重复登记，也不擅自补消费者（那要动 `durable_job` 口径与资金侧装配）。

**② `Outcome.REJECTED` 在生产里不可达**（这条是新的，登记在下面）：
`JooqSettlementCommandQueue#submit` 的返回只有 `ACCEPTED`（首次插入 / 把 REJECTED 行复位成功）与
`DUPLICATE`（唯一键冲突且既有行是 PENDING/APPLIED、或复位抢输）——**它自己从不返回 `REJECTED`**，
而全仓也没有任何一方把该行 `state` 改成 `REJECTED`（`grep settlement_command` 在主代码里只命中这一个类）。
⇒ 端口注释承诺的三态里，"资金上下文拒绝 ⇒ 订单需退回可重试态"这一支目前是纸面语义，
连带两处消费方成为死分支：`TradeApplicationService#release` 里 `REJECTED → failSettlement(→SETTLEMENT_FAILED)`
与 `ErrandApplicationService#submit` 里 `REJECTED && RIDER_DEBIT → 留一条审计`。
**这不是"删掉死代码"的信号**：恰恰相反，资金侧消费者落地的那一天，这两条分支就是恢复机制本身
（放款退回 `SETTLEMENT_FAILED` 才能被 `SETTLEMENT_SUBMIT` 重新拾起）。要动的是端口的真实语义，
本轮只登记：接消费者时必须同时决定"拒绝"走返回码还是走队列行的 `REJECTED` 状态 + 重投。

## 4. 门禁读数（现场在 `feige-campus-w2r6`，原始文本见 `gates-2026-09-21.txt` H 段）

- `mvn -o test -pl feige-infrastructure -am`：kernel 21 / contracts 7 / identity 66 / content 98 / social 26 /
  **commerce 57** / **money 65** / platform 151 / **infrastructure 657**（654→657）全部 0 失败 0 错 0 跳。
- `mvn -o spotbugs:check -Pci -pl feige-infrastructure -am`：我名下四个模块 `BugInstance size is 0`；
  日志里那 2 条是 `feige-platform` 的 HEAD 已提交代码（`AiApplicationService:528`），非本轮引入。
- `node scripts/v2/check-sql-shape.mjs`：7 处 upsert 站点、1 处自引用，**0 违规**（本轮只改测试，未动 SQL）。
- 未重跑真库全量 IT：本轮**只改 `feige-infrastructure/src/test`**，主代码与 `feige-bootstrap` 依赖的
  infrastructure 构件一字未动（`git diff --numstat` 可证），第五轮那 181 例的读数仍然适用于当前主代码。
