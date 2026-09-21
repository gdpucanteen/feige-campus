# W7 第八轮取证：探针的状态集合是手抄的——FAILED 未投递事件在两条 RPO 指标上隐形

- 起点 HEAD：`75a9b38e`（`git rev-parse HEAD` 于开树时现取），隔离工作树 `C:/Users/Admin/w7-smoke/tree-r8`（detached，起点无未提交改动）。
- 被测组件：`JooqEventBacklogProbe`（feige-infrastructure）/ `EventBacklogGauges`（feige-bootstrap）/ `EventBacklogProbe` 端口注释。
- 本轮的所有"实测"都注明测的是哪一份代码：**未修**=HEAD 原文，**已修**=tree-r8 工作树。

## 1 两处缺陷与它们的判据来源

| # | 缺陷 | 判据（不是我给的口径，是代码自己写的口径） |
|---|---|---|
| A | outbox 两条聚合的谓词手抄成 `status in ('PENDING','PUBLISHING')`，漏掉 `FAILED` | `OutboxState.terminal()` 只认 `PUBLISHED`/`DEAD`；`OutboxRepositoryJooq#claimDue` 的谓词是 `status in (PENDING, FAILED) and next_retry_at <= now` ⇒ FAILED 是**还要再投**的行 |
| B | `durableJobsByTypeAndState()` 完全没有状态谓词 ⇒ 把 `SUCCEEDED` 历史算进"待办分布" | `EventBacklogProbe` 端口自己的 javadoc 写着 `（READY/RUNNING/RETRY/BLOCKED/FAILED）`；OBSERVABILITY §3 写的是 `READY/RUNNING/RETRY/BLOCKED 分布`。实现与这两句都不一致（既多数了 SUCCEEDED，文档还漏了 FAILED） |

A 的危害方向是"朝健康撒谎"：漏掉的正是**已经失败过一次**的那类事件，即最可能卡住的一批。
B 的危害方向是"把历史当待办"：`durable_job` 按 V5 的 `retention_days=400` 保留，SUCCEEDED 只增不减。

## 2 复现先于修复（都跑在未修代码上）

单测 `JooqEventBacklogProbeTest`：`Tests run: 7, Failures: 5`，关键失败——

```
where `status` in (?, ?, ?)
but actual: "select `event_type`, count(*) from `outbox_event` where `status` in (?, ?)"
Expecting ["PENDING","PUBLISHING"] to contain exactly in any order ["PENDING","PUBLISHING","FAILED"]
but could not find the following elements: ["FAILED"]
Expecting actual: "select `job_type`, `state`, count(*) from `durable_job` group by `job_type`, `state`"
to contain: "where `state` in (...)"
```

⇒ 注意：这条族里**既有两条单测把缺陷钉成了契约**，而那两条正是我上一轮（§29.13）自己加的——
当时我把"列名写错会静默抛异常"这一格补上了，却把 `in (?, ?)` 和"绑定值恰好是 PENDING/PUBLISHING"
当成口径写死，等于替实现抄了一遍同样的清单。本轮除改实现外，也把那两条断言从"手抄状态名"改成"向枚举要"。

真库 IT `EventBacklogProbeIT`（Testcontainers MySQL 8.4 + 真 Flyway + 真驱动 + 真 jOOQ）：
`Tests run: 7, Failures: 2`，种子是 PENDING@60s + **FAILED@1800s 且退避已到期** + PUBLISHED@7200 + DEAD@7200：

```
EventBacklogProbeIT.retryableFailedRowIsStillUndelivered  [终态（PUBLISHED/DEAD）不算积压，未投递的三种状态都算]
  Expecting map: {"w7.state.pending"=1}  to contain exactly ... {"w7.state.pending"=1, "w7.state.failed"=1}
EventBacklogProbeIT.durableJobReadsExcludeSucceededHistory
  实际读数含 "w7.job.a:SUCCEEDED"=1 与 "w7.job.b:SUCCEEDED"=1（库里确实 7 行，谓词没起作用）
```

## 3 活进程对照（同一批种子，两个 jar，私有库 `feige_campus_v2_w7b`）

种子：`payment.succeeded` FAILED@1800s、`payment.settled` PENDING@60s、`trade.sold` PUBLISHED、`trade.shipped` DEAD、
`durable_job` 2×SUCCEEDED + 1×RETRY。派发器指向的 RabbitMQ 端口故意不通（5672 拒绝连接），
免得把我种的假事件真投进共享 MQ 被别人消费——所以这些行不会因"投递成功"而消失。

