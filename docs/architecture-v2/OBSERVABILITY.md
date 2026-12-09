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
| `feige_v2_outbox_pending_count` | Gauge | `event_type`, `queue_name`, `priority` | `outbox_event` 中**未投递**的数量（**outbox 积压**）；口径是`OutboxState.terminal()` 为 false 的全部状态，含会被 worker 重新抢占的 `FAILED`，不含 `PUBLISHED`/`DEAD`。序列按事件类型一条：队列/优先级是**多对一**的属性（28 个 EventKind 只落在 11 组上），把它们当身份会让同组其余类型的数字被 Micrometer 丢掉；队列口径请用 `sum by (queue_name, priority)(feige_v2_outbox_pending_count)` |
| `feige_v2_outbox_oldest_pending_seconds` | Gauge | —（无自定义标签，全表最老一条） | 最老未投递事件的年龄（"未投递"同上按非终态取）；核心账务 RPO 的直接判据。只数 PENDING/PUBLISHING 会让一条已经失败过一次、正在退避重投的事件不参与 RPO 判断 |
| `feige_v2_outbox_batch_healthy` | Gauge | — | 最近一批 Outbox 分发是否健康（1/0，`Outcome.healthy()` 即批内死信为 0）；告警见 v2-alerts `V2OutboxBatchUnhealthy` |
| `feige_v2_inbox_unprocessed` | Gauge | — | `inbox_event` 未收敛（RECEIVED/FAILED）条数 |
| `feige_v2_outbox_publish_total` | Counter | `queue_name`, `outcome` | 发布尝试（`ok`/`error`） |
| `feige_v2_outbox_attempts` | Summary | `queue_name` | 投递重试次数分布，识别租约抢占失效 |
| `feige_v2_dead_letter_total` | Counter | `source_table`(OUTBOX/INBOX/MQ), `event_type` | **死信计数**（对应 `dead_letter_event`） |
| `feige_v2_dlq_open_count` | Gauge | `event_type` | `state=OPEN` 的死信数，必须人工归零 —— 但**人工归零当前没有可调用入口**（重放/放弃只有领域服务与仓储，管理端属 Task 13），所以这条读数在入口就绪前会长期 >0，见台账 §29.16 |
| `feige_v2_inbox_duplicate_total` | Counter | `consumer_group` | 命中 `inbox_event` 主键的重复投递（幂等生效证据） |
| `feige_v2_inbox_payload_conflict_total` | Counter | `consumer_group` | 同 `eventId` 不同 `payload_hash` —— 重放被篡改，P0 |
| `feige_v2_durable_job_state` | Gauge | `job_type`, `state` | 未收敛状态分布；`SUCCEEDED` 是 400 天保留的历史不进读数（否则这条指标是"累计开过多少任务"），`FAILED`/`BLOCKED` 不会自愈必须可见。分组序列（`job_type`×`state`）由 `EventBacklogGauges` 每 15s 刷新；同 gauge 另有一条 `state="STALLED"` 的**跨类型停滞总值**（FAILED/BLOCKED + 持锁 worker 已死的到期 RUNNING，口径单一真源是 `DurableJobRepository#countStalled`，O-02 接线）——它不带 `job_type`，也**不得与分组序列求和相加**（FAILED/BLOCKED 会被数两遍），"到期 RUNNING"那部分只有它看得见。消费告警：`V2DurableJobStuck`（RETRY>50）、`V2DurableJobFailedOrBlocked`（FAILED\|BLOCKED>0，critical） |
| `feige_v2_durable_job_revive_total` | Counter | `job_type` | money 侧 durable_job FAILED 行被同键重排**复活**（attempts 归零、重试预算重发）的次数；仅真正复活（更新到行）时计数，0 行（并发下已被处理）不计。复活即外呼预算重置：渠道持续拒绝时同一业务键会以退避节奏无限重烧预算，此前这一事实只落库、无任何信号面（台账 O-02）。当前只做观测面、未绑定告警阈值；与 `V2DurableJobFailedOrBlocked` 联读可分辨"新失败"与"复活后再失败" |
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
| `feige_v2_account_anonymization_backlog` | Gauge | —（整表一个数） | 保留期已到但身份层个人标识**尚未匿名化**的注销账号数（CP-03：注销时对用户报出的"数据保留至 X"由 `AccountAnonymizationWorker` 兑现，本读数是该承诺的可证伪面——worker 停摆、跳过表堆积、扫描谓词写错，表现都是读数不降）。发射点 `AccountAnonymizationGauges`（`feige-bootstrap`，每 15s 由 `AccountAnonymizationBacklogRefresher` 拉一次 `AccountAnonymizationPort#dueBacklog`）。**整表跨租户**，租户维度走 SQL 对账；**含已记入 `ACCOUNT_ANONYMIZE_SKIP` 跳过表（durable_job BLOCKED 行）的账号**——跳过不是清完，「到期即匿名化」在 N>0 时都不成立（与 §3.3.1 `feige_v2_secondhand_comment_plaintext_backlog` 同一口径哲学）。启动后第一轮刷新前读 0，含义是"还没测过"而不是"没有积压"；探针异常保留上次快照并 ERROR（同 3.1/3.8 那组 Gauge 的纪律）。当前只做观测面、**未绑定告警阈值**（新增告警需 owner 拍板）；FAILED/BLOCKED 跳过行已由既有 `feige_v2_durable_job_state{state="BLOCKED"}` → `V2DurableJobFailedOrBlocked` 消费 |

### 3.3.1 二手闲置（交易准入/额度治理）

| 指标 | 类型 | labels | 含义 |
|---|---|---|---|
| `feige_v2_secondhand_listing_publish_total` | Counter | `outcome`(ok/not_certified/quota_exceeded) | 发布结果：认证阻断率（not_certified 占比）与额度拦截率（quota_exceeded 占比）的直接口径；执行文档 §5 观测项。告警 `V2SecondhandPublishBlockedRate`（拒绝占比 >50% 持续 15m，warning，不关写入口） |
| `feige_v2_secondhand_quota_guard_delist_total` | Counter | — | 到期超额处理（DELIST_OLDEST 策略）自动下架件数；>0 即策略已启用且发生回落处理，配合卖家通知（§8.8 不静默删除）。告警 `V2SecondhandQuotaGuardDelisted`（24h 内 >0，warning，不关写入口——下架本身已带卖家通知） |
| `feige_v2_secondhand_quota_guard_failure_total` | Counter | — | 到期超额处理**单租户一轮失败**计数（`SecondhandQuotaGuardWorker#enforceQuotaPolicies` 每个租户一轮 `try/catch`，抛异常即 +1 并继续下一个租户，不会整轮中断）。P3-15 之前这类异常只落日志、没有告警面，本指标就是为补上这个面而引入。告警 `V2SecondhandQuotaGuardFailing`（1h 内 >0，warning，不关写入口——失败是"这一轮没处理"，不是"数据已错"；但连续多轮 >0 意味着配额治理事实上停摆，需人工介入） |
| `feige_v2_secondhand_quota_guard_truncated_total` | Counter | — | 到期超额处理**单轮触及 200 卖家上限**计数（`RoundSummary#truncated()` 为真计一次，守卫节拍 3600s；超出的卖家本轮不处理）。此前该分支只有 log.info，而分支注释自己写着"必须显式暴露（避免静默漏处理造成长期饥饿）"——台账 O-04 同族条补的面。告警 `V2SecondhandQuotaGuardTruncated`（24h 内 >0，warning，不关写入口——偶发触顶下一轮继续收敛，同一租户反复触顶 = 扫描顺序固定导致的尾部长期饥饿，调大上限或分片扫描属容量决策需 owner 拍板） |
| `feige_v2_secondhand_comment_plaintext_backlog` | Gauge | —（整表一个数） | 仍有**明文正文**的历史评价行数（`comment_ciphertext IS NULL AND comment_text IS NOT NULL` 的 COUNT；V110 中间态收尾读数，台账 O-04）。**含已记入重加密跳过表的行**——跳过不是清完，「存量明文已清完」这个合规声称在 N>0 时都不成立。发射点 `SecondhandCommentPlaintextGauges`（`feige-bootstrap`，每 15s 由 `SecondhandCommentPlaintextRefresher` 拉一次评价仓储的整表 COUNT；整表跨租户，租户维度走 SQL 对账）。启动后第一轮刷新前读 0，含义是"还没测过"而不是"没有明文"；探针异常保留上次快照并 ERROR（同 3.1/3.8 那组 Gauge 的纪律）。回填侧配套：单行失败经 `markEncryptionFailed` 落 `durable_job` 一条 `job_type='SECONDHAND_COMMENT_ENCRYPT_SKIP'`、`state='BLOCKED'` 的跳过行（不新增迁移，BLOCKED 语义即"不得自动重试、必须人工介入"），扫描经 NOT EXISTS 不再取回该行——跳过行同时会出现在 `feige_v2_durable_job_state{state="BLOCKED"}` 并被 `V2DurableJobFailedOrBlocked` 消费。告警 `V2SecondhandCommentPlaintextRemaining`（>0 持续 6h，warning，不关写入口——回填默认节奏 ≈12k 行/h，>0 持续 6h 只剩"存量极大但健康"或"卡死/已跳过"两种解释，都要人确认进度） |
| `feige_v2_secondhand_profile_access_total` | Counter | — | 管理员查看二手 360° 档案次数（查看即审计的观测面，与 `secondhand_user_profile_access` 审计表同源不同档：本指标是速率视图，表是明细） |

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
| `feige_v2_adapter_calls_total` | Counter | `component`, `operation`, `outcome` | 外部能力适配器调用结果（`ok`/`fail`/`retry`/`circuit_open`）；直接注册为 Prometheus 名称，禁止再拼接 `_total` |
| `feige_v2_adapter_latency_seconds` | Timer | `component`, `operation` | 外部能力适配器调用耗时；Prometheus 同时暴露 `_count`、`_sum`（告警按平均耗时 `sum / count`） |
| `feige_v2_adapter_latency_seconds_count` | Timer | `component`, `operation` | `feige_v2_adapter_latency_seconds` 的 Timer 派生计数序列 |
| `feige_v2_adapter_latency_seconds_sum` | Timer | `component`, `operation` | `feige_v2_adapter_latency_seconds` 的 Timer 派生耗时总和序列 |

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

### 3.7 运营审核 SLA（人审超时）

| 指标 | 类型 | labels | 含义 |
|---|---|---|---|
| `feige_v2_content_review_overdue_count` | Gauge | —（整表一个数） | 进入人工审核队列已超过 SLA（送审 + `Content.REVIEW_SLA` = 4 小时，V69 的 `content.review_due_at`）仍未出结论的条数。发射点 `ContentReviewSlaGauges`（`feige-bootstrap`，每 15s 由 `ContentReviewSlaRefresher` 拉一次 `JooqContentReviewSlaProbe`）。**跨租户整表**：按第 3 节开头的命名规则，租户维度不进 label，要看某一校的数字走 SQL 对账。口径与 `JooqAdminReadGateway#queueOverview` 的 `overdueContentCount`（管理端概况卡片"已超时"）同源，两处共用 `ContentReviewSlaSql`，不会各说一个数。启动后第一轮刷新前读 0，含义是"还没测过"而不是"没有超时"；探针异常时保留上次快照并 ERROR（同 3.1 那组 Gauge 的纪律）。告警见第 4 节 `V2ContentReviewSlaBreached` |

