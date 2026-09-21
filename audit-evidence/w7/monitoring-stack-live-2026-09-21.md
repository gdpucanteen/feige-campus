# W7 第十一轮证据：监控栈四份文件真装进真进程（2026-09-21，基线 HEAD 0fd53063）

本轮的问题不是"指标名字对不对"（第十轮已收口），而是**这四份文件装进真进程之后到底有没有东西**：
`docker-v2/monitoring/prometheus.yml`、`rules/v2-alerts.yml`、
`grafana/provisioning/{datasources,dashboards}/*.yml`、`grafana/dashboards/v2-overview.json`。
理由很直白：切换窗口值班看的就是这块屏，而这块屏**可以在所有健康检查全绿的情况下什么都没有**。

容器都是真的（`prom/prometheus:v2.54.0`、`grafana/grafana:11.3.0`，网络 `w7obs`），
挂载布局按 `docker-v2/docker-compose.yml` 里 prometheus / grafana 两个服务的 `volumes:` 抄，
因此"容器里看到的目录形状"与 compose 起栈时一致。清场见 §6。

## 1 现读事实

`promtool check config` 的两种形状（**同一份 prometheus.yml**，只改挂载位置）：

```
形状 B（按 compose 布局：rules 挂到 /etc/prometheus/rules）
  Checking /etc/prometheus/prometheus.yml
   SUCCESS: 1 rule files found
   SUCCESS: /etc/prometheus/prometheus.yml is valid prometheus config file syntax
  Checking /etc/prometheus/rules/v2-alerts.yml
    SUCCESS: 24 rules found                                     exit 0

形状 A（rules 挂到别处，于是 rule_files 的 glob /etc/prometheus/rules/*.yml 落空）
  Checking /prometheus/prometheus.yml
   SUCCESS: /prometheus/prometheus.yml is valid prometheus config file syntax
                                                              ← 没有 "rule files found" 这一行，exit 仍是 0
```

同一时刻两个活进程的自读：

| 容器 | 挂载 | `/api/v1/rules` | `/-/ready` |
|---|---|---|---|
| `w7-prom-live` :39099 | 形状 B | 组 7 · 规则 24 · 告警 24 · health≠ok 0 条 | Prometheus Server is Ready. |
| `w7-scrape` :39098 | 形状 A（glob 落空） | `{"status":"success","data":{"groups":[]}}` | **Prometheus Server is Ready.** |

⇒ **"整个告警面为空"不体现在任何健康信号上**。这条是 R8 与 CI 新断言的全部理由。

抓取目标侧（孤立网络，只有 prometheus 一个容器，所以 4 个目标必然解析不出来——这正好是"名字写错"的形状）：

```
activeTargets: 5   dropped: 0
  feige-v2-cadvisor    down  dial tcp: lookup cadvisor on 127.0.0.11:53: no such host
  feige-v2-node        unknown（首轮还没跑完）
  feige-v2-pushgateway down  同上，lookup pushgateway
  feige-v2-rabbitmq    down  同上，lookup rabbitmq
  prometheus           up
  feige-v2-backend     ← 一个 target 都没有，只在日志里留一行：
      could not resolve "backend": all servers responded with errors to at least one search domain
```

⇒ `dns_sd_configs` 的名字写错时，`/api/v1/targets` 上**连一个 down 目标都不出现**；
后端是整个业务指标面，这个 job 静默消失意味着看板与一半告警同时失去数据，而 targets 页看着"正常"。

Grafana 侧（真 API，带鉴权）：

```
GET /api/datasources/uid/feige-v2-prometheus → 200 {"id":1,"uid":"feige-v2-prometheus",...}
GET /api/datasources/uid/PDC5B3943CDE588B9   → 404 {"message":"Data source not found"}   ← 负对照
GET /api/dashboards/uid/feige-v2-cutover      → 200（provisioning/dashboards 确实装载了看板文件）
看板查询逐条 POST /api/ds/query               → 面板 9 个 / 查询 15 条：打不通 0 条、PromQL 解析失败 0 条
阳性对照（同一路径查 up）                      → status=200 · fields=2 · 值数组 10
```

"值数组 10" 这条是刻意加的阳性对照：`/api/ds/query` 在请求体缺 `intervalMs`/`maxDataPoints`/`range.raw`
时**返回 200 但帧是空的**，我上一轮就是把它读成了"看板坏了"。有对照才能区分"路径不通"和"我传得不对"。

## 2 真抓到的缺陷：数据源 uid 没钉住，看板 9 个面板全灭

`provisioning/datasources/datasource.yml` 只写了 `name: feige-v2-prometheus`，没有 `uid:`。
Grafana 文件供给的数据源在不写 uid 时**自己随机发一个号**（本容器实测发的是 `PDC5B3943CDE588B9`），
而看板 15 条查询全部写死 `"datasource":{"type":"prometheus","uid":"feige-v2-prometheus"}`
⇒ 每个面板都是 "Data source not found"，而 `/api/health` 一直是 Database OK。

修法：把 `uid:` 显式钉在 provisioning 里，并在文件里写清"改任何一侧都要同步"。
钉完之后 `GET /api/datasources/uid/feige-v2-prometheus` 从 404 变 200，15 条查询全部路由成功（§1 读数）。

## 3 门禁新增 R7 / R8（`scripts/v2/check-metric-emission.mjs`）

* **R7 数据源绑定**：看板每条查询引用的 uid ↔ provisioning 里**显式声明**的 uid。
  四类失败分开报，因为修法不同：`unnamed`（provisioning 漏 uid：改 provisioning，就是本轮这个缺陷）、
  `nameAsUid`（数据源有 uid 但看板拿 name 当 uid：改看板）、`unknown`（查无此名）、`unused`（声明了没人引用，防改名不同步）；
  另加 `broken`（看板 JSON 解析失败——解析不了就无从判定，必须红）。
  变量引用（uid 带美元符号）不判定但**逐条列出**，不静默跳过。
* **R8 监控接线**：`prometheus.yml` 的每个 `targets:` / `names:` 主机名与端口 ↔ compose 的服务名与该服务的
  `expose`/`ports`；`rule_files` 的 glob 目录 ↔ prometheus 服务的挂载目标，且源目录里要有**非空** `.yml`；
  Grafana provider 的 `options.path` ↔ grafana 服务的挂载目标，且源目录里要有非空 JSON；数据源 `url` 的主机端口同理。
  读不到目标、读不到 rule_files、compose 解析不出服务，一律进 `denominator` 判红——
  **"0 命中"不能长得像"干净"**。
* CI（`.github/workflows/ci-v2.yml`）加一步 `promtool check config`，按 compose 布局摆文件，
  断言 `SUCCESS: [1-9]… rule files found` 与 `SUCCESS: [1-9]… rules found` 两行都在。
  本地跑过正负对照：形状 B 两条判据都命中，形状 A 都不命中（⇒ 这一步自己会红）。
* 现读（HEAD 0fd53063）：`R8 接线：14 个 compose 服务 ↔ 7 条抓取/告警目标 · 1 条 rule_files glob 有挂载且有非空文件 · 1 个 provider path 挂上且有看板 · 1 个数据源 url 指向真服务`。
  **R8 在本仓是绿的**：接线没有现症，这条钉的是"以后改错时不会静默"。

## 4 量具自证

`--self-test` 现读全绿：**39 条 fixture**（R7 六条、R8 八条、R9 五条、R10 五条、R6 四条，其余是 R1–R5 的既有样本），
共 **83 行判定**，其中 **11 行是变异自证**（5 行"改发射名必出缺口"、1 行"删数据源 uid 行必翻红"、
4 行"摘面板 description 后红因随之改变"、1 行"改门禁 Max 必报不一致"——这几个数是从 self-test 输出里
`grep -c '✓ 变异'` 数出来的，不是手抄）。
R5 另有 5 条不进 fixture 表的形状判定（文档表格的四种错法 + 散文不算申报）。
（同一处数字在 R9 落地前是 29/57/5、R10 落地前是 34/72/10 —— 分母每次现跑现数。）

真实文件变异（改 → 跑门禁 → 还原 → 比 sha，同一进程内完成，窗口毫秒级）：

