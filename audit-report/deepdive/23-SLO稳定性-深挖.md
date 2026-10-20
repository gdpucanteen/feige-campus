# 深挖收口 K1：SLO/稳定性基线核对

- 基线：HEAD=`bf3f92fc`；方式：纯静态（`FEIGE-CAMPUS-V2-MASTER-EXECUTION-PLAN.md`、`docs/architecture-v2/OBSERVABILITY.md`、`docker-v2/monitoring/` 全套、`docs/operations/` 目录清点）。
- 约束遵守：未跑 mvn/pnpm、未操作 compose、未修改仓库文件。
- 证据分级：【已查证】= 文件:行可复现；【一方声称】= 静态推断；【未验证】= 无法确证。
- 新发现暂名「新发现K1-x」，最终编号由主集成统一分配。
- 与既有深挖的关系：OBSERVABILITY.md 自身已登记的缺口（22 个未发射指标、`equal: []` 抑制面、receivers 仅 webhook、死信重放入口缺失等）**不重复编号**，只在本表中引用；本报告编号聚焦「SLO 声明 ⇄ 告警面」这一此前未逐条对账的维度。

---

## 1. SLO 声明出处（全部【已查证】）

SLO 声明集中在 `docs/FEIGE-CAMPUS-V2-MASTER-EXECUTION-PLAN.md:1992-2002` §15「可观测性和 SLO」，共 7 条：

| # | 声明原文（行号） | 目标 |
|---|---|---|
| S1 | `:1996` | REST 读请求 P95 ≤ 500ms，写请求 P95 ≤ 800ms（不含第三方渠道等待） |
| S2 | `:1997` | 核心 API 可用性 ≥ 99.9% |
| S3 | `:1998` | 支付回调从接收到本地状态落库 P95 ≤ 5 秒 |
| S4 | `:1999` | Outbox 正常 backlog < 1000；死信必须有告警和负责人 |
| S5 | `:2000` | WebSocket 消息到达率 ≥ 99.9%，失败消息可从离线事实恢复 |
| S6 | `:2001` | 认证策略变更后，内容可见性缓存和索引在 60 秒内收敛 |
| S7 | `:2002` | 核心账务 RPO ≤ 5 分钟、RTO ≤ 60 分钟 |

配套灾备目标文档：`docs/architecture-v2/RPO-RTO.md`（存在，【已查证】Test-Path=True）。

**错误预算**：全仓 grep `错误预算|error budget|burn rate` 零命中（【已查证】docs 目录 73 条匹配中无一项命中错误预算类）——机制不存在。
**SLO 报表**：master plan 自己把「SLO 有公开报表」列为可靠性目标（`:2785`），但仓内无任何 SLO 报表/Grafana SLO 面板配置（v2-overview.json 仅 4 个切换窗口面板，【已查证】OBSERVABILITY §5:301-306）。

---

## 2. SLO 落地现状表（声明 ⇄ 指标 ⇄ 告警逐条对账）

规则文件实有 **36 条规则**（【已查证】`docker-v2/monitoring/rules/v2-alerts.yml` 十个 group：money 5 / tenant-and-access 6 / realtime 2 / mq-infra 3 / availability 3 / backup 5 / event-bus 4 / adapter 4 / content-operations 1 / commerce-anomalies 3）。