### 3.8 交易与跑腿异常路径（P2-13）

本节补的是**跑腿侧的观测空白**：本节之前，跑腿专属告警 0 条、`OBSERVABILITY.md` 零跑腿指标、
发布观察窗口也无跑腿项，于是 P1-4 的超时任务永久失败、P1-5 的退款失败终结、
收货码被暴力尝试锁定三件事在生产里**全部只落日志**——而日志不是告警面。
发射点统一在 `CommerceAnomalyGauges`（`feige-bootstrap`，每 15s 由 `CommerceAnomalyRefresher`
拉一次 `JooqCommerceAnomalyProbe`），四条读数各自独立 try/catch：一条探针失败不影响其余三条；
拉取失败保留上次快照并 ERROR；分组型读数走 `GaugeSnapshot#apply` 以保证"本轮不再出现的组合归零"
（否则一条已清空的积压会永远停在最后一个非零读数上，2026-09-21 实测那次的形状）。
四条都是**整表口径**、不带租户谓词（第 3 节命名规则：`tenantId` 不进 label）。
启动后第一轮刷新前读 0，含义是"还没测过"而不是"没有异常"。

| 指标 | 类型 | labels | 含义 |
|---|---|---|---|
| `feige_v2_timeout_failure_backlog` | Gauge | `timeout_kind`, `aggregate_type`, `state` | `commerce_timeout_failure` 的条数，按 (超时类, 聚合类型, 状态) 分组——**P1-4 明确要求的死信读数**。`state` 取 `TimeoutFailureLedger.State`：`RETRY` 未达上限（仍按退避重试）、`DEAD_LETTER` 已转死信（仍按 6 小时低频重放，不是永久丢弃）。**跑腿退款/结算失败面** = `aggregate_type="errand_order"` 且 `timeout_kind="SETTLEMENT_SUBMIT"`（放款与退款共用同一条失败窗口，见 `ErrandOrderRepository#findAwaitingSettlementBefore`）。三个 label 都必须在身份里：同一类超时同时挂跑腿与二手两种聚合，把其中任一列当"分组属性"会让同组其余组合的数字被 Micrometer 丢掉（形状同 3.1 的 `feige_v2_outbox_pending_count` 那次实测）。**该 Gauge 是懒注册的**：第一个非空分组出现前不存在该序列（与 3.1 的按类型注册同款），所以"完全没有失败"与"探针没起来"在 Prometheus 侧都表现为无序列，值班判这两者要看同频刷新的 `feige_v2_timeout_failure_oldest_seconds` 与 ERROR 日志 |
| `feige_v2_timeout_failure_oldest_seconds` | Gauge | —（整表最老一条） | 失败账里最早一条 `first_failed_at` 距今的秒数。**刻意用 `first_failed_at` 而不是最近一次失败时刻**：它回答"这个单据已经坏了多久"；只看最近失败时刻的话，一张每轮都在失败的表和一个刚刚开始失败的单据读数一样新。时钟回拨/副本漂移可能算出负数，实现里夹到 0（"最老失败 -3 秒"没有可读含义）。空表读 0 |
| `feige_v2_errand_disputed_orders` | Gauge | — | 未裁决的跑腿异议订单条数（`ErrandOrderState` 的 `DISPUTED` + `POST_COMPLETION_DISPUTE`，值向枚举本身要）。这两态**自动完结被阻断**：用户已付款、骑手可能已交付，唯一出口是人工裁决——所以它同时是 P0-2/P1-12「僵尸订单」家族的可见面（那些发现描述的正是"订单卡在阻断态且没有任何告警"）。告警见第 4 节 `V2ErrandOrdersDisputed` |
| `feige_v2_errand_receipt_locked_orders` | Gauge | — | 收货码处于锁定窗口内（`errand_receipt_code.locked_until` 非空且晚于当前时刻）的订单条数。这是**安全信号**而非容量信号：连续命中意味着有人在暴力猜测 4 位收货码（V37 的 `attempts`/`max_attempts`/`locked_until` 三列就是这条读数的来源）。告警见第 4 节 `V2ErrandReceiptCodeLocked` |

### 3.9 关键业务操作结果（写路径成功率）

本节补的是**关键写操作的成功/失败结果计数**：此前这些操作只落审计/日志，没有"成功率"这个一等观测面。
发射点统一在各自应用服务的成功/失败路径上（经 `feige-kernel` 的 `V2Metrics` 端口，Micrometer 实现在
`feige-bootstrap/.../MicrometerV2Metrics`）。每条都是单 Counter 用 `result`（及 `method`/`channel`）标签区分结果，
**不拆成多个指标名**。按第 3 节开头的命名规则，`tenantId`/`actorId` 不进 label。
当前这些指标只做观测面，**尚未绑定告警阈值**（新增告警需 owner 拍板）；先把成功率事实采到，再定阈值。

| 指标 | 类型 | labels | 含义 |
|---|---|---|---|
| `feige_v2_content_publish_total` | Counter | `result`(success/failure), `anonymous`(true/false) | 发帖尝试结果。发射点 `ContentApplicationService#publishInTx`：正常落库=success，事务内任何校验/持久化异常=failure；幂等重放早退不计新成功。`anonymous` 维度（V138）观测匿名发帖占比；匿名占比看板 PromQL：`sum(rate(feige_v2_content_publish_total{anonymous="true"}[1h])) / sum(rate(feige_v2_content_publish_total[1h]))` |
| `feige_v2_errand_order_create_total` | Counter | `result`(success/failure) | 跑腿下单结果。发射点 `ErrandApplicationService#placeOrder`：事务提交=success，校验/幂等/持久化异常=failure |
| `feige_v2_errand_source_order_total` | Counter | `source_kind`(NONE/SECONDHAND_ORDER) | **来源渗透率**：跑腿单**成功创建**时按来源类型计数（V155）。发射点 `ErrandLifecycleService#placeOrder` 成功分支，紧接 `errand_order_create` 之后。`NONE`（直接发单）**必须一起发**——它是分母：渗透率 = `sum(rate(...{source_kind="SECONDHAND_ORDER"}[1h])) / sum(rate(...[1h]))`。只发二手侧就只能看到"二手叫了多少单"，看不到"占全部单多少"。失败的下单不计（校验/去重/幂等失败时还没有单）。未绑定告警阈值；已进 2-overview.json 面板「跑腿来源」（渗透率那格给了 0–1 的 percentunit 上下限） |
| `feige_v2_errand_source_duplicate_blocked_total` | Counter | — | **同源去重命中**：同一笔来源交易已有在途跑腿单、本次发单被 409 拦下的次数（V155）。发射点 `ErrandLifecycleService#placeOrderInTx` 的去重闸，计数在抛错之前——被拦下的这一次请求是事实，它不随事务回滚消失。持续命中说明入口没有把"已有在途单"讲清楚，而不是用户在乱点。未绑告警阈值；同上进 2-overview.json 面板 |
| `feige_v2_errand_source_counterparty_rejected_total` | Counter | — | **对手方接单拦截命中**：来源交易的买卖双方之一去接同一笔交易产生的跑腿单、被 `ERRAND_RIDER_NOT_ELIGIBLE` 拒绝的次数（V155）。发射点 `ErrandLifecycleService#acceptInTx` 调领域 `accept` 之前的**预判打点**；判定与抛错仍由领域不变量负责（`ErrandOrder#accept` 的 `source.counterpartyId` 检查是唯一闸），两处若漂移最坏是少记一次读数、不会放过非法接单。合法骑手接单不计（否则这条读数退化成接单量）。未绑定告警阈值；同上进 2-overview.json 面板 |
| `feige_v2_auth_login_total` | Counter | `method`(wechat/password), `result`(success/failure) | 登录结果。发射点 `IdentityApplicationService#login`（password：3 个失败终态 + 1 个成功返回）与 `#wechatIssueFor`/`#wechatSession`（wechat：成功签发 + 渠道未配置/需手机号/绑号冲突等业务拒绝） |
| `feige_v2_rider_approval_total` | Counter | `result`(approved/denied) | 骑手认证审批结果。发射点 `RiderApplicationService#approve`（approved）与 `#deny`（denied）；重复审批/乐观锁冲突属于"未下结论"，不计入 |
| `feige_v2_payment_callback_total` | Counter | `channel`(wechat), `result`(success/failure) | 支付回调业务处理结果。发射点 `PaymentCallbackApplicationService#handlePayNotification`：回调走完全部验签/归属/对账并返回=success，任一异常（验签失败、商户未登记、金额不符、未知订单）=failure。与既有的 `..._received_total`（到达量，验签前）和 `..._signature_failure_total`（验签安全失败）是同一回调的不同观测面 |
| `feige_v2_content_review_total` | Counter | `result`(approved/rejected) | 内容人工审核结论。发射点 `ContentApplicationService#reviewInTx`：状态迁移落库后按审核员结论计数；权限/CAS 冲突等"未下结论"路径在更新前抛错，不计入（与 `rider_approval` 同口径） |
| `feige_v2_comment_create_total` | Counter | `result`(success/failure), `anonymous`(true/false) | 评论与楼中楼发表结果。发射点 `CommentApplicationService#writeInTx`：幂等占有后评论落库=success，事务内权限/媒体闸/持久化异常=failure；幂等重放早退不计新成功。`anonymous` 维度（V138）观测匿名评论占比，消费方与发帖侧同看板 |
| `feige_v2_reaction_total` | Counter | `kind`(like/bookmark/other), `result`(success) | 表态成功次数。发射点 `ReactionApplicationService#reactInTx`：新事实插入与幂等重放都计 success；kind 只分 like/bookmark 两桶，其余档位（REPOST/AGREE/INSIGHTFUL 等）归 other。取消表态不计（写历史事实，无独立成功率面） |
| `feige_v2_reaction_display_adjustment_total` | Counter | `target_type`(CONTENT/COMMENT), `outcome`(success/conflict/failure) | 校级管理员修改帖子/评论展示表态数的结果；不含目标 ID、租户 ID 或理由。发射点 `ReactionDisplayAdjustmentApplicationService#adjust` |
| `feige_v2_comment_pin_total` | Counter | `source`(AUTHOR/ADMIN), `action`(PIN/UNPIN/DEACTIVATE), `outcome`(success/conflict/failure) | 评论作者或管理员置顶槽位操作结果；不含帖子/评论/账号 ID。发射点 `CommentPinApplicationService`，评论隐藏/删除/举报折叠时清理有效置顶也计 DEACTIVATE |
| `feige_v2_refund_request_total` | Counter | `result`(success/failure) | 二手退款申请结果。发射点 `TradeApplicationService#requestRefundInTx`：状态机迁移+审计+通知同事务提交=success，订单不存在/状态拒绝/乐观锁冲突=failure |
| `feige_v2_notification_send_total` | Counter | `type`(动作名 COMMENT/REPLY/LIKE/FOLLOW/SYSTEM…), `result`(success) | 通知落库成功次数。发射点 `NotificationApplicationService#issue`：仅真正插入新通知行（CREATED）计数；自发动作跳过（SELF_SKIPPED）与幂等重放（REPLAY）不是新事实，不计 |
| `feige_v2_follow_total` | Counter | `action`(follow/unfollow), `result`(success) | 关注/取关成功次数。发射点 `FollowApplicationService#followInTx`（follow，含幂等重放）与 `#unfollowInTx`（unfollow，仅实际生效时计） |
| `feige_v2_search_total` | Counter | `scope`(content) | 用户侧内容搜索请求次数。发射点 `SearchApplicationService#search`：ES 或 MySQL 镜像降级路径成功返回均计；检索后端不可用（degradedOk=false）已抛异常不计。AI/RAG 收窄路径 `searchNarrowed` 是内部调用，不进此面 |
| `feige_v2_media_machine_review_total` | Counter | `outcome`(pass/risky/error/oversize/unsupported/disabled/unavailable) | 媒体上传受理点图片机审结论（CP-04）。发射点 `MediaApplicationService#scanImageQuietly`：微信 imgSecCheck 通过=pass（媒体自动过审、审核队列落 CLOSED 痕）、判违规 87014=risky（留人工）、其余 errcode/网络失败=error（留人工）；>1M 大图=oversize、视频/PDF=unsupported、开关 `media.machineReviewEnabled` 关闭=disabled、通道未配置=unavailable——后四类是**显式降级计数**：降级不是放行，媒体仍停在人工审核队列（绝不静默通过）。当前只做观测面、未绑定告警阈值（新增告警需 owner 拍板）；`pass` 占比可作机审自动过审率，`error` 突增即微信通道健康信号 |