```
R7：删掉 uid 行            → exit 1，R7 报"只有 name 没有 uid"
R7：uid 改成别的值          → exit 1，R7 报 nameAsUid + unused 两条
R8：rabbitmq:15692→15699   → exit 1，R8 报 badPort（并把该服务真实端口 5672、15672、15692 打出来）
R8：rule_files 目录改 nowhere → exit 1，R8 报"规则一条都不会装载"
R8：cadvisor→cadvisor-old  → exit 1，R8 报"compose 里没有服务 cadvisor-old"
还原后 sha 前后一致：datasource.yml 0abe2b414f15b4bd、prometheus.yml a244d34b33c9d9a9
```

## 5 两个先假绿后假红的坑（都是当场撞的，不是推演）

1. **fixture 树是共享目录，上一轮的残留文件会顶掉本轮判据**。
   `docker-v2/monitoring/rules/` 里留着上一次实验写的 `empty.yml`（11 字节），
   于是"目录里没有非空规则文件 → 应报 ruleProblems"这条样本被它顶成 0（假绿）。
   修：`scratchRepo()` 先 `rmSync(base, {recursive,force})` 再建，断言用的树每次从零开始。
2. **compose 解析器被行内注释绊倒，报的是假红**。
   仓里真写着 `- "15692"   # prometheus 插件端点（见 enabled_plugins）`，
   第一版把端口比成 `15692"   # prometheus…` ⇒ rabbitmq 目标判成 badPort，门禁在接线正确时红。
   修：剥掉 `#` 之后的注释；并把这一行的**原样形状**（带引号 + 带注释 + 具名卷 + `ports:` 三种写法）
   抄进 fixture 的 compose 替身——fixture 比真文件"干净"时，解析器的坑只在真仓上现形，本轮就是这么撞上的。

另记一条环境坑（写进用户记忆）：Git-Bash 会把 `docker run` 参数里以 `/` 开头的路径
（`--config.file=/cfg/prometheus.yml`）转换成套前缀，实测变成 `C:/Program Files/Git/cfg/...`
并让容器直接退出。要 `MSYS_NO_PATHCONV=1` 或双斜杠。

## 6 登记未做（不当作已交付）

* **看板上有真实序列的图**：本轮只证明看板能装载、数据源能解析、15 条查询能路由；
  网络里没有 feige-v2 后端，面板上必然空图。要等 staging 起全栈（Task 15）。
* **RabbitMQ 的 15692 端点有没有真在听**：只核对到 `enabled_plugins` 含 `rabbitmq_prometheus`
  且 `rabbitmq.conf` 写着 `prometheus.tcp.port = 15692`（静态一致），没有起 broker 实测抓一次。
* `expose:` 在 compose 里是声明性的（同网络容器任何端口都可达），所以 R8 的端口判据是
  "两份文件互相对得上"，不是"网络上一定不通"。这点写进了注释，避免下一个人误读它的强度。
* Alertmanager 投递、nginx 闸门、备份脚本产物、MySQL 主从、quorum 队列参数：仍未真跑（同 §8 末列表）。**2026-09-21 后续更新：这五项里的"Alertmanager 投递"已由 §13 真跑并接成 CI 常驻判据；其余四项仍未真跑，别顺手当成都补上了。**
* 27 个空白指标的发射点：owner 见 `KNOWN_UNEMITTED`，本轮一个都没补（那是 Java 侧的活）。

清场：`w7-grafana`、`w7-prom-live`、`w7-scrape` 三个容器与网络 `w7obs` 在本轮收尾时删除；
两处被变异的真文件（`datasource.yml`、`prometheus.yml`）已按 sha 证明逐字节还原。

## 7 第二处实测缺陷：5 个面板引用空白指标，却没有一个面板说得出自己为什么没数据（R9）

R6 把"永不触发"钉在了告警规则旁边，但**看板是另一块屏**：面板引用空白指标时 UI 上只有 `No data`，
而 `No data` 与"这一刻刚好没数据/查询超时"长得一模一样。现读（HEAD 214e35f0）：

```
9 个面板 / 15 条查询里，7 个面板点名了指标，其中 5 个面板引用了 9 个空白指标，
带 description 的面板数 = 0        ← 值班在任何一块屏上都拿不到"这是结构性空白"这个事实
```

修法与读数：给这 5 个面板补 `description`（`INERT：<逐名点名>（owner：<基线里那位>）`），
门禁加 **R9**（逐名核对：缺一个名字就报一个，不是"面板级挂个牌子"；反向也钉——
指标补了发射点而说明还留着 = 红）。Grafana 的 provider `updateIntervalSeconds: 60` 真热加载了这份改动：
`GET /api/dashboards/uid/feige-v2-cutover` 从 `version=1`/0 带说明 变成 `version=2`/5 带说明。

R9 判别力（真实看板文件，改 → 跑 → 还原 → 比 sha）：

```
摘掉面板 3 的 description 整行            → exit 1，R9 报"引用 1 个空白指标却没有 INERT 说明（feige_v2_ledger_imbalance）"
从面板 5 的说明里去掉 cursor_decode 这个名字 → exit 1，R9 报"description 没点到 feige_v2_cursor_decode_failure"
反向：面板 3 换成已有发射点的指标、留着说明  → exit 1，R9 报"INERT 说明已不成立"
还原后 sha：c3ff06a535b2af69 → c3ff06a535b2af69
```

一处刻意的口径：报错里的名字是**归一后**的（`_total` 被剥），第一版变异脚本按 `..._total` 断言判成"没命中"，
实际门禁是对的、断言写错了 —— 断言要按量具真正输出的形状写，不是按输入形状。

## 8 一次自我伤害（记进记忆，也记在这里）

追加 R9 fixtures 时用 `node -e "..."`（双引号）做批量文本替换，脚本里的 `${n || '...'}` 被 **bash 先展开**，
替换串变成垃圾后把 `scripts/v2/check-metric-emission.mjs` 整篇覆盖成 95,547 字节的坏内容。
`node --check` 居然通过（坏内容里恰好没有语法错），当场用 `git checkout --` 从**几分钟前刚提交的**
R1–R8 版本恢复（829 行、语法 OK、门禁复跑绿），随后全部改用 Edit 工具逐段重做。

三条规矩：① 批量改文件不用 shell 内嵌脚本，写 `.cjs` 文件或直接用 Edit；
② 改动前先有一次提交垫底（本轮救命的就是 214e35f0）；③ `node --check` 不能证明内容正确，
只能证明语法正确——恢复判据要用行数与门禁复跑，不能只看 exit 0。

## 9 第四块屏：同一个数字在四个交付面上各写了一份（R10 + 一次性普查）

"阈值"这件事在这个仓里有四个落点：OBSERVABILITY §3 的表、`docker-v2` 告警规则、`k8s-v2` 的 PrometheusRule、
`scripts/v2/lib/observe-gates.ps1` 的发布门禁表，外加 Grafana 面板的颜色档。一次性普查（现读）：

| 指标 | docker 告警 | k8s 门禁 | PS1 发布门禁 Max | 面板颜色档 |
|---|---|---|---|---|
| `feige_v2_ledger_imbalance` | `>0 for=0m` | `>0 for=0m` | 0 | red:1 |
| `feige_v2_outbox_oldest_pending_seconds` | `>300 for=1m` | `>300 for=1m` | 300 | red:300 |
| `feige_v2_tenant_mismatch` | `>0.02 for=5m` | `>0.02 for=5m` | 0.02 | 无档位 |
| `feige_v2_payment_callback_signature_failure` | `>0.01 for=3m` | `>0.01 for=3m` | 0.01 | 无档位 |
| `feige_v2_dead_letter` | `>0 for=0m` | — | 0 | — |
| `feige_v2_cursor_decode_failure` | `>1 for=5m` | — | 1 | 无档位 |

⇒ **今天全一致**，且这类"一致"此前只存在于手抄里。门禁加 **R10**：PS1 每行显式写着 `Metric` 与 `Max`，
按指标名去 docker 与 k8s 两份规则里找引用同一指标的告警，比较式里的常数必须包含 `Max` 那个数。
两类配不上数的情况**只提示不判红**：某行没有任何告警引用它（可能是有意的），或引用它的规则是 `absent()`
这类没有比较常数的形状（比不出数，不能假装通过）。

