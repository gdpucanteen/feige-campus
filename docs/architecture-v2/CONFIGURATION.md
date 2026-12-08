# CONFIGURATION —— V2 环境变量与 profile 说明

本文覆盖 `docker-v2/` 与 `k8s-v2/` 用到的**全部**配置项，以及它们与仓库根 `.env.example`（V1 口径）的差异。
消费方是 V2 的 Spring Boot 装配（`server-v2/feige-bootstrap`）、边缘（nginx/ingress）、中间件与备份脚本。

## 1. 注入原则

1. 凭据（口令、密钥、DSN、token）只由 Secret/KMS 注入：
   * compose：`--env-file docker-v2/.env`（`.env` 不进 Git，模板 `docker-v2/.env.example` 只有占位符）；
   * k8s：`envFrom.secretRef: feige-v2-backend-secret`，模板见 `k8s-v2/base/backend-secret.example.yaml`（**不列入 resources**）。
2. 禁止出现的位置：镜像层、Git、日志、命令行参数（口令走 `MYSQL_PWD`/`REDISCLI_AUTH` 环境变量）、
   Pod `env.value`（只允许 `valueFrom`）。
3. 缺失即拒绝启动：V2 compose 对 `:?` 变量在 `docker compose config` 阶段就会报错（fail-closed），
   避免"少配一个密钥但服务照常起来、只是鉴权形同虚设"。
4. 环境相关但不敏感的值放 ConfigMap。但注意两个**已删除的幽灵键**不得再写回：
   `TRUSTED_PROXY_PREFIXES`（V2 全仓无消费方，XFF 信任走 `native` + `internal-proxies`）
   与 `PAYMENT_CALLBACK_IP_WHITELIST`（V1 的 `PaymentCallbackIpFilter` 未迁入）；
   2026-10-20 审计 R-07 已把 k8s 两个 overlay 里残留的注入删干净。

## 2. Profile

V2 只有两套 Spring profile：`dev`（本地/测试，允许放宽 TLS、开 Springdoc）与 `prod`。

| 部署环境 | SPRING_PROFILES_ACTIVE | 说明 |
|---|---|---|
| docker-v2（本地/staging） | `prod` | 与线上同 profile，避免"profile 静默不生效"造成的环境差异 |
| k8s staging | `prod` | 差异全部由 ConfigMap 表达（副本、域名、日志级别、Springdoc） |
| k8s production | `prod` | — |

历史口径里的 `sharding` profile 在 V2 不再使用（V2 数据库为独立库 `feige_campus_v2`，
分库分表评估属阶段 7，未启动前不要预留变量）。

## 3. 变量清单

「prod 必填」= 缺失时生产形态必须拒绝启动或明确降级；来源列说明值从哪里来。

### 3.1 部署形态

| 变量 | prod 必填 | 来源 | 说明 |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | 是 | ConfigMap | 恒 `prod` |
| `SERVER_PORT` | 否 | ConfigMap | 8082 |
| `IMAGE_TAG` | 是（compose） | CI | **禁止 `latest`**；`blue-green-deploy.ps1` 会拒绝未钉版本的镜像 |
| `TZ` | 是 | ConfigMap | `Asia/Shanghai`，与 DB `default-time-zone='+08:00'` 一致 |
| `JAVA_OPTS` | 否 | ConfigMap | 需与容器 memory limit 匹配（堆 ≤ limit 的 60%） |
| `LOG_LEVEL` | 是 | ConfigMap | prod `info`；debug 仍受 PII 禁则约束（OBSERVABILITY.md 2.1） |
| `SPRINGDOC_ENABLED` | 是 | ConfigMap | prod 必须 `false`（契约由 OpenAPI 导出物提供，不靠线上文档端点） |

### 3.2 数据库（V2 独立库）