> 次级埋点补全（2026-10-16）：上表 7 条为本次新增。原计划的二手发布创建计数
> （形如 feige_v2_secondhand_listing_create_total{result}；此名刻意不加反引号——
> 它不发射，也不属于本契约的消费面，加反引号会让 R1 把它当已声明指标）未新增——
> 二手发布已由
> `feige_v2_secondhand_listing_publish_total{outcome=ok/not_certified/quota_exceeded}`
> 覆盖（见 §3 既有行），同一事件重复计数会制造两个真相源，故跳过并在此说明。

### 3.10 二手客服工单时效

| 指标 | 类型 | 标签 | 口径 |
| --- | --- | --- | --- |
| `feige_v2_secondhand_feedback_response_overdue_count` | Gauge | — | 全平台未结、尚未回复且已到冻结首响期限的二手客服工单数。 |
| `feige_v2_secondhand_feedback_resolution_overdue_count` | Gauge | — | 全平台未结且已到冻结结案期限的二手客服工单数。 |

探针默认每 15 秒刷新，与 PC 逾期筛选共用 SQL 条件。首次刷新前读数为 0，刷新失败记录错误并保留上一份快照。同库的应用副本观察同一批工单，告警按 `max` 去重。

## 4. 告警阈值 ↔ RPO/RTO 对应关系

<a id="v2-alert-runbook"></a>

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
| V2OutboxBacklogHigh | `sum by (queue_name, priority)(feige_v2_outbox_pending_count) > 500` for 5m | critical | 否（先扩容/查租约） | RTO 60min | 积压本身可恢复，但要在工作日内闭环 |
| V2DeadLetterOpen / V2DlqNotEmpty | 新增死信 or DLQ 非空 | critical | 资金类：是 | RPO 5min | 资金/交易事件不得丢；其余类可对账重建 |
| V2PaymentCallbackSignatureFailure | 验签失败率 > 1% for 3m | critical | **是** | 核心账务 RPO/RTO | 多为密钥轮换或商户号错配，继续接回调会产生错误事实 |
| V2TenantMismatchRate | 命中率 > 2% for 5m | critical | **是** | 隐私/租户 P0 | 越权读写的信号，宁可停写取证 |
| V2ContentVisibilityDeniedRate | 命中率 > 5% for 10m | warning | 否 | 隐私（观察） | 策略发布或缓存未失效的正常波动区间，超界需人工确认 |
| V2SecondhandPublishBlockedRate | 拒绝占比 > 50% for 15m | warning | 否 | 二手发布可用性(观察) | 认证阻断或额度拦截大面积发生;先查设置中心额度配置与认证服务状态 |
| V2SecondhandQuotaGuardDelisted | 24h 内 >0 | warning | 否 | 二手到期治理(观察) | 到期超额策略已执行下架;核对卖家通知送达与 §8.8 策略预期 |
| V2SecondhandQuotaGuardFailing | `increase(feige_v2_secondhand_quota_guard_failure_total[1h]) > 0` for 0m | warning | 否 | 二手到期治理(观察) | 与上一行是同一轮到期扫描的两个出口：那条是"已按策略下架"，这条是"该租户这一轮直接失败"。`for: 0m` 逐字取自规则——失败轮次本身就是事实，不必再等窗长；`increase(...[1h]) > 0` 只判"这一小时内有没有失败过"，单次多半是该租户配置异常，故不关写入口，但**连续多轮 >0 表示配额治理事实上停摆**（规则 summary 原话），须查 quota guard 日志定位该租户后再关闭 |
| V2SecondhandQuotaGuardTruncated | `increase(feige_v2_secondhand_quota_guard_truncated_total[24h]) > 0` for 0m | warning | 否 | 二手到期治理(观察)：单轮 200 卖家上限触顶 | 与 `V2SecondhandQuotaGuardFailing` 区分：那条是"这一轮直接失败"，这条是"这一轮没扫完"（超出 `MAX_SELLERS_PER_ROUND=200` 的卖家本轮不处理）。`for: 0m` 与 24h 窗长逐字取自规则，与 `V2SecondhandQuotaGuardDelisted` 同档——守卫节拍 3600s，24h 恰好盖一整天的轮次。偶发触顶 = 新卖家涌入，下一轮继续收敛；同一租户反复触顶 = 扫描顺序固定导致尾部卖家永远排不进来（分支注释自己写的"长期饥饿"），处置是调大上限或改分片扫描，属容量决策需 owner 拍板，故不关写入口 |
| V2SecondhandCommentPlaintextRemaining | `sum(feige_v2_secondhand_comment_plaintext_backlog) > 0` for 6h | warning | 否（修数动作在 durable_job 跳过行与评价行本身，停写不会让明文变密文） | V110 合规声称「存量明文已清完」的可证伪面（台账 O-04） | 回填默认节奏 200 行 × 10 轮 / 600s ≈ 12k 行/h：小存量分钟级收敛，>0 持续 6h 只剩两种解释——存量极大（回填健康但慢）或回填卡死/行已进跳过表（声称已破）。两种都要人确认进度，warning 不关写入口。**含跳过行是刻意的**：跳过不是清完；读数不降且跳过行非空时，按 §3.3.1 该行的口径查 `durable_job WHERE job_type='SECONDHAND_COMMENT_ENCRYPT_SKIP' AND state='BLOCKED'` 定位成因，修数后清理跳过行让回填重放，15s 刷新自行归零 |
| V2CursorDecodeFailure | > 1/s for 5m | warning | 否 | 可用性 | 前端强更/跨租户游标的早期信号 |
| V2WsDeliveryLatencyHigh | p99 > 2s for 10m | warning | 否 | 普通内容 RTO 120min | 私信延迟可降级为通知中心补投 |
| V2WsOnlineDrop | 10 分钟环比跌幅 > 60% | critical | 否 | 可用性 P0 链路 | 路由表/广播故障，需立刻查 Redis 与副本 |
| V2ReplicasNotReady / V2BackendReadinessFailing | 副本数低于期望 or 抓取失败 | critical | 否 | RTO 60min | 无状态多副本是 RTO 的前提 |
| V2BackupStale | 距上次成功备份 > 900s | critical | 否 | 核心账务 RPO 5min | 备份停摆 → RPO 只能靠 binlog，必须立刻处理 |
| V2BackupAgeMetricMissing | `absent(v2_backup_last_success_timestamp_seconds)` | critical | 否 | 同上 | 备份容器挂掉会静默失去 RPO 保障 |
| V2BackupVolumeAlmostFull | `/backup` 剩余 < 15% | critical | 否 | RPO 5min | 落不下盘等于没有备份 |
| V2RestoreDrillOverdue | 距上次演练 > 45 天 | warning | 否 | RTO 60/120min | RTO 只是承诺，没有演练证据即为不可信 |
| V2RestoreDrillMetricMissing | `absent(v2_restore_drill_last_success_timestamp_seconds)` for 24h | warning | 否 | RTO 60/120min | 没有时效序列就无法证明恢复演练成功或及时上报，必须先恢复演练与 Pushgateway 证据链 |
| V2InboxPayloadConflict | > 0 | critical | 是 | 事实完整性 | 同 eventId 不同 payload = 重放被篡改 |
| V2ProcessJvmHeapHigh | 堆 > 90% for 10m（`jvm_memory_used_bytes{jvm_memory_type="heap"} / jvm_memory_max_bytes{…} > 0.9`） | warning | 否 | RTO | GC 崩溃前兆 |
| V2QuorumQueueUnacked | `rabbitmq_queue_messages_unacked{queue=~"feige\.v2\..*"} > 1000` for 5m | warning | **未定**（见下注） | — | 阈值是经验值，依据待 owner 补 |
| V2QuorumPartitionOrDown | `rabbitmq_up == 0` for 1m | critical | **未定** | — | broker 采不到 = quorum 多数派可能已失，但"是否停写"要 owner 定 |
| V2OutboxBatchUnhealthy | `feige_v2_outbox_batch_healthy == 0` for 5m | critical | **未定** | — | 批内出现死信即不健康；与 `V2DeadLetterOpen` 的处置关系未定 |
| V2DeadLetterOpenBacklog | `sum(feige_v2_dlq_open_count) > 0` for 30m | warning | **未定** | — | 30 分钟这个窗长是拍的，待与补偿节奏对齐 |
| V2DeadLetterOpenStale | `sum by (event_type)(feige_v2_dlq_open_count) > 0` for 24h | critical | 否（先处置/登记放弃） | RTO 60min | R-115：OPEN 死信过 30m 分诊窗仍不归零，升级为「处置流程失效」；沿用同一 gauge 不新增指标；不自动关写入口，但 24h 内须按 V2-OPERATIONS.md §2.6 处置或登记放弃原因 |
| V2DurableJobStuck | `sum(feige_v2_durable_job_state{state="RETRY"}) > 50` for 15m | warning | **未定** | — | 50 条与 15 分钟均无出处，待 owner 定 |
| V2DurableJobFailedOrBlocked | `feige_v2_durable_job_state{state=~"FAILED\|BLOCKED"} > 0` for 5m | critical | 否（停写不修任务；人工定位成因后由同键重排复活才是出口） | RTO 60min（资金出口链路收敛） | `> 0` 而不是"够多再喊"：FAILED/BLOCKED 不会自愈（`DurableJob#due` 对这两种返回 false），第一条就该有人知道（与 `V2ErrandOrdersDisputed` 同一判据哲学）。durable_job 转 FAILED **不写** `dead_letter_event`，`V2DeadLetterOpen*` 两条接不住它——在这条规则之前，"1 条资金任务卡 FAILED"对全部告警面静默（台账 O-02 的判级依据）。`for: 5m` 盖过两轮 15s 刷新，避开单次抓取抖动；RETRY 堆积归 `V2DurableJobStuck`，STALLED 总值是观测面不是判据，都不进这条的分子 |
| V2AdapterCircuitOpen | `increase(feige_v2_adapter_calls_total{outcome="circuit_open"}[5m]) > 0` for 1m | warning | 否 | 外部依赖韧性 | 熔断是保护动作；先确认是否短暂抖动，再按组件降级预案处理 |
| V2AdapterFailRateHigh | `sum by (component)(rate(feige_v2_adapter_calls_total{outcome="fail"}[10m])) > 0.5` for 5m | critical | 否（先隔离/降级） | 外部依赖可用性 | 适配器持续失败说明供应商或凭据链路不可用，先隔离故障组件，避免扩大影响 |
| V2AdapterFailureRatioHigh | 失败调用占全部调用 > 20% for 10m | warning | 否 | 外部依赖可用性 | 低流量场景用失败占比发现整体不可用，按组件检查网络、凭据和配额 |
| V2AdapterLatencyHigh | 平均适配器时延 > 5s for 10m | warning | 否 | 外部依赖 RTO | 外部调用逼近超时预算，先查供应商限流/降速并评估降级 |
| V2ContentReviewSlaBreached | `sum(feige_v2_content_review_overdue_count) > 0` for 5m | warning | 否（运营时效，不影响资金事实） | 运营时效：`Content.REVIEW_SLA` = 4h（**不是** RPO/RTO 灾备目标，`RPO-RTO.md` 里没有这一格） | 4 小时不是拍的：`Content.REVIEW_SLA` 就是产品对作者的承诺，`review_due_at` 在进入 UNDER_REVIEW 时按它固化，所以判据只能是"有没有一条已经破"（`> 0`），而不是"积压够多了再喊"。`for: 5m` 只要盖过两轮 15s 刷新，避开一次探针抖动；相对 4 小时可忽略。**注意出口是 severity=warning ⇒ 落入 `v2-default` 接收器，且后端 readiness 告警活跃期间会被抑制规则一起抑制（第 8 节那格 `equal: []`）** |
| V2SecondhandFeedbackResponseOverdue | `max(feige_v2_secondhand_feedback_response_overdue_count) > 0` for 5m | warning | 否 | 二手客服首次响应 | 逾期持续 5 分钟后提醒值班人员回复。 |
| V2SecondhandFeedbackResolutionOverdue | `max(feige_v2_secondhand_feedback_resolution_overdue_count) > 0` for 5m | warning | 否 | 二手客服结案 | 逾期持续 5 分钟后提醒值班人员跟进结案。 |
| V2ErrandOrdersDisputed | `sum(feige_v2_errand_disputed_orders) > 0` for 30m | warning | 否（只阻断自动完结，不动资金写入；放款/退款两条命令各自兜住资金面） | 跑腿异常路径（P2-13）；同时是 P0-2/P1-12「阻断态订单」家族的可见面 | 判据是"有没有一条已经卡住"而不是"卡够多了再喊"：`DISPUTED`/`POST_COMPLETION_DISPUTE` 的唯一出口是人工裁决，**不会自愈**，所以第一条就该有人知道（`> 0`）。`for: 30m` 的出处是"客服正常上班节奏内能先看到"——短于一次排班交接，长于任一用户操作路径，避免单条新异议当天刷屏。**读数不减即说明裁决入口没被走通**（P0-2 的"无裁决入口"形态） |
| V2ErrandReceiptCodeLocked | `sum(feige_v2_errand_receipt_locked_orders) > 0` for 5m | warning | 否（锁定本身即保护动作，停写不会解除锁定） | 跑腿安全信号（收货码暴力猜测）+ 该订单履约停摆 | 4 位码的暴力面是 `10^4`，V37 的 `attempts`/`max_attempts` 一到上限就 `locked_until`；**正常用户不会把自己锁住**，所以命中即意味着有人在做穷举或是客户端死循环重试。`for: 5m` 盖过两轮 15s 刷新即可——安全信号迟一分钟与迟五分钟没有区别，但假阴性有：漏报一次穷举等于这条防线不存在 |
| V2TimeoutFailureDeadLetter | `sum(feige_v2_timeout_failure_backlog{state="DEAD_LETTER"}) > 0` for 30m | warning | 否（死信仍按 6 小时低频重放，不属永久丢失；本条判据不分资金类与其它类，粒度不足即停写属过度反应） | 超时任务失败账（P1-4）的**死信读数**；`aggregate_type="errand_order"` 且 `timeout_kind="SETTLEMENT_SUBMIT"` 即跑腿退款/结算失败终结的那一部分 | `> 0` 而不是"够多再喊"：进 `DEAD_LETTER` 意味着同一个单据已连续失败 `max-attempts`（默认 8）次，那是**确定性失败**而不是抖动——再等只会让僵尸多占几十轮页配额。`for: 30m` 的出处是死信后的重放间隔是 6 小时，30 分钟足够让人在"下次重放之前"看到它；且期间计数器不会再变，避免一次抖动刷出多条。**这条是唯一的死信告警面**：P1-4 之前同一件事只有一行日志 |


