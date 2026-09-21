# W7 第十轮证据：指标名 ↔ 发射点全量对账（2026-09-21，HEAD 基线 864e7125）

范围（消费面）：`docs/architecture-v2/OBSERVABILITY.md` 全文 + `docker-v2/monitoring/rules/v2-alerts.yml`
+ `docker-v2/monitoring/grafana/dashboards/v2-overview.json` + `k8s-v2/base/service-monitor.yaml`
的 `PrometheusRule` + `scripts/v2/lib/observe-gates.ps1` 的 6 条 Query。
发射面：`server-v2/**/src/main/**` 里碰 Micrometer 的类，加 `scripts/v2/backup-v2.sh`、
`scripts/v2/restore-drill.ps1` 的 Pushgateway payload。
量具：`scripts/v2/check-metric-emission.mjs`（常驻门禁）。

## 1 现读事实（`--dump` 可复现）

```
$ node scripts/v2/check-metric-emission.mjs --dump
消费面点名 42 个 · 发射面 12 个名字（575 个 src/main java 里有 3 个碰 Micrometer） · 基线登记 27 个已知缺口 · 现读缺口 27 个
— 已发射（12 个被消费面点名）：
  feige_v2_dead_letter / feige_v2_dlq_open_count / feige_v2_durable_job_state / feige_v2_inbox_duplicate
  feige_v2_inbox_payload_conflict / feige_v2_inbox_unprocessed / feige_v2_outbox_batch_healthy
  feige_v2_outbox_oldest_pending_seconds / feige_v2_outbox_pending_count / feige_v2_outbox_publish
  v2_backup_last_success_timestamp_seconds / v2_restore_drill_last_success_timestamp_seconds
通过：缺口与基线逐名一致（27 个）…；28 条告警规则逐条核过，引用缺口的都已标 # INERT
```

缺口的下游分布（同一次 `--dump` 的出处列）：

| 消费面 | 点到的空白指标名 | 规则条数 |
|---|---|---|
| `docker-v2/monitoring/rules/v2-alerts.yml` | 10 | 7（`V2LedgerImbalance`、`V2PaymentCallbackSignatureFailure`、`V2TenantMismatchRate`、`V2ContentVisibilityDeniedRate`、`V2CursorDecodeFailure`、`V2WsDeliveryLatencyHigh`、`V2WsOnlineDrop`） |
| `k8s-v2/base/service-monitor.yaml` | 5 | 3（`V2GateLedgerImbalance`、`V2GateTenantMismatch`、`V2GateCallbackSignature`） |
| Grafana 看板 | 8 | — |
| 发布门禁 `lib/observe-gates.ps1` | 6 个名字 | **6 条门禁里 4 条判据本身是空白指标** |

## 2 量具自己的三个洞（每个都有"摘掉必红"的自证）

| # | 洞 | 被测面上少吃了什么 | 修法 | 判别力自证 |
|---|---|---|---|---|
| 1 | R1 只认 JSON `"expr": "…"` 与块标量，不认单行 `expr: …` | 25 条告警里 18 条的单行表达式**从未进消费面** | 三种写法并成一个 `exprIdentifiers()`，配 3 条 fixture（单行 / 块标量 / 确有发射点不误报） | 摘掉该分支跑 `--self-test` → 红 2 项、退出码 1；恢复后 sha 与备份一致 |
| 2 | 块标量正则 `((?:[ \t]+.*\n)+)` 在 CRLF 上一处都不匹配（`read()` 未归一行尾） | 另外 7 条也没进；index 是 LF ⇒ **CI 绿、开发机红** | `read()` 里 `\r\n?→\n`，配 CRLF 版 fixture 两条 | 摘掉归一 → `--self-test` 红在"CRLF 块标量"样本（单行那条不受影响，说明两件事各自承重） |
| 3 | 扫描面没有 `k8s-v2/` | 4 条 `V2Gate*` 切换门禁整份不受对账约束，其中 3 条点在空白指标上 | R1 与 R6 各加该目录 | `--dump` 的出处列出现 `k8s 清单 base\service-monitor.yaml`；R6 立刻红在 3 条未标记的规则上 |

R6 落地后又跑了两条反向变异（各红一次，之后 sha 复位到 `febe546b…`）：

```
抹掉 V2CursorDecodeFailure 的 # INERT → R6 规则引用了无发射点的指标却没有 # INERT 标记：… · V2CursorDecodeFailure
给有发射点的 V2DeadLetterOpen 乱标 INERT → R6 标了 # INERT 但它引用的指标都已有发射点，请把标记删掉
新塞一条只点名空白指标的规则文件 → R4 清单外的新缺口：feige_v2_w7_bogus_never_emitted ← 监控 rules\w7-bogus-alerts.yml
```

R5 的口径也在本轮纠了一次：它原先把 §7 **整节**的反引号名都当"申报缺口"，于是 §7 散文里点到
三个已有发射点的名字（讨论"缺的是阈值不是发射点"）就被判红。改成只吃表格行（`| …`），
并加一条 fixture 钉住"散文叙述不算申报"。这条红本身是有用的：它说明表格与散文两种意图
必须分开，否则会逼着人把叙述改写成假缺口。

## 3 第一次执行侧证这份告警规则

```
$ docker run --rm -v .../monitoring/rules:/rules:ro --entrypoint promtool prom/prometheus:v2.54.0 check rules /rules/v2-alerts.yml
  SUCCESS: 24 rules found                                              # 退出码 0
$ # 修 duplicate 之前，同一条命令：
  FAILED: lint error 1 duplicate rule(s) found. Metric: V2InboxPayloadConflict …   # 退出码仍 0（！）
$ docker run --rm -v .../monitoring:/m:ro --entrypoint promtool prom/prometheus:v2.54.0 test rules /m/tests/v2-alerts-test.yml
  SUCCESS                                                              # 退出码 0
$ # 真进程装载后容器内自读 /api/v1/rules（组=7）
  修前：规则 25 · health≠ok 0 · 撞身份 [["V2InboxPayloadConflict|{severity=critical}",[feige-v2-event-bus, feige-v2-money]]]
  修后：规则 24 · health≠ok 0 · 撞身份 无
```

