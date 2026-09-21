# OBSERVABILITY —— 肥哥校园 V2 可观测契约

适用范围：`server-v2` 后端、`docker-v2/` 与 `k8s-v2/` 运行环境、`scripts/v2/` 切换与演练脚本。
本文是**契约文档**：指标名、日志字段、告警阈值三处必须逐条对应，任何一侧改动都要同步另外两侧。

规则文件落点：

* `docker-v2/monitoring/rules/v2-alerts.yml`（compose 形态）
* `k8s-v2/base/service-monitor.yaml` 的 `PrometheusRule`（k8s 形态，与上面同源）
* `docker-v2/monitoring/grafana/dashboards/v2-overview.json`（切换窗口看板）

## 1. 三条链路

| 信号 | 载体 | 采集 | 用途 |
|---|---|---|---|
| Metrics | Micrometer → `/actuator/prometheus` | Prometheus（compose 用 DNS SD 抓多副本；k8s 用 ServiceMonitor） | 门禁与告警判定，切换窗口的唯一量化依据 |
| Logs | 结构化 JSON stdout → 容器日志驱动（json-file max-size=20m/max-file=5） | 按需接 Loki/CloudWatch | 事后取证，不用于实时判定 |
| Traces | OTel/Brave `traceId`，落 `*.trace_id` 列 | 采样 10%，资金链路 100% | 跨 MQ/回调/WS 的因果链还原 |

`traceId` 是**唯一**贯穿三者的键：HTTP 入口生成或采信 `X-Request-Id`（只信任 `TRUSTED_PROXY_PREFIXES` 内的上游），
写入 MDC，随 outbox 事件、账本分录、审计行持久化，日志与指标 exemplar 都带它。

## 2. 日志字段（JSON 必备键）

| 字段 | 来源 | 说明 |
|---|---|---|
| `ts` | ISO8601 UTC | 与 DB `DATETIME(6)` 同精度，便于按分录还原时间线 |
| `level` | logback | 生产默认 `info` |
| `traceId` | MDC | 与 `outbox_event.trace_id`、`money_ledger_entry.trace_id`、`operation_audit.trace_id` 对齐 |
| `spanId` | MDC | 可选 |
| `requestId` | `X-Request-Id` | 边缘 nginx 注入，nginx access log 同名 |
| `tenantId` | `ActiveTenant`（服务端签发） | **只记学校 public id**；禁止记学校名/明文校码 |
| `actorId` | 认证主体 | 必须是 `account` 的 public id / UUID；禁止手机号、手机号哈希、身份证 |
| `eventId` | `outbox_event.event_id` | 消费/重放/死信必须带 |
| `errorCode` | `ErrorCode.name()` | 如 `TENANT_MISMATCH`，与指标 label 同一取值域 |
| `pathPattern` | 路由模板 | 用模板（`/api/v2/contents/{id}`），禁止原始 query string |
| `latencyMs` | 拦截器 | 服务端耗时 |
| `outcome` | `ALLOW/DENY` | 访问策略判定结果（配合 `errorCode`） |

### 2.1 PII 禁止入日志（硬约束）

以下任何一项出现在日志字段、message、`toString()` 或异常堆栈里都算 P0 缺陷：

手机号（含 HMAC 索引）、身份证号、学号（含摘要）、学生证照片 key、真实姓名、
内容正文（`content.body_ciphertext` 解密结果、被策略拒绝的正文占位文本）、
私信正文、短信验证码、JWT/refresh token、微信 `openid`/`unionid`、支付渠道原始报文、
`credential` 摘要、精确地理位置、邮箱、银行卡/身份证图片直链。

补充规则：

1. **被拒绝的读取不得留下内容痕迹**：`CONTENT_VISIBILITY_DENIED` 只记 `contentId + outcome=DENY`，
   不得记标题、摘要或"命中了哪段正文"。`ContentDetailView` 已经有"正文被拒却携带评论"的抛错护栏，
   日志侧同样不允许"顺手打印对象"。
2. 第三方 SDK（微信支付、短信、AI）的原始响应必须过脱敏 appender 才能落盘；默认只记 `notification_id`、
   `out_trade_no`（本身是业务单号，不含 PII）和状态码。
3. `payment_callback_inbox.raw_ciphertext` 是加密事实，日志只记 `id` 与验签结论。
4. 采样日志（debug 级）在 production 恒关；staging 打开 debug 时仍受本节约束。