判别力：`--self-test` 里 R10 五条样本（一致 / 不一致 / 无人引用 / absent 形状 / 表形状变了读不到行），
其中"一致"样本带变异自证（把 `Max` 改成 0.037 必翻红）。真实文件变异三次，全部 exit 1、还原后 sha 一致
（`1750e915d225c89b`）：

```
Max 300 → 30   → "门禁 Max=30，但告警侧用的数是 rules/v2-alerts.yml·V2OutboxOldestAgeExceedsRPO(>300)、
                  base/service-monitor.yaml·V2GateOutboxRpo(>300)"     ← 两个来源都点名，改哪个都说得清
Max 1 → 7     → "门禁 Max=7，但告警侧用的数是 rules/v2-alerts.yml·V2CursorDecodeFailure(>1)"
Metric 拼错    → "发布门禁表里一行 Metric/Max 都没读到（形状变了？判定无效）"   ← 分母为 0 不长得像干净
```

一处判据设计的坑（也是本轮当场撞的）：变异自证一开始对所有 R10 样本都跑，`uncovered` 与 `noGateRule`
两类样本"本来就比不出数"，改 Max 不会翻红 ⇒ 报成两条假失败。跑具要按"这一行确实配到了可比常数"来筛样本，
不是无脑全跑。

**k8s ↔ docker 两份规则之间没有做门禁**：它们规则名对不上（`V2GateOutboxRpo` vs `V2OutboxOldestAgeExceedsRPO`），
按名字配对只命中 1/4；按"共同指标"配对又会把"门禁阈值 ≠ 找人阈值"这种**正当差异**判成红。
所以这一对留在上表里做一次性核对（6 处共享指标全一致），不做常驻判据。

## 10 第五块屏：处置表里点的那条告警，规则里根本不存在（R11）

§9 管的是"数字是不是同一个数"。这一节管的是**告警名是不是同一个名字**——
`OBSERVABILITY.md` §4 那张表的表头自己写着"阈值与 `v2-alerts.yml` 一一对应"，而它是人抄的。

### 10.1 现读到的两处漂移（改动前，同一份门禁跑 HEAD 那份文档）

跑具：`C:/Users/Admin/w7-smoke/round12/read-r11-on-head-doc.cjs`（把 §4 所在的 OBSERVABILITY.md 临时换成
`git show HEAD:` 那份再跑门禁，用完逐字节还原：HEAD 版内容 sha256 前缀 `0ac81da34325acaf`，
还原后与工作树版 `4c05afdb717be608` 逐字节一致）。共享树这一轮在动（`d013509c` → `15a4e567` → `8ac7bde0`），
但这三个 HEAD 上那份 OBSERVABILITY 是**同一个 git blob**（`382b74c8`，逐个 `rev-parse <c>:<path>` 量过），
所以下面这份读数是"改动前"而不是"某一刻的中间态"。门禁（工作树版脚本 + HEAD 版文档）exit 1：

```
R11 处置表点了规则里不存在的告警名（值班照表找不到这条告警）：V2JvmHeapHigh
R11 提示：10 条告警在 §4 处置表里没有行（会响但没有"要不要关写入口"这一列可依）：
  V2QuorumQueueUnacked  V2QuorumPartitionOrDown  V2ProcessJvmHeapHigh  V2OutboxBatchUnhealthy
  V2DeadLetterOpenBacklog  V2DurableJobStuck  V2GateLedgerImbalance  V2GateOutboxRpo
  V2GateTenantMismatch  V2GateCallbackSignature
```

两条都不是"文档写漏了"这么轻：

1. **死名字 `V2JvmHeapHigh`**：规则里的真名是 `V2ProcessJvmHeapHigh`。半夜收到 IM 的人照 §4 去找处置动作，
   找到的是一行不存在的东西；反过来规则响的那条在表里查不到任何"要不要关写入口"。这类漂移**没有任何东西会报错**，
   因为规则文件是 Prometheus 读的、表是人读的，两边没有共享标识符。
2. **6 条会响的告警在处置表里一行都没有**（quorum unacked、quorum broker 采不到、outbox 批不健康、
   DLQ 积压 30 分钟、durable job 卡住、堆内存）。这 6 条的 `severity`/`for:` 现读为 **2 critical + 4 warning、
   `for:` 1m–30m**（逐条：unacked 5m/warning、partition 1m/critical、heap 10m/warning、
   outbox batch 5m/critical、DLQ backlog 30m/warning、durable job 15m/warning），
   也就是**切换窗口那几天真会响**的一批。

### 10.2 补的东西只到"能机械核对"那一格

`docs/architecture-v2/OBSERVABILITY.md` §4：改回真名，新增 5 行；每行的**判据 / `for` / severity 三列逐字取自
`docker-v2/monitoring/rules/v2-alerts.yml`**（不是重新写一遍数），"是否关写入口 / 关联目标 / 为什么是这个数"
三列一律写 **未定** 并在表下加注说明。自动发布门禁（`lib/observe-gates.ps1` 6 行）不含这 5 条，
人工要不要为它们停写是 owner 的处置口径——**没有替 owner 下结论**。

### 10.3 判别力（真实文件三次变异，跑具 `round12/mutate-r11-real.cjs`）

```
把 V2InboxPayloadConflict 改成 V2GhostRenamedByW7 → exit 1，红因点名这个鬼名字
把 §4 标题改成"## 四、"（整节消失）              → exit 1，"没有 §4 处置表这一节"（分母为 0 不长得像干净）
删掉本轮补的 V2DurableJobStuck 一行              → exit 0，提示名单从 4 条回到 5 条并点名该规则
还原后逐字节一致：`4c05afdb717be608 → 4c05afdb717be608`（三次变异跑完后回到同一个值；
文档补完 §7 那段 R11 说明之后又重跑了一遍，读数以重跑那次为准）
```

`--self-test` 现读 43 条 fixture（R11 四条：双向零差 / 表点鬼名字 / 规则没行 / 整节缺失），
其中"双向零差"与"规则没行"两条各带一次变异自证（把表里的告警名换成鬼名字必翻红）——
否则 R11 靠"两边各读一遍、返回值恒空"就能伪装成通过。

### 10.4 修完之后（工作树现读，最终态）

`## 68` 之后 W1 落了 `15a4e567`，本轮最终在 `15a4e567` 之上跑：消费面 42 个名字（与改动前一致，
补进去的 5 行没有引入新指标名）、缺口 27、28 条规则全过 INERT 核对；R11 变为 deadDoc 0、
undocumented 4（全部是 k8s 的 `V2Gate*` 门禁副本，共用 §4 已有行是正当形状，所以只提示不判红）。
§4 表现读 **22 行 / 24 个告警名**（两行在第一格并列了别名：`V2DeadLetterOpen, V2DlqNotEmpty`、
`V2ReplicasNotReady, V2BackendReadinessFailing`，四个名字都在规则里，所以不算漂移）。

### 10.5 顺带量到的下一块屏（登记，本轮没做）

现读规则元数据：28 条规则**全部**有 `severity` 与 `annotations.summary`（各 28），但
`annotations.description` 只有 **7** 条、`runbook` 只有 **1** 条（`v2-alerts.yml:16` 指向
`OBSERVABILITY.md#41-资金类`）。也就是说 27/28 条告警推给人一条 IM 之后，**没有任何机器可核对的指针指回处置表**——
本轮补的那 5 行因此只有"表→规则"这一半是钉住的。下一轮值得做的是 R12：
每条规则必须有 `runbook`，且锚点/小节里要点名这条告警（把 §4 与规则文件绑成双向可达）。
另：`census-runbook-coverage.cjs` 第一版用 `((?:[ \t]+[^\n]*\n)+)` 抓 YAML 块，
因为 `split('\n')` 把每块最后一行的换行吃掉，误报"10 条规则缺 summary"；
先用 `debug-summary.cjs` 现读到 24/24 都有 summary 才没去"修"一个不存在的缺陷（量具错 ≠ 被检物错）。

## 11 第六块屏：告警推给人一条 IM，却没有一条路走回处置表（R12）

§10 钉住了"表里的名字规则里要有"。这一节钉反向：**规则响的时候，人手上有没有一个走得通的落点**。

