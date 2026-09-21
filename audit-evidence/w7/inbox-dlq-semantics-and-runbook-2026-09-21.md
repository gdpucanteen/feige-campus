# W7 第九轮取证：把探针剩下两格语义钉成用例，以及两条把操作员指向不存在入口的告警文案

- 起点 HEAD：`6b3413ac`（`git rev-parse --short HEAD` 现取），隔离工作树 `tree-r9`（detached，开树时 0 个未提交文件）。
- 本轮**没有生产代码改动**：一支测试（`EventBacklogProbeIT` +3 例）+ 两处告警文案 + 一行指标文档。
  因此没有做活进程对照（读数链路 §29.13/§29.14/§29.15 已在同一族构件上活进程量过三轮，本轮不改任何会改变读数的东西）。

## 1 把"能跑"升级成"数对"：inbox / 死信两格语义

§29.13 起我就登记着这条边界：四条聚合里只有 outbox 两族做过语义断言，inbox 与死信只验过
"SQL 在真 schema 上能执行 + 空表读 0/空"。而 §29.13 那三处缺陷的教训恰恰是**能跑 ≠ 数对**，
所以这一轮把它补上（真 MySQL 8.4 + 真 Flyway + 真驱动）：

| 新用例 | 钉住的口径 | 种子形状 |
|---|---|---|
| `inboxCountsEveryNonProcessedConsumption` | `state <> 'PROCESSED'`；且主键是 `(event_id, consumer_group)`，同一条事件投两个消费者算两条独立事实 | 5 行：`e-1/search RECEIVED`、`e-2/search PROCESSED`、`e-3/search FAILED`、`e-1/notify PROCESSED`、`e-2/notify RECEIVED` ⇒ 读数必须是 3 |
| `deadLetterCountsOnlyOpenByEventType` | 只数 `OPEN`，按 `event_type` 分组；`REPLAYING/RESOLVED/ABANDONED` 都不是"待处置" | 5 行：`w7.dl.a` OPEN×2、`w7.dl.b` REPLAYING+RESOLVED、`w7.dl.c` ABANDONED ⇒ 读数只能是 `{w7.dl.a=2}` |
| `escalatedDeadLetterAndInboxAreIndependentSignals` | 死信归零**不会**把消费者侧那条 FAILED 一起抹掉（两条指标是交接关系，不是互相抵消） | inbox FAILED 1 行 + DLQ OPEN 1 行 ⇒ 两个读数各 1；把 DLQ 置 RESOLVED ⇒ dlq 空、inbox 仍 1 |

顺带把 `@BeforeEach` 的清场从 `outbox_event` 扩到 `durable_job/inbox_event/dead_letter_event` 三张表：
这几条聚合都是整表口径，**断言必须独占分母**，否则同类的 `isZero()/isEmpty()` 会被别人的种子行污染。

### 变异承重（不然这三条可能只是"恰好绿"）

一次同时施加两处反向变异：inbox 的状态谓词改成 `state is not null`（等于没有谓词）、
死信的 `= 'OPEN'` 改成 `<> 'OPEN'`：

```
[ERROR] Tests run: 10, Failures: 3
  inboxCountsEveryNonProcessedConsumption   expected: 3L  but was: 5L
  deadLetterCountsOnlyOpenByEventType       and map entries not expected: {w7.dl.b=2, w7.dl.c=1}
  escalatedDeadLetterAndInboxAreIndependentSignals
```

⇒ 三条新用例全部咬在谓词上；还原后 sha1 与被还原前的文件逐字节一致（`a9fd342…`），复跑 10/10。

注：`ABANDONED` 这一档**当前生产码走不到**（就是 §2 那条能力缺口）。那条用例不是替死代码做绿守卫——
它钉的是探针读数：等 Task 13 把"放弃"接上之后，`feige_v2_dlq_open_count` 必须**不**把它算成待处置。
现在把口径钉住，接入口的人不必回头猜这条 Gauge 该不该变。

### 两条我原本怀疑、量完之后**排除**的口径题（记下来免得下次又当缺陷报）

- "消费失败升级死信后 `inbox_event` 永远停在 FAILED ⇒ 这个 Gauge 永不归零"：**这条路径确实如此**
  （第三格用例就是量这个的），但它是正确语义——那条消息确实没处理完；而正常的重放闭环
  （`DeadLetterReplayIT`：授权 → 重驱 → `resetForReplay` → 消费成功）会把 inbox 推到 PROCESSED。
  真正会永久留痕的只有"人工放弃"那一支，而**放弃当前没有可调用入口**（见 §2），所以这不是一个在跑的缺陷。