结论三条：① 重复规则**不会**让文件装载失败，后果是同一个 P0 被两条规则各点一次名（5m 那份是
第九轮我加 `feige-v2-event-bus` 组时带进来的），已合并；② `promtool check rules` 打印 `FAILED`
却退出 0 ⇒ 接 CI 必须断言输出里有 `SUCCESS`；③ 24 条规则 `health` 全 ok，是"0 命中"型结论，
配套肯定性断言是真 Prometheus 上 `max(up)=1` 读得出来。

新测试文件覆盖：24 条告警里的 8 条、11 个用例（4 个反向"不该响"）、8 个指标名
（`feige_v2_ledger_imbalance_total` 属空白清单，其余为已发射 + `rabbitmq_queue_messages_ready`）。
两条变异各红一次：阈值 `> 300`→`> 3000` 红在 `V2OutboxOldestAgeExceedsRPO`；
把 `sum(feige_v2_durable_job_state{state="RETRY"})` 的选择器摘掉，红在 `V2DurableJobStuck`
的正反两用例上（正向因为 `$value` 变成 100059 文案对不上，反向因为 99999 条 SUCCEEDED 历史量被误算成堆积）。

## 4 三态判据换外部数据源复验

lib 自带 8 条样本是我手写的 ⇒ 只能证明解析器读得懂我自己造的 JSON。这轮起一台真
`prom/prometheus:v2.54.0`（自采集让 `up` 有值），把 6 条门禁 Query + 2 条对照全部走真 HTTP：

| 用例 | HTTP | 判定 | 期望 |
|---|---|---|---|
| 6 条发布门禁（账本 / outbox 年龄 / TENANT_MISMATCH / 验签 / 死信 / 游标） | 200 | NODATA ×6 | NODATA |
| `max(up)`，Max=0 | 200 | FAIL value=1（"1 > 0"） | FAIL |
| `max(up)`，Max=5 | 200 | PASS value=1（"1 <= 5"） | PASS |

8/8 与期望一致。发布脚本据此默认关写退出（`-AllowMissingMetrics` 才降级放行），
窗口开始前还先跑一轮门禁自检、逐条打印三态。

## 5 其它门禁与清场

* `node scripts/v2/check-metric-emission.mjs --self-test` → 28 项全绿；`pnpm check:metric-emission` 已入 `package.json`。
* 主树全量门禁复跑：`check-metric-emission` / `check-sql-shape` / `check-v2-migrations` /
  `check-schema-catalog` / `check-contract-sync` / `check-baseline-table` / `check-test-anti-patterns` /
  `assert-v2-only` / `assert-surefire-ran` / `check-api-route-sync` / `check-api-types` /
  `check-migration-consistency` / `check-pii-masking` **全部退出码 0**。
* 两份 PowerShell 文件 `Language.Parser::ParseFile` 0 错、BOM + 纯 CRLF；`observe-gates.ps1 -SelfTest` 8/8。
* 本轮**没有改 Java**，故未重跑 mvn（改动面是 scripts/v2、docker-v2、k8s-v2、两份文档与 package.json）。
* 清场：`w7-prom-dup` / `w7-prom-fixed` 两台临时容器已 `docker rm -f`；临时规则副本留在
  `~/w7-smoke/`（仓外）；`tree-r10` 工作树在本节落库后移除。

## 6 登记未做（不当作已交付）

1. ~~这一步没进 `.github/workflows/ci-v2.yml`~~ 已在同一轮补上：`v2-purity` 增加四步（门禁 /
   `--self-test` / promtool `check rules` / promtool `test rules`）。补之前该文件正被别的会话改
   （工作树 2+/2−），不带 pathspec 的 commit 会把别人的活一起带走，所以先落门禁本体、等文件干净再接。
   新命令本地双向跑过：现行规则 → promtool 退出码 0 + 输出 `SUCCESS: 24 rules found` → `grep -q 'SUCCESS: '`
   通过；换成带 duplicate 的旧版 → **promtool 仍退出码 0**（这就是 fail-open 的原形）而 grep 退出码 1
   ⇒ CI 这一步会红。牙在 grep 那行，不在退出码上。
2. 27 个空白指标的发射点仍缺（owner 在 `KNOWN_UNEMITTED`）。R6 只保证没人把空规则当判据，不替代发射。
3. 待拍阈值口径三条：`feige_v2_inbox_unprocessed`（探针每 15s 整表聚合，近似值适合趋势、
   不适合当停写判据）、`feige_v2_outbox_publish_total`、`feige_v2_inbox_duplicate_total`。
4. Grafana 12 个面板仍无真出图验证（没有活数据源，且 27/42 的名字本就是空序列）。
5. k8s `V2Gate*` 与 docker-v2 告警同源两份（本轮实测四条阈值一致：0 / 300 / 2% / 1%），
   但 `OBSERVABILITY §4` 声明的"两处同步"契约还没有机器判据。
6. `promtool` 两条命令已接进 `v2-purity`（本文件第 1 条记了双向验证）。代价是**要拉镜像**：
   `prom/prometheus:v2.54.0` 本地实测解压后 368.2 MB（`docker image inspect` 的 `.Size`），
   CI 首跑要下载。若哪天这条变成噪音，撤下来时请留一句"撤的原因"，别静默摘。