### 11.1 现读（改动前）：28 条规则里只有 1 条带指针，而那 1 条自己是死的

`census-alerting-metadata.cjs` / 直接 grep 两条读数：

| 元数据 | 有多少条规则带（分母 28 = docker 24 + k8s 4） |
|---|---|
| `labels.severity` | 28 |
| `annotations.summary` | 28 |
| `annotations.description` | 7 |
| `runbook`（放在 `labels` 里） | **1** |

那唯一的一条是 `docker-v2/monitoring/rules/v2-alerts.yml:16`：
`runbook: docs/architecture-v2/OBSERVABILITY.md#41-资金类`。
而 OBSERVABILITY 全文的标题只有 `## 1…7` 与 `### 2.1 / 3.1…3.5`——**从来没有 4.1 这个小节**
（§4 是一整张表）。所以"值班点告警看处置"这件事在全仓的实现程度 = 1/28，而那 1/28 点开会静默落在文档顶部
（锚点不存在时浏览器不报错，只是不动）。promtool 不查、Prometheus 不查、Alertmanager 也只是把注解原样搬过去。

### 11.2 新规则 R12：四档红因，每档修法不同

```
missing      → 规则没有 runbook / runbook_url
brokenPath   → 指针的路径在仓里不存在
brokenAnchor → 带 #锚点但解析不到（显式 <a id> 或标题 slug 两种都认）
notNamed     → 落点那一节的文本里没有逐字点名这条规则
```

`notNamed` 这一档是整条判据的意义所在：只看"路径存在 + 锚点存在"，那把所有规则都指到
`OBSERVABILITY.md#1-三条链路` 也能长年绿。落点必须点名这条告警，才逼出"每条规则在处置表里真有一行（或写明共用哪一行）"。

两处实现细节是本轮当场撞出来的：

1. **锚点不能靠标题 slug 猜**。CJK 标题里 `↔` `/` `.` 这类被删掉的标点会留下空档，GitHub 又不合并连续空格 ⇒
   同一个标题能得出 `4-告警阈值--rporto-…` 与 `4-告警阈值-rporto-…` 两种写法。所以：真文档用**显式 ASCII 锚点**
   `#v2-alert-runbook`，slug 匹配两侧都收一次 `-+`→`-`（不收就会把人从浏览器地址栏抄来的锚点判成死链——假红）。
   两种形状在 fixtures 里各有一条承重样本 + 一条变异。
2. **点名必须带边界**。`V2DeadLetterOpen` 是 `V2DeadLetterOpenBacklog` 的前缀，用 `includes()` 会让前者
   "共用"后者的那行——两条规则的处置可以完全不同。fixtures 里专门放了这一条（只点后者、期望前者报 notNamed），
   真实文件变异里也复跑同一形状（摘掉别名 `V2DlqNotEmpty` ⇒ 恰好 1 条红，`V2DeadLetterOpen` 不许顺带绿）。

### 11.3 补的东西

- `OBSERVABILITY.md` §4：表前一个 `<a id="v2-alert-runbook"></a>`；表后一段 **k8s 门禁副本 ↔ 共用哪一行** 的映射表
  （4 条：`V2GateLedgerImbalance→V2LedgerImbalance`、`V2GateOutboxRpo→V2OutboxOldestAgeExceedsRPO`、
  `V2GateTenantMismatch→V2TenantMismatchRate`、`V2GateCallbackSignature→V2PaymentCallbackSignatureFailure`）。
  这层映射以前只在 §29.19 的一次性核对里，没写在文档里——现在它写在锚点落点内，R11 才认它"第一格有名字"。
- 28 条规则统一加 `annotations.runbook_url: 'docs/architecture-v2/OBSERVABILITY.md#v2-alert-runbook'`
  （脚本 `add-runbook-url.cjs` 注入，不手抄；注入数与回读数都断言 28，上一版因 CRLF 注入 0 条被断言当场逮住）；
  并把那条历史的 `labels.runbook` 迁走（1 处删除）。
- `tests/v2-alerts-test.yml`：7 个 `exp_annotations` 块各补同一条指针。**promtool 的 `alert_rule_test`
  对 labels 与 annotations 做全等比较**（不是子集），所以"只改规则不改测试"= CI 那步 `test rules` 直接红。
  这是本轮最有代价的一条现场知识：下一次给规则加任何注解都会撞上同一件事。

### 11.4 判别力

`--self-test` 现读 **51 条 fixture / 111 行判定 / 16 行变异自证**（R12 新增 8 条 fixture：走得通、无指针、
路径不存在、锚点解析不到、落点没点名、slug 形状走得通、前缀陷阱、扫描面为空）。真实文件变异四次
（`round12/mutate-r12-real.cjs`，靶 = OBSERVABILITY 与 `v2-alerts.yml`）：

```
删掉 §4 的 <a id>            → exit 1，brokenAnchor 恰好 28 行（"没人引用锚点"这种假绿没有出现）
把一条指针指向 NO-SUCH-DOC   → exit 1，brokenPath 恰好 1 行并点名 V2LedgerImbalance
删掉一条指针                  → exit 1，missing 恰好 1 行，红因里带着文件与规则名
摘掉处置表里的别名 V2DlqNotEmpty → exit 1，notNamed 恰好 1 行（V2DeadLetterOpen 没有顺带被算作已点名）
还原后 sha：DOC=6b970193a3da3853 / RULES=a505e0feccdcab79，与运行前逐字节一致
```

其中后两次变异的第一版是**空转**的（`RB + '\n'` 在 CRLF 文件里匹配不到），跑具当场报"没改动任何字节"——
这一条按老规矩记着：变异必须证明自己动了字节。

另外一处期望值跟着改（不是迁就）：§10 那条"删掉一行只回落到提示"的 R11 变异，现在会让那条规则的
落点不再点名它 ⇒ 期望从 `exit 0 + 提示 5 条` 改成 `exit 1 + 提示 1 条 + R12 红`。两条判据从两个方向钉同一件事。

### 11.5 promtool 三面读数（改完之后，真容器）

```
check rules /m/rules/v2-alerts.yml          → SUCCESS: 24 rules found
test rules  /m/tests/v2-alerts-test.yml     → SUCCESS（7 个期望块补齐之后）
check config /etc/prometheus/prometheus.yml → SUCCESS: 1 rule files found / 24 rules found
```

k8s 那份 `service-monitor.yaml` 是 `PrometheusRule` CRD，promtool 直接吃报
`field apiVersion not found in type rulefmt.RuleGroups`（现读）。改动之前它属于"没有任何表达式级校验"的一面：
现查全仓只有 `check-metric-emission.mjs` 读它做对账（名字 / INERT / 指针三面），
`k8s-v2/base/kustomization.yaml` 只负责把它交给集群装载，两者都不解析表达式文本。

**本轮第二笔把这一面也接上了**：新增 `scripts/v2/extract-k8s-rules.mjs` 抬出 `spec.groups`
（抬完回读比对告警名集合，不一致就红且不出文件；`--self-test` 四种形状全过：正常抬升 / 没有 groups /
抬完 0 条 / `spec` 的兄弟键不许混进来），CI 步骤 `k8s 门禁那 4 条规则也要过 promtool` 用它 +
同一条 grep 判据（0 条不算通过）。正反两面都实测：

```
$ node scripts/v2/extract-k8s-rules.mjs --out …/v2-k8s-rules.yml
✓ 4 条告警抬进 …：V2GateLedgerImbalance V2GateOutboxRpo V2GateTenantMismatch V2GateCallbackSignature
$ docker run --rm -v …:/r:ro --entrypoint promtool prom/prometheus:v2.54.0 check rules /r/v2-k8s-rules.yml
  SUCCESS: 4 rules found                            → grep 'SUCCESS: [1-9][0-9]* rules found' 命中（exit 0）
# 负对照：把 V2GateLedgerImbalance 的 increase(…) 拆掉一个括号再喂
  FAILED: … rule 1, "V2GateLedgerImbalance": could not parse expression: 1:54: unclosed left parenthesis
                                                  → 同一条 grep 非零 ⇒ 这一步真会拦，不是摆设
```

### 11.6 登记未做（不当作已交付）