## 3. 指标清单（`feige_v2_*` 契约）

命名规则：Prometheus  exposition 名（Micrometer 注册名去掉点号后一致）。
Counter 以 `_total` 结尾，Gauge 用可读单位后缀。**禁止把 `tenantId`/`actorId` 作为 label**（基数不可控 + 越权画像风险）；
租户维度的观察一律走 SQL 对账（见 `scripts/v2/restore-drill.ps1` 第 5 步）。

### 3.1 事件与任务链路

| 指标 | 类型 | labels | 含义 |
|---|---|---|---|
| `feige_v2_outbox_pending_count` | Gauge | `queue_name`, `priority` | `outbox_event` 中 `PENDING/PUBLISHING` 数量（**outbox 积压**） |
| `feige_v2_outbox_oldest_pending_seconds` | Gauge | `queue_name` | 最老未投递事件的年龄；核心账务 RPO 的直接判据 |
| `feige_v2_outbox_publish_total` | Counter | `queue_name`, `outcome` | 发布尝试（`ok`/`error`） |
| `feige_v2_outbox_attempts` | Summary | `queue_name` | 投递重试次数分布，识别租约抢占失效 |
| `feige_v2_dead_letter_total` | Counter | `source_table`(OUTBOX/INBOX/MQ), `event_type` | **死信计数**（对应 `dead_letter_event`） |
| `feige_v2_dlq_open_count` | Gauge | `event_type` | `state=OPEN` 的死信数，必须人工归零 |
| `feige_v2_inbox_duplicate_total` | Counter | `consumer_group` | 命中 `inbox_event` 主键的重复投递（幂等生效证据） |
| `feige_v2_inbox_payload_conflict_total` | Counter | `consumer_group` | 同 `eventId` 不同 `payload_hash` —— 重放被篡改，P0 |
| `feige_v2_durable_job_state` | Gauge | `job_type`, `state` | `READY/RUNNING/RETRY/BLOCKED` 分布 |
| `feige_v2_durable_job_duration_seconds` | Histogram | `job_type` | 与 `job_run_history.duration_ms` 对齐 |

### 3.2 资金与账本

| 指标 | 类型 | labels | 含义 |
|---|---|---|---|
| `feige_v2_ledger_imbalance_total` | Counter | `kind`(IMBALANCE/CHAIN_BREAK/DUPLICATE_EVENT) | **账本不平计数**（分录链断裂、借贷不抵、重复入账） |
| `feige_v2_ledger_entry_total` | Counter | `source_type`, `direction` | 分录写入速率，与业务量交叉验证 |
| `feige_v2_ledger_balance_negative_total` | Counter | `kind` | 非冻结账户出现负余额 |
| `feige_v2_payment_callback_received_total` | Counter | `channel` | 回调接收量（含重复） |
| `feige_v2_payment_callback_signature_failure_total` | Counter | `channel`, `reason`(SIGNATURE/MERCHANT/AMOUNT/UNKNOWN_ORDER) | **回调验签失败** |
| `feige_v2_payment_callback_unresolved_count` | Gauge | `channel` | `payment_callback_inbox` 中未决回调条数 |
| `feige_v2_reconciliation_difference_total` | Counter | `kind` | 对账差异（渠道流水 vs 本地） |
| `feige_v2_compensation_case_open` | Gauge | `kind` | `compensation_case` 未关闭数 |

### 3.3 租户与访问策略

| 指标 | 类型 | labels | 含义 |
|---|---|---|---|
| `feige_v2_http_requests_total` | Counter | `route`, `method`, `status`, `errorCode` | 分母；`route` 用模板。**第 4 节三条比率告警里只有 `V2TenantMismatchRate` 除的是本指标**，另两条除各自的 `payment_callback_received_total` / `content_reads_total`（由门禁 C7 逐条判定，别按"命中率类告警"这个统称想当然） |
| `feige_v2_tenant_mismatch_total` | Counter | `domain`(content/commerce/identity/admin) | **TENANT_MISMATCH 命中率**的分子 |
| `feige_v2_content_visibility_denied_total` | Counter | `reason`(VISIBILITY/SCHOOL_ONLY/PRIVATE/VERIFIED/DELETED/COMMENT) | **CONTENT_VISIBILITY_DENIED 命中率**分子 |
| `feige_v2_content_reads_total` | Counter | `surface`(feed/detail/outlet/search) | 内容读分母 |
| `feige_v2_access_policy_cache_hit_total` | Counter | `outcome` | 策略快照命中，识别策略变更后未失效 |
| `feige_v2_cursor_decode_failure_total` | Counter | `surface` | **游标解码失败率**分子（分页契约漂移/跨租户游标/伪造游标） |
| `feige_v2_idempotent_replay_total` | Counter | `scope` | `IDEMPOTENT_REPLAY` 命中（幂等生效证据） |
| `feige_v2_write_frozen` | Gauge | — | 写闸门状态（0 开写 / 1 停写），切换窗口看板用 |

