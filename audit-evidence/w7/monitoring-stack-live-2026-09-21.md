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
* Alertmanager 投递、nginx 闸门、备份脚本产物、MySQL 主从、quorum 队列参数：仍未真跑（同 §8 末列表）。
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