- `annotations.description` 仍只有 7/28（本轮统一了指针，没有替别人补文案——补 21 条"这条告警在说什么"
  是要 owner 口径的，写空话比不写更糟）。
- Alertmanager 侧 `runbook_url` 会不会真的渲染进 IM 卡片：**指针走到出口那一段已由 §13 真跑证掉**（替身 sink 收到了带 `runbook_url` 的 payload）；未证的只剩"真机器人那一跳"——本机仍没有部署 `alertbridge`，也没有真 token。
- `docker-compose.yml` 的 `expose` 是声明式的，R8 验不了运行时可达（同 §6）。
- 那 4 条 k8s 门禁与 docker 侧同判据规则的**形态等价**仍未做（§29.20 写清了什么不做成判据）；
  本轮新加的 promtool 步骤只保证"两边各自语法成立"。

## 12 第七块屏：告警路由那份文件，此前没有任何工具看过（R13 + amtool 接线）

§11 之后回头看 `docker-v2/monitoring/alertmanager.yml`：CI 那三步是 promtool（只吃规则文件），
门禁 R6/R8/R11/R12 分别管规则的 INERT、接线、处置表名字、规则指针——**这份路由文件本身一行都没被核过**。

### 12.1 现读（改动前）

| 面 | 读数 |
|---|---|
| `receivers:` 声明 | 2 个：`v2-default`、`v2-critical` |
| `receiver:` 引用 | 同一批 2 个（顶层默认 + critical 子路由 + warning 子路由）⇒ 无悬空、无孤儿 |
| 匹配器里的 `alertname` | 1 个：`V2BackendReadinessFailing`（在规则里，真的存在） |
| 匹配器里的 `severity` | 2 个值：`critical`、`warning`；规则面现读 20 critical / 8 warning ⇒ 两个值都用得上 |
| `webhook_configs.url` 主机 | `alertbridge` ×2 —— **不在 compose 的 14 个服务里** |

最后一行不是"配置写错"，是本仓声明过的形状（token 属出口通道、不进 Git）。但它的含义从来没被写进任何文档：
**按这份清单 `up -d` 起栈，告警不会落到任何人手上**。所以本轮把它变成两件事：
门禁每次跑都打印那条提示（不判红），以及 `OBSERVABILITY.md` 新增 §8「告警怎么到人手上（当前真实状态）」
——那一节还顺手记下另一处影响面比注释大的形状：抑制规则 `equal: []` ⇒ readiness 告警活跃期间
**所有** warning 都被抑制（含 `V2RestoreDrillOverdue`、`V2DeadLetterOpenBacklog` 这类与后端可达性无关的）。

### 12.2 新规则 R13：三档红 + 一档提示

```
danglingReceiver —— route/子路由引用了未声明的接收器（Alertmanager 会拒绝启动，但门禁要在无容器的本地也能红）
deadAlertName    —— 匹配器点了规则里不存在的告警名（这条路由/抑制永远不命中，且没有任何日志）
unknownSeverity  —— 匹配器用了规则里从未出现的 severity 值（整条子路由空转）
unknownHost      —— webhook 主机不在 compose 里 ⇒ 只打印（§12.1 那条声明形状）
```
分母恒打印：文件不存在 ⇒ 红；文件在但一条 `receivers:` 都没读到 ⇒ 红（"读不到"不许长得像"路由都合法"）。
两种故障分开（缺文件 vs 空文件），fixture 里各一条。

### 12.3 判别力

`--self-test` 现读 **58 条 fixture / 129 行判定 / 20 行变异自证**（R13 新增 7 条：全对得上 / 悬空接收器 /
死 alertname / 未知 severity / 主机未部署 / 文件不存在 / receivers 读不到）。
真实文件变异三次（`round12/mutate-r13-real.cjs`，靶 `alertmanager.yml`），每次既断言退出码也**数那一档的红行数**：

```
alertname 换成 V2BackendReadinessFailingRenamed → exit 1，deadAlertName 恰好 1 行且点名该鬼名字
severity 换成 "paged"                            → exit 1，unknownSeverity 恰好 1 行
receiver 换成 v2-nope                            → exit 1，danglingReceiver 恰好 1 行（顺带 orphan=1）
还原后 sha=e80c288e2dff08b4 逐字节一致
```
"文件不存在"那一档不做真文件重命名（共享树里瞬时删文件会让别人的提交撞空），只由 fixture 覆盖 —— 记下来，
免得以后有人以为这一档没验。

### 12.4 amtool 两面实测 + 一条镜像事实

CI 新增一步 `Alertmanager 路由配置装载不起来就别发布（amtool check-config）`。实测过程里先撞了一条环境事实：
**`prom/prometheus:v2.54.0` 镜像里没有 `amtool`**（`exec: "amtool": executable file not found in $PATH`），
要用 `prom/alertmanager:v0.27.0`（与 `docker-v2/docker-compose.yml` 里 alertmanager 服务的镜像同一个 tag）：

```
真配置        → Checking '/m/alertmanager.yml'  SUCCESS / Found: 1 inhibit rules, 2 receivers …   exit 0
4h → 4hours  → FAILED: unknown unit "hours" in duration "4hours"                                  exit 1
```
判据仍写成 `set -o pipefail` + grep 输出里的 SUCCESS：`| tee` 会把退出码换成 tee 的，
这与 promtool 那条"打印 FAILED 却退 0"是同一类假绿，只是原因不同。


## 13 第八块屏：投递面从"某人手工点一次"变成"可重跑 + 常驻判据"（`prove-alert-delivery.mjs`）

§8 起栈、§12 校路由结构之后，剩下的是 `OBSERVABILITY.md` §8 那句要求："切换窗口之前留一次真实投递证据"。
那句话的形状很危险：它把一次**人工点击 + 一张截图**当成证据，截图会过期、装配会变，而 amtool 只回答
"这份配置装载得起来"。本轮把它换成一个能重跑的脚本，并接成 CI 常驻判据。

### 13.1 先纠正两条本轮自己写下的旧话

- §11.6 写过"本机没有 Alertmanager"，§6 的未做清单里写着"Alertmanager 投递 … 仍未真跑"。**前一句不成立**：
  本机有 docker，`prom/alertmanager:v0.27.0` 已在 §12 那步被拉下来跑过 amtool，缺的从来不是工具，是"有人去起一次并断言收条"。后一句本轮已换成可重跑的实证（§13.3），而 §6 那一条作为**当时的读数保留**，只在原处加了指向，不改写那一轮的结论。
- 同一句里"投递面未证"这半条本轮已收口（见 §11.6 的改动）：指针能否走到出口=已证；真 IM 是否收到=仍未证。

### 13.2 脚本做什么

起两个自己的容器（`w7-alertmanager` / `w7-alertbridge`）在一张自己的网络（`w7-am-net`）上：替身是个只记账的
node http server，**容器别名就叫 `alertbridge`**——即 `alertmanager.yml` 里那两条 webhook 的主机名；alertmanager
用 `--config.file` 吃仓里那份原件，挂载目标逐字照 compose（`/etc/alertmanager/alertmanager.yml`）。
然后 POST 两条真标签告警（`V2LedgerImbalance`/critical、`V2RestoreDrillOverdue`/warning），轮询替身的收条，
11 条断言。只碰 `w7-*`，不碰共享的 `feige-v2-*` 栈；`finally` 清场并**断言残留为 0**。

### 13.3 读数（干净跑，未变异）

```
✓ /-/ready 通过（v0.27.0，compose 同一 tag）
✓ /api/v2/receivers = ["v2-critical","v2-default"]｜仓里声明的 = 同一集合
✓ 在跑的配置里确实带着那条抑制规则
✓ 替身桥接收到 2 次 webhook（耗时 31s）
✓ critical → /dingtalk/critical 1 次｜warning → /dingtalk/default 1 次
✓ payload.receiver = v2-critical
✓ R12 那条 runbook_url 跟着告警走到了出口：docs/architecture-v2/OBSERVABILITY.md#v2-alert-runbook
✓ 抑制之前那条 warning 的 state = active
✓ readiness 告警活跃后…state=suppressed（inhibitedBy 1 条）
✓ 同一条 critical 没被抑制（state=active）
✓ 清场：残留容器 0 个、网络 0 个                                        EXIT=0
```