| 变量 | prod 必填 | 来源 | 说明 |
|---|---|---|---|
| `SPRING_DATASOURCE_URL` | 是 | ConfigMap | 库名固定 `feige_campus_v2`；**V2 进程不得连接任何旧库** |
| `SPRING_DATASOURCE_USERNAME` | 是 | ConfigMap | `feige_v2_app`（最小权限，见 `docker-v2/mysql/primary/init/01_create_v2_users.sh`） |
| `SPRING_DATASOURCE_PASSWORD` | 是 | **Secret/KMS** | 对应 `.env` 的 `FEIGE_APP_PASSWORD` |
| `MYSQL_ROOT_PASSWORD` | 是（自建） | Secret | 仅容器 initdb 用；生产托管实例不需要 |
| `FEIGE_APP_PASSWORD` | 是 | Secret | 应用/只读/备份账号（演练与对账用 `feige_v2_ro`） |
| `MYSQL_REPLICATION_PASSWORD` | 启用主从时 | Secret | `feige_v2_replicator`；仅 `mysql-ha` profile 需要 |
| `FLYWAY_*` / `SPRING_FLYWAY_*` | 否 | 默认 | V2 从空库建 full schema（当前 head 由 `server-v2/feige-bootstrap/.../db/migration/V*.sql` 决定，脚本动态读取，不硬编码版本）；迁移失败必须修复后重跑，**禁止跳版本** |

### 3.3 Redis / RabbitMQ

| 变量 | prod 必填 | 说明 |
|---|---|---|
| `SPRING_DATA_REDIS_HOST` / `_PORT` | 是 | — |
| `REDIS_PASSWORD` / `SPRING_DATA_REDIS_PASSWORD` | 是（Secret） | compose 里同一变量既给 `redis-server --requirepass` 也给健康检查的 `REDISCLI_AUTH` |
| `SPRING_RABBITMQ_HOST` / `_PORT` / `_USERNAME` | 是 | — |
| `RABBITMQ_USER` / `RABBITMQ_PASSWORD` | 是（Secret） | broker 默认账号；V2 队列/交换机由 `docker-v2/rabbitmq/definitions.json` 声明 |
| `SPRING_RABBITMQ_LISTENER_SIMPLE_RETRY_STATEFUL_ENABLED` | 是 | 与 outbox 租约 + `x-delivery-limit` 配合；**V2 队列无 TTL**，过期即丢与"资金事件不得丢失"冲突 |

队列名由 `server-v2/feige-contracts/.../event/EventKind.java` 的 `queueName()` 决定：
`feige.v2.{money,trade,notify,search,cache,stats,ai,job}.queue`。
`scripts/v2/verify-deploy.ps1` 会把 EventKind 的 `Category` 枚举与 `definitions.json` 对账，防止两侧漂移。

#### 3.3.1 事件传输与 Outbox 分发（2026-09-19 接线新增）

| 变量 | prod 必填 | 默认值与 fail 行为 | 消费方 |
|---|---|---|---|
| `EVENTS_TRANSPORT` | **是（prod 必须显式 `rabbit`）** | `memory`（`feige.v2.events.transport`）。`memory` 表示"进程内投递即成功、重启即丢"，**只适用于本地/单机**；`rabbit` 走持久化 + mandatory 的 `RabbitEventPublisher`；未知取值让上下文刷新失败（fail-closed，绝不静默落回 memory） | `V2InfrastructureConfiguration#eventTransport` |
| `V2_OUTBOX_WORKER_ID` | 否（多副本强烈建议） | 空 → 启动期生成 `outbox-<随机>`（`feige.v2.events.outbox.worker-id`）。这是 outbox 租约的署名，多副本必须逐副本互异（k8s 注入 Pod 名），否则两副本会互相顶掉对方租约 | `V2OutboxDispatcherConfiguration` |

配套纯 yml 项（不进 env 清单，随 `application.yml` 默认值生效）：
`feige.v2.events.outbox.{batch-size=100, lease=30s, max-attempts=8, poll-interval=500ms}` 由
`OutboxDispatcher`（`@Scheduled` fixedDelay，需 `@EnableScheduling`，已在 `FeigeV2Application`）消费。
死信落 `dead_letter_event` 表（`JooqDeadLetterRepository`），不得静默丢弃。

### 3.4 Elasticsearch —— 双条件启用

| 变量 | 说明 |
|---|---|
| 条件一 | 基础设施要有 ES：compose 需 `--profile es` 起 `elasticsearch` 容器；k8s 需中间件命名空间里有 ES |
| 条件二 | `ES_ENABLED=true` |
| 结果 | 两个条件都满足才走 ES 搜索；**缺任一条件即降级为 DB 读路径**（不报错，容易误判"搜索已生效"） |
| `ES_URIS` / `ES_USERNAME` / `ES_PASSWORD` | 连接与管理员口令（Secret） |
| `ES_APP_PASSWORD` | V2 应用账号口令；创建方式同 V1（应用账号 ≠ elastic） |
| `HTTP_SSL_INSECURE` | 仅自签证书的开发环境可 `true`；**prod 必须 false**，否则 TLS 校验被绕过 |