| SLO | 对应指标（发射状态） | 对应告警 | 落地状态 |
|---|---|---|---|
| S1 REST 读 P95≤500ms / 写 P95≤800ms | `http_server_requests_seconds`（框架自带，【已查证】OBSERVABILITY §3.5:135 登记为「框架自带无需新增」） | **无**——36 条规则里延迟类仅 `V2WsDeliveryLatencyHigh`（WS p99>2s）与 `V2AdapterLatencyHigh`（适配器平均>5s），零条基于 HTTP quantile | **仅声明**。指标面在（bucket 系列随 Micrometer 自动暴露），但无 p95 规则、无看板面板 |
| S2 核心 API 可用性 ≥99.9% | `feige_v2_http_requests_total{status}`（**已注册**，【已查证】OBSERVABILITY §9.3:594 `V2MetricsFilter#doFilterInternal`） | **无**——零条基于 5xx 错误率。可用性组只有 `V2BackendReadinessFailing`（`up{job}<1`，抓不到副本=整实例挂）与 `V2ReplicasNotReady`（k8s 副本数）；`V2TenantMismatchRate` 是越权命中率不是可用性 | **仅声明**。分子分母指标都在，却没有错误率规则——「副本活着但 5xx 潮」这一最常见故障形态无告警 |
| S3 支付回调 P95≤5s 落库 | **无指标**——回调链路无 latency histogram（§3.2 只有 received/signature_failure/unresolved 三个计数/读数，【已查证】OBSERVABILITY §3.2:89-91） | 无（仅有验签失败率 `V2PaymentCallbackSignatureFailure`，那是安全信号不是时延） | **未实现**：连可观测面都没有 |
| S4 Outbox backlog <1000、死信有告警和负责人 | `feige_v2_outbox_pending_count`（已注册，§9.1:565）；`feige_v2_dlq_open_count`（**待实现**，§9.1:571） | `V2OutboxBacklogHigh`（>500 for 5m）、`V2DeadLetterOpen`、`V2DlqNotEmpty`、`V2DeadLetterOpenBacklog`（`dlq_open_count` 未发射故永不触发，规则旁无 INERT 标注——对照 §7 R6 说"缺口规则必须挂 INERT"，`V2DeadLetterOpenBacklog` 引用 `dlq_open_count` 却在 `v2-alerts.yml:319-328` 无 INERT 注释，**这是 R6 自监的一处漏标，【一方声称】需门禁复核**） | **半落地**：backlog 判据有（但阈值 500 vs SLO 1000 两套数，见 K1-5）；「死信有负责人」未兑现——重放/放弃无管理端入口（OBSERVABILITY §4 注释自承台账 §29.16） |
| S5 WS 到达率 ≥99.9% | `feige_v2_ws_online_sessions`（**语义不达标**：本实例计数≠全集群聚合，OBSERVABILITY §9.4:607 自承）；`feige_v2_ws_delivery_p99_seconds`、`ws_delivery_dropped_total`（**待补/待实现**，§9.4:608-610） | `V2WsOnlineDrop`（环比跌 60%，依赖语义不达标的在线数）、`V2WsDeliveryLatencyHigh`（依赖待实现指标） | **仅声明**：到达率无法度量（dropped 计数待补），在线数指标语义与契约不符 |
| S6 策略变更 60s 收敛 | `feige_v2_access_policy_cache_hit_total`（**待实现**：本仓无策略快照缓存，§9.5:598 自承"每次查库"） | 无 | **未实现**：不只是缺打点，是机制本身不存在（策略每次读库=无缓存可收敛） |
| S7 RPO≤5min / RTO≤60min | `feige_v2_outbox_oldest_pending_seconds`（已注册，§9.1:566）；外源 `v2_backup_last_success_timestamp_seconds`、`v2_restore_drill_last_success_timestamp_seconds`（Pushgateway 注入） | `V2OutboxOldestAgeExceedsRPO`（>300s）、`V2BackupStale`（>1800s）、`V2BackupAgeMetricMissing`（absent）、`V2BackupVolumeAlmostFull`（<15%）、`V2RestoreDrillOverdue`（>45 天）+ absent 伴生 | **已落地（灾备维度最全）**：RPO 有判据；RTO 靠"45 天演练过期"间接证明 |

**小结**：7 条 SLO 中，S7 是唯一告警面完整的；S1/S2/S5 是"指标面有/无告警"；S3/S6 是"连机制都没有"；S4 半落地。

---

## 3. 告警分层与人手链路现状（【已查证】`docker-v2/monitoring/alertmanager.yml:1-38`）

- **分层**：仅 severity 两档。critical → `v2-critical` webhook（`alertbridge:8060/dingtalk/critical`）；warning → `v2-default` webhook（`/dingtalk/default`）。`group_by: [alertname, severity]`——无服务/团队维度路由。
- **节奏**：critical `group_wait 10s / repeat_interval 30m`；warning `group_interval 5m / repeat_interval 4h`。
- **抑制**：`V2BackendReadinessFailing` 活跃期间抑制全部 warning（`equal: []`，影响面已实测——OBSERVABILITY §8:541-547 自承，不重复编号）。
- **升级路径**：**无**。单 webhook 出口、无 ack/二次升级、无第二通道（邮件/短信）、无 on-call 轮值映射；critical 只是每 30 分钟重复推同一个钉钉群。
- **真 IM 投递未验收**：`prove-alert-delivery.mjs` 只证明仓内配置路由语义；manifest 恒为 `classification=BLOCKED_EXTERNAL_DEPENDENCY, production_proof=false`（【已查证】OBSERVABILITY:635-643）。