两条本轮新量到的形状事实（都不是推断）：

1. **"在跑的就是仓里那份"不能按字节比**。`/api/v2/status.config.original` 是**补全默认值并脱敏**后的再序列化：
   原文 1045 字节 → 接口 1397 字节，且 `url:` 值显示成 `<secret>`。所以判据写成语义比（接收器集合全等 +
   抑制规则里的 `V2BackendReadinessFailing` 在位）。一开始按字节比，红得很像"配置不对"，其实量具错了。
2. **`equal: []` 抑制所有 warning** 这句此前是从配置文本推的，现在是实测：无关 warning 由 `active` →
   `suppressed` 且 `inhibitedBy` 非空，同一条 critical 不受影响（`target_matchers` 只圈 warning）。

### 13.4 判别力（三发变异，全部跑副本，原件逐字节未动）

脚本支持 `W7_AM_FILE` 指向配置副本，变异因此**不需要动工作树**（共享工作树里改配置文件会被别人一次 commit 带走）。
变异脚本自带"命中数 ≠ 期望就不写出"的守卫（本轮第一次写 M3 守卫时把条件写反了——删掉那行后上下两行变相邻，
"结构没变"的判据误报；改成数 `runbook_url: 'docs/` 出现 0 次且断言 `ann.runbook_url ===` 仍在，才是对的守卫）。

| 变异 | 期望 | 实测 |
|---|---|---|
| M2：`v2-critical` 的 webhook 主机 → `alertbridge-absent`（复刻 §8 登记的"桥接没部署"） | 投递/路径/receiver/runbook 四处红 | **4 处 ✗，exit 1**（等到 91s 超时；warning 通道仍 1 次，说明分流判据不是整体红瞎猜） |
| M3：发出去的告警不带 `runbook_url` | 只有那条穿线断言红 | **1 处 ✗，exit 1**，其余 10 处 ✓ |
| M4：`equal: []` → `equal: [alertname]`（§8 里"要不要收窄"的候选写法） | 只有抑制那处红 | **1 处 ✗（state=active, inhibitedBy 0），exit 1** ⇒ 顺带证明"收窄"真能让无关 warning 保住 |

### 13.5 为什么值得常驻 CI，以及一处为此做的改动

固定 `sleep(38s)` 在 CI 上是一次假红源（group_wait 30s 只留 8s 余量）。改成**轮询 2s/次、上限 90s、收满 2 条即走**，
并把耗时打进判据文本。改完两面重跑：未变异 31s 绿（比原来还快 7s），M2 烧满 91s 后同样四处红。
CI 里作为 `v2-purity` 末步，紧接 amtool 那步：amtool 管结构、这一步管行为；镜像与 amtool 同源（不额外拉大镜像），
成本约 35s。`node` 由该 job 的 `setup-node` 给到 22，全局 `fetch` 可用（脚本用它直投 Alertmanager API）。

### 13.6 登记未做（不当作已交付）

- 真 IM 那一跳：替身 sink 只记账，不带 token，也不渲染卡片。`runbook_url` 在钉钉/飞书卡片里到底长什么样，仍未证。
- `external_labels`：本脚本不经 Prometheus 直投 Alertmanager，真链路里 stack 那一格由 Prometheus 附，未覆盖。
- webhook 的重试/退避/限流行为未测（M2 只证明"送不到会判红"，没测 Alertmanager 侧的重试次数与 `group_interval` 语义）。
- 这一步依赖 docker，跑在 `runs-on: ubuntu-latest` 上；本机无法证明 GitHub runner 上 `-p 127.0.0.1:19093:9093`
  与 network alias 的行为一致（本地实测通过），首跑要盯一眼。
- §12 那条"webhook 主机不在 compose 里 ⇒ 只打印不判红"的口径未变：本脚本证明的是"按仓里这份配置，路由行为成立"，
  不是"出口真的部署了"。
## 14 第九块屏：切换窗口那四个数一共抄了四处，R14 钉住最后一处（看板阈值档 ↔ §5 ↔ 规则常数）

§29.20（本轮之前的第十二轮）当时是**人工**对了一次"告警 / 发布门禁 / 看板颜色档"三处阈值，
并把"三处必须同一个数"写成了口径；R10 后来把其中两处（规则常数 ↔ `observe-gates.ps1` 的 `Max`）做成了常驻判据。
**剩下两处一直没人钉**：`OBSERVABILITY.md` §5 那张"切换窗口读数单"（散文里写 `（>100 黄、>500 红）`），
和看板面板里的 `thresholds.steps`。也就是说同一个数在本仓其实抄了**四**处，最后一处今天对得上纯属巧合。

### 14.1 现读（改动前，四处逐个点名）

```
指标/面板                         规则常数   发布门禁 Max   §5 读数单        看板档位
feige_v2_outbox_pending_count      >500        —            >100 黄、>500 红   100(黄)/500(红)
feige_v2_outbox_oldest_pending…    >300        —            >300 红            300(红)
feige_v2_ledger_imbalance_total    >0          —            ≥1 红              1(红)
feige_v2_write_frozen              无规则      —            1=已停写           1(橙)
```

四处一致 ⇒ 本轮**没有缺陷可修**，R14 是把已经成立的关系钉住。顺带量到两件事：
① 阈值不在 `fieldConfig` 里而在 `panel.thresholds`——第一版探针按 `fieldConfig.defaults.thresholds` 找，
读出"九个面板全无档位"，差点把"面板没有颜色档"当成缺陷登记（假缺陷；见 §14.4 第三发）。
② §5 第四条是 `1=已停写` 而不是"1 红"，没有颜色字 ⇒ 判据必须同时吃"数字+黄/红/橙"和"数字=含义"两种形状。

### 14.2 R14 的形状

四档红一档提示：`missingPanel`（§5 点名的指标看板上没有带档位的面板）、`stepDrift`（面板档位集合与 §5
声明的集合不逐字相等，双向）、`undocumented`（面板配了档但 §5 没这条读数，含 §5 整节被删的情形）、
`redNotPaged`（§5 标"红"的那个数在**引用同一指标**的规则常数里找不到）；
`noRedRule` 只提示——`feige_v2_write_frozen` 是空白指标、本就无规则，发射面归 R4 管，这里判红就是越界。
整数计数器的 `> 0` 与看板"1 变红"是同一件事，所以允许"下一档"（`n+1`）这一种规范化，别的都不许。
分母（读到几条读数、几个带档位的面板）每次都打印，§5 只剩散文时 `items=0` 直接判红，
不让"读到 0 条"长得像"全都对上了"。

### 14.3 判别力

自证：8 条 R14 fixture / 2 类变异（面板改一档、§5 改一个数），全仓 `--self-test` 现读 66 fixture / 147 判定 / 22 条变异自证。
fixture 自己抓到一个假样本：我最初把 §5 形状写成 `（=1 已停写）`（数字在等号后），
与真文档的 `（1=已停写）` 不符 ⇒ 该样本读到 `items: 0`，被判成 `undocumented` 而不是预期的 `noRedRule`。
这是**fixture 把我的解析器证伪了一次**——修的是样本，同时补了一条专门吃"1=已停写"形状的样本，两个形状从此都有钉子。

### 14.4 真文件三发变异（靶 = `v2-overview.json` 与 `OBSERVABILITY.md`，按字节还原并比过 sha256）

| 变异 | 期望 | 实测 |
|---|---|---|
| M1 看板面板 #1 红档 `500 → 450`（§5 不动） | stepDrift 1 处 | `R14=1`，exit 1 ⇒ ✓ |
| M2 §5 第二条 `（>300 红）→（>360 红）` | 同时报"与面板不一致"和"红档≠规则常数" | `R14=2`，且报错里点名到 `V2OutboxOldestAgeExceedsRPO、V2GateOutboxRpo`（docker 与 k8s 两份规则都被找到）⇒ ✓ |
| M3 §5 第二条指标名换成鬼名字 | 同时报"看板没这格屏"与"面板档位没有出处" | `R14=2`，附带 `R4=1`（新缺口，属预期连带）⇒ ✓ |
| 还原后复跑 | exit 0 | ✓（sha 看板 `c3ff06a535b2af69` / 文档 `227bc9384829285f`） |