### 3.5 应用密钥（全部 Secret/KMS）

| 变量 | 用途 | 备注 |
|---|---|---|
| `JWT_ACCESS_SECRET` / `JWT_REFRESH_SECRET` | 令牌签发 | ≥32 字节且需**足够熵**（V1 审计指出只校验长度；V2 要求生成用 `openssl rand -base64 48`） |
| `PHONE_HMAC_SECRET` | 手机号 HMAC 索引 | 轮换必须双版本并存，否则 `phone_hmac_index` 全量失效（恢复演练会校验可定位性） |
| `ANON_PERSONA_SECRET`（后端读 `feige.v2.security.anon.persona-secret`） | 匿名 persona 昵称/头像派生种子（HMAC-SHA256，V138） | ≥32 字节；**缺省（空）= fail-closed**：匿名发帖/评论在写路径显式 `CAPABILITY_NOT_CONFIGURED`(503) 拒绝，非匿名发布不受影响。配置但弱于 32 字节在启动期即失败（`V2ContentConfiguration#wireAnonymousPersonaSecret`）。轮换只影响"重派生"身份（存量读兜底/未固化行），已写入 `anon_alias/anon_avatar_key` 列的固化 persona 不随轮换变化 |
| ~~`RSA_PRIVATE_KEY`~~ | — | **不存在这条控制**（2026-10-13 清理，登记 X-14）：V2 全仓没有任何消费方（唯一 RSA 用途是微信商户私钥 `WECHAT_MERCHANT_PRIVATE_KEY_PEM`）。V1 的"敏感字段传输解密"未迁入；真落地时随实现加回，别再填这个占位值 |
| `SCHOOL_ENCRYPT_AES_KEY` | 学校配置等字段加密 | AES-256 |

### 3.6 支付渠道与回调

| 变量 | prod 必填 | 说明 |
|---|---|---|
| `WECHAT_PAY_ENABLED` | 是 | 不开即整条渠道 503 fail-closed；compose/k8s 都必须显式传，yml 默认 false |
| `WECHAT_APP_ID` / `WECHAT_MCH_ID` / `WECHAT_MCH_SERIAL_NO` | 是 | 商户身份；回调商户号不一致直接拒（`PAYMENT_CALLBACK_MERCHANT_MISMATCH`）。`WECHAT_APP_SECRET` 后端**没有**这个属性——小程序无感登陆口令是另一枚 `FEIGE_V2_IDENTITY_WECHAT_APP_SECRET`（本表尚未单列这一行，属文档缺口，键名以 application.yml 的占位符为准） |
| `WECHAT_API_V3_KEY` | 是 | Secret，32 字节 |
| `WECHAT_MERCHANT_PRIVATE_KEY_PEM` / `WECHAT_PLATFORM_CERT_PEM` | 是 | **内联 PEM/base64 值**，不是文件路径：V2 不给容器挂密钥文件，`WECHAT_CERT_PATH` / `WECHAT_PRIVATE_KEY_PATH` 是 V1 遗留键名，后端读不到且不会报错（application.yml 有明文警告） |
| `PAYMENT_CALLBACK_URL` → `WECHAT_NOTIFY_URL` | 是 | **必须指向 V2 边缘的 `/api/v2/callbacks/**` 前缀**；切换窗口内渠道侧一次性改到 V2，无双跑。compose 用运营名 `PAYMENT_CALLBACK_URL` 并映射到后端读的 `WECHAT_NOTIFY_URL`；**k8s envFrom 没有映射能力，ConfigMap 里必须直接写 `WECHAT_NOTIFY_URL`** |
| `PAYMENT_CALLBACK_REFUND_URL` → `WECHAT_REFUND_NOTIFY_URL` | 是 | 同上 |
| `PAYMENT_CALLBACK_TRANSFER_URL` | 否 | 后端还没有 transfer-notify-url 属性，填了不参与验签路由（因此不进 verify-deploy 必需清单） |
| `TIANQUE_PAY_ENABLED` / `TIANQUE_MCH_ID` / `TIANQUE_MCH_KEY` | 启用天阙时 | 天阙只有回调半区（MD5 历史协议）。compose 侧运营名是 `TIANQUE_MERCHANT_KEY`，映射到 `TIANQUE_MCH_KEY`；k8s 直接写 `TIANQUE_MCH_KEY` |
| ~~`PAYMENT_CALLBACK_IP_WHITELIST`~~ | — | **不存在这条控制**：V1 的 `PaymentCallbackIpFilter` 未迁入 V2，application.yml 的 prod 段明写"配了也没有实现读它"。当前把关只有平台证书验签（未配置即 503，报文不进收件箱）；要按源 IP 收口须在入口层做——compose 侧 nginx `location ~ ^/api/v2/callbacks/` + `callback-ip.inc`，k8s 侧用 ingress-nginx 白名单注解 |