**最后 5 行是 W7 补的**（此前它们会响、会进 IM，却在处置表里一行都没有）。
补的只有能机械核对的部分：判据、`for`、severity 三列**逐字取自 `docker-v2/monitoring/rules/v2-alerts.yml`**；
"是否关写入口 / 关联目标 / 为什么是这个数"三列**没有替 owner 下结论**，所以标 **未定**——
自动门禁（`scripts/v2/lib/observe-gates.ps1` 的 6 行）里不含它们，但人工要不要为此停写是处置口径，得由 owner 定。
门禁 R11 钉的是"表里的告警名必须在规则文件里存在"（本轮就是靠它抓到 `V2JvmHeapHigh` 这个死名字，
真名是 `V2ProcessJvmHeapHigh`），以及"规则里有、表里（第一格）没行"必须逐条打印出来——它不管那六列填了什么。

**`k8s-v2` 的 4 条门禁副本没有自己的行，它们共用上面哪一行**（`runbook_url` 一律指本节锚点，
所以这层映射必须写在节内、不能只留在人脑子里）：

| k8s 规则 | 共用哪一行 |
|---|---|
| `V2GateLedgerImbalance` | `V2LedgerImbalance` |
| `V2GateOutboxRpo` | `V2OutboxOldestAgeExceedsRPO` |
| `V2GateTenantMismatch` | `V2TenantMismatchRate` |
| `V2GateCallbackSignature` | `V2PaymentCallbackSignatureFailure` |

### 4.1 新增告警逐条处置

以下五条告警必须按名称在值班记录中建单，不能只依赖指标名称猜测处置：

* `V2RestoreDrillMetricMissing`：确认恢复演练是否实际执行、是否为非 DryRun、Pushgateway 地址与认证是否配置；补齐一次 PASS 证据后再关闭告警。
* `V2AdapterCircuitOpen`：按 `component`/`operation` 定位熔断实例，先观察 5 分钟窗口是否自动恢复；持续打开时启用对应降级开关并记录供应商状态。
* `V2AdapterFailRateHigh`：按组件导出失败样本、凭据/配额/网络证据；先隔离或降级故障组件，确认恢复后再解除告警。
* `V2AdapterFailureRatioHigh`：核对全部 outcome 的分母是否稳定，排除低流量假象后按组件执行失败率处置，不得把单次重试当作成功。
* `V2AdapterLatencyHigh`：检查适配器 `_sum/_count` 平均时延、供应商限流与线程池占用，必要时收紧超时或切换降级路径。
* `V2ContentReviewSlaBreached`：先看管理端运营概况的"已超时"数（与本告警同一 SQL 口径），点进队列逐条处置——条目可深链直达该帖正文；处置完这条 Gauge 会在下一轮刷新（15s 级）自己归零。若读数长期不减而队列是空的，先查 `feige-bootstrap` 的"人审超时探针失败"ERROR 日志：那说明 Gauge 冻在上一次快照上，不是"没有超时"。
* `V2SecondhandFeedbackResponseOverdue` 与 `V2SecondhandFeedbackResolutionOverdue` 使用既有 warning 路由。值班人员在 PC 反馈工单页选择对应逾期筛选，再分派、接管或升级。工单回复后退出首响队列，结案后退出两个队列。
* `V2ErrandOrdersDisputed`：按 `sum by ()` 之外的维度查不到，直接查订单表 `order_state IN ('DISPUTED','POST_COMPLETION_DISPUTE')` 取具体订单号（整表读数刻意不带租户 label，租户维度走 SQL 对账）。**这是 P0-2「无裁决入口」的告警面**：如果反复出现同一批订单，说明缺的不是告警而是裁决入口，按 P0-2 的处置推进；能出清的单据由客服裁决后，下一轮刷新（15s 级）自己归零。
* `V2ErrandReceiptCodeLocked`：取 `errand_receipt_code` 中 `locked_until > now` 的 `order_id`，对同一发布者/骑手组合做关联排查（穷举通常表现为同一订单反复重置或同一 IP 打多个订单）。先确认是安全事件还是客户端死循环重试（看 `attempts` 增长节奏）；锁定期到点自动解除，**不要手工清 `locked_until` 来"消警"**——那正好把这条防线拆掉。
* `V2TimeoutFailureDeadLetter`：查 `commerce_timeout_failure WHERE state='DEAD_LETTER'`，`last_error_class`/`last_error_code`/`last_error` 三列给出失败原因，`first_failed_at` 给出"坏了多久"。多数情形是数据损坏或领域永久拒绝，需要按 `aggregate_type` 找 owner 修数据；账户冻结/骑手封禁这类会在恢复后由低频重放（默认 6 小时）自愈，所以**先判因再决定要不要人工介入**，不要看到死信就删行——删行等于把"这个单据还没好"这件事抹掉，下一轮重扫会让它回到 `RETRY` 重新数 8 次。
* `V2DurableJobFailedOrBlocked`：按告警标签里的 `job_type` 查 `durable_job WHERE state IN ('FAILED','BLOCKED')` 取 `business_key`/`last_error` 定位成因（整表读数刻意不带租户 label，定位走 SQL）。资金任务（`CHANNEL_*`/`CLOSE_*` 等）确认修复后由业务侧**同键重排复活**（`JooqMoneyDurableJobRepository#schedule` 撞键复活分支：attempts 归零、租约清空、重拿 8 次预算）；复活节奏看 `feige_v2_durable_job_revive_total`——同一业务键反复计数说明成因没修掉，是"复活→再失败"循环，不是告警误报。停写不解决停滞，本条不关写入口；同样**禁止直接 UPDATE state 消警**。`job_type='SECONDHAND_COMMENT_ENCRYPT_SKIP'` 的 BLOCKED 行是评价正文重加密的**跳过表**（台账 O-04）：`business_key = secondhand-comment-encrypt:<评价行 id 的 HEX 大写>`、`last_error` 是单行失败原因；处置是按成因修数后删除该跳过行（唯一允许的删行场景——删掉后回填会在下一 tick 重放该评价行），不要动评价行本身。
* `V2SecondhandCommentPlaintextRemaining`：先看 `feige_v2_secondhand_comment_plaintext_backlog` 是否在下降——下降 = 回填健康但存量大于 6h 收敛量（≈72k 行），等它追平；不降 = 回填卡死或行已进跳过表，查 `durable_job WHERE job_type='SECONDHAND_COMMENT_ENCRYPT_SKIP' AND state='BLOCKED'` 逐条按 `last_error` 修数后清理跳过行（处置见上一条），由 15s 刷新自行归零。读数整表跨租户，看某一校的数字走 SQL 对账，不在 label 里。若读数不减而跳过表是空的，先查 `feige-bootstrap` 的"存量明文评价积压探针失败"ERROR 日志：那说明 Gauge 冻在上一次快照上。
* `V2SecondhandQuotaGuardTruncated`：先分清偶发与持续——偶发触顶（新卖家涌入）下一轮（3600s 节拍）继续收敛，无需动作；同一租户 24h 内反复触顶说明 `countOnlineGroupBySeller` 的扫描顺序固定，超出 `MAX_SELLERS_PER_ROUND=200` 的尾部卖家永远排不进来（长期饥饿），处置是调大上限或改分片扫描——属容量决策，须 owner 拍板后再动。按租户定位走 SQL 对账（守卫读数不带租户 label）。