### 3.4 实时与外部依赖

| 指标 | 类型 | labels | 含义 |
|---|---|---|---|
| `feige_v2_ws_online_sessions` | Gauge | — | 全集群在线 WS 会话数（Redis 路由表聚合） |
| `feige_v2_ws_delivery_p99_seconds` | Gauge | `kind`(chat/reminder) | **WS 投递延迟** |
| `feige_v2_ws_relay_cross_instance_total` | Counter | `outcome` | 跨实例广播成功/失败 |
| `feige_v2_ws_delivery_dropped_total` | Counter | `reason` | 离线转通知中心/丢弃的计数，不允许静默 |
| `feige_v2_external_call_duration_seconds` | Histogram | `provider`(wechat/tianque/sms/oss/ai), `outcome` | 外部依赖 |
| `feige_v2_external_call_circuit_open` | Gauge | `provider` | 熔断状态（Resilience4j） |
| `feige_v2_ai_usage_charged_total` | Counter | `outcome`(CHARGED/REFUNDED) | AI 扣费与失败退款配对，识别只扣不退 |

### 3.5 运行时（框架自带，无需新增）

`jvm_memory_used_bytes{area="heap"}`、`jvm_gc_pause_seconds`、`http_server_requests_seconds`、
`hikaricp_connections_pending`、`rabbitmq_queue_messages_ready/unacked{queue=~"feige\\.v2\\..*"}`、
`container_memory_working_set_bytes`（cAdvisor）、`node_filesystem_avail_bytes{mountpoint="/backup"}`。

### 3.6 外源指标（脚本经 Pushgateway 注入，不走 Micrometer）

这三条是契约里**唯一不在 `feige_v2_*` 规约内**的名字：由脚本以 Prometheus 文本格式 POST 到
`${PUSH_GATEWAY_URL}/metrics/job/<job>/instance/<host>`，所以 `labels` 恒为 `job`/`instance`
（Pushgateway 侧加的，脚本没有别的 label）。出口分两种语言：备份那两条在
`scripts/v2/backup-v2.sh:203`（`printf` + `curl`），演练那条在 `scripts/v2/restore-drill.ps1:532`
（`-f` 格式化 + `Invoke-WebRequest`）。**改名字属对外语义变更，需拍板**，不由单侧改；
判据 C10（`check-metrics-contract.mjs`）盯"告警引用名 ⇄ 脚本发射名 ⇄ 本节登记"三者一致，
且发射方扫描按后缀声明在 `EMITTER_SHAPES` 里（新增语言的出口要先加形状，否则 C10 是瞎的）。

| 指标 | 类型 | labels | 含义 |
|---|---|---|---|
| `v2_backup_last_success_timestamp_seconds` | Gauge | `job`, `instance` | 最近一次备份成功的 Unix 秒。消费方是 `V2BackupAgeMetricMissing`（`absent(...)` `for: 30m`，采不到就是备份容器停摆或从未成功）与 `V2BackupStale`（`time()-max(...)>900` `for: 5m`；900 = `BACKUP_INTERVAL_SECONDS` 的默认值，见 `.env.example:83` 与 `backup-loop.sh:10`，**再叠加 `for: 5m` 才 fire**）两条告警 |
| `v2_backup_size_bytes` | Gauge | `job`, `instance` | 最近一次备份产物的字节数。**当前没有告警或看板读它**（留着做容量趋势）；要删就连同脚本的 printf 一起删，别只删一行 |
| `v2_restore_drill_last_success_timestamp_seconds` | Gauge | `job`, `instance` | 最近一次恢复演练 PASS 的 Unix 秒（`restore-drill.ps1` 只在 `-not $DryRun` 且 verdict=PASS 且配了 Pushgateway 时才推）。消费方只有 `V2RestoreDrillOverdue`（`> 3888000` = 45 天，`for: 6h`，warning）—— 它原先**没有 `absent()` 伴生**，于是"演练从没成功跑过"与"演练成功但推送没配"在看板上长得一样（都是不响）。C11 现在盯这条形状：时效类外源告警必须有同名的 `absent()` 伙伴 |