- `inbox_event.state` 的三值逻辑：DDL 是 `NOT NULL`（V5），`<> 'PROCESSED'` 不存在"NULL 行被静默漏掉"这一格。

## 2 两条告警让操作员去做一件产品里没有入口的事

`grep` 到的事实（全部在 HEAD 上现扫，不含 target/）：

| 能力 | 实现 | 可调用的入口 |
|---|---|---|
| 死信重放 | `DeadLetterReplayService#replay/confirmResolved` 完整（CAS 链 OPEN→REPLAYING→RESOLVED）+ `RabbitDeadLetterRedrive` | **只有 Bean 装配**（`V2EventOperationsConfiguration`），其 javadoc 自己写"管理端 Controller 属 Task 11/13 交付面" |
| 死信放弃 | `DeadLetterEntry#abandon(reason, now)`（带"资金/交易类不得放弃"闸门） | **零生产调用方**：`src/main` 的 java 里 `abandon` 共 22 处、分布在 13 个文件，其中**只有 1 处**与死信有关——就是 `DeadLetterEntry` 里它自己的定义；另外 12 个文件 21 处全是幂等键那一族（`IdempotentCommandRepository#abandon`） |
| outbox 事件重放 | `EventReplayService#plan/execute` | 同样只有 Bean（`V2PlatformConfiguration:429`） |
| 反查 | — | 29 个 `*Controller.java` 里 **0 个**引用 `Replay`/`DeadLetter`；无自定义 `@Endpoint`/`@ReadOperation`（851 个 java 文件里 0 命中）；无 `CommandLineRunner`/`ApplicationRunner`/`@ShellMethod`（同面 0 命中）；`openapi.yaml` 88 条路径里 **0 条**含 replay/dead/dlq |

⇒ 上面每一格都是带分母的 0，不是"我没找到"。

而文案是这样写的：

- `V2OutboxBatchUnhealthy`：「…必要时走人工授权重放（DeadLetterReplayService）」
- `V2DeadLetterOpenBacklog`：「诊断后二选一：人工授权重放…，或按契约漂移登记放弃原因」

⇒ 一个值班的人照着做，会撞在"找不到地方点"上；更坏的结果是他选择"直接改库/直接把消息推回队列"来让
`feige_v2_dlq_open_count` 归零——那正是 `docs/operations/V2-OPERATIONS.md` §2.4 明令禁止的动作。
两条 description 已改成先给成因定位路径（`outbox_event.last_error` + `dead_letter_event.error_class/error_message`），
再写清"入口尚未交付（Task 13），在它就绪前这条读数会持续 >0"，并明确"不要为此改队列或库里的状态"。
`OBSERVABILITY.md` §3.1 的 `feige_v2_dlq_open_count` 行同样补上这句（"必须人工归零"目前没有可执行的人工入口）。

**我没有顺手补那个 Controller**：它是 Task 11/13 的交付面、别人名下，且"授权事实怎么落
（`event_replay_request`）、资金类需要 approverId"这些口径归 W5；本轮只把**我名下的文案**改成不撒谎，
并把能力缺口登记进台账 §29.16。

## 3 门禁

| 检查 | 结果 |
|---|---|
| `EventBacklogProbeIT -Pintegration` | 10/10（含 3 条新用例；报告 mtime 是本次的，不只看汇总行） |
| `node scripts/check-test-anti-patterns.mjs` | ✅ 234 个测试文件 |
| `v2-alerts.yml` YAML 解析（workspace 的 `yaml@2.9.0`） | 通过，告警数 25→25 不变，只有两条 description 变了 |
| `git diff` 范围核对 | 本轮只碰 3 个文件（IT / v2-alerts.yml / OBSERVABILITY.md），生产码 0 改动 |
| 未跑：spotbugs、全量单测、活进程 | 无生产代码与指标名/标签变更 ⇒ 无新增可证伪面（跑它们不会改变任何结论），此处如实记为未做 |

## 4 边界与下一步

- `DeadLetterEntry#abandon` 的"资金/交易类不得放弃"闸门**本轮未测**：它没有调用方，要测等于先把 Task 13 的
  入口做出来——留给那条交付。
- `docs/operations/V2-OPERATIONS.md` §2.4 我**没动**：该文件此刻正被别人在飞修改（主树 `M`），
  且它现有的话没有说错（只没说到"入口未交付"）。需要补的那一句登记在台账 §29.16，交给该文档的当轮作者。
- `feige_v2_inbox_unprocessed` 至今没有任何告警表达式覆盖（§4 只有 outbox/死信/任务三类）；
  是不是该有一条 `>0 持续 N 分钟`，属于阈值口径题，本轮只把读数语义钉住。