---

## 4. 缺失项清单（按优先级）

1. **HTTP 可用性错误率告警缺失**（S2）——最常见故障形态无探测。
2. **HTTP 延迟 SLO 告警缺失**（S1）——P95 500/800ms 无判据。
3. **错误预算/燃尽机制缺失**——99.9% 没有 burn-rate 口径，无法判断"这个月还剩多少预算"。
4. **升级路径缺失**——无 ack、无二次通道、无 on-call 映射。
5. **回调时延（S3）与策略收敛（S6）两条 SLO 无机制**——需先建指标面。
6. **`V2DeadLetterOpenBacklog` 引用未发射指标却无 INERT 标注**（R6 自监漏标）。
7. **真 IM 出口验收未做**——告警到人链最后一跳无证据。

---

## 5. 新发现清单（暂名 K1，聚焦 SLO 维度新缺口）

| 暂名 | 等级 | 证据 | 问题 | 建议 |
|---|---|---|---|---|
| 新发现K1-1 | **高** | 已查证：`v2-alerts.yml` 全文 36 条规则零条基于 HTTP 状态码错误率；S2 声明 `MASTER-EXECUTION-PLAN.md:1997`；指标已注册 `OBSERVABILITY §9.3:594` | 「副本存活但 5xx 潮」无任何告警；可用性 SLO 99.9% 无判据 | 补错误率规则（§6.1），发射点已就绪，只加规则即可 |
| 新发现K1-2 | 中高 | 已查证：`v2-alerts.yml` 延迟类仅 realtime 组 1 条 + adapter 组 1 条；S1 声明 `:1996` | REST P95 SLO 无告警，慢查询劣化（如任务 H 发现的 N+1 放大）只能靠用户投诉发现 | 补 http_server_requests_seconds quantile 规则（§6.2） |
| 新发现K1-3 | 中 | 已查证：全仓 grep `错误预算\|error budget` 零命中；`:2785` 自列为可靠性目标 | 无错误预算、无 burn-rate、无 SLO 报表；SLO 是"写在计划里的承诺"而非运营指标 | 按月 burn-rate 双窗口告警 + Grafana SLO 面板（§6.3） |
| 新发现K1-4 | 中 | 已查证：`alertmanager.yml:28-37` 仅两个 webhook receiver；`OBSERVABILITY:548` 自承"没有邮件/短信兜底" | 无升级路径：critical 无人响应时只是每 30 分钟重复推同一群 | 加第二接收器（ack 窗口 15-30min 后升级）；至少文档化 on-call 表 |
| 新发现K1-5 | 低 | 已查证：S4 声明 backlog<1000（`:1999`）vs `V2OutboxBacklogHigh` 阈值 >500（`v2-alerts.yml:33`）vs 看板 >500 红（OBSERVABILITY §5:303） | SLO 值与告警阈值两套口径无对账说明（告警比 SLO 严，方向可接受，但"告警=SLO 的多少%"无声明） | 在 OBSERVABILITY §5 注明"告警阈值 500 = SLO 1000 的半额预警线" |
| 新发现K1-6 | 中 | 已查证：S3 声明 `:1998`（回调 P95≤5s）、S6 声明 `:2001`（60s 收敛）；`OBSERVABILITY §3.2` 无回调时延指标、§9.5:598 无策略缓存 | 两条 SLO 既无指标也无告警，且 S6 缺的是机制本身（策略每次查库）而非打点 | S3 在回调处理链补 timer；S6 先补策略快照缓存再谈收敛 SLO |

---

## 6. 落地建议（具体到指标名与 PromQL）

> 以下三条规则**发射点均已就绪**（`feige_v2_http_requests_total{status}` 已注册、`http_server_requests_seconds` 框架自带），只需在 `v2-alerts.yml` 新增规则组并同步 OBSERVABILITY §4 处置表 + k8s `service-monitor.yaml`。