| 读数 | 未修 jar（`v2-b20204e2-shape.jar`） | 已修 jar（`v2-fixed-r8.jar`） | 真值 |
|---|---|---|---|
| `feige_v2_outbox_oldest_pending_seconds` | **195**（读的是那条 2 分钟前的 PENDING） | **1839** | ~1830（FAILED 那条） |
| `outbox_pending_count{event_type="payment.succeeded"}` | **没有这条序列** | 1 | 1 |
| `outbox_pending_count{event_type="payment.settled"}` | 1 | 1 | 1 |
| 未投递计数（各序列之和） | 1 | 2 | 2 |
| `{event_type="trade.sold"/PUBLISHED、"trade.shipped"/DEAD}` | 无序列 | 无序列 | 0（终态本就不该进） |
| `feige_v2_durable_job_state` 聚合 | **3** | **1** | 1 |
| `durable_job_state{state="SUCCEEDED"}` | 2 | **没有这条序列** | — |

**最坏那一格单独量了一次**：把新鲜 PENDING 删掉，只留那条卡了 30 分钟的 FAILED（稳态：一条投递失败后一直在退避的钱事件），
未修进程读的是 `oldest_pending_seconds=0` + 未投递计数 `0` —— 两条 RPO 指标同时报"总线很闲"，
而 `V2OutboxOldestAgeExceedsRPO`（>300s）永远不会响。已修进程在同一行上报 1839。
（顺带确认 §29.13(7) 的归零逻辑仍然工作：被删掉的 `payment.settled` 序列读数变 0 而不是消失。）

## 4 变异自证（两条，方向相反）

1. **负对照**：把谓词从枚举派生改回手抄 `"PENDING","PUBLISHING"`（其余不动）⇒ `Tests run: 7, Failures: 3`，
   三条红分别点名 `outboxPendingGroupsByEventType`、`oldestPendingSeconds`、`outboxStatePredicateCoversEveryNonTerminalState`。
2. **修复性质**：临时给 `OutboxState` 加一个非终态状态、给 `DurableJob.State` 加一个非 SUCCEEDED 状态
   （隔离树里改，之后 `git checkout --` 还原）⇒ 探针的绑定值集合**自动**变成 4 / 6 个占位符，
   两条"口径向枚举要"的守卫测试保持绿 ⇒ 派生是真的在派生，不是恰好对上今天的枚举。
   这一条同时抓到我自己的错：三条形状断言把**占位符个数写死**了（`in (?, ?, ?)`），
   加状态时先红的是尺子而不是代码，已改成 `placeholders(undeliveredOutboxStates().size())`。
3. 还原后：单测 `7/7`、gauge 桥接测试 `5/5`、真库 IT `7/7`。

## 5 契约面同步（改了口径就要改查询面，否则门禁变松）

| 文件 | 改动 |
|---|---|
| `EventBacklogProbe.java`（端口） | 两处 javadoc 从"某几个状态名"改成"`OutboxState.terminal()` 为 false 的那些状态"，并写明 durable_job 不含 SUCCEEDED 的理由 |
| `EventBacklogGauges.java` | `outbox_pending_count` / `outbox_oldest_pending_seconds` / `durable_job_state` 三条 description 文案跟新口径对齐 |
| `OBSERVABILITY.md` §3.1 | 三行含义重写（含"只数 PENDING/PUBLISHING 会让退避重投的事件不参与 RPO 判断"这句为什么） |
| `docker-v2/monitoring/rules/v2-alerts.yml` | `V2OutboxBacklogHigh` 上方注释原写"PENDING/PUBLISHING 且已过 next_retry_at"——两处都不对（状态集合 + 探针根本不看 next_retry_at），改成"未投递（非终态）条数，不区分是否已过 next_retry_at" |

告警表达式本身没改：`V2OutboxBacklogHigh` 是 `sum by (queue_name, priority)(...) > 500`，
`V2DurableJobStuck` 是 `sum(...{state="RETRY"}) > 50`，两者在新口径下语义不变（后者反而少了一类干扰）。

## 6 "每 15 秒扫全表"这句我用真 MySQL 量了，不是推断

一次性 scratch schema `w7_scale_probe`（**量完已 drop**，`information_schema.schemata` 复查剩余 0），
DDL 从 `feige_campus_v2_w7b.durable_job` 用 `SHOW CREATE TABLE` 原样复制 ⇒ 索引集一致
（`PRIMARY, uk_job_business_key, idx_job_ready(state,run_after), idx_job_lease`）。
装 300,000 条 `SUCCEEDED` + 40 条活动状态（这就是"保留 400 天、只增不减"的形状）。