## 4. 告警阈值 ↔ RPO/RTO 对应关系

"是否关写入口"列 = 该告警触发 `scripts/v2/blue-green-deploy.ps1` 观察窗口的停写动作，
或值班按 `docs/operations` 的处置手册人工执行同一动作。
阈值与 `docker-v2/monitoring/rules/v2-alerts.yml` 一一对应；
`k8s-v2/base/service-monitor.yaml` 的 `PrometheusRule` 承载的是**切换门禁子集**，但**它今天不等于本表标「是」的那些**：
本表有 6 行标「是」（其中一行点名两条告警 ⇒ **7 条**），k8s 侧只有 **4 条** `V2Gate*`；缺的 3 条是
`V2InboxPayloadConflict`、`V2DeadLetterOpen`、`V2DlqNotEmpty`，逐条理由与「要不要补」的待定见
`docs/evidence/L8-exceptions-2026-09-21.md` X-11（补一条就是给生产加一个会关写入口的自动动作，需拍板，不由门禁擅自加）。
两边**刻意不同名**（`V2TenantMismatchRate` ↔ `V2GateTenantMismatch`），所以对齐只能按「指标集合 + 阈值」做；
新增门禁规则必须两处同步，否则 k8s 形态的门禁会静默缺判据 —— 这条对账由 `scripts/v2/check-metrics-contract.mjs` 的
**C8** 机器核对：新增「是」行而 k8s 没有同一条判据会报红；豁免条目失效（其实已覆盖 / 指向已改名或删除的告警 / 无理由）同样报红。

| 告警 | 判据 | severity | 是否关写入口 | 关联目标 | 为什么是这个数 |
|---|---|---|---|---|---|
| V2LedgerImbalance | `increase(feige_v2_ledger_imbalance_total[5m]) > 0` | critical | **是** | 核心账务 RPO 5min | 任何一笔不平都是资金事实异常，不允许带病继续写 |
| V2OutboxOldestAgeExceedsRPO | `feige_v2_outbox_oldest_pending_seconds > 300` | critical | 是（评估） | 核心账务 RPO 5min | 超过 5 分钟未投递 = 履约滞后已破 RPO 定义 |
| V2OutboxBacklogHigh | `feige_v2_outbox_pending_count > 500` for 5m | critical | 否（先扩容/查租约） | RTO 60min | 积压本身可恢复，但要在工作日内闭环 |
| V2DeadLetterOpen / V2DlqNotEmpty | 新增死信 or DLQ 非空 | critical | 资金类：是 | RPO 5min | 资金/交易事件不得丢；其余类可对账重建 |
| V2PaymentCallbackSignatureFailure | 验签失败率 > 1% for 3m | critical | **是** | 核心账务 RPO/RTO | 多为密钥轮换或商户号错配，继续接回调会产生错误事实 |
| V2TenantMismatchRate | 命中率 > 2% for 5m | critical | **是** | 隐私/租户 P0 | 越权读写的信号，宁可停写取证 |
| V2ContentVisibilityDeniedRate | 命中率 > 5% for 10m | warning | 否 | 隐私（观察） | 策略发布或缓存未失效的正常波动区间，超界需人工确认 |
| V2CursorDecodeFailure | > 1/s for 5m | warning | 否 | 可用性 | 前端强更/跨租户游标的早期信号 |
| V2WsDeliveryLatencyHigh | p99 > 2s for 10m | warning | 否 | 普通内容 RTO 120min | 私信延迟可降级为通知中心补投 |
| V2WsOnlineDrop | 10 分钟环比跌幅 > 60% | critical | 否 | 可用性 P0 链路 | 路由表/广播故障，需立刻查 Redis 与副本 |
| V2ReplicasNotReady / V2BackendReadinessFailing | 副本数低于期望 or 抓取失败 | critical | 否 | RTO 60min | 无状态多副本是 RTO 的前提 |
| V2BackupStale | 距上次成功备份 > 900s | critical | 否 | 核心账务 RPO 5min | 备份停摆 → RPO 只能靠 binlog，必须立刻处理 |
| V2BackupAgeMetricMissing | `absent(v2_backup_last_success_timestamp_seconds)` | critical | 否 | 同上 | 备份容器挂掉会静默失去 RPO 保障 |
| V2BackupVolumeAlmostFull | `/backup` 剩余 < 15% | critical | 否 | RPO 5min | 落不下盘等于没有备份 |
| V2RestoreDrillOverdue | 距上次演练 > 45 天 | warning | 否 | RTO 60/120min | RTO 只是承诺，没有演练证据即为不可信 |
| V2InboxPayloadConflict | > 0 | critical | 是 | 事实完整性 | 同 eventId 不同 payload = 重放被篡改 |
| V2JvmHeapHigh | 堆 > 90% for 10m | warning | 否 | RTO | GC 崩溃前兆 |