### 3.7 身份（V71/V72：登录验证码与找回）

| 变量 | 缺省 | 说明 |
|---|---|---|
| `feige.v2.identity.captcha-required` | `true` | 登录图形验证码闸。生产/staging 保持缺省；唯一合法 false 场景是集成测试台架（`V2EndToEndFixture`）。验证码一次性（答对答错都作废），存储 `auth_captcha`（V71）。compose `.env` 不需要变量——Spring 缺省即 true，**加一行 false 才是显式决策** |

密保找回无开关：`account_security_question` / `auth_reset_challenge`（V71）随迁移生效；未登记密保的账号
走找回得 409 `AUTH_SECURITY_QUESTION_REQUIRED`（显式引导找管理员）。细粒度 RBAC 表（V72）同理无开关，
模型/扩展/运维见 `RBAC-AND-RECOVERY.md`。

### 3.8 边缘与限流

| 变量 | 缺省 | 说明 |
|---|---|---|
| `feige.v2.identity.captcha-required` | `true` | 登录图形验证码闸。生产/staging 保持缺省；唯一合法 false 场景是集成测试台架（`V2EndToEndFixture`）。验证码一次性（答对答错都作废），存储 `auth_captcha`（V71） |
| `feige.v2.identity.wechat.app-id` / `app-secret` | 空 | 微信登陆渠道；缺失时 `wechatSession` 503 fail-closed（与找回无关，列出防混淆） |

密保找回无开关：`account_security_question` / `auth_reset_challenge`（V71）随迁移生效；未登记密保的账号
走找回得 409 `AUTH_SECURITY_QUESTION_REQUIRED`（显式引导找管理员）。细粒度 RBAC 表（V72）同理无开关，
见 `RBAC-AND-RECOVERY.md`。

### 3.8 边缘与限流

| 变量 | prod 必填 | 说明 |
|---|---|---|
| ~~`TRUSTED_PROXY_PREFIXES`~~ | — | **不存在这个开关**（2026-10-13 清理）：V2 全仓没有任何代码读它。XFF 采信由 `server.forward-headers-strategy=native` 启用的 Tomcat RemoteIpValve 承担（默认正则已覆盖 RFC1918 内网段），跨网段部署时用 `server.tomcat.remoteip.internal-proxies` 覆写——这是 yml 键不是环境变量。2026-10-18 由 `framework` 改回 `native`：Boot 的 framework 策略是 Spring ForwardedHeaderFilter，不校验可信代理、取 XFF 最左值，客户端可伪造来源 IP；nginx 侧同时把 XFF 覆写为 `$remote_addr`。compose 原先对它的 `:?` 强制要求已一并删除。**2026-10-20 审计 R-07**：k8s `overlays/production`（`REPLACE_ME_INGRESS_SERVICE_CIDR`）与 `overlays/staging`（`10.244.0.0/16`）里残留的注入已删除，k8s 侧现在也不存在该键 |
| `FEIGE_V2_WRITE_GATE_FILE` | 是（k8s） | 写闸门文件路径 `/etc/feige/v2/gate/enabled`，来源 ConfigMap `feige-v2-write-gate`；compose 形态由 nginx 的 `gate/write-enabled` 文件承担 |
| `FEIGE_V2_CUTOVER_PROBE_PATH` | 是 | `/api/v2/health/ready`（只读健康检查，开写判据） |
| `FEIGE_V2_MIGRATION_PROBE_PATH` | 是 | `/api/v2/admin/migrations/status`（只读迁移状态） |
| `WORKER_ID` | **V2 不需要** | V2 主键走 UUIDv7（见 `server-v2` V5 迁移注释），无雪花 workerId 冲突问题。V1 把它列为"sharding 多实例必填"，V2 若改回雪花 ID 必须重新设计唯一性下发方式 |