两条规则门禁一起把这张表与规则文件绑成**双向可达**：R11 管"表里点的名字规则里要有"，
R12 管"每条规则的 `annotations.runbook_url` 要指得到本节（锚点 `#v2-alert-runbook`），
且落点那一节逐字点名这条规则"。此前全仓 28 条规则只有 1 条带 `runbook`，而那一条指向
`#41-资金类`——本文从来没有这个小节，也就是说唯一的指针本身就是死的。

## 5. 切换窗口专用看板与判据

`v2-overview.json` 顶部四个面板就是切换门禁的读数：

1. `sum(feige_v2_outbox_pending_count)`（>100 黄、>500 红）
2. `feige_v2_outbox_oldest_pending_seconds`（>300 红）
3. `feige_v2_ledger_imbalance_total` 5 分钟增量（≥1 红）
4. `feige_v2_write_frozen`（1=已停写）

窗口内每 60s 记录一次四个读数到 `audit-evidence/cutover/<时间戳>/transcript.txt`，
与 `blue-green-deploy.ps1` 的自动采样形成互证（脚本采样 + 人工看板截图）。

上面这四个数**不是只写在这里给人看的**：门禁 R14 会把它们与看板面板的阈值档、以及引用同一指标的
告警规则常数逐一对账（改任何一侧都要同时改另一侧，否则当场判红）。识别的形状是
`数字 + 黄/红/橙`（如 `>100 黄、>500 红`）或 `数字 = 含义`（如 `1=已停写`）；写成别的说法等于没写——
R14 读不到就不判，但**分母自己是钉住的**：本节的口径是"一条编号行 = 一条读数"，R14 从两个方向守它——
① 一条编号行里读不出档位数字（把数写进散文）判红；② 一条读数落在编号行之外也判红，无论是整节换成
`-` 项目符号 / 表格，还是新增第 5 条时没沿用编号。②之所以必须单独判：**五项比较照样全过**，看板还是"一切正常"，
但分母从此数不到读数，以后加减读数再也不会让门禁变红。committed HEAD（`8c300d01`）在这两种形状下都
`exit 0` 并打印出 `R14 §5 的 4/0 条编号读数全部读进` 这种自相矛盾的数，A/B 实测见
`audit-evidence/w7/monitoring-stack-live-2026-09-21.md` §16。读到 0 条同样判红。
**面板标题里那句比较号也算一份抄本**（本看板只有 `最老未投递事件（秒，>300 破核心账务 RPO）` 一处），
R14 一并核：标题里的数必须能在"本面板自己的档位 ∪ 本节给同一指标的读数 ∪ 引用该指标的规则常数"里找到出处。
也就是说调阈值时**五处要一起改**：规则表达式、`observe-gates.ps1` 的 `Max`、本节、面板档位、面板标题。

## 6. 分层限流的可观测口径

| 层 | 位置 | 指标 | 超限返回 |
|---|---|---|---|
| 边缘 | nginx `limit_req_zone`（api 30r/s、admin 10r/s、login 5r/m、sms 1r/s、pay 20r/m、callback 50r/s） | **今天没有序列**：nginx 自己返回 429，不产 Prometheus，被它拒掉的请求也到不了应用计数器。原先这格写的 `feige_v2_http_requests_total{status="429",layer="edge"}` 在 Java 侧无法成立（`layer` 也不在第 3 节 label 清单里）→ 待拍板见 X-5 | 429 |
| 应用 | 令牌桶（Redis 主、`rate_limit_bucket` 表兜底），档位目录见 `RateLimitPolicy#defaults` | `feige_v2_rate_limit_rejected_total{scope}` | 429 + `70001 RATE_LIMITED` |
| 配额 | AI 额度、媒体配额 | `feige_v2_quota_exceeded_total{kind}` | 409 + `70002/70003` |

要求：**Redis 不可用时限流降级到持久桶而不是放开**。`rate_limit_bucket` 表就是为此存在，
所以 `hikaricp_connections_pending` 异常升高时要同时看 `feige_v2_rate_limit_rejected_total{scope="*"}` 是否暴涨。

**"边缘与应用一一对应"这句以前是错的，这里按实测写**（2026-09-21，`node scripts/v2/check-metrics-contract.mjs` 的 C9 打印）：
nginx 有 **6 个 zone**（按路径前缀），`RateLimitPolicy.defaults()` 有 **22 个档位**（按 scope），
两者**不是一一对应**，原话里那个计数（说两层"一致"的那个数字）与哪一边都不相等，已删；
下面按实测写。逐 zone 比速率后的结论：

| nginx zone（标识，非指标） | 边缘 | 可比档位 | 应用 | 谁先触发 |
|---|---|---|---|---|
| v2_login_limit | 5r/m | `login` / `wechat-session`（覆盖 `/auth/login`、`/auth/mfa/verify` 与 `/auth/wechat/session`；`/auth/refresh` 只有边缘慢速档） | 5 次/分 | 两层同速 |
| v2_sms_limit | 1r/s | `sms` | 3 次/分 | 应用 |
| v2_pay_limit | 20r/m | `pay` | 10 次/分 | 应用 |
| v2_cb_limit | 50r/s | `callback` | 5 次/秒 | 应用 |
| v2_admin_limit | 10r/s | `admin-write`（应用层另拆 `admin-read`/`admin-export`） | 20 次/分 | 应用 |
| v2_api_limit | 30r/s | — 全站兜底，应用层由 `feed`/`search`/`publish`/`captcha`/`auth-recovery` 等分担 | — | 不比 |

⇒ **实测没有任何一个 zone 比应用档位更紧**，也就是当前参数下这 6 个 zone 都不会先触发
（`burst=… nodelay` 只影响瞬时，不改变持续速率）。这一层今天的作用是"应用层挂掉时的粗筛"，
不是第二道独立限额；把某条限额"调到边缘层"目前不会生效。对照表本身由 C9 核对：
新增 zone 而没说明它与哪个档位可比 ⇒ 红；文档里的速率与 `nginx.conf` 不一致 ⇒ 红；
出现与实测（6 / 22）不符的"N 类"计数句 ⇒ 红。


## 7. 实现待补（阻塞项，需 Java 侧）

**这一节改成机器可核对的形式**（原来那张表停在"feige-infrastructure 还没有源码"的年代，已经不对了）。
对账脚本：`node scripts/v2/check-metric-emission.mjs`（R4 双向棘轮：清单外的新指标缺口即红；
清单里已补上发射点的名字若还留着，也红。R5 把下面的表和 `KNOWN_UNEMITTED` 逐名互相绑定。
R6 逐条核对告警规则：引用了缺口的规则必须挂 `# INERT` 注释，反过来标了却不缺口的要删掉。
R7 核对看板与 provisioning 的数据源绑定（`datasource.uid` 必须显式声明，见 `docker-v2/README.md` 第 8 节实测）。
R8 核对监控接线：`prometheus.yml` 的抓取目标与 `rule_files`、Grafana 的 provider path 与数据源 url，
都要与 `docker-v2/docker-compose.yml` 的服务名/端口/挂载点对得上——这类断裂在 promtool 和
Prometheus 自己的 `/-/ready` 上**全都表现为正常**，所以只能由门禁钉。
R9 核对看板面板：引用了缺口的面板必须在 `description` 里挂 INERT 并逐个点名（反过来缺口补了发射点、
说明还留着也红）——因为 `No data` 与"这一刻刚好没数据"在 UI 上是同一个样子。
R10 核对阈值口径：`scripts/v2/lib/observe-gates.ps1` 每行的 `Max` 必须与引用同一指标的告警规则用的常数一致
（本文 §3 的阈值、告警、发布门禁三处原本各写一份，只有机械配对能证明它们说的是同一件事）。
R11 核对本文 §4 那张处置表与两份规则文件的双向点名：表里不许点规则里不存在的告警（红——本轮就是靠它抓到
死名字 `V2JvmHeapHigh`，真名是 `V2ProcessJvmHeapHigh`）；规则会响而表里第一格没名字的逐条打印
（k8s 的 `V2Gate*` 在 §4 的映射表里写明了共用哪一行，所以它们不再出现在提示里）。
R12 核对反向那一半：每条规则的 `annotations.runbook_url`（放 `labels` 里也认）必须①存在、②路径指得到仓里的文件、
③锚点解析得到（显式 `<a id>` 或标题 slug 两种写法都认）、④落点那一节逐字点名这条规则。
本文的锚点是 §4 的 `#v2-alert-runbook`；此前全仓 28 条规则只有 1 条带 `runbook`，而那一条指向 `#41-资金类`——
本文从来没有这个小节，也就是说唯一的指针本身就是死的，而 promtool / Prometheus / Alertmanager 都不会为此报错。
R13 核对 `docker-v2/monitoring/alertmanager.yml` 的语义（三档红）：路由引用的接收器必须声明过、
匹配器点名的 `alertname` 必须是真存在的告警、`severity` 值必须是规则里用过的——Alertmanager 只校语法不校语义，
写错一个名字那条抑制永远不会触发而日志一行都不会有；当前 webhook 主机为 compose 内的 `alertbridge`，缺少真实配置时
bridge readiness=503 并阻止 Alertmanager 启动，真实 IM 仍需 staging 验收（见 §8）。
R14 核对**切换窗口那四个数的第四份抄本**：同一个阈值一共抄在四处——规则表达式、上面的发布门禁表
（R10 钉这两处）、本节 §5 的读数单、看板面板的阈值档。R14 钉后两处：§5 点名的指标必须在看板上真有
带档位的面板；面板档位数字集合要与 §5 逐字相等（多一档少一档都红）；§5 写"红"的那个数必须与引用同一
指标的规则常数一致（既允许同一个数，也允许 `> 0` 型整数计数器的下一档 1）。该指标没有任何规则引用时
只打印提示，不判红——空白指标的发射面是 R4 管的事。立项依据是实测四处**今天恰好一致**（100/500、300、1、1），
也就是说这是把已成立的关系钉住，而不是补一个已经坏了的东西。
R14 还顺带核**第五份抄本**：面板标题里那句"（秒，>300 破核心账务 RPO）"也是同一个数的手抄，
标题里出现 `>N` / `≥N` 时，N 必须能在"本面板自己的档位 ∪ §5 给同一指标的读数 ∪ 引用该指标的规则常数"
里找到出处（按面板各自配对，别的档位再像也不算数）。
第六档 `unparsed`（红）钉的是**这条判据自己的分母**：§5 用编号列表遍历取读数，条目数一旦与实际读进来的不等，
就是"静默少算一条"。实测一发：给 §5 加一条 `feige_v2_dlq_open_count` 十分钟里出现未归零死信（超过 3 条必须归零）
这种写成散文的编号读数，第十七/十八轮已提交的判据读出"§5 的 4 条读数全部相等"并 **exit 0**；本轮判据报"§5 有 5 条编号读数，
这一条读不出任何档位数字"并 exit 1。分母来自文档遍历时，光打印它不够，得让它能红。
第七档 `unshaped`（红）是第六档的另一半：第六档管"编号行里读不出数"，第七档管"读数不在编号行上"。
这一档的立项依据是同一次 A/B 的第二发——把 §5 那四条**一字不改**、只把 `1.` 换成 `-`（或整节改成表格），
committed HEAD 读出 `items=4 / listItems=0` 还 `exit 0`：五种比较全部照过，缺的只是分母数不到它们。
形状不对时"绿"是最危险的输出，因为它看起来像核对过。修法与第六档同构——要么让这条以 `1. ` 开头，
要么把 §5 口径、本判据、§7 说明同时改掉（两边一起改，不许只改一边）。
`--dump` 逐名打印三个集合及其出处，`--self-test` 用临时目录里的假仓自证每条规则都有牙。