## 5. 切换窗口专用看板与判据

`v2-overview.json` 顶部四个面板就是切换门禁的读数：

1. `feige_v2_outbox_pending_count`（>100 黄、>500 红）
2. `feige_v2_outbox_oldest_pending_seconds`（>300 红）
3. `feige_v2_ledger_imbalance_total` 5 分钟增量（≥1 红）
4. `feige_v2_write_frozen`（1=已停写）

窗口内每 60s 记录一次四个读数到 `audit-evidence/cutover/<时间戳>/transcript.txt`，
与 `blue-green-deploy.ps1` 的自动采样形成互证（脚本采样 + 人工看板截图）。

## 6. 分层限流的可观测口径

| 层 | 位置 | 指标 | 超限返回 |
|---|---|---|---|
| 边缘 | nginx `limit_req_zone`（api 30r/s、admin 10r/s、login 5r/m、sms 1r/s、pay 20r/m、callback 50r/s） | **今天没有序列**：nginx 自己返回 429，不产 Prometheus，被它拒掉的请求也到不了应用计数器。原先这格写的 `feige_v2_http_requests_total{status="429",layer="edge"}` 在 Java 侧无法成立（`layer` 也不在第 3 节 label 清单里）→ 待拍板见 X-5 | 429 |
| 应用 | 令牌桶（Redis 主、`rate_limit_bucket` 表兜底），档位目录见 `RateLimitPolicy#defaults` | `feige_v2_rate_limit_rejected_total{scope}` | 429 + `70001 RATE_LIMITED` |
| 配额 | AI 额度、媒体配额 | `feige_v2_quota_exceeded_total{kind}` | 409 + `70002/70003` |

要求：**Redis 不可用时限流降级到持久桶而不是放开**。`rate_limit_bucket` 表就是为此存在，
所以 `hikaricp_connections_pending` 异常升高时要同时看 `feige_v2_rate_limit_rejected_total{scope="*"}` 是否暴涨。

**"边缘与应用一一对应"这句以前是错的，这里按实测写**（2026-09-21，`node scripts/v2/check-metrics-contract.mjs` 的 C9 打印）：
nginx 有 **6 个 zone**（按路径前缀），`RateLimitPolicy.defaults()` 有 **14 个档位**（按 scope），
两者**不是一一对应**，原话里那个计数（说两层"一致"的那个数字）与哪一边都不相等，已删；
下面按实测写。逐 zone 比速率后的结论：

| nginx zone | 边缘 | 可比档位 | 应用 | 谁先触发 |
|---|---|---|---|---|
| `v2_login_limit` | 5r/m | `login` | 5 次/分 | 两层同速 |
| `v2_sms_limit` | 1r/s | `sms` | 3 次/分 | 应用 |
| `v2_pay_limit` | 20r/m | `pay` | 10 次/分 | 应用 |
| `v2_cb_limit` | 50r/s | `callback` | 5 次/秒 | 应用 |
| `v2_admin_limit` | 10r/s | `admin-write`（应用层另拆 `admin-read`/`admin-export`） | 20 次/分 | 应用 |
| `v2_api_limit` | 30r/s | — 全站兜底，应用层由 `feed`/`search`/`publish` 等分担 | — | 不比 |

⇒ **实测没有任何一个 zone 比应用档位更紧**，也就是当前参数下这 6 个 zone 都不会先触发
（`burst=… nodelay` 只影响瞬时，不改变持续速率）。这一层今天的作用是"应用层挂掉时的粗筛"，
不是第二道独立限额；把某条限额"调到边缘层"目前不会生效。对照表本身由 C9 核对：
新增 zone 而没说明它与哪个档位可比 ⇒ 红；文档里的速率与 `nginx.conf` 不一致 ⇒ 红；
出现与实测（6 / 14）不符的"N 类"计数句 ⇒ 红。