### 14.5 登记未做（不当作已交付）

- 只覆盖**带非 base 档位**的面板。九个面板里 5 个 timeseries 一档都没配（含引用了告警常数的 #5/#7/#8）——
  它们不判红，因为"看板要不要画参考线"是 owner 的呈现选择，不是口径漂移；谁要收窄成
  "引用了告警指标的面板必须有红档"，先定这条口径再加判据。
- ~~面板标题里也写着数（`最老未投递事件（秒，>300 破核心账务 RPO）`）⇒ 那是第五处抄本~~**——本文件 §14.6 已把它收进 R14**（2026-09-21 同日追加）。
- §5 的四个数与 `v2-overview.json` 的**面板顺序/组成**没有绑定（只按指标名配对）。
- k8s 那份 `V2Gate*` 的常数被 M2 顺带扫到过一次，但"看板 ↔ k8s 门禁"没有独立判据（R14 走的是共用规则扫描面）。
- 看板档位改动要不要在真 Grafana 里回读：本轮没动档位（只做了内存里的变异），所以没有新的一次热加载读数可记。


### 14.6 同日追加：第五份抄本（面板标题里的比较号）也收进 R14

§14.5 原本把"标题里写着 >300"列为仍未做。它其实正是这一条判据最该管的形状——**四份抄本改齐了、
标题没改**，值班读到的仍是那句旧话。所以当场补成 R14 的第五个判据 `titleDrift`：

- 只吃带比较号的（`>N` / `≥N`），`（5m 增量，必须为 0）` 这种没有号的不算声明阈值 ⇒ 真仓现读只有 1 格命中；
- 出处三选一：本面板自己的档位 ∪ §5 给同一指标的读数 ∪ 引用该指标的规则常数（含 `> n` 的下一档）；
- **按面板各自配对**：不是"这个数在仓里某处出现过"就算数（M5 专门钉这一点）。

真文件两发变异（靶 = `v2-overview.json` 单文件，唯一性先断言目标串只命中 1 次，写完断言字节真的变了，跑完按原字节还原并比 sha）：

```
M4 标题 300 → 320（档位/§5/规则都还是 300）  → R14=1，exit 1，报错点名三处来源各是什么值   ✓
M5 标题 300 → 500（500 是另一格面板的真实档位）→ 仍 R14=1（证明配对是按面板算的，不是全仓扫） ✓
还原后复跑                                    → exit 0，sha c3ff06a535b2af69 与原件一致        ✓
```

自证侧：新增 1 条 fixture（标题 >320 而档位/§5/规则都是 300 ⇒ 期望 `titleDrift: 1`），全仓 `--self-test`
现读 **67 fixture / 149 判定 / 22 条变异自证**，主判定 exit 0。

两处本轮自己的失误（都记下来，因为是同一类）：

1. **生成器里的嵌套转义把 fixture 写坏了**：用 .cjs 往门禁里插样本时，字符串里的 `
` 经两层求值变成真换行，
   插进去的样本被劈成 5 行、门禁 `node --check` 直接 SyntaxError。修法是**别嵌套字面量**——反斜杠用
   `String.fromCharCode(92)` 现取，且插入后立刻 `node --check`。这次靠语法检查兜住，没造成假绿。
2. **`String.replace(a, b, c)` 的第三个参数是空的**：我用它想"替换成两行文本"，结果 c 被丢弃，
   §5 那句话留在半个括号 `（本看板只有` 上就结束了——**字节层面确实"改了"，语义上被截断**。
   后果最坏的形态是它不会报错。现改成：跨行插入一律走数组 `splice`，并在每次编辑后回读**整段**人眼看一遍。

另外两处文档同步（三面都改了）：OBSERVABILITY §5 末尾把"调阈值时五处要一起改"逐一点名（规则 /
`observe-gates.ps1` 的 `Max` / §5 / 面板档位 / 面板标题），§7 的 R14 条目补第五份抄本；
`docker-v2/README.md` §9 与 `scripts/v2/README.md` 门禁行同步（变异类别八→九）。
## 15 第十块屏：R14 的分母来自文档遍历，而它自己没人钉（`unparsed`）

§14/§14.6 把五处抄本串起来之后，还剩一格**自指**的洞：R14 的读数条目是从 OBSERVABILITY §5 按行遍历来的，
判据是"读到几条就对几条"。这条链上没有任何东西保证"该读到的都读到了"。`items=0 判红`只挡住整节被删，
挡不住**多出一条读不进去的**——那种情况下分母静默少一，打印出来的"§5 的 4 条读数全部相等"看着仍然没错。

### 15.1 A/B 实测（同一份被改文档，两个版本的判据）

给 §5 第四条之后插入一条写成散文的编号读数：

```
5. `feige_v2_dlq_open_count` 十分钟里出现未归零的死信就要人工处理（现存条数超过 3 条必须归零）
```

| 跑的是哪个判据 | 读数 | exit |
|---|---|---|
| 已提交的第十七/十八轮（`7df11bcb`） | `R14 §5 的 4 条读数与看板 4 个带档位的面板逐档相等…` | **0（静默放过）** |
| 本轮加档之后 | `R14 §5 有一条编号读数我读不进去（分母会静默少一，判红不判跳过）：§5 有 5 条编号读数，这一条读不出任何档位数字：…` | **1** |

做法：`git worktree add --detach <7df11bcb>` 起一份**旧提交**的工作树，把改过的 §5 复制进去跑旧判据；
再在真仓跑新判据；两边吃的是同一份文档内容。跑完还原文档（sha 比过）、删工作树并 `prune`（残留 0）。

### 15.2 新判据的形状

`unparsed`（红）：§5 里以 `^数字.` 开头的编号条目，若这一行**有指标名**但读不出任何档位数字 ⇒ 红。
两件事被刻意分开：**顺带提到一个指标名**（散文里叙述某个 metric，不是编号条目）仍跳过；
**编号条目写成了读不进来的形状**必须红——它是一"条"读数，不是一句话。
通过行同步成 `${items}/${listItems}` 的比值形状（"4/4 条编号读数全部读进"），让分母自己出现在读数里。
自证：新增 1 条 fixture（编号 2 条、读进 1 条 ⇒ `unparsed: 1`，且期望值里其余六档全是 0，
也就是"这条只有新判据会红"是写死在样本里的）；另在 `--self-test` 内加两发变异——
标题里塞一个仓中哪都没出现的 4200（`titleDrift`）、给 §5 追加一条散文读数（`unparsed`），
所以现在 `--self-test` 自报 **11 类变异自证**（README 里此前写的"九类"与本仓实际做的并不一致，一并改准）。

### 15.3 本轮又踩的转义坑（第三次，同一个根）