现读事实（HEAD 上跑该脚本可复现；文件数、面板数这类分母每次由脚本现数并打印，不抄在这里）：

| 数 | 含义 |
|---|---|
| 78 | 被消费面点名的指标名（本文 + `v2-alerts.yml` + 看板 + `k8s-v2` 的 PrometheusRule + 发布门禁表） |
| 77 | 发射面名字（`src/main` 里 17 个类碰 Micrometer，另有 Pushgateway 脚本的时效与容量指标；其中 72 个在契约表中登记，其余为内部发射面） |
| 0 | 点名了但**没有任何发射点**的指标（`KNOWN_UNEMITTED` 已清空；边缘 6 个 nginx zone 是标识而非指标，见下方说明） |

> 2026-11-30 现读（`node scripts/v2/check-metric-emission.mjs --dump`）：上表三个数为 78/77/0。
> 本次新增帖子/评论表态展示数修正与评论置顶两条指标；低基数标签和值域由 §3.9 说明。
> 2026-11-02 历史读数为 69/68/0 —— O-02 卡新增 `feige_v2_durable_job_revive_total` 后，分子分母各 +1，缺口仍为 0。
> 2026-10-31 现读（同命令）：68/67/0。
> 原 Java 侧 15 个缺口已全部接上真实打点：`ledger_entry`/`ledger_balance_negative`/
> `reconciliation_difference`/`compensation_case_open`/`payment_callback_unresolved_count`/
> `idempotent_replay`（money/commerce/content/social/identity 五个仓储）/
> `durable_job_duration`/`outbox_attempts`/`quota_exceeded`/`access_policy_cache_hit`/
> `external_call_duration`/`external_call_circuit_open`（Resilience4j 真熔断）/
> `ai_usage_charged`/`ws_delivery_dropped`/`ws_relay_cross_instance`（Redis 扇出真链路）。
> 其中 `v2_backup_size_bytes` 本来就在 `scripts/v2/backup-v2.sh` 里随备份成功一起推送，
> 此前被门禁的"引号开头"识别式漏读（名字紧跟在字面量 `\n` 后面）——已把脚本改成两条独立
> `printf`，并把该名字移出缺口基线。边缘限流的 6 个 nginx zone 名是 **zone 标识，不是
> Prometheus 指标**（nginx 不产序列，见 §6），也已从指标契约里移出；它们背后的
> "边缘 429 不可观测"仍在 §6 明确登记为未实现，不当作已闭合。

发布门禁点名的那 4 条（`scripts/v2/lib/observe-gates.ps1` 的表：账本不平、TENANT_MISMATCH 命中率、
回调验签失败率、游标解码失败速率）此前都因"取不到样本"而让切换窗口按未判定阻断
（`-AllowMissingMetrics` 才降级放行）；2026-10-31 已全部接上真实发射点，观察窗口不再靠
outbox 与死信两条撑着。

缺口按面归拢，逐条点名（这张表与脚本的 `KNOWN_UNEMITTED` 由门禁 R5 双向绑死：
任何一边增删而另一边没跟上，`check-metric-emission.mjs` 即红）：

| 指标 | 状态 | 说明 |
|---|---|---|
| （无） | — | 现读缺口为 0：契约里点名的每个指标都有发射点。 |

> 边缘限流的 6 个 nginx zone（v2_login_limit 等）是 **zone 标识，不是 Prometheus 指标**：
> nginx 自己返回 429，不产序列，被拒请求也到不了应用计数器（见 §6 第 1 行）。
> 这仍是边缘层可观测性的一个真实缺口——要告警得引入 log-based exporter 或改由应用层
> 记录边缘拒绝事实；在机制落地前不把 zone 名登记成"空白指标"，也不假装已有序列。

原第 7 节还挂着一条"actuator 未暴露 `health/liveness`、`health/readiness`、`prometheus`"——**这条已不成立**：
`application.yml` 的 `management.endpoints.web.exposure.include` 是 `health,info,prometheus,metrics`，
真进程实测可读（台账 §29.11 的浏览器读数与 §29.15 的活进程对照都取自这里），故从缺口清单里划掉。

规则这一侧还补了两件此前没有的东西：

* `docker-v2/monitoring/tests/v2-alerts-test.yml` —— `promtool test rules` 的单元测试，喂**假序列**，
  不依赖 Java 发射点：本轮覆盖 24 条告警里的 8 条（含 4 条"不该响"的反向用例），其中
  `feige_v2_ledger_imbalance_total` 在立项时曾是空白清单里的一个（现已发射，假序列用例仍保留为规则回归）。
  它的作用是把"规则写错了"和"应用没发射"拆成两类能分别证伪的事实——**不是全覆盖**，
  其余规则要按同一形状继续补用例。
  跑法与实测读数见 `docker-v2/README.md` §8。
* 空白指标在规则旁逐条挂 `# INERT` 注释（门禁 R6 双向钉）：值班翻告警列表时，"这条永不触发"
  得写在那条规则上，而不是只写在本文的一张总表里。
* 看板与接线也进了同一份门禁（R7/R8/R9）：`datasource.uid` 必须显式钉住，`prometheus.yml` 的每个目标
  主机名/端口与 `rule_files` glob 必须在 `docker-v2/docker-compose.yml` 里对得上，
  引用空白指标的面板必须在 `description` 里逐名点名。
  R7 钉的是本轮**真抓到的缺陷**（看板 9 个面板全报 "Data source not found"，已修）；
  R8 钉的是一类**用负对照证明存在**的断裂（仓内目前接线是对的，没有现症）；
  R9 钉的是本轮**实测的第二处**：5 个面板引用 9 个空白指标，原先没有一个面板有 description。
  前两种情况**都不会让 promtool 或 Prometheus 的健康端点报错**（实测：`rule_files` 落空时进程 Ready、
  `/api/v1/rules` 返回 0 组），而它们决定了切换窗口那块屏上到底有没有东西。读数和复现命令见 `docker-v2/README.md` §8。

§3 侧同时量出**这张表自己偏大**（现读口径：把 §3 的反引号名逐个去规则/看板/k8s 门禁/发布门禁四个面里找）：
35 行声明里只有 18 个名字真被下游点名，其余 17 个只有读数、没有任何判据。其中
`feige_v2_inbox_unprocessed`、`feige_v2_outbox_publish_total`、`feige_v2_inbox_duplicate_total`
**已经有发射点**，缺的是阈值——`inbox_unprocessed` 该不该有判据需要一个口径（近似值的消费滞后 ≠
事实错乱），登记在台账 §29.17 待拍；剩下 14 个是"既不发射也没人查"，只挂在 §3 等于空头契约。
§3 保留全量声明不删（它是命名契约），但**新增指标必须同时写清消费方**，否则只是在扩表。

最后一条与本节无关但同轮抓到：`v2-alerts.yml` 里 `V2InboxPayloadConflict` 曾有同名同标签的两份副本
（10m 在 money 组、5m 在 event-bus 组）。真进程实测 Prometheus 照样 25 条全收、`health` 全 ok，
所以它不是"装载失败"，是**同一个 P0 被两条规则各点一次名**；而 `promtool check rules` 打印 `FAILED`
却仍退出 0 ⇒ 接进 CI 时必须断言输出里的 `SUCCESS`，只看退出码等于接了一条不会红的门禁。已合并成一条。

### 7.1 告警引用缺口逐名登记

以下条目是当前告警已经引用、但 Java 尚未注册的指标。每一行必须保留 owner、状态和消费告警，
直到实际发射点接入后再把状态改为 `✅ 已注册` 并由门禁复核；不能只在分类说明里写一个总数。