## 7. 实现待补（逐名归属）

门禁 `scripts/v2/check-metrics-contract.mjs` 会把三样东西对齐：第 3 节的契约名、
`server-v2` 里的实际注册、`docker-v2/monitoring/rules/v2-alerts.yml` 里被引用的名字。
其中判据 C6 要求：**每个"被告警引用但尚未注册"的名字都必须出现在本节**——只报"还差 N 条"
这个数，第二天就没人知道差的是哪几条。

状态只有三种：`✅ 已注册` / `待补` （有现成打点位置） / `待实现` （**本仓当前没有可打的位置**，
得先有查询或先有机制本身）。第三类不是"忘了打点"，不要按"补一行代码"的规模排期。

### 7.1 事件与任务链路（3.1）

| 指标 | 模块 | 打点位置（现有类#方法:行） | 状态 |
|---|---|---|---|
| `feige_v2_outbox_pending_count` | feige-infrastructure | `OutboxRepositoryJooq#countByState:165` 出数、`OutboxDispatcher#dispatchDue:54` 发布 | 待补：现有 `countByState` 没有按 `queue_name` 分组，label 需要新 SQL |
| `feige_v2_outbox_oldest_pending_seconds` | feige-infrastructure | 最近的是 `OutboxRepositoryJooq#findForReplay:153`（已按 `CREATED_AT asc` 排序） | **待实现**：没有任何查询取最老未投递事件的年龄 |
| `feige_v2_outbox_publish_total` | feige-platform | `OutboxPublisher#publishBatch`：`transport.send(event.queueName(), ...)` 在 `:54`，失败 catch 在 `:55` | 待补：`queue_name` 只在 `:54` 这一行有意义，`publishBatch` 返回的 `Outcome`(`:98`) 只有 claimed/published/retried/dead/lost 五个总数，带不出队列维度 |
| `feige_v2_outbox_attempts` | feige-infrastructure | `outbox_event.attempts` 列存在（`V5__outbox_inbox_jobs.sql:24`），读写在 `OutboxRepositoryJooq:135`/`:190` | 待补 |
| `feige_v2_dead_letter_total` | feige-infrastructure | `JooqDeadLetterRepository#append:64`（`SOURCE_TABLE:38`、`EVENT_TYPE:40` 都是它的列） | 待补：一个点覆盖 OUTBOX/INBOX；MQ 侧目前由 Rabbit DLX 兜（`V2EventConsumerConfiguration:32`），**Java 里没有 MQ 死信 producer** |
| `feige_v2_dlq_open_count` | feige-infrastructure | `JooqDeadLetterRepository#findOpen:87` | **待实现**：该方法带 limit 且返回行，没有 `COUNT`、没有按 `event_type` 分组 |
| `feige_v2_inbox_duplicate_total` | feige-platform | `InboxConsumerTemplate:77-79`（`insertIfAbsent` 返回 false 就是主键重复投递） | 待补 |
| `feige_v2_inbox_payload_conflict_total` | feige-platform | `InboxEvent#assertSamePayload:82`（唯一调用点 `InboxConsumerTemplate:62`） | 待补：P0，"同 eventId 不同 payload" |
| `feige_v2_durable_job_state` | feige-platform | `DurableJobRunner#runBatch:65`（分支 `:81`/`:85`/`:89`/`:92`） | 待补 |
| `feige_v2_durable_job_duration_seconds` | feige-platform | 无 | **待实现**：没有任何地方计算单个任务的起止差（`:66` 与 `:81` 是两次独立 `time.now()`） |

### 7.2 资金与账本（3.2）