写生成器时我又把 `\n` 放进单引号 JS 字符串里，结果它变成**真换行**写进目标文件，门禁当场 SyntaxError；
第二次是在字面量里放反引号 + 反斜杠，解析器直接抱怨 `missing ) after argument list`。
根因不新鲜：**多层求值下的字面量转义不可信**（`node --check` 只挡语法、不挡语义，第一次那发甚至语法都没过）。
本轮起的固定做法：生成源码时用 `String.fromCharCode(10)` / `(96)` 现取换行与反引号，
不在 .cjs 里写任何 `\n`、`` \` ``；改完立刻 `node --check`。这条已并入个人记忆里"量具要先证明能失败"那一组。

### 15.4 登记未做（不当作已交付）

- ~~`unparsed` 只认 `^数字.` 形状的编号条目；若有人把 §5 整节改成表格或无序列表（`- ` 开头），
  `listItems` 会掉到 0，而 `items>0` 时我没有"编号条目数为 0 却有读数"的红——**形状整体换掉**这一发仍未钉。~~
  **第二十轮已钉**（`unshaped`，见 §16）：这一发不是"以后再说"，本轮就按 §16 的 A/B 实测过一次，
  旧判据在整节换形状时确实 `exit 0`。
- 观测窗口那 4 格的**顺序/组成**没有与 §5 绑定（只按指标名配对），同 §14.5。
- `observe-gates.ps1` 的 `Max` 与 §5 之间仍无直接判据：今天靠"两边都等于规则常数"传递成立
  （`ledger` 那格是 `Max=0` 对 §5 的 `≥1`，正是靠 `> n` ≡ `n+1` 这一层规范化接上的）。
  本轮实测过：真要加这条直判，它只是 R10 的重复，除非出现"有门禁行、无告警规则"的指标——那格今天没有。

## 16 第十一块屏：分母只数编号行——§5 整节换形状时 R14 静默放过（新档 `unshaped`）

§15.4 第一条登记的就是这一发，本轮补上。做法沿用上一轮的纪律：**先 A/B 量到旧判据确实不响，再写判据**，
否则新档并进主判据之后没人能证明它有过牙。

靶面：committed HEAD `8c300d01`（第十七~十九轮的 R14 全在里面），副本
`~/w7-smoke/round20/ab-wt`（`git worktree add --detach`，跑完删）。
**四条读数的文字一个字都不改**，只换行首形状；每发都核 `git diff --numstat` 确认只动了 §5：

| 发 | §5 形状 | 旧判据（HEAD 的 gate） | 新判据（本轮） |
|---|---|---|---|
| A | 原样 `1.` `2.` `3.` `4.` | `4/4`、`exit 0` | `4/4`、`exit 0`（措辞多出"且都落在编号行上"） |
| B1 | 四行原位换成 `- ` 项目符号（diff 4 增 4 删） | **`4/0`、`exit 0`** | 4 条红、`R14=4`、`exit 1` |
| B2 | 整节换成表格行（diff 6 增 4 删，读数仍在第一格） | **`4/0`、`exit 0`** | 4 条红、`R14=4`、`exit 1` |
| B3 | 只把第 4 条换成 `- `（最可能真实发生的那种） | 未测（形状同 B1） | **1 条红**、`R14=1`、`exit 1`，消息写"现读 3 条编号行" |

B1/B2 那行输出值得留着看：`R14 §5 的 4/0 条编号读数全部读进`。分母已经数不到任何一条读数，
五种比较却全部通过（面板档位 ↔ §5 声明 ↔ 规则常数三方仍逐字相等），于是门禁不但绿，还打印出一句
自相矛盾的话。这是"分母来自文档遍历"的**第二种**失效方式：§15 那种是静默少一条，这种是整节换形状后
分母归零——后者更糟，因为它让**以后**所有加减读数都不再触发判据。

### 16.1 新档 `unshaped` 的形状

- 触发条件：一行既点到指标名、又带得出档位数字（也就是它**确实是一条读数**），但它不在
  `^[ \t]*[0-9]+[.)][ \t]` 这一形状的编号行上。判红，且**仍然计入 items**——形状问题不能把真漂移一起吞掉，
  所以 B1/B2 里那五项比较照旧全部跑完（这也是 `legacyBlind` 断言成立的前提）。
- 与 `unparsed` 的分工：`unparsed` 管"编号行里读不出数"，`unshaped` 管"读数不在编号行上"。
  两条钉的是同一个分母的两边，缺任一边另一边就是个洞。
- 消息措辞等循环结束才定：`listSeen` 遍历到一半时还不是最终值。一开始就拼消息的话，
  B3 那种"项目符号排在第一条编号行之前"会被误报成"整节换形状"。所以先攒 `unshapedSeen[]`，
  出消息时再按最终 `listSeen` 选"现读 N 条编号行"还是"整节换形状"——B1 与 B3 的输出差异就是这么来的。
- 修法直接写进消息（要么让它以 `1. ` 开头，要么把 §5 口径 + 本判据 + §7 说明一起改），
  因为这条守的是文档形状，不是审美。

### 16.2 判别力自证

- 夹具 +3 条（新 helper `SECTION5_SHAPE('ul'|'table', …)` 与 `SECTION5_HALF(…)`）：整节换 `-`、
  整节换表格、只有一条跑外面。三条都刻意做成**其余五种比较全绿**的形状——`expectR14` 里
  `missingPanel/stepDrift/undocumented/redNotPaged/titleDrift/unparsed` 六个键全 0 而 `unshaped: 1`。
  若新档是空转，这三条立刻红。
- 变异自证第 5 发（`r14Mutate` 块内）：把夹具那条编号读数改成 `- `，断言三件事：
  `unshaped > 0`、`listItems === 0`、**其余六档加起来 === 0**（`legacyBlind`）。
  第三件就是 A/B 的固化，它断言"旧判据在这发上必然不响"，输出里能看到 `分母掉到 0/1`。
- 计数（现读，不是回忆）：`--self-test` = **71 条 fixture**（按 FIXTURES 数组里 `^    { id: ` 数）/
  **160 行判定**（`^✓ ` 76 + `^  ✓` 84）/ **25 条变异自证行**，脚本自报 12 类变异。
  上一轮 68 / 153 / 24，差的 3 条夹具、7 行判定（3×2 + 1）、1 发变异正好对上。
- 键序陷阱：`expectR14` 是 `JSON.stringify` 全等比较，`got` 加了 `unshaped` 之后，10 条夹具必须
  **同时、同位**加这个键。写脚本按含 `expectR14:` 的行改，断言命中数 =10（9 条 `unparsed: 0` + 1 条 `unparsed: 1`）；
  第一次跑它按我记的"9 条"拒绝写盘——**真实条数是 10，我记错了**，守卫拦下了一次按错数改文件。

### 16.3 A/B 工具自己先错了两次（其中一次会把结论写成反的）

1. 第一版 `reshape-sec5.cjs` 遍历的是 §5 的**切片** `body` 而不是全文件，写回去的 OBSERVABILITY.md
   只剩 §5 一节。跑出来的读数是 `R4=16 R5=28 R11=1 R12=28`、`exit 1`。**如果当时收手，我会登记成
   "旧判据其实抓得到整节换形状（因为它红了）"——一个完全相反的错误结论**，而红的真正原因是我把别人的章节删了。
   发现方式很便宜：那串红里出现了 R5/R11/R12，而"§5 换形状"不可能碰到它们。
   修好后加了 `expectLines` 断言（bullet 必须等长、table 允许多两行表头），并让脚本先断言 §5 恰好 4 条编号读数才动手。
2. 表格模式把两行表头和四行数据放进同一个数组，按 `replacement[seen]` 逐行取时表头占了前两个位置、
   四行读数错位塞进表头。行数守卫（应为 371、实际 369）当场拦下，没写盘。

两次都是"变异工具自己坏了"，不是判据坏了；但如果没有那两道行数守卫，两次都会静默产出错误结论。
这已经是我连续第二轮在同一类坑上先输一次（上一轮是 `String.replace` 第三参），所以守卫全部写进脚本本身。

### 16.4 登记未做（不当作已交付）

- **两条读数并到一条编号行上，静默放过（实测）**：把 §5 第 3、4 条并成一条编号行
  （第 4 行删掉，两条文字一字未改）：

  ```text
  3. `feige_v2_ledger_imbalance_total` 5 分钟增量（≥1 红） `feige_v2_write_frozen`（1=已停写）
  ```

  读数 → `R14 §5 的 3/3 条编号读数全部读进`、`exit 0`。原因是 `items` 按**行**计数，
  并行的两条读数只算一条，分母与分子同时少一，于是仍然相等；而这两个面板档位都是 1，
  并集与每个面板各自相等，`stepDrift` 也不响。不加判据的理由：一行点名两个指标是**合法形状**
  （`sum(a) + sum(b)` 这类联合读数），任何"一行只许一个指标"的判据都会把它判红。
  换到第 1、2 条（档位 100/500 与 300 不同）就会被 `stepDrift` 抓到（实测 `R14=2`、`exit 1`）——
  也就是说这一发的漏网条件"恰好并的两条档位相同"，很窄但不是空集。
- §5 与判据**同时**换成另一种自洽形状（整节改成表格 + 把 `isListItem` 的正则改成认 `^\|`）→ 分母自洽，
  这一档不响。要防它得把"本节用什么形状"钉进文档本身，今天靠的是"两边同时改必须一起提交"这条纪律。
- 观测窗口 4 格的**顺序/组成**仍未与 §5 绑定（只按指标名配对），同 §14.5、§15.4。
- `observe-gates.ps1` 的 `Max` ↔ §5 之间仍无直接判据，理由同 §15.4（今天只是 R10 的重复）。