| 指标 | owner | 状态 | 消费告警/用途 |
|---|---|---|---|
| `feige_v2_payment_callback_received_total` | feige-web | 已注册 | `V2PaymentCallbackSignatureFailure` 分母 |
| `feige_v2_payment_callback_signature_failure_total` | feige-money | 已注册 | `V2PaymentCallbackSignatureFailure` 分子 |
| `feige_v2_payment_callback_unresolved_count` | feige-infrastructure | 已注册 | `EventBacklogGauges` 轮询 `payment_callback_inbox`（RECEIVED 按 channel） |
| `feige_v2_tenant_mismatch_total` | feige-web | 已注册 | `V2TenantMismatchRate` 分子 |
| `feige_v2_content_visibility_denied_total` | feige-content | 已注册 | `V2ContentVisibilityDeniedRate` 分子 |
| `feige_v2_content_reads_total` | feige-content | 已注册 | `V2ContentVisibilityDeniedRate` 分母 |
| `feige_v2_access_policy_cache_hit_total` | feige-content | 已注册 | `ContentAccessPolicy#policyOf` 快照缓存（hit/miss），策略事件显式失效 + 30s TTL 兜底 |
| `feige_v2_idempotent_replay_total` | feige-infrastructure | 已注册 | 五个幂等仓储的 REPLAY 分支（money/commerce/content/social/identity） |
| `feige_v2_ledger_entry_total` | feige-infrastructure | 已注册 | `JooqLedgerRepository#insertEntry`，按 source_type/direction |
| `feige_v2_ledger_balance_negative_total` | feige-money | 已注册 | `LedgerPosting#build` 负余额守卫，按账户类型 |
| `feige_v2_reconciliation_difference_total` | feige-money | 已注册 | `ReconciliationApplicationService` 差异检出，按差异类型 |
| `feige_v2_compensation_case_open` | feige-infrastructure | 已注册 | `EventBacklogGauges` 轮询 `compensation_case`（OPEN/IN_REVIEW 按 kind） |
| `feige_v2_durable_job_duration_seconds` | feige-platform | 已注册 | `DurableJobRunner` 单次执行计时（job_type 标签） |
| `feige_v2_outbox_attempts` | feige-platform | 已注册 | `OutboxPublisher` 每条事件的尝试次数分布（queue_name 标签） |
| `feige_v2_quota_exceeded_total` | feige-platform / feige-commerce | 已注册 | 媒体（owner/tenant）、二手、地址簿、导出配额拒绝点 |
| `feige_v2_external_call_duration_seconds` | feige-infrastructure | 已注册 | `WechatPayGateway` 传输出口（provider/outcome 标签） |
| `feige_v2_external_call_circuit_open` | feige-infrastructure | 已注册 | `WechatPayGateway` 的 Resilience4j 传输层熔断器状态 |
| `feige_v2_ai_usage_charged_total` | feige-platform | 已注册 | `AiApplicationService` 扣费/退款落库成功点（CHARGED/REFUNDED） |
| `feige_v2_ws_delivery_dropped_total` | feige-infrastructure | 已注册 | `InMemoryRealtimeDelivery` 三条退队分支（no_session/session_gone/queue_full） |
| `feige_v2_ws_relay_cross_instance_total` | feige-infrastructure | 已注册 | `RedisChatFanoutPublisher/Subscriber` 跨副本扇出（success/failure/delivered） |
| `feige_v2_dead_letter_total` | feige-infrastructure | 已注册 | `V2DeadLetterOpen`；死信新增计数，按 `source_table`/`event_type` 分组 |
| `feige_v2_inbox_payload_conflict_total` | feige-platform | 已注册 | `V2InboxPayloadConflict`；同一 `eventId` 出现不同 `payload_hash` |
| `feige_v2_outbox_batch_healthy` | feige-platform | 已注册 | `V2OutboxBatchUnhealthy`；最近 Outbox 批次健康状态（1/0） |


> 并行轮（L8，2026-09-21）另从 `check-metrics-contract.mjs` 的 C6 视角对同一批缺口做了逐名归属
> （打点位置/待补/待实现三态），整节保留在本文 §9——两节是同一事实的两个门禁视角，
> 集成后以哪份为准按门禁对齐结果拍板。

## 8. 告警怎么到人手上（当前真实状态，别把清单当成已接通）

本文前面所有"立刻通知 / 值班按处置表关写入口"的前提是：**告警真的会落到某个人手上**。这一节写清
这条链在仓内的实现程度，因为它是最容易"看起来齐了"的一块。

```
Prometheus（docker-v2/monitoring/prometheus.yml 的 alerting 段）
  → Alertmanager（docker-v2/monitoring/alertmanager.yml，按 severity 分流）
    → alertbridge:8060/dingtalk/{default,critical}（docker-v2 内网服务）
      → 钉钉机器人（URL/签名密钥通过 ALERT_DINGTALK_* 注入，不写入仓库）
```

现读事实（三个面，全部可复核）：

| 事实 | 读数 |
|---|---|
| `alertbridge` 在 `docker-v2/docker-compose.yml` 的服务里吗 | **在**，并通过 `depends_on: condition: service_healthy` 保护 Alertmanager 启动 |
| 缺少真实 webhook 时 | bridge `/ready` 返回 503，Alertmanager 不启动；部署明确失败，不允许静默丢告警 |
| 结构校验 | CI 一步 `amtool check-config`（镜像与 compose 对齐 `prom/alertmanager:v0.27.0`）；实测真配置 SUCCESS/exit 0、把 `4h` 写成 `4hours` FAILED/exit 1 |
| **路由行为**（不是"配置装载得起来"） | `node scripts/v2/prove-alert-delivery.mjs` 真起一份 alertmanager + 一个只记账的 `alertbridge` 替身，POST 两条真标签告警，11 条断言全绿（见下）；CI `v2-purity` 末步常驻跑 |

**这个脚本证明了什么、没证明什么**（把线划清，别拿它当"告警已接通"）：

* 证明：仓里那份配置在真 alertmanager v0.27.0 上装载并答 `/api/v2/receivers` = `["v2-critical","v2-default"]`；
  critical 落 `/dingtalk/critical`、warning 落 `/dingtalk/default`（即 severity 分流不是写在注释里的愿望）；
  payload 的 `receiver` 由子路由算出；R12 钉的 `runbook_url` **跟着告警走到了出口**；
  以及下面那条 `equal: []` 抑制面——推入 `V2BackendReadinessFailing` 后，一条与后端可达性无关的
  warning 的 `/api/v2/alerts` 状态从 `active` 变 `suppressed`（`inhibitedBy` 1 条），同一条 critical 不变。
* 仍需 staging 证明：真 IM 机器人收没收到（需要真实 token/密钥）；本仓单测覆盖 bridge 的签名、重试、失败恢复和并发上限，
  但不替代真实出口验收。真链路里 Prometheus 附的 `external_labels`（本脚本不经 Prometheus 直投 Alertmanager）也需 staging 复验。
* 判别力三发实测：把 critical 的出口主机改成网络上不存在的名字 ⇒ 4 处红 + exit 1；发出的告警不带
  `runbook_url` ⇒ 只有那一处红；把 `equal: []` 收窄成 `equal: [alertname]` ⇒ 只有抑制那一处红。
  变异跑的是配置/脚本的**副本**（`W7_AM_FILE` 指过去），仓里原件逐字节未动。

**结论与要求**：仓内 `alertbridge` 已实现并接入 Compose，但 `up -d` 起来的这套栈仍**不能**单凭静态配置被当作
"有告警值守"。切换窗口（Task 15）之前必须在 staging 注入真实钉钉凭据并留一次真实投递证据；若暂不接入真实 IM，
则改为**人工盯看板**并在
`docs/operations/RELEASE-AND-ROLLBACK.md` 里写明由谁盯、盯哪块屏。§4 的"是否关写入口"那一列在没有人被叫醒时
等于没有——这条不要靠"清单里有 alertmanager 服务"来放心。
"留一次真实投递证据"现在分两半：路由/出口/抑制那一半有上面这个脚本作为**可重跑**的证据（不必再靠某人手点一次
留截图）；剩下的只有"真 IM 那一跳"——那需要真 token 与真机器人，仍要在有出口通道的环境里跑一次，
并把 `alertmanager` 的 `/api/v2/alerts` 读数与 IM 侧收条一并归档。

另两处现读形状，写下来免得被当成"配好了"：

* 抑制规则 `source_matchers: [alertname = "V2BackendReadinessFailing"]` + `target_matchers: [severity = "warning"]`
  + `equal: []` ⇒ 后端 readiness 告警活跃期间，**所有** warning 都被抑制（`equal` 为空即不按任何标签配对）。
  被一起抑制掉的包括 `V2RestoreDrillOverdue`、`V2DeadLetterOpenBacklog` 这类与后端可达性无关的 warning。
  这是刻意的"别让派生指标淹掉资金信号"，但影响面比注释里那句话大，谁要收窄就往 `equal` 里加标签。
  **影响面已实测**（不是从 `equal: []` 推的）：见上面那条脚本判据；收窄的写法也测过了——
  `equal: [alertname]` 下那条无关 warning 保持 `active`，即"只抑制同一种告警"确实生效。
  要不要收窄是 owner 口径（资金信号 vs 漏报 warning），本轮**没有**改配置。
* `receivers` 只有 webhook 一种出口，没有邮件/短信兜底。


## 9. 实现待补（逐名归属）

门禁 `scripts/v2/check-metrics-contract.mjs` 会把三样东西对齐：第 3 节的契约名、
`server-v2` 里的实际注册、`docker-v2/monitoring/rules/v2-alerts.yml` 里被引用的名字。
其中判据 C6 要求：**每个"被告警引用但尚未注册"的名字都必须出现在本节**——只报"还差 N 条"
这个数，第二天就没人知道差的是哪几条。

状态只有三种：`✅ 已注册` / `待补` （有现成打点位置） / `待实现` （**本仓当前没有可打的位置**，
得先有查询或先有机制本身）。第三类不是"忘了打点"，不要按"补一行代码"的规模排期。

### 9.1 事件与任务链路（3.1）

| 指标 | 模块 | 打点位置（现有类#方法:行） | 状态 |
|---|---|---|---|
| `feige_v2_outbox_pending_count` | feige-infrastructure | `EventBacklogGauges#outboxPendingCount`；`OutboxRepositoryJooq#countPendingByQueue:165` | ✅ 已注册；按 `queue_name`/`priority` 分组统计非终态 Outbox |
| `feige_v2_outbox_oldest_pending_seconds` | feige-infrastructure | `EventBacklogGauges#outboxOldestPendingSeconds`；`OutboxRepositoryJooq#oldestPendingCreatedAt:153` | ✅ 已注册；按最老非终态事件计算年龄 |
| `feige_v2_outbox_batch_healthy` | feige-platform | `MicrometerEventBusMetrics#outboxBatchHealthy`；`OutboxPublisher#publishBatch` | ✅ 已注册；最近批次无死信为 1，否则为 0 |
| `feige_v2_outbox_publish_total` | feige-platform | `OutboxPublisher#publishBatch`：`transport.send(event.queueName(), ...)` 在 `:54`，失败 catch 在 `:55` | 待补：`queue_name` 只在 `:54` 这一行有意义，`publishBatch` 返回的 `Outcome`(`:98`) 只有 claimed/published/retried/dead/lost 五个总数，带不出队列维度 |
| `feige_v2_outbox_attempts` | feige-platform | `OutboxPublisher#publishBatch`：成功/重试/死信三条终局都记 `event.attempts()` 分布（`queue_name` 标签） | ✅ 已注册 |
| `feige_v2_dead_letter_total` | feige-infrastructure | `MicrometerEventBusMetrics#deadLetter`；`JooqDeadLetterRepository#append:64`（`SOURCE_TABLE:38`、`EVENT_TYPE:40` 都是它的列） | ✅ 已注册；OUTBOX/INBOX 事件进入死信时计数，MQ 侧仍由 Rabbit DLX 承担 |
| `feige_v2_dlq_open_count` | feige-infrastructure | `JooqDeadLetterRepository#findOpen:87` | **待实现**：该方法带 limit 且返回行，没有 `COUNT`、没有按 `event_type` 分组 |
| `feige_v2_inbox_duplicate_total` | feige-platform | `InboxConsumerTemplate:77-79`（`insertIfAbsent` 返回 false 就是主键重复投递） | 待补 |
| `feige_v2_inbox_payload_conflict_total` | feige-platform | `MicrometerEventBusMetrics#inboxPayloadConflict`；`InboxEvent#assertSamePayload:82`（唯一调用点 `InboxConsumerTemplate:62`） | ✅ 已注册；P0 同 eventId 不同 payload_hash |
| `feige_v2_durable_job_state` | feige-platform | `EventBacklogGauges#durableJobState`；`DurableJobRunner#runBatch:65`（分支 `:81`/`:85`/`:89`/`:92`） | ✅ 已注册；按 `job_type`/`state` 发布未收敛状态。`state="STALLED"` 总值序列（O-02）另由 `JooqEventBacklogProbe#durableJobsStalled` 委托 `JooqDurableJobRepository#countStalled` 喂同一 gauge——该口径在生产零调用的问题就此收口 |
| `feige_v2_durable_job_revive_total` | feige-money | `JooqMoneyDurableJobRepository#schedule` 撞键复活分支（仅 `revived == 1` 即真正更新到 FAILED 行时计数；经 `V2Metrics#durableJobRevived` 端口由 `MicrometerV2Metrics` 发射） | ✅ 已注册（O-02） |
| `feige_v2_durable_job_duration_seconds` | feige-platform | `DurableJobRunner#runBatch`：每个任务处理前后用 `TimeProvider` 取起止差（Timer，`job_type` 标签） | ✅ 已注册 |