| 指标 | 模块 | 打点位置 | 状态 |
|---|---|---|---|
| `feige_v2_ledger_imbalance_total` | feige-money | `LedgerPosting#build`（`:75` 无腿、`:80` 币种、`:87` 借贷不等）；`DUPLICATE_EVENT` 在 `JooqLedgerRepository#replayOrDuplicate` | 待补：critical 且关写入口 |
| `feige_v2_ledger_entry_total` | feige-infrastructure | `JooqLedgerRepository#insertEntry:380`（`DIRECTION:386`、`SOURCE_TYPE:389` 给两个 label） | 待补 |
| `feige_v2_ledger_balance_negative_total` | feige-money | `LedgerPosting:106-107`（`next.isNegative()` → `LEDGER_INSUFFICIENT_BALANCE`）；另一处 `LedgerEntry:58-59` | 待补 |
| `feige_v2_payment_callback_received_total` | feige-web | `PaymentCallbackController#wechatPay:43` | 待补：这是唯一在验签**之前**记"收到量"的点，写别处就把重复回调丢了。消费方 V2PaymentCallbackSignatureFailure 的**分母** |
| `feige_v2_payment_callback_signature_failure_total` | feige-money | `PaymentApplicationService#handleCallbackInTx`（SIGNATURE `:310`、MERCHANT `:315`、CHANNEL `:320`、AMOUNT `:325`）；早退路径在 `PaymentCallbackApplicationService:65` | 待补：两处都要，否则分母与分子不来自同一条链。消费方 V2PaymentCallbackSignatureFailure 的**分子**（critical、关写入口）；该比率**两端都缺**，只补这一条它仍恒不响 |
| `feige_v2_payment_callback_unresolved_count` | feige-infrastructure | 未决谓词在 `JooqCallbackInboxRepository#decide:157`：`.and(PROCESS_STATE.eq(processState(PENDING)))` 在 `:168`，而 `PENDING` 落库就是字符串 `RECEIVED`（映射在 `:206`） | **待实现**：该仓储没有任何计数方法，"未决条数"目前问不出来 |
| `feige_v2_reconciliation_difference_total` | feige-money | `ReconciliationApplicationService:144-146`（对 `differences` 的循环） | 待补 |
| `feige_v2_compensation_case_open` | feige-infrastructure | `JooqCompensationCaseRepository#openIfAbsent:88`；读侧 `findOpenByTenant:151` | **待实现**：要的是全局未关闭数，现有读方法按租户且返回行 |

### 7.3 租户与访问策略（3.3）

| 指标 | 模块 | 打点位置 | 状态 |
|---|---|---|---|
| `feige_v2_http_requests_total` | feige-web | `V2MetricsFilter#doFilterInternal` | ✅ 已注册（`route` 取路径模板，`errorCode` 由四个错误产生点写进请求属性） |
| `feige_v2_tenant_mismatch_total` | 三域各一处 | content `AccessPolicyEngine:79`、commerce `TradeApplicationService:316`、identity `IdentityApplicationService:446` | 待补：没有单一漏斗。若改为在 `RestErrorHandler#onDomain:41` 统一打点，`domain` label 只能从 route 反推——两种取舍请先定口径。消费方 V2TenantMismatchRate 的**分子**（critical、关写入口）；其分母 `feige_v2_http_requests_total` 已注册，所以这条告警今天只差分子 |
| `feige_v2_content_visibility_denied_total` | feige-content | 单一漏斗 `ContentAccessPolicy#canRead:67`；`reason` 细节在 `:187` 与 `AccessPolicyEngine:76-84`/`:97`/`:103` | 待补。消费方 V2ContentVisibilityDeniedRate 的**分子** |
| `feige_v2_content_reads_total` | feige-content | `ContentOutletService#detail:85`、`#list:136`、`#search:162`；feed 在 `ContentApplicationService#feed:363`、`#profileFeed:357` | 待补：V2ContentVisibilityDeniedRate 的**分母**（该告警分子 `content_visibility_denied_total` 也还没注册，两端各一处） |
| `feige_v2_access_policy_cache_hit_total` | — | 无策略缓存可打 | **待实现**：本仓没有策略快照缓存。最近的 `JooqContentAccessPolicyRepository#findPolicy:49` 每次查库，`RedisContentCacheAdapter#get:55` 缓存的是内容投影不是策略 |
| `feige_v2_cursor_decode_failure_total` | feige-kernel → 调用方 | 抛点 `CursorCodec:53`（另有 `:57`/`:62`/`:68`/`:72`/`:78`/`:85`），但 `surface` 不在那里 | 待补：要打点必须在调用方 `ContentValues:118`、`MoneyValues:89` |
| `feige_v2_idempotent_replay_total` | feige-infrastructure | `JooqIdempotentCommandRepository#reserve`（replay 返回 `:128`/`:144`）；同形兄弟 `db/commerce/`、`db/content/`、`db/social/`、`JooqIdempotentRequestLog` | 待补：四个仓储都要，漏一个就是"幂等在工作但看不见" |
| `feige_v2_write_frozen` | feige-web | `V2WebConfiguration#writeFrozenGauge` 绑 `WriteGate#frozen()` | ✅ 已注册（切换窗口四块看板之一） |