### 6.1 可用性错误率（对应 S2）

```yaml
- alert: V2Api5xxErrorRateHigh
  expr: |
    sum by (route) (rate(feige_v2_http_requests_total{status=~"5.."}[5m]))
      / clamp_min(sum by (route) (rate(feige_v2_http_requests_total[5m])), 0.05) > 0.02
  for: 5m
  labels: { severity: critical }
  # 阈值 2%/5min：99.9% 月预算=43.2min；5min 窗 2% 是 fast-burn 早期信号
```

### 6.2 REST P95 延迟（对应 S1）

```yaml
- alert: V2HttpLatencyP95Breach
  expr: |
    histogram_quantile(0.95,
      sum by (route, le) (rate(http_server_requests_seconds_bucket{uri!~"/actuator.*"}[5m]))) > 0.8
  for: 10m
  labels: { severity: warning }
  # 0.8s 取 S1 写 P95 800ms 上限；读路径劣化先落 warning 观察
```

### 6.3 错误预算快燃（对应错误预算机制）

```yaml
- alert: V2ErrorBudgetFastBurn
  expr: |
    sum(rate(feige_v2_http_requests_total{status=~"5.."}[1h]))
      / clamp_min(sum(rate(feige_v2_http_requests_total[1h])), 1) > 0.005
  for: 2h
  labels: { severity: critical }
  # 99.9% 目标 = 每月可错 0.1%；1h 窗 0.5% 持续 2h ≈ 24 倍 burn rate，即"预算将在数小时内烧穿"
```

### 6.4 其余补面

- `V2DeadLetterOpenBacklog` 规则旁补 `# INERT` 注释（对齐 R6），或先补 `dlq_open_count` 发射点（`JooqDeadLetterRepository#findOpen` 加 COUNT 分组查询，OBSERVABILITY §9.1:571 已登记待实现）。
- S3 回调时延：在 `PaymentCallbackApplicationService#handlePayNotification` 入口/出口挂 `Timer`（口径：验签成功后到落库，不含微信渠道等待——与 S1 同"不含第三方"口径）。
- S6：策略快照缓存落地后，补 `access_policy_cache_hit_total` 并加"缓存未收敛"判据。

---

## 7. 测量与验收方案（只读，等 compose 空闲）

```powershell
# ① 验证可用性指标面真实存在（不写负载，打健康端点即可）
curl.exe -s http://127.0.0.1:8082/actuator/prometheus | Select-String 'feige_v2_http_requests_total'

# ② 确认当前 5xx 基线速率（判据：加规则前先看现状，避免规则即常响）
docker exec feige-v2-prometheus promtool query instant 'sum by (status) (rate(feige_v2_http_requests_total[1h]))'

# ③ 核对 alertmanager 真实路由表
docker exec feige-v2-alertmanager amtool config routes
docker exec feige-v2-alertmanager amtool config receivers
```

判据：① 存在 `status=~"2../4../5.."` 全量 label 分布；② 5xx 1h 基线 < 0.1%（否则先治理再加告警）；③ receivers 只有 2 个 webhook——确认升级缺口为现状而非配置漂移。

---

## 8. 边界与未验证声明

- 「36 条规则零条基于 5xx 错误率」为逐行读 `v2-alerts.yml` 全文的【已查证】结论；OBSERVABILITY §4 表格与规则文件一致性由既有门禁 R11/R12 守护，本报告未重跑门禁。
- 22 个未发射指标的名单与 owner 归属以 `node scripts/v2/check-metric-emission.mjs --dump` 现读为准（OBSERVABILITY:409-411 注明 2026-10-18 现读 74/51/22），本报告未重跑脚本。
- `v2-overview.json` 看板面板清单未逐条打开 JSON 核对（OBSERVABILITY §5 登记 4 个切换窗口面板为【一方声称】引用）。
- 真 IM 投递链路状态以 `audit-evidence/alerts/<ts>/manifest.json` 为准（BLOCKED_EXTERNAL_DEPENDENCY），本报告未重跑 `prove-alert-delivery.mjs`。
- SLO 目标值（99.9% / P95 500-800ms）是否经业务方正式拍板【未验证】——本报告按"主执行计划声明"口径处理。