#### 3.7.1 限流兜底（2026-09-19 接线新增）

分层限流的存储事实在 `rate_limit_bucket` 表（Redis 热路径尚未接线，`RATELIMIT_BACKEND` 暂为预留位）。
过滤器 `V2RateLimitFilter` 注册在认证之后，按"路径 → 档位"规则清单取令牌：

| 配置 | 默认值 | 行为 |
|---|---|---|
| `feige.v2.ratelimit.enabled` | `true` | 总开关；`false` 时过滤器直通（连桶表都不碰），是存储故障时的人工逃生门 |
| `feige.v2.ratelimit.rules` | `[]`（空） | **默认不过滤任何路径**，只留机制。每条 `{path-prefix, scope}`：前缀以 `/` 结尾按目录匹配，否则精确路径（与认证公开集同一语义）；`scope` 必须在 `RateLimitPolicy` 档位目录内，配错会在首个请求上显式 500（不允许静默放行） |

失败语义：仓储拒绝（含同键 CAS 竞争耗尽）→ `429 RATE_LIMITED` + `Retry-After`；仓储故障（连接类）→
放行 + WARN（限流兜底不可用不拖垮全站）。桶 key 一律是主体 HMAC（`PHONE_HMAC_SECRET` + `rate-limit`
域前缀），IP/账号明文不进桶表。

### 3.9 观测与告警

| 变量 | 说明 |
|---|---|
| `MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE` | `health,info,metrics,prometheus`；**不要**暴露 `env`/`configprops`/`heapdump`（会把密钥打进转储） |
| `MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED` | `true`，否则 `/actuator/health/liveness|readiness` 不存在，三探针全断 |
| `MANAGEMENT_ENDPOINT_HEALTH_SHOW_DETAILS` | prod `when_authorized`；staging 可 `always` |
| `MANAGEMENT_METRICS_TAGS_application` / `_environment` / `_cluster` | 指标维度；**禁止把 tenantId/actorId 作为指标 label**（OBSERVABILITY.md 第 3 节） |
| `GRAFANA_ADMIN_PASSWORD` | 必填（V1 曾因默认 admin 被记为 P0） |
| `ALERT_DINGTALK_ENABLED` / `_WEBHOOK_URL` / `_SECRET` | 告警出口；token 只进 alertmanager 桥接容器的挂载配置，不进清单 |
| `SENTRY_DSN` | 可选；`send-default-pii` 必须保持 false |

### 3.10 备份与灾备

| 变量 | 说明 |
|---|---|
| `BACKUP_INTERVAL_SECONDS` | 默认 900s；直接决定全量 RPO 下限（见 RPO-RTO.md 第 3 节） |
| `BACKUP_RETENTION_DAYS` | 本地保留期；远端生命周期由桶策略管理 |
| `OBJECT_STORAGE_URI` / `OBJECT_STORAGE_ACCESS_KEY` / `OBJECT_STORAGE_SECRET_KEY` | 跨故障域副本。**为空时 `backup-v2.sh` 以退出码 3 结束**，即"本地产物不计为可用备份" |
| `PUSH_GATEWAY_URL` | 备份/演练时效指标出口（`v2_backup_last_success_timestamp_seconds` 等） |
| `V2_DRILL_MYSQL_PWD` | `restore-drill.ps1` 的隔离实例口令（变量名由 `-PasswordEnvVar` 指定，脚本内不含明文） |

### 3.11 运营概况页的两个可选数据源（2026-11-30 接线）

