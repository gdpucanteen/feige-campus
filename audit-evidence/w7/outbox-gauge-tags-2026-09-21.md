# W7 第七轮（2026-09-21）：outbox 计数 Gauge 的标签身份相撞——第 5 处监控缺陷

工作树 `C:/Users/Admin/w7-smoke/tree-r7`（起点 HEAD=`21884e6b`），后端 8092 真进程，
私有库 `feige_campus_v2_w7b`（3307 dev 容器）。这一处不在探针里，在
`server-v2/feige-bootstrap/.../event/EventBacklogGauges.java`。

## 1. 缺陷

`feige_v2_outbox_pending_count` 用 `Gauge.builder(...).tag("queue_name", ...).tag("priority", ...)`
注册，而快照容器 `outboxPending` 是按 **eventType** 存的。问题是这两组标签是**多对一**的：

```
解析 EventKind 28 个常量 → 落到 11 组 (queue_name, priority) 上
feige.v2.money.queue|CRITICAL → 7 个类型（payment.succeeded / payment.failed / refund.requested /
                                  refund.succeeded / settlement.requested / settlement.succeeded …）
feige.v2.trade.queue|HIGH     → 6 个
feige.v2.money.queue|HIGH     → 3 个   feige.v2.notify.queue|NORMAL → 3 个
feige.v2.search.queue|LOW|NORMAL → 2 个各
```

Micrometer 对"同名 + 同标签"只认第一个注册成功的 meter：后写的 `register()` 拿到的是**既有** meter，
而代码把新建的 `AtomicLong` 返回并塞进快照容器 ⇒ 同组里除第一个之外的类型，数字写进了没人读的对象。
登记表之外的事件类型更彻底——全部落在 `(unknown, unknown)` 这一组，只有第一个类型可见。
"哪个类型侥幸可见"取决于进程启动后第一次 GROUP BY 的返回顺序，重启都不稳定。

## 2. 复现（不是推理）

`EventBacklogGaugesTest` 加两条用例，先在**未修**代码上跑：

```
[ERROR] siblingEventTypesEachGetTheirOwnMeter <<< FAILURE!
  Expected size: 3 but was: 1        ← payment.succeeded / refund.succeeded / settlement.requested
                                        三个 money+CRITICAL 类型只发布出 1 条序列
[ERROR] unknownEventTypesDoNotOverwriteEachOther <<< FAILURE!
Tests run: 5, Failures: 3            （第三条是辅助断言按 event_type 读，未修时该标签不存在）
```

## 3. 修复与活进程复核

`registerOutboxGauge` 加 `.tag("event_type", eventType)`，队列/优先级降为属性标签；
描述写明"队列口径请用 `sum by (queue_name, priority)` 聚合"。修后单测 5/5。

真进程（同一库、同一次刷新，种 10 条 PENDING 分属 4 个事件类型）：

```
GET /actuator/metrics/feige_v2_outbox_pending_count
  measurements = [{"statistic":"VALUE","value":10}]           ← 四条序列之和
  availableTags: event_type = w7.unk.a, refund.succeeded, payment.succeeded, w7.unk.b
                 queue_name = unknown, feige.v2.money.queue   priority = CRITICAL, unknown
按类型分别读：payment.succeeded=2  refund.succeeded=3  w7.unk.a=1  w7.unk.b=4
（未修时这里只有 2 条序列：一条 money/CRITICAL 报 2 或 3 中的一个、一条 unknown 报 1 或 4 中的一个，
  合计最多 6 条 ⇒ 4 个类型里 2 个、10 条积压里 4 条完全不可见）
同一进程里顺带复核第 (6)(7) 处：oldest_pending_seconds=284.0（种子行 240s + 等待，随真实年龄增长）、
日志 "探针失败" 次数 = 0
删掉全部种子行后：aggregate=0 且四条序列**各自**归零（payment=0 refund=0 unkA=0 unkB=0，oldest=0.0）
——这是 (7) 的归零逻辑第一次在"一个标签组里有多个类型"的形状上被验到。
Flyway 顺带把私有库从 V26 升到 V28（V27 errand pending refund ticket / V28 operation audit outcome）。
```

## 4. 契约同步（指标名不变，标签与查询口径变）

`EventBacklogGauges` 的类注释写着"指标名即契约，改动必须同步 OBSERVABILITY.md 与 v2-alerts.yml"。
本次动了标签，所以四处一起改，并且**不改就会让门禁变松**：

| 文件 | 改动 | 为什么必须一起 |
|---|---|---|
| `docs/architecture-v2/OBSERVABILITY.md` §3.1 | count 的 labels 补 `event_type`；顺带修 `oldest_pending_seconds` 那行——文档写着 labels 有 `queue_name`，代码里这条 Gauge 根本没有自定义标签 | 文档此前就在描述一个不存在的标签 |
| 同文件 §5 告警表 + `docker-v2/monitoring/rules/v2-alerts.yml` | `V2OutboxBacklogHigh` 改成 `sum by (queue_name, priority)(...) > 500` | 序列变细之后，裸选择器等于"某一类型的条数 > 500"，队列积压 600 摊成 6×100 就不告警了 |
| `docker-v2/monitoring/grafana/dashboards/v2-overview.json` 面板 1 | `max(...)` → `sum(...)` | 面板标题是"Outbox 积压（条）"，`max` 连修前都不对（只看最大的一条序列） |
| `docker-v2/README.md` 维护窗口第 1 步 | 停写门禁 `== 0` → `sum(...) == 0` | 蓝绿切换前"等排空"只看一条序列 = 可能带着另外 6 个类型的积压开写 |

YAML/JSON 都做了机器复核：`yaml@2.9.0` 解析通过、25 条告警齐、改后 expr 原样读出；
`v2-overview.json` `JSON.parse` 通过。

## 5. 边界与未做

- 没有跑 `promtool check rules`（本机无 prometheus 工具链），只做了 YAML 结构级校验；
  聚合表达式的语义正确性靠人工核对 + 活进程按标签逐个读数复算。
- 没有全量跑 feige-bootstrap 单测：本轮改动的指标名只在这一个类和它的测试里出现
  （`grep -rn feige_v2_outbox_pending_count --include=*.java server-v2/` 除该类外 0 命中），
  全仓此刻还躺着别人在飞的 java 文件。
- 指标名本身没动，因此不需要改 `docker-v2/monitoring/prometheus.yml`；
  抓取端如果配了 relabel 白名单需要另查（本机没有抓取配置里按标签过滤的写法）。
- 未种"同一类型跨两个版本"的情形：`kindOrNull` 只按 eventType 查 EventKind，
  与 `EventKind.resolve(type, version)` 的"必须唯一"口径不同——本轮没碰，属于 W5 的口径题。