| 查询形状 | access_type | rows_examined_per_scan | query_cost | 10 连跑（同一条连接） |
|---|---|---|---|---|
| 修复前：无谓词 | **ALL**（全表扫） | **298,180** | 30403.50 | 779 ms / 818 ms（≈78–82 ms 一次） |
| 修复后：`state in (READY,RUNNING,RETRY,BLOCKED,FAILED)` | **range** on `idx_job_ready` | **40** | 19.26 | 119 ms / 83 ms（≈8–12 ms 一次） |

差 ~7–10×，且**分母只算活动行**：随历史增长只会差距更大。15 秒一次的轮询一小时 240 次，
按 30 万行算是 `240 × 298,180 ≈ 7,156 万` 行扫描/小时。单条查询的绝对值不是重点，
重点是"探针代价与历史长度相关"这件事被从 `ALL` 改成了与待办条数相关的 `range`。
（`EXPLAIN` 里 `data_read_per_join` 全表那次是 `1G`，range 那次是 `256K`。）

## 7 门禁与构建（全部在 tree-r8 现跑，起点 HEAD=`75a9b38e`）

| 检查 | 结果 |
|---|---|
| `mvn test`（V2 全 reactor 单测，未加 `-Pintegration`） | **1661 例全绿**，BUILD SUCCESS 1:58；`Tests run: 0` 的模块数 0（防"整模块静默没跑"） |
| `mvn -Pintegration ... EventBacklogProbeIT` | 7/7 |
| `mvn spotbugs:check -Pci -pl feige-infrastructure,feige-bootstrap` | 两次 `Done SpotBugs Analysis` + BUILD SUCCESS（不带 `-q` 复核，避免"没跑"被读成"跑了没报"） |
| `node scripts/check-test-anti-patterns.mjs` | ✅ 234 个测试文件 |
| `node scripts/v2/assert-v2-only.mjs` | 通过（hits=0，exempted=7） |
| `node scripts/v2/check-contract-sync.mjs` | 在 tree-r8 **跑不起来**（隔离树没有 node_modules，`yaml` 依赖缺失即中止）⇒ 回主树跑，见 §8 |
| 全量 `mvn -DskipTests package` | BUILD SUCCESS（活进程用的就是这个产物） |

## 8 一处环境事实（值得记）

`-Pintegration` 是 `<groups>integration</groups>`，**只跑打了 tag 的 IT，不会带上同模块的单测**。
我第一次"`-Pintegration ... -Dtest=EventBacklogGaugesTest,EventBacklogProbeIT,JooqEventBacklogProbeTest`"
的输出是 `Tests run: 7` + BUILD SUCCESS——看着像三条都跑了，其实只有 IT 那 7 条，
另外两个类**一个都没选中**（surefire 对不匹配的用例不报错）。补跑不带 profile 的那一支才拿到 7/7 与 5/5。
⇒ 以后凡"一次命令跑多个类"，我要看的是**每个类的报告文件是否存在且 mtime 是本次的**，不是汇总行。

## 9 边界（诚实清单）

- 未修 jar 与已修 jar 的对照只在**私有库 `feige_campus_v2_w7b`** 上做；派发器指向的 RabbitMQ 端口故意不通，
  所以这些假事件没有被真投进共享 MQ（不会被别人的消费者吃掉）。
- 种子行已全部删除并复查：`producer='w7-smoke'` 剩 0 行、`job_type='W7_STATE_PROBE'` 剩 0 行、
  非终态 outbox 行 0 条；`w7_scale_probe` 已 drop。私有库里 42 条 `PUBLISHED` 是前几轮真进程自己产生的投递事实，
  属终态、不参与任何读数，按"不删事实"留着。
- inbox / 死信两条聚合的语义本轮**只**测了"能执行 + 空表读 0/空"（§29.13 的边界原样保留）：
  `inbox_event.state <> 'PROCESSED'` 的三值逻辑（NULL 行为）与"FAILED 已升级死信后不再收敛"这两格仍未量，
  前者的列定义是 NOT NULL 所以不构成缺陷、后者是口径题（见 §29.14 末段）。
- 没有 `promtool`，规则文件只做 YAML 结构级校验 + 人工复算表达式语义。
- `kindOrNull(eventType)` 与 `EventKind.resolve(type, version)` 的版本口径差异仍不在本轮范围（W5）。