| 变量 | 说明 |
|---|---|
| `PROMETHEUS_URL` | 运营概况「集群」格的数据源：Prometheus HTTP API 基址（如 `http://prometheus:9090`）。消费方 `SystemHealthProbe#clusterFacts`。**留空 = 未接入**（`available=false` + 原因，页面显示未接入）；单次查询超时 600ms、结果缓存 30s，查询失败不阻塞页面其余格。prod 非必填，但要让集群格有数就必须配。compose 里默认同网 `http://prometheus:9090`，k8s 需在 overlays 的 ConfigMap 补同键 |
| `OSS_CAPACITY_BYTES` | 运营概况「图片存储」格的容量分母（桶配额，字节）。消费方 `SystemHealthProbe#storageFacts`。**默认 `0` = 自动探测**：先查该键，非 0 用配置值（`capacitySource=CONFIG`）；为 0 时从 `PROMETHEUS_URL` 读 `minio_cluster_capacity_usable_total_bytes`（`capacitySource=MINIO`，结果缓存 60s）；两者都没有才下发 `capacityBytes=0`、`usedPercent`/`projectedDaysToFull=null`（不拿 0 当"空桶"，也不除零）。prod 上用云 OSS（没有 MinIO 指标）时必须填真实套餐容量；用 MinIO 时留 `0` 即可 |

两者的准入默认值都刻意是"未接入/未配置"而不是"猜一个数"：面板上的空白代表事实缺失，不代表健康。

## 4. 与 `.env.example`（V1 口径）的差异要点

| V1 变量 | V2 处置 | 原因 |
|---|---|---|
| `DB_HOST` / `DB_PORT` / `DB_NAME` / `DB_USER` / `DB_PASSWORD` / `DB_USE_SSL` | **不再由应用拼装**，改为直接给 `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` | V1 靠 `application.yml` 把 5 个变量拼成 URL，任一处漏配就会连到旧库；V2 让 URL 只出现在一处，库名固定 `feige_campus_v2` |
| `DB_NAME=bbs_feige` | 变为 `feige_campus_v2` | V2 独立库（主执行文档 §7.1） |
| `WECHAT_NOTIFY_URL` / `WECHAT_REFUND_NOTIFY_URL` / `WECHAT_TRANSFER_NOTIFY_URL` | 运营侧改名为 `PAYMENT_CALLBACK_URL` / `PAYMENT_CALLBACK_REFUND_URL` / `PAYMENT_CALLBACK_TRANSFER_URL`，路径前缀 `/api/v2/callbacks/*` | V2 协议前缀统一；渠道侧在切换窗口一次性改址。**改名只落在运营填写面**：`application.yml` 读的仍是 `WECHAT_NOTIFY_URL` / `WECHAT_REFUND_NOTIFY_URL`，由 compose 做 `WECHAT_NOTIFY_URL: ${PAYMENT_CALLBACK_URL:-}` 映射；k8s envFrom 无映射，ConfigMap 直接写后端读的名。转账那一枚后端暂无属性，只是占位 |
| `WORKER_ID` | **V2 清单不再注入**（保留变量位） | V2 用 UUIDv7；V1 的 initContainer 取 Pod IP 算 workerId 的编排不再需要 |
| `SHARDING_CONSISTENCY_CHECK_ENABLED`、`application-sharding.yml` 相关 | 移除 | 分库分表属阶段 7 评估，未启动前不留"看起来已启用"的开关 |
| `MYSQL_MONITOR_PASSWORD` + mysqld-exporter | 当前 V2 监控栈**未含** MySQL exporter | 已知缺口：DB 侧指标只能靠 `mysqladmin`/慢日志与 `information_schema` 轮询；RPO-RTO.md 第 3 节把它列为生产必须补项 |
| `EDU_SYSTEM_*`、`COZE_*`、`SMS_ALIYUN_*`、`OSS_*`、`FEIGE_ADMIN_USER_IDS`、`VITE_API_BASE` | **暂不透传** | 分别属 Task 10/11/12 的上下文实现；本清单只覆盖 Task 13 的部署面，实现时必须回来补进本表与 `.env.example` 对应物，避免"变量存在但无人消费"的 V1 老问题（BUG-20 幽灵变量）。**根 `.env.development` / `.env.production` 里的 `VITE_API_BASE`、`TARO_APP_*` 是 V1 遗留占位**：V2 客户端刻意同源空基址（有 spec 钉死，不消费这些值），`weapp` appid 全仓 `touristappid` 占位；两个文件已于 2026-10-20（R-10）解除 git 跟踪，只在本机保留，不要把它们当现行部署开关 |
| `ES_HOST/ES_PORT/ES_SCHEME` + `ES_URIS` 四份同义变量 | 只保留 `ES_URIS`（+ `ES_ENABLED`） | 减少"改了 host 但 uris 生效"的双写歧义 |
| `SPRINGDOC_ENABLED` | 语义不变，prod 必须 false | — |
| ~~`TRUSTED_PROXY_PREFIXES`~~ | **移除，不是"提升必填"**（2026-10-13 清理，登记 X-15） | V1→V2 迁移时误把"prod 必填"写进了清单，但 V2 从始至终没有任何代码读它。XFF 采信走 `server.forward-headers-strategy=native` 的 Tomcat RemoteIpValve（2026-10-18 从 framework 改回：framework 的 ForwardedHeaderFilter 不校验可信代理，XFF 可伪造）；compose 的 `:?` 强制要求与模板行已一并删除；k8s 两个 overlay 的残留注入已于 2026-10-20 审计 R-07 删除 |
| `PAYMENT_CALLBACK_IP_WHITELIST` | **移除，不是"语义不变"** | V1 的 `PaymentCallbackIpFilter` 未迁入 V2，后端没有任何读取点（application.yml prod 段明写"配了也没有实现读它"，并指旧文档"prod 为空会阻断启动"是假事实）。源 IP 收口只在入口层做：compose 侧 nginx `location ~ ^/api/v2/callbacks/` + `callback-ip.inc`，k8s 侧用 ingress-nginx 白名单注解 |