### 7.4 实时与外部依赖（3.4）

| 指标 | 模块 | 打点位置 | 状态 |
|---|---|---|---|
| `feige_v2_ws_online_sessions` | feige-infrastructure | `InMemoryRealtimeDelivery#localSessionCount:182`（`sessions.size()`） | 待补但**语义不等于契约**：这是本实例计数，契约要的是"全集群（Redis 路由表聚合）"，而 `routes`/`sessions` 都是本进程的 `ConcurrentHashMap`（`:56-57`），跨实例聚合今天不存在 |
| `feige_v2_ws_delivery_p99_seconds` | — | 无 | **待实现**：没有"发送→接收"时延可取。该类里唯一的 `System.currentTimeMillis()` 在 `:254`，那是队列满时的等待上限，不是投递耗时 |
| `feige_v2_ws_relay_cross_instance_total` | — | 无 | **待实现**：跨实例现在根本不转发——`deliver` 在 `:86-88` 直接返回 `OFFLINE_QUEUED`，`ROUTED_REMOTE` 只作为预留语义写在类注释 `:30`。此刻打这个点只会恒记"未转发"，要先有 rabbit 转发轮 |
| `feige_v2_ws_delivery_dropped_total` | feige-infrastructure | `deliver` 的三条退队分支：`:83`（无有效会话）、`:92`（令牌指向本实例但会话已断）、`:98`（队列满/慢消费者） | 待补：契约要求"不允许静默"，今天只有 `reason` 文案带过，没有任何计数 |
| `feige_v2_external_call_duration_seconds` | feige-infrastructure | wechat：`WechatPayGateway` 两个 send 出口 `:577`/`:660`（重试循环 `:631`） | 待补：tianque/sms/oss/ai 目前都是 `Unconfigured*Adapter` 桩，桩上没有真实调用可计时 |
| `feige_v2_external_call_circuit_open` | feige-infrastructure | 无使用点 | **待实现**：`resilience4j-circuitbreaker` / `resilience4j-retry` 已在 `feige-infrastructure/pom.xml:80-86` 声明、版本由根 pom 管，但**全仓 Java 侧 0 处使用**；微信侧目前是 `WechatPayGateway#maxRetries` 手写的重试（`:141` 限定 ≤5）。所以缺的是"真的挂上熔断器"，不是"缺一个依赖" |
| `feige_v2_ai_usage_charged_total` | feige-platform | `AiApplicationService`：CHARGED `:110`、REFUNDED `:357`（在 `refund:337` 内） | 待补："只扣不退"唯一的可见方式 |

### 7.5 限流与配额（第 6 节引入的两个名字）

| 指标 | 模块 | 打点位置 | 状态 |
|---|---|---|---|
| `feige_v2_rate_limit_rejected_total` | feige-web | `V2RateLimitFilter#reject` | ✅ 已注册 |
| `feige_v2_quota_exceeded_total` | feige-platform / feige-commerce | 业务配额抛点 `MediaApplicationService:202`/`:207`、`TradeApplicationService:276` | 待补 |

> 另：第 6 节的边缘层那一行写的是 `feige_v2_http_requests_total{status="429",layer="edge"}`。
> nginx 的 `limit_req` 不产 Prometheus 序列，这一行在 Java 侧无法满足（`layer` 也不在第 3 节的
> label 列表里）。要么改告警去用 nginx exporter 的指标名，要么把这条从契约里改掉——**需要先定口径**，
> 本轮只登记不擅改。

### 7.6 其它

| 需要 | 位置 | 状态 |
|---|---|---|
| MDC 四字段（traceId/tenantId/actorId/eventId） | `application.yml` 的日志 pattern | ✅ 已在（VC-171 实测） |
| actuator 暴露 `health/liveness`、`health/readiness`、`prometheus` | `server-v2/feige-bootstrap` 配置 | ✅ 已在；`readiness` 分组显式含 `db,redis,rabbit` |
| Gauge 类指标需要一个周期发布者 | 三个 `@Scheduled` 全在 `feige-bootstrap/.../bootstrap/event/`：`OutboxDispatcher#dispatchDue:54`、`MoneyJobDispatcher#drainDueJobs:102`、`PlatformJobDispatcher#drainDueJobs:64`（全仓无 `@Cron`） | 待补：7.1/7.2/7.4 里所有 Gauge 都落在这三处之一，别各起一个 |