### 9.2 资金与账本（3.2）

| 指标 | 模块 | 打点位置 | 状态 |
|---|---|---|---|
| `feige_v2_ledger_imbalance_total` | feige-money | `LedgerPosting#build`（`:75` 无腿、`:80` 币种、`:87` 借贷不等）；`DUPLICATE_EVENT` 在 `JooqLedgerRepository#replayOrDuplicate` | 待补：critical 且关写入口 |
| `feige_v2_ledger_entry_total` | feige-infrastructure | `JooqLedgerRepository#insertEntry`：分录 INSERT 成功后按 `source_type`/`direction` 计数 | ✅ 已注册 |
| `feige_v2_ledger_balance_negative_total` | feige-money | `LedgerPosting#build` 的 `next.isNegative()` 守卫，抛错前按账户类型计数 | ✅ 已注册 |
| `feige_v2_payment_callback_received_total` | feige-web | `PaymentCallbackController#wechatPay:43` | 待补：这是唯一在验签**之前**记"收到量"的点，写别处就把重复回调丢了。消费方 V2PaymentCallbackSignatureFailure 的**分母** |
| `feige_v2_payment_callback_signature_failure_total` | feige-money | `PaymentApplicationService#handleCallbackInTx`（SIGNATURE `:310`、MERCHANT `:315`、CHANNEL `:320`、AMOUNT `:325`）；早退路径在 `PaymentCallbackApplicationService:65` | 待补：两处都要，否则分母与分子不来自同一条链。消费方 V2PaymentCallbackSignatureFailure 的**分子**（critical、关写入口）；该比率**两端都缺**，只补这一条它仍恒不响 |
| `feige_v2_payment_callback_unresolved_count` | feige-infrastructure | `JooqEventBacklogProbe#paymentCallbacksUnresolvedByChannel`（`process_state=RECEIVED` 按 channel），由 `EventBacklogGauges` 每 15s 刷新 | ✅ 已注册 |
| `feige_v2_reconciliation_difference_total` | feige-money | `ReconciliationApplicationService#reconcilePaymentOrderInTx` 的差异循环，按差异类型计数 | ✅ 已注册 |
| `feige_v2_compensation_case_open` | feige-infrastructure | `JooqEventBacklogProbe#compensationCasesOpenByKind`（OPEN/IN_REVIEW 按 kind），由 `EventBacklogGauges` 刷新 | ✅ 已注册 |

### 9.3 租户与访问策略（3.3）

| 指标 | 模块 | 打点位置 | 状态 |
|---|---|---|---|
| `feige_v2_http_requests_total` | feige-web | `V2MetricsFilter#doFilterInternal` | ✅ 已注册（`route` 取路径模板，`errorCode` 由四个错误产生点写进请求属性） |
| `feige_v2_tenant_mismatch_total` | 三域各一处 | content `AccessPolicyEngine:79`、commerce `TradeApplicationService:316`、identity `IdentityApplicationService:446` | 待补：没有单一漏斗。若改为在 `RestErrorHandler#onDomain:41` 统一打点，`domain` label 只能从 route 反推——两种取舍请先定口径。消费方 V2TenantMismatchRate 的**分子**（critical、关写入口）；其分母 `feige_v2_http_requests_total` 已注册，所以这条告警今天只差分子 |
| `feige_v2_content_visibility_denied_total` | feige-content | 单一漏斗 `ContentAccessPolicy#canRead:67`；`reason` 细节在 `:187` 与 `AccessPolicyEngine:76-84`/`:97`/`:103` | 待补。消费方 V2ContentVisibilityDeniedRate 的**分子** |
| `feige_v2_content_reads_total` | feige-content | `ContentOutletService#detail:85`、`#list:136`、`#search:162`；feed 在 `ContentApplicationService#feed:363`、`#profileFeed:357` | 待补：V2ContentVisibilityDeniedRate 的**分母**（该告警分子 `content_visibility_denied_total` 也还没注册，两端各一处） |
| `feige_v2_access_policy_cache_hit_total` | feige-content | `ContentAccessPolicy#policyOf` 的按租户快照缓存（hit/miss）；`accessPolicy.changed` 消费方提交后显式 `invalidatePolicy`，5s TTL 兜底 | ✅ 已注册 |
| `feige_v2_cursor_decode_failure_total` | feige-kernel → 调用方 | 抛点 `CursorCodec:53`（另有 `:57`/`:62`/`:68`/`:72`/`:78`/`:85`），但 `surface` 不在那里 | 待补：要打点必须在调用方 `ContentValues:118`、`MoneyValues:89` |
| `feige_v2_idempotent_replay_total` | feige-infrastructure | 五处：money `reserve`/commerce `tryClaim`/content `start`/social `start`/identity `tryReserve` 的重放分支，各自带 `scope` 标签 | ✅ 已注册 |
| `feige_v2_write_frozen` | feige-web | `V2WebConfiguration#writeFrozenGauge` 绑 `WriteGate#frozen()` | ✅ 已注册（切换窗口四块看板之一） |

### 9.4 实时与外部依赖（3.4）

| 指标 | 模块 | 打点位置 | 状态 |
|---|---|---|---|
| `feige_v2_ws_online_sessions` | feige-infrastructure | `InMemoryRealtimeDelivery#localSessionCount:182`（`sessions.size()`） | 待补但**语义不等于契约**：这是本实例计数，契约要的是"全集群（Redis 路由表聚合）"，而 `routes`/`sessions` 都是本进程的 `ConcurrentHashMap`（`:56-57`），跨实例聚合今天不存在 |
| `feige_v2_ws_delivery_p99_seconds` | — | 无 | **待实现**：没有"发送→接收"时延可取。该类里唯一的 `System.currentTimeMillis()` 在 `:254`，那是队列满时的等待上限，不是投递耗时 |
| `feige_v2_ws_relay_cross_instance_total` | feige-infrastructure | `RedisChatFanoutPublisher#tryFanout`（success/failure）与 `RedisChatFanoutSubscriber#forward`（delivered）；跨副本转发已由 Redis pub/sub 扇出落地 | ✅ 已注册 |
| `feige_v2_ws_delivery_dropped_total` | feige-infrastructure | `InMemoryRealtimeDelivery#deliver` 三条退队分支（`no_session`/`session_gone`/`queue_full`） | ✅ 已注册 |
| `feige_v2_external_call_duration_seconds` | feige-infrastructure | `WechatPayGateway#send`（`exchange`/`exchangeAbsolute` 的唯一出口），按 provider/outcome 计时；其余桩适配器无真实调用可计时 | ✅ 已注册（真实调用面仅 wechat） |
| `feige_v2_external_call_circuit_open` | feige-infrastructure | `WechatPayGateway` 的 Resilience4j `CircuitBreaker`（传输层失败 50%/20 窗口/10 最小样本），状态转移写入 Gauge；OPEN 时请求不发出、按未受理快速失败 | ✅ 已注册 |
| `feige_v2_ai_usage_charged_total` | feige-platform | `AiApplicationService`：正常扣费/恢复扣费落库成功记 CHARGED，退款落库成功记 REFUNDED | ✅ 已注册 |

### 9.5 限流与配额（第 6 节引入的两个名字）

| 指标 | 模块 | 打点位置 | 状态 |
|---|---|---|---|
| `feige_v2_rate_limit_rejected_total` | feige-web | `V2RateLimitFilter#reject` | ✅ 已注册 |
| `feige_v2_quota_exceeded_total` | feige-platform / feige-commerce | 媒体（owner/tenant）、二手发布/重上架、地址簿四条业务配额拒绝点，按 kind 分组 | ✅ 已注册 |

> 另：第 6 节的边缘层那一行写的是 `feige_v2_http_requests_total{status="429",layer="edge"}`。
> nginx 的 `limit_req` 不产 Prometheus 序列，这一行在 Java 侧无法满足（`layer` 也不在第 3 节的
> label 列表里）。要么改告警去用 nginx exporter 的指标名，要么把这条从契约里改掉——**需要先定口径**，
> 本轮只登记不擅改。

### 9.6 其它

| 需要 | 位置 | 状态 |
|---|---|---|
| MDC 四字段（traceId/tenantId/actorId/eventId） | `application.yml` 的日志 pattern | ✅ 已在（VC-171 实测） |
| actuator 暴露 `health/liveness`、`health/readiness`、`prometheus` | `server-v2/feige-bootstrap` 配置 | ✅ 已在；`readiness` 分组显式含 `db,redis,rabbit` |
| Gauge 类指标需要一个周期发布者 | 三个 `@Scheduled` 全在 `feige-bootstrap/.../bootstrap/event/`：`OutboxDispatcher#dispatchDue:54`、`MoneyJobDispatcher#drainDueJobs:102`、`PlatformJobDispatcher#drainDueJobs:64`（全仓无 `@Cron`） | 待补：7.1/7.2/7.4 里所有 Gauge 都落在这三处之一，别各起一个 |

## Alert proof evidence

`node scripts/v2/prove-alert-delivery.mjs` writes a timestamped
`audit-evidence/alerts/<UTC timestamp>/manifest.json`. The Docker-backed
Alertmanager and local `alertbridge` assertions are recorded as
`local_classification=VERIFIED` when they pass, but the manifest remains
`classification=BLOCKED_EXTERNAL_DEPENDENCY`, `verified=false`, and
`production_proof=false` until a real IM/SMS/email endpoint is exercised with
production credentials. A local sink is never production delivery evidence.