## 5. 一致性与漂移防护

* `docker-v2/.env.example` 与本表逐条对应；compose 里出现的每个 `${VAR}` 都必须能在本表找到归属。
* `scripts/v2/verify-deploy.ps1` 目前覆盖：清单结构、探针/副本/资源/PDB、队列契约、Secret 非明文、
  旧环境残留。**尚未覆盖**「本文变量表 ↔ compose 变量集合」的自动比对 —— 该门禁属待补项
  （V1 的 `scripts/check-env-consistency.sh` 承担过同一职责，因指向已删除的 `server/`、根
  `docker-compose.yml` 与 `k8s/base/`，已于 2026-10-13 随 V1 遗留一并删除；V2 版需要新建）。
  新建时的判据难点（本轮实测）：读侧分母是 `application*.yml` 的 `${NAME}` 占位符（当前 96 枚），
  而第 4 节里 `DB_HOST`/`WORKER_ID` 这类是**刻意不再注入**的，所以"每个占位符都要在每个面上出现"
  会一次报出 75 条假红；白名单必须从第 4 节的"不再注入/暂不透传"表取，不能手抄。
  别名也要单独认：compose 里 `PAYMENT_CALLBACK_URL` 只出现在别人的 `${…}` 取值里，不是死键。
* 这一轮把三处词表漂移钉回后端读取名（都用 `grep -rn "NAME" server-v2 --include=*.yml` 复核过读取点）：
  k8s `backend-configmap`/`backend-secret.example` 补齐 `WECHAT_PAY_ENABLED`/`WECHAT_APP_ID`/
  `WECHAT_MCH_ID`/`WECHAT_MCH_SERIAL_NO`/`WECHAT_NOTIFY_URL`/`WECHAT_REFUND_NOTIFY_URL`/
  `TIANQUE_PAY_ENABLED`/`TIANQUE_MCH_ID`/`TIANQUE_MCH_KEY`/`WECHAT_MERCHANT_PRIVATE_KEY_PEM`/
  `WECHAT_PLATFORM_CERT_PEM`，删掉后端不读的 `WECHAT_APP_SECRET`；`LOG_LEVEL` → `V2_LOG_LEVEL`
  （base + 两个 overlay + compose + `.env.example`，旧名在 server-v2 零读取点，staging 的 debug
  其实从未生效）；`PAYMENT_CALLBACK_IP_WHITELIST` 从 k8s 两枚 overlay 与 verify-deploy 必需清单里撤下。
* 新增配置项的准入：必须同时给出 ① 默认值与 fail-closed 行为 ② prod 是否必填 ③ 消费方类名/文件
  ④ 本文表格一行 ⑤ 若在 compose 出现则 `docker-v2/.env.example` 同步。缺任一项不予合入。
