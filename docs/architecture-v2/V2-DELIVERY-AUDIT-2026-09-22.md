# V2 交付审查、六人并行整改与验收执行文档

审查日期：2026-09-22  
审查对象：`server-v2`、`apps/*/src/v2`、`packages/api-contract`、V2 Flyway、V2 部署与门禁脚本  
审查结论：**NO-GO**  
结论含义：V2 尚未完成，不得上线，不得执行生产一次性切换，不得以“V1 已废弃”作为跳过真实验收的理由。

## 1. 管理结论

工程师完成的是一部分 V2 领域代码、契约、数据库迁移和自动化测试，不是可生产交付的完整系统。当前结果可以证明若干静态规则和单元/垂直切片测试通过，但不能证明以下事项已经交付：

- 契约中的全部操作均有可访问的真实后端处理器。
- AI 流式会话、WebSocket 私信、SSE 提醒、天阙支付回调已经可用。
- Redis、RabbitMQ、Elasticsearch、对象存储、病毒扫描、通知、AI、支付和认证材料存储已经接入。
- 资金并发场景没有 500、死锁泄漏或重复响应。
- 管理后台所有声明的动作都能完成，而不是返回 503 占位。
- 空库安装、升级、回滚、ETL、staging 切换、生产切换和 V1 下线已经被真实环境验证。

因此本次验收状态为“代码阶段未完成，继续整改”。完成与否只由代码、自动化测试、真实环境日志、指标和门禁结果判定，不使用人工审批表作为完成依据。

## 2. 审查范围与证据等级

### 2.0 2026-09-22 当前复验读数

本报告成文后再次在当前工作区复验，结果没有改变 `NO-GO` 判定：

| 复验项 | 当前读数 | 判定含义 |
|---|---|---|
| `node scripts/v2/check-contract-sync.mjs` | 116 个操作、88 条路径；后端映射 112 条；4 条仍在 B2 缺口登记 | 门禁保护了缺口登记，不等于 4 个接口已实现 |
| `node scripts/v2/check-schema-catalog.mjs` | 110 张表、109 条 catalog、20 张孤儿表（上限 20） | 触顶通过，不是零孤儿交付 |
| `node scripts/v2/assert-v2-only.mjs` | `mode=v2-tree`，1051 个文件，0 命中，7 条豁免 | 只证明 V2 树纯度，不能证明 V1 已下线 |
| `node scripts/v2/check-v2-migrations.mjs` | V1~V28 连续，28/28 rollback | 只证明静态迁移配对，未证明真库安装/升级/回滚 |
| `node scripts/v2/assert-surefire-ran.mjs --min-tests=1500 --max-skipped=2` | 1960 tests、0 failures、0 errors、2 skipped | 测试树存在并通过；跳过项仍包含 P0 并发/事件用例 |
| `node scripts/check-frontend-bugs.mjs` | 0 errors、134 prompts | 前端仍有国际化/硬编码中文整改项 |
| `pnpm type-check`、`pnpm test` | 当前 PowerShell 找不到 `pnpm`，退出码 1 | 前端不能登记为通过；需在标准 Node/pnpm 环境重新执行并留证 |

当前工作区还有未提交改动和新增审计证据目录。它们不被本报告视为“已发布交付”，也没有被本次审查回滚；工程师必须在干净提交/构建产物上重新跑全部门禁。

### 2.1 证据等级

| 等级 | 可以证明什么 | 不能证明什么 |
|---|---|---|
| A0 静态检查 | 文件、路由、迁移命名、契约结构满足脚本规则 | 运行时可用、外部服务可用、业务闭环完成 |
| A1 单元测试 | 某个类或适配器在隔离条件下符合测试预期 | 真 MySQL、真 MQ、多副本、真实供应商协议 |
| A2 垂直切片/集成 | 指定组件在测试数据库或容器中的行为 | 全量生产流量、故障恢复、切换窗口 |
| A3 staging 实测 | 真实部署拓扑、配置、数据和操作流程 | 生产容量和生产事故影响 |
| A4 生产演练/上线 | 生产切换、回滚、监控、值守均有证据 | 无 |

本次已达到的最高证据等级主要是 A0/A1；Task 3、6 的部分项目有 A2 证据，但 A3/A4 尚未执行。

### 2.2 已执行命令及结果

以下结果来自本次审查记录。命令通过不代表项目通过，只代表该命令所覆盖的局部规则通过。

| 命令 | 结果 | 正确解读 |
|---|---|---|
| `node scripts/v2/check-contract-sync.mjs` | 通过 | 116 个操作、88 条路径的契约静态对账通过；后端映射 112 条，但仍明确登记 4 条无处理器 |
| `node scripts/v2/check-schema-catalog.mjs` | 通过 | 28 个迁移、110 张表、109 条 catalog 记录、20 张孤儿表，孤儿表数量刚好触及上限 |
| `node scripts/v2/assert-v2-only.mjs` | 通过 | 仅证明脚本扫描到的 V2 范围没有命中；不能证明全仓库已完成 V1 隔离 |
| `node scripts/v2/check-v2-migrations.mjs` | 通过 | V1~V28 连续且有 rollback；不能证明空库安装和真实升级成功 |
| `node scripts/v2/assert-surefire-ran.mjs --min-tests=1500 --max-skipped=2` | 通过 | Surefire 报告有 1960 个测试、0 failures、0 errors、2 skipped；不能证明外部服务真实接入 |
| `node scripts/v2/check-ledger-intact.mjs` | 通过 | 共享台账结构未被破坏 |
| `cd server-v2; mvn -B -ntp test` | BUILD SUCCESS | 11 个模块、1960 个测试通过；大量测试使用 Mock、fail-closed 适配器或测试替身 |
| `node scripts/check-frontend-bugs.mjs` | 通过但有提示 | 0 个错误、134 个提示；含大量 V2 管理端硬编码中文提示 |
| `pnpm type-check` | 本次审查命令调用受环境阻塞 | 不能登记为前端通过；须使用当前机器真实可执行的 pnpm 路径重新执行 |

## 3. P0 阻断问题

### P0-1 契约存在但没有真实后端处理器

**模块**：契约、Web、AI、实时通信、支付回调  
**状态**：未完成，阻断上线

**证据**：

- [PaymentCallbackController.java](../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/PaymentCallbackController.java:42) 只有 `POST /api/v2/callbacks/wechat/pay`，没有天阙回调。
- [V2AiController.java](../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/ai/V2AiController.java:53) 只有会话创建和 usage 查询，没有 `POST /api/v2/ai/conversations/{id}/messages` 流式处理。
- 全仓没有 `GET /api/v2/ws/chat` 的真实 WebSocketHandler/握手鉴权链路。
- 全仓没有 `GET /api/v2/sse/remind` 的 `SseEmitter` 端点；`reminder.due` 只有枚举声明，没有生产者。
- [scripts/v2/check-contract-sync.mjs](../../scripts/v2/check-contract-sync.mjs:103) 已将这 4 条登记为 `BACKEND_MISSING_WITH_REASON`。脚本通过是因为缺口被显式登记并受上限保护，不是因为功能已实现。

**影响**：客户端会得到 404/未连接；支付供应商回调无法完成；AI、私信和提醒主流程不可用；契约与运行时行为不一致。

**工程师整改步骤**：

1. 为天阙支付增加独立 Controller/Handler，复用回调 Inbox、签名验签、幂等键、原始报文留存和供应商 ACK 协议；不得把天阙报文强行解析成微信 DTO。
2. 增加 AI 消息发送端点：会话归属校验、学生身份/租户策略、输入内容审核、额度预扣、供应商调用、流式帧、最终 usage、失败退款、超时、重试、审计和敏感信息脱敏必须形成一个可恢复状态机。
3. 增加 WebSocket 握手拦截器和 Handler：JWT/租户/学生认证校验、连接上限、心跳、断线重连、消息幂等、跨副本广播、离线补偿和连接关闭原因必须有明确实现。
4. 增加 SSE 提醒端点：按 `Last-Event-ID` 续推，事件 ID 去重，心跳，断线补偿，租户隔离，连接超时和多副本事件分发；补齐 `reminder.due` 的生产者和 durable outbox。
5. 保留契约同步脚本，但把 B2 缺口上限降为 0，并删除这 4 条的豁免登记。

**验收要求**：

```powershell
node scripts/v2/check-contract-sync.mjs --require-backend
cd server-v2
mvn -B -ntp -Pintegration test -Dtest=PaymentCallback*,V2Ai*,*WebSocket*,*Sse*,*Notification*
```

另需提供真实 HTTP/WebSocket/SSE 抓包、断线重连、重复投递、错误响应和跨两副本测试证据。没有真实处理器和证据，P0 不得关闭。

### P0-2 外部能力仍是拒绝式适配器

**模块**：基础设施、内容、媒体、审核、搜索、AI、通知、支付、身份认证  
**状态**：未完成，阻断上线

**证据**：

- [V2PlatformConfiguration.java](../../server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2PlatformConfiguration.java:282) 使用 `UnavailableSearchAdapter`。
- 同文件 288、294、300、305、310、315 行分别返回 `UnconfiguredBlobStorageAdapter`、`UnconfiguredVirusScanAdapter`、`UnconfiguredAiGatewayAdapter` 和通知通道拒绝式实现。
- [V2ContentConfiguration.java](../../server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2ContentConfiguration.java:139) 在缓存、搜索、媒体能力未配置时返回拒绝式实现。
- [V2MoneyConfiguration.java](../../server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2MoneyConfiguration.java:213) 未启用支付时返回 `UnconfiguredPaymentGateway`；同文件 228 行返回 `UnconfiguredCallbackSignatureVerifier`。
- [V2IdentityConfiguration.java](../../server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2IdentityConfiguration.java:98) 使用 `UnconfiguredVerificationEvidenceAdapter`。
- 测试输出明确出现“Redis 未配置”“搜索未配置”“对象存储未配置”“病毒扫描未配置”“认证材料存储未配置”“微信支付未配置”等警告。

**影响**：上传、媒体访问、病毒扫描、搜索、AI、通知、学生认证材料、支付和回调在真实环境中不能完成。fail-closed 是正确的安全兜底，但不能被当作交付实现。

**工程师整改步骤**：

1. 实现并装配真实 Redis 缓存、RabbitMQ 事件传输、Elasticsearch 搜索、S3/OSS 对象存储、病毒扫描服务、短信/推送/WebSocket 通知、AI 供应商、微信支付、天阙支付和认证材料存储。
2. 所有适配器统一加入连接超时、读写超时、有限重试、指数退避、熔断、幂等、审计、指标、告警和供应商错误映射。
3. 启动期按环境校验能力矩阵：生产缺少必需能力必须拒绝启动；只有明确标记为可降级的读能力才允许降级，写入、资金、身份和审核能力不得静默降级。
4. 将适配器配置改成真实 staging secret 引用，禁止测试替身进入 staging/production profile。
5. 为每个适配器增加供应商沙箱或隔离集成测试，测试超时、重试、重复回调、供应商 5xx、网络断开和恢复。

**验收要求**：

```powershell
cd server-v2
mvn -B -ntp -Pintegration test
node scripts/security-gate.sh
```

此外必须附上 staging 中每个能力的健康检查、真实调用日志（脱敏）、供应商返回码、失败重试和恢复指标。仅运行 Mock 测试不得关闭此项。

### P0-3 同幂等键并发充值用例被禁用且历史上有 500

**文件**：[V2ConcurrencyGuardIT.java](../../server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/load/V2ConcurrencyGuardIT.java:148)  
**状态**：未完成，阻断资金上线

**证据**：

- 测试被 `@Disabled` 禁用。
- 禁用原因记录了真实结果：100 个并发请求共享同一个 `Idempotency-Key` 时，出现 `{201=13, 500=87}`，另一次为 `{201=5, 500=95}`。
- 资金事实最终只写入一笔，但大量请求因 InnoDB 死锁被转换为 500，客户端无法获得一致订单号和可重试语义。

**工程师整改步骤**：

1. 画出幂等记录、支付订单、钱包账户、账本和 outbox 的锁顺序；所有代码按同一顺序加锁。
2. 用唯一键竞争替代先查后插；将同键请求统一收敛到一条幂等记录和一个订单号。
3. 捕获 MySQL 1213/1205，区分可恢复争用与业务失败；可恢复情况返回明确的 retryable 409/503 和 `Retry-After`，不得泄漏成 500。
4. 确保重复请求在订单完成后返回同一个完整响应，在订单处理中返回稳定的处理中状态。
5. 删除 `@Disabled`，保留原始回归用例，并新增多连接、多实例和进程重启后的同键测试。

**验收要求**：

```powershell
cd server-v2
mvn -B -ntp -Pintegration -Dtest=V2ConcurrencyGuardIT test
```

必须看到同键 100 并发 0 个 500、恰好 1 个订单、恰好 1 条资金事实、所有成功/处理中响应订单号一致；至少在真实 MySQL 和两个应用实例下通过。

### P0-4 生产事件传输默认是 memory

**文件**：[application.yml](../../server-v2/feige-bootstrap/src/main/resources/application.yml:130)  
**状态**：未完成，阻断多副本和资金事件上线

**证据**：

```yaml
transport: ${EVENTS_TRANSPORT:memory}
```

memory 进程重启即丢事件，不能支撑多副本。真实 RabbitMQ 的 ACK、重复投递、死信、崩溃恢复、重启恢复和多副本一致性尚未完成生产验证。部分事件消费者仍会在 ES 未启用时把普通内容事件送入死信，必须补充明确的降级守卫。

**工程师整改步骤**：

1. 生产 profile 禁止 `memory`；若 `SPRING_PROFILE=prod` 且 `EVENTS_TRANSPORT!=rabbit`，启动直接失败。
2. 使用 RabbitMQ quorum queue，明确 exchange、routing key、队列 TTL、最大重试次数、DLX 和人工补偿策略。
3. 验证 publisher confirm、mandatory、消费者手动 ACK、Inbox 幂等、重试退避、死信转存、人工重放和消费崩溃恢复。
4. 对搜索事件增加能力守卫：ES 未启用时要么走明确的 MySQL 降级读模型，要么不发布无意义的索引事件；禁止普通发布请求因搜索未配置进入不可处理死信。
5. 增加应用重启、RabbitMQ 重启、网络分区、重复消息和两个副本同时消费的测试。

**验收要求**：

```powershell
node scripts/v2/check-contract-sync.mjs --require-backend
cd server-v2
mvn -B -ntp -Pintegration -Dtest=EventDeliveryIT,V2EventBackedE2EIT test
```

staging 必须使用真实 RabbitMQ quorum queue，并提交队列定义、ACK/DLX 现场、重启前后 outbox/inbox 对账和告警截图。

### P0-5 没有真实数据库、staging、外部供应商和生产切换证据

**状态**：未开始，阻断所有上线结论

**当前事实**：审查环境中 Docker daemon 不可用；本机 MySQL、Redis、RabbitMQ 未监听；staging/production 不可达；没有真实 OSS、微信支付凭据、天阙支付凭据或生产切换记录。

**工程师整改步骤**：

1. 建立独立 staging，固定 Java、MySQL、Redis、RabbitMQ、ES、对象存储、病毒扫描、支付沙箱和消息渠道版本。
2. 为 staging 建立不可复用的密钥、证书、商户号、回调 URL 和数据脱敏策略。
3. 记录每次测试的提交 SHA、镜像 digest、配置版本、数据库版本、开始/结束时间、操作者、日志和指标。
4. 执行空库安装、重复迁移、升级、回滚、数据校验、故障注入、蓝绿切换、回滚和恢复点验证。
5. 在生产切换前形成 DBA、SRE、支付供应商、QA、PM、架构负责人共同维护的机器可读验收记录；记录必须包含提交 SHA、镜像 digest、命令输出、日志、指标和回滚结果。

**验收要求**：没有 A3 staging 实测记录，不得关闭任何 P0，也不得进入生产一次性切换。

## 4. P1 功能缺口

### P1-1 管理后台多项功能仍是 503 占位

**证据文件**：

- [V2AdminOperationController.java](../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminOperationController.java:98) 页面 `OFFLINE` 返回 `CAPABILITY_NOT_CONFIGURED`。
- 同文件 219~222 行将 `PAYMENTS`、`LEDGER`、`VERIFICATIONS`、`AUDIT_LOGS` 标记为未接入通用导出；235 行返回 503。
- 同文件 249~260 行的 `/admin/boards`、`/admin/activities` 直接返回 503。
- [V2AdminOrderController.java](../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminOrderController.java:133) 跑腿 `FORCE_RELEASE_ESCROW` 返回 503；166~167 行课程 CSV 返回 503。

**整改步骤**：

1. 实现板块、活动、页面下线、课程 CSV 导入、跑腿担保放款、支付/账本/认证/审计导出。
2. 导出采用 durable job 状态机：`QUEUED -> RUNNING -> SUCCEEDED/FAILED/EXPIRED`，具备 worker、租约、重试、失败原因、文件存储、过期下载地址、权限和 PII 脱敏。
3. 管理动作必须记录操作者、租户、原因、前值、后值、trace ID、IP 和审计事件。
4. 重新生成管理端 API 类型，并让前端根据真实状态显示处理中、成功、失败和下载，不得将 503 占位包装成完成。

**验收命令**：

```powershell
cd server-v2
mvn -B -ntp -Pintegration -Dtest=V2AdminOperationControllerTest,V2AdminOrderControllerTest,V2AdminExportE2EIT test
```

每个动作要有成功、权限拒绝、重复提交、并发修改、失败重试、下载过期和审计记录用例。

### P1-2 Task 0~17 尚未全部完成

| Task | 当前判断 | 必须补齐 |
|---|---|---|
| 0 | 部分完成 | ADR、依赖规则、迁移矩阵补齐交付基线和机器可读状态 |
| 1 | 部分完成 | 修复架构门禁历史失败并重新跑全 reactor；确认模块边界无空覆盖 |
| 2 | 已验证 | 保留 kernel 证据，纳入最终发布包 |
| 3 | 部分完成 | 真 MySQL 空库安装、重复执行、唯一键/外键、租户隔离、升级和 rollback |
| 4 | 进行中 | 身份、租户、学生认证、材料存储、权限矩阵和隐私策略完整闭环 |
| 5 | 进行中 | 全部契约落地、微信/天阙回调、AI 流式、WS/SSE 真实协议 |
| 6 | 部分完成 | 真 RabbitMQ quorum queue、多副本 ACK/DLX/重放/崩溃恢复 |
| 7 | 进行中 | 支付、钱包、账本、充值并发、退款、提现、对账和供应商沙箱 |
| 8 | 进行中 | 二手和跑腿全状态机、担保、取消、结算、争议和后台动作 |
| 9 | 进行中 | 内容、社交、可见性、学生认证访问策略、审核和通知闭环 |
| 10 | 未完成 | 媒体、病毒扫描、搜索、AI、通知真实适配器和容量验证 |
| 11 | 未完成 | 课程、评价、运营、活动、板块、导入、导出、后台全流程 |
| 12 | 进行中 | 前端 V2 API、契约生成、错误态、权限态、流式/实时客户端和 E2E |
| 13 | 进行中 | 观测、限流、配置校验、告警、发布、回滚和密钥轮换 |
| 14 | 未开始/已作废决策待确认 | 若 ETL 作废，记录数据来源、归档位置和校验结果；若保留，执行全量 ETL 与核验 |
| 15 | 未开始 | staging 全量切换演练、停写、导入、回调、强杀、快照恢复和回滚 |
| 16 | 未开始 | 生产一次性切换、支付回调切换、WS/SSE 入口切换、值守和回滚窗口 |
| 17 | 未开始 | 默认分支收口、交付物清单、V1 下线决策与可追溯执行记录；不得提前删除 V1 |

### P1-3 数据库 schema 存在孤儿表，门禁上限被触及

**证据**：`check-schema-catalog` 报告 110 张表、109 条 catalog、20 张孤儿表，当前上限也是 20。孤儿表分类为冗余 4、未实现 10、ETL 作废 4、未接线 2。脚本通过只说明这些表被登记并且没有超过人为设置的上限，不说明功能已交付。

**整改步骤**：

1. 逐表建立决策：保留并接线、删除迁移、归档、或补齐功能；禁止“先留在生产库以后再说”。
2. 未实现表在功能未交付前不得进入生产 schema；如果已进入，必须由 DBA 提供删除/归档计划和风险评估。
3. 在真实 MySQL 执行空库安装、重复执行、升级、回滚、唯一键/外键、租户隔离、append-only 和 PII 脱敏校验。
4. 将孤儿表上限降到 0，或对每一张保留表建立真实读写用例和 owner；不接受只修改脚本名单来消除告警。

**验收命令**：

```powershell
node scripts/v2/check-schema-catalog.mjs --list-orphans
cd server-v2
mvn -B -ntp -Pintegration -Dtest=V2SchemaInstallIT,FlywayBaselineTest test
```

## 5. P2/P3 问题与改进项

### P2-1 前端验证未形成可信证据

`pnpm type-check` 曾因调用了不存在的 pnpm 路径而失败，不能写成“前端通过”。必须用当前机器可执行的 `pnpm type-check` 或显式绝对路径重新执行，并保存完整输出。之后至少执行：

```powershell
pnpm type-check
pnpm test
pnpm build
```

管理端和小程序必须分别记录结果。涉及 `packages/api-core` 的改动必须同时跑两端 API core 用例。

### P2-2 V2 管理端硬编码中文和国际化缺口

`node scripts/check-frontend-bugs.mjs` 报告 0 个错误、134 个提示，其中 BUG-4 检出大量硬编码中文，典型文件包括：

- `apps/admin/src/v2/views/activities/index.vue`
- `apps/admin/src/v2/views/announcements/index.vue`
- `apps/admin/src/v2/views/audit-logs/index.vue`

整改为统一 i18n key、中文/英文资源、错误码到用户文案映射和可测试的空态/加载态/失败态。该项不是当前上线 P0，但不得在最终交付中被遗漏。

### P2-3 配置默认值不符合生产安全边界

[application.yml](../../server-v2/feige-bootstrap/src/main/resources/application.yml:130) 默认 `EVENTS_TRANSPORT=memory`，缓存和 ES 默认关闭，微信支付默认关闭。开发默认值可以保留，但生产 profile 必须启动期强制校验，且配置检查脚本必须覆盖：

- 生产禁止 memory transport。
- 生产必需能力不能由 `Unconfigured*` 或 `Unavailable*` Bean 满足。
- 支付、回调签名、JWT、加密密钥、对象存储和认证材料存储缺失时必须 fail-fast。
- staging/production 的 secret 名称、版本和轮换记录必须与部署清单一致。

### P3-1 文档和审计证据收口

最终交付包必须包含提交 SHA、镜像 digest、依赖锁定文件、迁移清单、配置清单、测试报告、staging 报告、生产演练报告、回滚记录、监控面板、告警规则、值班表和每个执行单元的机器可读完成记录。不能只提交 Maven 的 `BUILD SUCCESS`。

## 6. 六人并行执行方案

### 6.1 执行模型

本项目由 6 个独立 AI 执行单元并行推进。每个单元使用独立 worktree、独立分支和独立证据目录；禁止 6 个 AI 共用一个工作树，也禁止一个 AI 改动另一个单元的职责文件。

开始前必须满足：

1. 选定一个干净的 `BASE_SHA`；`git status --short` 必须为空。当前工作区已有改动时，先由维护者保存为独立提交或补丁，再创建 6 个 worktree，不能用 `git reset --hard` 强行清理。
2. 创建分支：`codex/v2-agent-a`、`codex/v2-agent-b`、`codex/v2-agent-c`、`codex/v2-agent-d`、`codex/v2-agent-e`、`codex/v2-agent-f`。
3. 每个单元只能提交自己的代码和 `audit-evidence/parallel/agent-<id>/` 证据；共享台账 `HANDOFF-*`、`EXECUTION-STATUS.md` 只能追加，不能重写或删除历史内容。
4. 每个单元结束时必须提供 `agent-report.md`、完整命令输出、测试报告路径、提交 SHA、未完成项和阻塞原因；没有这些文件就不能标记完成。

PowerShell 初始化示例：

```powershell
$baseCommit = "<approved-clean-commit>"
git worktree add ..\feige-campus-agent-a -b codex/v2-agent-a $baseCommit
git worktree add ..\feige-campus-agent-b -b codex/v2-agent-b $baseCommit
git worktree add ..\feige-campus-agent-c -b codex/v2-agent-c $baseCommit
git worktree add ..\feige-campus-agent-d -b codex/v2-agent-d $baseCommit
git worktree add ..\feige-campus-agent-e -b codex/v2-agent-e $baseCommit
git worktree add ..\feige-campus-agent-f -b codex/v2-agent-f $baseCommit
```

### 6.2 六个执行单元的职责

#### Agent A：契约、Web 端点和实时协议

**唯一负责**：P0-1 的 HTTP/SSE/WebSocket 交付面和契约门禁。

**允许修改的范围**：

- `packages/api-contract/openapi.yaml`；
- `scripts/v2/check-contract-sync.mjs` 的后端缺口判定；
- `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/PaymentCallbackController.java`；
- `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/ai/V2AiController.java`；
- `server-v2/feige-web/src/main/java/com/feige/v2/web/ws/`、`rest/realtime/` 及对应测试；
- `server-v2/feige-web/src/test/` 中 Payment、AI、WebSocket、SSE 协议测试。

**执行步骤**：

1. 先为天阙回调、AI 消息、WebSocket、SSE 写失败测试；测试必须覆盖鉴权、租户隔离、重复请求、断线续传、错误协议和超时。
2. 只依赖 Agent B/C 提供的端口接口，不在 Controller 内实现支付验签、AI 供应商调用或消息持久化。
3. 删除 4 条 `BACKEND_MISSING_WITH_REASON` 豁免，令 B2 缺口上限降为 0。
4. 用真实 `SseEmitter`/WebSocket 握手和两实例测试验证事件 ID、`Last-Event-ID`、心跳、重连、幂等和连接关闭原因。

**完成条件**：

```powershell
node scripts/v2/check-contract-sync.mjs --require-backend
cd server-v2
mvn -B -ntp -Pintegration -Dtest=PaymentCallback*,V2Ai*,*WebSocket*,*Sse*,*Notification* test
```

报告必须包含真实 HTTP、WebSocket、SSE 请求/响应或抓包、两实例地址、重复投递结果和断线恢复结果。

#### Agent B：基础设施适配器和生产配置

**唯一负责**：P0-2、P0-4 的真实基础设施、事件传输和启动能力矩阵。

**允许修改的范围**：

- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/`；
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/`；
- `server-v2/feige-bootstrap/src/main/resources/application*.yml`；
- Redis、RabbitMQ、Elasticsearch、S3/OSS、病毒扫描、AI Gateway、通知和认证材料存储的集成测试；
- `docker-v2/`、`k8s-v2/` 中与上述服务直接相关的配置。

**执行步骤**：

1. 为每个 `Unconfigured*`/`Unavailable*` 适配器建立真实实现和 Testcontainers/供应商沙箱测试；测试上传回读、搜索写入与 alias 切换、病毒样本拒绝、AI 流式、通知失败重试和认证材料签名 URL。
2. 将生产配置改为缺少必需能力即启动失败；生产禁止 `EVENTS_TRANSPORT=memory`，开发 profile 才允许 memory。
3. 实现 RabbitMQ quorum queue、publisher confirm、mandatory、手动 ACK、Inbox 幂等、退避重试、DLX、人工重放和崩溃恢复。
4. 为所有适配器增加连接/读写超时、有限重试、指数退避、熔断、指标、告警和供应商错误映射。

**完成条件**：

```powershell
cd server-v2
mvn -B -ntp -Pintegration test
node ..\scripts\v2\check-contract-sync.mjs --require-backend
```

报告必须包含真实 Redis/RabbitMQ/ES/对象存储/扫描服务的健康检查、供应商返回码、重试记录、DLX 记录和恢复指标；Mock 只能作为单元测试，不能作为完成证据。

#### Agent C：资金、支付渠道和幂等并发

**唯一负责**：P0-3 资金并发，以及支付渠道的领域处理部分。

**允许修改的范围**：

- `server-v2/feige-money/src/main/java/`；
- `server-v2/feige-money/src/test/`；
- 微信/天阙验签、支付订单、钱包、账本、退款、提现、对账、资金 outbox/inbox；
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/load/V2ConcurrencyGuardIT.java` 及资金集成测试。

**执行步骤**：

1. 画出幂等记录、支付订单、钱包账户、账本和 outbox 的统一锁顺序，并将顺序写入测试注释与架构证据。
2. 用唯一键竞争代替先查后插；同一个 `Idempotency-Key` 必须收敛到同一个订单号和同一个资金事实。
3. 将 MySQL 1213/1205 转换为稳定的可重试 409/503，并返回 `Retry-After`；不得泄漏为 500。
4. 增加同键 100 并发、多应用实例、应用重启、支付回调重复和退款重试测试，删除 `@Disabled`。
5. 天阙请求解析和签名校验实现放在 money/infrastructure；Agent A 只负责 HTTP 路由和响应协议。

**完成条件**：

```powershell
cd server-v2
mvn -B -ntp -Pintegration -Dtest=V2ConcurrencyGuardIT,*Payment*,*Wallet*,*Ledger*,*Refund* test
```

验收必须是：100 个同键并发请求 0 个 500；恰好 1 个订单、1 条资金事实；所有成功/处理中响应的订单号一致；测试报告显示 skipped=0。

#### Agent D：管理后台和业务闭环

**唯一负责**：P1-1、Task 8/9/11 中仍返回 503 或只有 schema 没有业务出口的功能。

**允许修改的范围**：

- `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/`；
- `server-v2/feige-web/src/main/java/com/feige/v2/web/service/`；
- `server-v2/feige-content/`、`feige-social/`、`feige-commerce/`、`feige-platform/` 中对应 Application Service；
- 管理后台对应 `apps/admin/src/v2/` 页面和用例测试。

**执行步骤**：

1. 实现页面下线、支付/账本/认证/审计导出、板块、活动、课程 CSV、跑腿担保放款；删除固定 503 占位。
2. 导出使用 `QUEUED -> RUNNING -> SUCCEEDED/FAILED/EXPIRED` durable job，包含 worker、租约、重试、文件存储、过期下载 URL、权限和 PII 脱敏。
3. 对活动报名、版主、积分、VIP、失物招领等“有表无出口”能力逐项决定“本期实现”或“移除迁移”；本期实现必须同时有契约、Application Service、真实写入测试和前端调用。
4. 管理动作必须记录操作者、租户、原因、前值、后值、trace ID、IP 和审计事件。

**完成条件**：

```powershell
cd server-v2
mvn -B -ntp -Pintegration -Dtest=V2AdminOperationControllerTest,V2AdminOrderControllerTest,V2AdminExportE2EIT,*Content*,*Social*,*Commerce* test
node ..\scripts\v2\check-schema-catalog.mjs --list-orphans
```

每个管理动作都要有成功、权限拒绝、重复提交、并发修改、失败重试、下载过期和审计记录测试。

#### Agent E：数据库、迁移和切换演练

**唯一负责**：Task 3、14、15、16、17 的数据库和切换链路。

**文件冲突规则**：只有 Agent E 可以直接修改 V2 Flyway、schema catalog、切换脚本和数据库运行手册；其他 Agent 通过 `audit-evidence/parallel/migration-requests/` 提交迁移申请，不能直接编辑同一迁移文件。

**执行步骤**：

1. 逐张处理 20 张孤儿表：保留并接线、删除、归档或移除迁移；将孤儿上限降为 0。
2. 在真实 MySQL 完成空库安装、重复执行、升级、rollback、唯一键/外键、租户隔离、append-only 和 PII 脱敏验证。
3. 完成 staging 切换演练：停写、迁移、回调切换、强杀、快照恢复、核心交易、故障注入、回滚和数据对账。
4. 完成 V1 依赖清单和 `-DryRun`；在 Task 16 之前禁止删除 V1。只有首个结算日对账和 24 小时观察结束后，才可执行 V1 隔离。

**完成条件**：

```powershell
node scripts/v2/check-schema-catalog.mjs --list-orphans
node scripts/v2/check-v2-migrations.mjs
cd server-v2
mvn -B -ntp -Pintegration -Dtest=V2SchemaInstallIT,FlywayBaselineTest,*Migration*,*Cutover* test
```

报告必须包含数据库版本、迁移前后 checksum、行数/金额/账本平衡、恢复点、回滚耗时和 staging 现场日志。

#### Agent F：前端、质量门禁和最终集成

**唯一负责**：Task 12/13、前端 V2、国际化、E2E、质量门禁和最终合并。

**允许修改的范围**：

- `apps/admin/src/v2/`、`apps/mini-program/src/v2/`；
- `packages/api-core/`、`packages/api-contract/generated/`、共享 i18n 资源；
- `scripts/check-frontend-bugs.mjs`、CI 门禁和证据收集脚本；
- `audit-evidence/parallel/agent-f/`。

**执行步骤**：

1. 等 Agent A 的契约源稳定后重新生成 TypeScript 类型；禁止手写与 OpenAPI 不一致的请求/响应类型。
2. 补齐权限态、加载态、空态、错误态、重试态、流式中断、WebSocket 重连、SSE 续传、导出下载过期和支付处理中页面。
3. 将 V2 管理端硬编码中文改为 i18n key，保留中文和英文资源；将错误码映射为稳定用户文案。
4. 使用 Node 22+ 与 pnpm 10 执行全套前端门禁；当前机器找不到 pnpm 时，先通过 Corepack 安装固定版本，不能把命令失败记为通过。
5. 按依赖顺序 cherry-pick A/B/C/D/E，解决冲突后只允许 F 在集成分支生成最终构建产物和综合报告。

**完成条件**：

```powershell
corepack enable
corepack pnpm install --frozen-lockfile
corepack pnpm type-check
corepack pnpm test
corepack pnpm build
node scripts/check-frontend-bugs.mjs
node scripts/v2/assert-v2-only.mjs
```

预期：type-check、test、build 全部成功；前端扫描错误为 0；硬编码中文提示按计划归零或逐项记录为已批准例外。

### 6.3 并行窗口和合并顺序

| 窗口 | 可并行工作 | 进入下一窗口的硬条件 |
|---|---|---|
| W0：基线 | 6 个 Agent 各自运行 `git status`、契约、schema、迁移、Surefire 和前端扫描，保存基线 | 每个 Agent 都有 `baseline.md`，并写明当前失败，不允许把旧成功日志当新证据 |
| W1：P0 并行 | A 补协议端点；B 接基础设施；C 修资金并发；D 清理管理端占位；E 建数据库/切换脚本骨架；F 准备前端测试和类型生成 | A/B/C 的单元测试通过；E 的迁移申请清单可追踪；F 已准备标准 Node/pnpm 环境 |
| W2：垂直集成 | B 先提供真实适配器，C 提供资金端口，A 接入 HTTP/WS/SSE，D 接入业务出口，E 执行真库，F 接入客户端 | P0-1~P0-4 均无禁用测试、无固定 503、无未登记后端路由 |
| W3：交叉回归 | 6 个 Agent 只修自己职责域的回归问题；F 合并并生成统一构建 | 全量后端、前端和静态门禁成功，skipped=0，孤儿表=0 |
| W4：staging | E 负责迁移/恢复/切换，B 负责基础设施，A/C 负责协议/支付，D 负责业务，F 负责客户端/E2E/监控汇总 | staging 全量流程、故障注入、回滚和容量结果齐全 |
| W5：发布准备 | F 生成最终证据包，E 执行 V1 隔离 dry-run，所有 Agent 清理自己的未提交文件 | 没有 P0/P1 未决项；Go/No-Go 机器规则全部为 Go |
| W6：生产窗口 | 仅在 W5 全绿后执行，禁止临时改代码；发生任一红线立即按 runbook 回滚 | 回滚演练成功、首个结算日对账通过、观察窗口结束 |

合并顺序固定为：`E（迁移基础） -> B（基础设施） -> C（资金） -> A（协议） -> D（管理/业务） -> F（前端和最终集成）`。如果某个分支未达到自己的完成条件，不得强行 cherry-pick 后用后续分支掩盖失败。

### 6.4 每个 Agent 的交付记录格式

每个单元在 `audit-evidence/parallel/agent-<id>/agent-report.md` 写入以下内容：

```text
agent: A|B|C|D|E|F
base_sha: <commit>
head_sha: <commit>
scope: <本单元职责>
commands:
  - <完整命令>
results:
  - <退出码、测试数量、失败数、跳过数>
evidence:
  - <日志、抓包、指标、镜像 digest、数据库校验文件>
changed_files:
  - <文件路径>
remaining:
  - <未完成项；没有则写 none>
```

`remaining` 不得留空；任何未完成项都必须写明阻塞条件。只有 `remaining: none` 且对应门禁通过，才能进入合并队列。

### 6.5 既有分支、提交和六人集成纪律

本节处理六人执行开始前已经存在的 `qoder/L6-0921`、`qoder/L7-0921`、`qoder/L8-0921`。它们是补充工作分支，不等同于 Agent A-F，也不能绕过 A-F 的职责验收。所有合并必须发生在独立集成分支；不得在六个 Agent 共用的工作树中直接合并。

#### 6.5.1 集成前登记和分支事实

执行人先在维护者工作树运行以下命令，保存输出到 `audit-evidence/parallel/integration/branch-inventory.txt`：

```powershell
git status --short --branch
git branch -vv --all
git worktree list
git log --oneline --decorate -12 --all --simplify-by-decoration
git branch --contains 77839283
git branch --contains 4487d61d
git branch --contains 28d58bea
git rev-list --left-right --count codex/v2-foundation...qoder/L6-0921
git rev-list --left-right --count codex/v2-foundation...qoder/L7-0921
git rev-list --left-right --count codex/v2-foundation...qoder/L8-0921
git diff --name-only codex/v2-foundation...qoder/L6-0921
git diff --name-only codex/v2-foundation...qoder/L7-0921
git diff --name-only codex/v2-foundation...qoder/L8-0921
```

本次登记快照如下；开始执行前必须重新运行命令，以命令输出为准：

| 分支 | 当前头提交 | 相对 `codex/v2-foundation` 的独有提交 | worktree 状态 | 主要责任域 | 责任 Agent |
|---|---|---:|---|---|---|
| `qoder/L6-0921` | `77839283` | 17 | 干净 | 资金、支付、跑腿、二手交易真库测试和缺陷修复 | C；迁移由 E 复核 |
| `qoder/L7-0921` | `4487d61d` | 46 | 干净 | 契约、零样本门禁、覆盖度和静态审计 | A/F |
| `qoder/L8-0921` | `28d58bea` | 49 | **不干净** | 部署、备份恢复、监控、RabbitMQ/MySQL/K8s | B/E；最终门禁由 F 复核 |

`qoder/L7-0921` 的基线包含当前 `codex/v2-foundation` 的 `9389610e`；L6 和 L8 从更早历史点分叉，不能按快进分支处理。L8 worktree 还有未提交修改，分支指针不包含这些内容，至少包括：

```text
docker-v2/docker-compose.yml
docs/evidence/VC-175/mutate-c10-c11.mjs
scripts/v2/backup-v2.sh
scripts/v2/check-metrics-contract.mjs
scripts/v2/restore-drill.ps1
docs/evidence/VC-175/pushgateway-wire-check.cjs
```

以上文件必须先审查并在 L8 分支提交，或登记为明确不纳入交付的临时修改；不能只合并 `qoder/L8-0921` 就声称 L8 已完成。

#### 6.5.2 当前工作树检查点提交

当前维护者工作树存在未提交源代码、测试、文档、审计证据和未跟踪文件。合并前必须保存一个可回退的检查点。检查点不是上线批准，也不是 Go 判定，只是保存可追溯状态。

执行规则：

1. 先逐项区分业务代码、测试、文档、审计证据、构建产物、密钥和临时文件。
2. 禁止使用 `git add .`、`git commit -am` 或任何会把未审查文件整体带入提交的命令。
3. `apps/admin/tsconfig.tsbuildinfo` 是构建产物，不得提交。
4. `server/feige-service/src/test-resources-local-only-test-wechat-key.pem.bak` 和 `server/feige-service/src/test/resources/test-wechat-key.txt` 按敏感材料处理；除非明确证明是无密钥测试夹具，否则不得提交。
5. `audit-evidence`、新增测试和审查文档只有在检查不存在密钥、个人数据、绝对路径泄露和临时日志后才能加入。
6. 不得用 `git stash -u` 代替分类提交；它可能把未跟踪密钥和临时文件写入 Git stash，且不能形成可审计交付记录。

推荐的安全流程：

```powershell
git status --short --branch
git add -u
git restore --staged apps/admin/tsconfig.tsbuildinfo
# 仅添加已经逐项审查过的新增文档、测试和证据文件
git add path/to/reviewed-file-1 path/to/reviewed-file-2
git diff --cached --name-status
git diff --cached --check
git commit -m "chore(v2): checkpoint before branch integration"
```

L8 的未提交内容也必须在其 worktree 单独形成检查点提交。任何 Agent worktree 在进入合并队列前都必须满足：`git status --short` 为空，或所有剩余文件已登记为不纳入交付的本地夹具并通过敏感信息检查。

#### 6.5.3 独立集成分支和固定合并顺序

检查点提交完成后创建集成分支；不得直接在 `codex/v2-foundation` 上堆叠未验收的合并：

```powershell
git switch -c codex/v2-integration
```

当前三条补充分支按以下顺序合并：

1. `qoder/L6-0921`：先处理资金和交易事实，确认迁移影响后再继续。
2. `qoder/L7-0921`：再处理契约、门禁和测试判据。
3. `qoder/L8-0921`：最后处理部署、备份、恢复、监控和运行时门禁。

每条分支都使用 `--no-ff --no-commit`，先形成待验收合并状态，测试通过后再提交：

```powershell
git merge --no-ff --no-commit qoder/L6-0921
# 解决冲突、运行 L6 验收命令、保存日志
git commit -m "merge: integrate L6 money and commerce"

git merge --no-ff --no-commit qoder/L7-0921
# 解决冲突、运行 L7 验收命令、保存日志
git commit -m "merge: integrate L7 contract gates"

git merge --no-ff --no-commit qoder/L8-0921
# 解决冲突、运行 L8 验收命令、保存日志
git commit -m "merge: integrate L8 deployment and operations"
```

已知必须人工审查的交叠文件：

| 文件 | 交叠来源 | 处理要求 |
|---|---|---|
| `docs/architecture-v2/EXECUTION-STATUS.md` | L6 与 L8 | 保留双方新的事实、提交号和证据路径；按台账追加，不得整节覆盖或重排历史 |
| `scripts/v2/check-contract-sync.mjs` | L7 与 L8 | 合并两套门禁逻辑和自证用例，补反向变异测试；不得只保留一方 |

冲突处理固定流程：

```powershell
git status --short
git diff --name-only --diff-filter=U
# 手工编辑冲突文件，保留双方有效行为并补测试
git add path/to/resolved-file-1 path/to/resolved-file-2
git diff --cached --check
```

如果冲突的真实语义无法确定，立即执行 `git merge --abort`，保留分支不动并记录阻塞原因；禁止用 `git checkout --ours`、`git checkout --theirs` 或 `git reset --hard` 静默丢失内容。

#### 6.5.4 分支级验收、证据和回滚

每条分支合并前必须有独立报告 `audit-evidence/parallel/integration/<branch>/merge-report.md`，至少包含：源分支头 SHA、集成前后 SHA、冲突文件、冲突决策、完整命令、退出码、测试数量、失败数、skipped 数、证据路径和未完成项。

分支级最低验收：

| 分支 | 必跑检查 |
|---|---|
| L6 | `server-v2` 资金/交易相关单测和集成测试、`node scripts/v2/check-v2-migrations.mjs`、真实数据库金额/账本/幂等对账 |
| L7 | `node scripts/v2/check-contract-sync.mjs`、契约生成同步测试、门禁自证和前端类型检查 |
| L8 | `node scripts/v2/check-gate-runtime.mjs`、`node scripts/v2/check-metrics-contract.mjs`、备份/恢复/部署脚本 dry-run 和真实 staging 接线验证 |

合并失败或测试失败时：

1. 保留失败日志和当前合并 SHA，不得把失败结果标成通过。
2. 在未提交合并状态下使用 `git merge --abort`，或在已提交合并后建立反向修复提交；不得改写已发布的合并历史。
3. 将阻塞记录回写对应 Agent 的 `remaining` 和集成 `merge-report.md`。
4. 未通过的分支留在原 worktree，不得删除、重命名或用后续分支掩盖。

#### 6.5.5 六人流程的衔接和最终集成

L6/L7/L8 合并完成后，记录结果为新的 `INTEGRATION_BASE_SHA`，再按本文件既定的 Agent 依赖顺序 `E -> B -> C -> A -> D -> F` 创建或刷新六个 Agent worktree。补充分支不能替代 A-F 的职责验收；例如 L6 的代码仍由 C 验收，L8 的迁移和切换仍由 E 验收，最终构建、前端、契约和综合门禁仍由 F 验收。

最终集成前必须满足：

```powershell
git status --short --branch
git diff --check
node scripts/check-api-route-sync.mjs
node scripts/check-api-types.mjs
node scripts/check-migration-consistency.mjs
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-ledger-intact.mjs
node scripts/v2/assert-surefire-ran.mjs --min-tests=1500 --max-skipped=2
node scripts/check-pii-masking.mjs
```

`assert-surefire-ran.mjs` 必须在对应 `server-v2` Maven 测试完成后运行；不得用 `BUILD SUCCESS` 代替真实测试报告。随后再执行完整前端门禁、全量 Maven 测试、`scripts/security-gate.sh`、staging 切换、故障注入和回滚演练。

所有合并提交、Agent 提交、镜像 digest、测试日志、冲突决策和回滚记录必须归档。最终验收前保留全部源分支和 worktree；只有在集成分支通过 Go 门禁、完成远程备份并得到维护者明确指令后，才允许清理 worktree、删除分支或推送发布标签。分支合并本身不代表上线，也不改变本报告当前的 `NO-GO` 结论。

## 7. Go / No-Go 判定规则

### 7.1 直接 No-Go 条件

任一条件成立即 No-Go：

- 契约仍有后端无处理器的操作。
- 任一生产关键能力仍使用 `Unconfigured*`、`Unavailable*` 或 memory transport。
- 同幂等键充值存在被禁用的并发用例、500、死锁泄漏或重复资金事实。
- 真 RabbitMQ、MySQL、支付沙箱、对象存储、AI、通知或认证材料存储未通过 staging 实测。
- 任一后台声明功能仍固定返回 503 占位。
- schema 存在未决孤儿表，或没有空库/升级/回滚证据。
- staging 全量切换和回滚未演练。
- 生产切换没有机器可读的监控、值守、回滚窗口和实际演练记录。

### 7.2 Go 的最低证据包

只有同时满足以下条件才可提交 Go 评审：

1. `check-contract-sync --require-backend`、schema、迁移、V2-only、台账和安全门禁全部通过。
2. `server-v2` 全量测试通过，skipped 为 0，且关键集成测试均来自真实服务。
3. 前端 type-check、test、build、E2E 全部通过。
4. 真实 staging 完成端到端业务、故障注入、容量、恢复和回滚验证。
5. 所有 P0/P1 关闭记录均有文件、行号、测试、日志和指标；没有只写“已完成”的描述。
6. 每个 Agent 的 `agent-report.md` 均有 `remaining: none`，且所有证据文件可由命令复核。

## 8. 六人交付物总清单

| Agent | 必交代码结果 | 必交证据 | 不能用来替代完成的内容 |
|---|---|---|---|
| A | 4 个真实协议端点、契约 B2=0、实时协议实现 | HTTP/WS/SSE 抓包、双实例重连和重复投递日志 | 只有 Controller 编译通过 |
| B | Redis/Rabbit/ES/OSS/扫描/AI/通知/认证材料真实适配器、生产 fail-fast | 供应商沙箱日志、ACK/DLX、健康检查、恢复指标 | Mock、`Unconfigured*`、memory transport |
| C | 幂等并发、支付回调、钱包/账本/退款闭环 | 100 并发结果、锁等待、账本对账、回调重放 | 被 `@Disabled` 的测试或单次人工点击 |
| D | 管理端 503 清零、导出 worker、CSV、活动/板块/托管等业务出口 | 成功/失败/权限/重试/审计/E2E 记录 | 只建表、只建枚举或返回 503 |
| E | schema 孤儿=0、空库/升级/回滚、staging/切换 runbook | migration checksum、恢复点、对账、回滚耗时 | 静态迁移脚本通过 |
| F | 前端类型、错误态、实时客户端、i18n、最终集成构建 | type-check/test/build/E2E、镜像 digest、综合门禁 | `BUILD SUCCESS` 或旧日志 |

## 9. 最终判定

本次审查结论固定为：

> **NO-GO：V2 尚未完成，当前不可上线，也不可执行生产一次性切换。**

本报告只维护审查与六人并行整改规则，不修改业务代码，不覆盖既有 `HANDOFF-*`、`EXECUTION-STATUS.md` 或其他共享台账。6 个 AI 执行单元必须按照本文件逐项整改，并以真实环境证据重新运行 Go/No-Go 机器判定。

## 10. 2026-09-22 当前工作树复核校正（以本节为准）

本节覆盖前文可能存在的旧日志或旧读数。复核对象为当前工作树 `codex/v2-agent-e`，HEAD `44922e04`。

### 10.1 已复核通过的项目

- 前端串行生产构建：`npm.cmd run build`，admin、mini-program、i18n 等 3 个任务成功，退出码 0。此前并行构建产生的 `tsconfig.tsbuildinfo` 写入竞争不再作为失败依据。
- 前端类型检查和测试：此前复核为 type-check 9/9、测试 8/8；admin 1600 条测试通过。
- 后端：`cd server-v2; mvn -B -ntp "-Dmaven.repo.local=C:\Users\Admin\.m2\repository" test`，11 个模块、1991 tests、failures=0、errors=0、skipped=0、BUILD SUCCESS。
- 静态门禁：contract sync、migration consistency、V2 migrations、schema catalog、API route sync、API types、ledger intact、assert-surefire-ran 均通过。

上述结果只证明静态规则、编译和隔离测试通过，不代表真实依赖、业务闭环或生产切换完成。

### 10.2 当前仍失败或不可执行的门禁

1. `node scripts/v2/assert-v2-only.mjs` 当前退出码 1。命中 `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/ai/HttpAiGatewayAdapterTest.java:35` 的 `"/v1/chat/completions"`。必须改为 V2 测试路由、或提交有边界且可审计的豁免，并重新运行门禁；在此之前禁止合并。
2. `scripts/v2/check-gate-runtime.mjs` 与 `scripts/v2/check-metrics-contract.mjs` 不存在，但执行文档要求运行它们。必须补齐脚本并执行，或从执行文档删除已不适用的要求并更新验收矩阵，不能把 MODULE_NOT_FOUND 记为通过。
3. `node scripts/v2/run-e2e-suite.mjs` 因 Docker daemon 不可用失败。当前没有真实 MySQL/Redis/RabbitMQ/ES/对象存储/扫描/AI/通知/支付 staging 证据，因此总体仍为 NO-GO。
4. PII 脚本退出码为 0 但仍输出 6 条潜在敏感信息告警。必须逐条定性、脱敏或登记可证明的测试夹具豁免，不得只看退出码。

### 10.3 必须先修复的代码问题

| 级别 | 位置 | 问题 | 修复与验收 |
|---|---|---|---|
| P0/P1 | `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqInboxRepository.java` | `event_type`、`aggregate_type`、`aggregate_id` 永远写入 `"-"`，Inbox 丢失事件身份和聚合关联。 | 为 `InboxEvent`/端口补齐真实字段 getter，写入并读回真实值；增加真库断言、DLQ/审计关联断言。 |
| P0/P1 | `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/SearchIndexMirrorHandler.java`；`.../V2EventBackedE2EIT.java:414` | ES 关闭时 `onIndexUpsert` 缺少 `portReachable()` 短路，E2E 因此被 `@Disabled`。 | 补降级守卫，删除 `@Disabled`，在 ES 开启/关闭和重试/DLQ 两种环境运行真实 E2E。 |
| P1 | `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminOperationController.java:177`；`packages/api-contract/openapi.yaml:2678` | 只有创建导出任务 POST，没有 `GET /api/v2/admin/exports/{jobId}`；worker 已有 download 逻辑但前端拿不到文件。 | 增加 GET 路由、契约、权限/租户校验、过期和失败状态；补 E2E 下载验收。 |
| P1 | `server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/StudentVerificationApplicationService.java:254,280,458`；`.../EvidenceReader.java`、`EvidenceAccessRule.java` | platform admin 直接绕过 `viewScopeAllowed`，可跨校查队列、审核/撤销、改策略、读证明材料。 | 所有路径统一使用 `AuthorizedViewScope/viewScopeAllowed`；补授权学校允许、未授权学校拒绝的反向测试。 |
| P1 | `apps/admin/src/v2/views/users/index.vue`、`apps/admin/src/v2/views/shared/useCursorList.ts:96-99` | 用户关键词是本地过滤；首屏无匹配但 `hasMore=true` 时 phase 被置为 empty，页面隐藏 Load More，后续页永远不可达。 | 保留可继续加载状态或改为服务端 keyword 查询；增加“第 2 页才命中”回归测试。 |

### 10.4 契约声明但仍固定 503 的功能

以下端点不能以“能力登记”代替完成：

- `V2ErrandOrderController`：`POST /api/v2/errand/orders`；
- `V2PaymentController`：`POST /api/v2/payments`；
- `V2ReconciliationController`：`GET /api/v2/reconciliation/runs/{date}`；
- `V2MediaController`：媒体上传；
- `V2ContentController`：PHOTO/QUESTION/ANSWER/SECONDHAND/ERRAND、配图、投票、类型筛选等未装配路径；
- `V2AdminModerationController`：RESET_CREDENTIAL 等明确能力缺口。

工程师必须二选一：实现真实领域闭环并提供契约、集成、E2E 证据；或同步从 OpenAPI、前端入口、能力清单和验收范围移除。保留按钮/路由后固定 503 不能称为已交付。

### 10.5 集成和分支状态

当前工作树包含大量未提交修改、新增审计证据、构建产物和疑似测试凭据；不存在已验收的 `codex/v2-integration` 最终集成提交。L6/L7/L8 也没有完成“独立 worktree、干净提交、逐分支验收、按顺序合并”的闭环。

执行顺序必须是：

1. 先分类并提交可追溯检查点，排除 `tsconfig.tsbuildinfo`、密钥/凭据、临时日志和未审计证据。
2. 创建独立 `codex/v2-integration`，按 `L6 -> L7 -> L8` 使用 `--no-ff --no-commit` 合并，每个分支解决冲突后单独运行验收并保存 SHA/日志。
3. 修复本节 P0/P1 和 V2-only 门禁，再重跑全量后端、前端、契约、迁移、安全、真实依赖和 staging 验收。
4. 只有所有 P0/P1 关闭、skipped=0、真实 E2E/故障注入/回滚通过，且工作树干净，才允许把结论改为 GO。

本节结论：**当前仍为 NO-GO，工程师“已完成”的说法未被证据证实。**

## 11. 2026-09-24 当前复验记录

本节是对本轮工作树的新增复验记录，不覆盖前文历史事实。复验对象为当前 `main` 工作树，所有通过项均已在本轮重新执行命令确认。

### 11.1 本轮已完成并复验通过

- V2 content、money、social 三个配置上下文已通过 `ObjectProvider<V2Metrics>` 获取指标 Bean；缺失时使用 `V2Metrics.noop()`，避免测试/精简上下文因强依赖启动失败。
- 仓内 `docker-v2/alertbridge` 已实现钉钉 webhook、HMAC-SHA256 签名、HTTPS 校验、重试、并发限制、JSON 大小限制和 readiness 失败保护；`node --test docker-v2/alertbridge/server.test.mjs` 为 8/8 通过。
- `docker-v2/docker-compose.yml` 已接入 alertbridge，Alertmanager 依赖其健康状态；监控规则、Grafana 面板和 K8s ServiceMonitor 已清理过期 `INERT`/旧说明。
- `node scripts/v2/check-metric-emission.mjs` 通过：53 个消费指标、28 个发射指标、22 个登记缺口、33 条告警规则，R8/R10/R11/R12/R13/R14 均通过。
- `node scripts/v2/check-metrics-contract.mjs` 通过：26 个注册指标，告警引用但未注册为 0。
- `node scripts/v2/check-v2-migrations.mjs` 通过：V1~V29 连续，29/29 迁移具有 rollback。
- `node scripts/v2/check-ledger-intact.mjs`、`node scripts/check-api-route-sync.mjs`、`node scripts/check-api-types.mjs`、`node scripts/check-migration-consistency.mjs`、`node scripts/check-pii-masking.mjs` 均通过；API 路由门禁显示 119 个操作、91 条路径，B2 后端缺失处理器为 0。
- `node scripts/v2/assert-v2-only.mjs` 通过：扫描 1210 个文件，命中 0，豁免 19 个。
- `node scripts/v2/check-gate-runtime.mjs` 通过：18 个门禁文件、12 个施加判据，CI 运行时覆盖其调用的门禁。
- `node scripts/v2/check-baseline-table.mjs` 通过：表格 7 行×9 列与基线 JSON 逐格一致。
- `node scripts/v2/assert-surefire-ran.mjs --min-tests=1500 --max-skipped=2` 通过：11 个模块、284 份报告，共 2205 tests，failures=0，errors=0，skipped=0。
- `cd server-v2; mvn -B -ntp -pl feige-bootstrap -am test` 通过，reactor 各模块为 `SUCCESS`，最终 `BUILD SUCCESS`；反假绿脚本同时确认所有要求模块都有本轮 surefire 报告。
- `npm.cmd exec -- turbo test --force` 通过：8 个前端包全部实际执行，管理端 28 个文件/397 tests、小程序 17 个文件/98 tests，其他共享包测试也全部通过。
- `npm.cmd exec -- turbo type-check --force` 通过：9 个 type-check/build 任务全部成功；此前 `npm.cmd run build` 的管理端和小程序生产构建也成功。

### 11.2 本轮未完成或无法验收

- `node scripts/v2/prove-alert-delivery.mjs` 未通过，失败原因是当前环境 Docker daemon 不可用（Docker engine named pipe 不存在/不可连接），不是告警业务断言失败。Alertmanager、alertbridge、RabbitMQ、数据库和真实网络投递因此尚未完成 Docker-backed 验收。
- 尚未取得真实 staging 的 MySQL、Redis、RabbitMQ、Elasticsearch、对象存储、病毒扫描、AI、通知、支付和学生认证材料存储证据；不能把单元测试或能力登记视为生产闭环。
- 尚未完成真实钉钉机器人签名、HTTPS 证书链、限流/重试、故障注入、恢复和回滚演练。
- 前文列出的固定 503 业务能力、真实依赖 E2E、分支逐项集成和干净提交闭环，不能由静态门禁自动关闭，仍须按第 10 节逐项验收。
- 工作树仍有大量未提交修改和新增文件；本轮没有执行提交、分支合并或清理操作，也没有把构建产物、临时目录和疑似测试凭据纳入交付。

### 11.3 当前判定

代码级门禁、静态契约和 V2 后端单元测试已达到本轮记录的通过标准；真实依赖、外部供应商、Docker-backed E2E、staging 切换/回滚和未关闭的 P0/P1 仍缺证据。因此本轮最终判定保持：

> **NO-GO：不得上线，不得执行生产一次性切换。**

在 Docker daemon 可用且具备 staging 凭据后，必须重新运行告警投递证明、完整 E2E、故障注入、恢复/回滚演练和所有 P0/P1 的逐项验收；只有证据归档、工作树清洁、分支集成完成后，才允许重新评估 GO/NO-GO。

### 11.4 对第 10.3 节历史缺口的源码复核

第 10.3 节是 2026-09-22 的历史快照，不能机械照搬为当前未修复清单。本轮逐项读码确认以下五项在当前工作树已有实现，但真实依赖验收仍另算：

| 历史项目 | 当前工作树证据 | 仍需验收 |
|---|---|---|
| Inbox 事件/聚合字段占位 | `InboxEvent` 现含 `eventType/aggregateType/aggregateId` getter，`JooqInboxRepository.insertIfAbsent` 写入真实字段；旧注释已在本轮修正。 | 真库 insert/read-back、DLQ/审计关联。 |
| ES 未配置降级与被禁用 E2E | `SearchIndexMirrorHandler` 的 upsert/delete 均以 `configuredWithoutBackend()` 区分未配置与真实 ES 暂时掉线；`V2EventBackedE2EIT#indexUpsertDegradesInsteadOfDeadLettering` 已有 `@Test` 且无 `@Disabled`。 | Docker-backed E2E 以及真实 ES 掉线/重试/DLQ。 |
| 管理端导出取件 | `V2AdminOperationController` 已有 `GET /exports/{jobId}`，调用 `AdminExportJobWorker#download`；OpenAPI 已有对应路径。 | 真库任务状态、租户隔离、对象存储签名 URL 与下载 E2E。 |
| 学生认证跨校授权 | `StudentVerificationApplicationService` 审核/撤销路径调用 `viewScopeAllowed`；`EvidenceAccessRule` 读取证明材料也调用它，`EvidenceReader` 对平台管理员要求显式平台范围。 | 带真实授权数据的跨校反向集成测试和审计。 |
| 管理端本地关键词分页 | `useCursorList.restorePhaseAfterLoad` 在本地首屏无命中且服务端仍有下一页时保持 success，使“加载更多”可达；对应回归测试本轮随管理端 397 个测试通过。 | 服务端关键词能力仍未落地；当前仍仅筛已加载行，须维持 UI 明示口径。 |

因此这五项标记为“代码已有修复/待真实验收”，而不是“当前代码仍缺实现”。第 10.4 节固定 503 能力与外部系统验收并未因上述更正而关闭，最终判定仍为 NO-GO。

## 12. 2026-09-24 提现风险隔离与复验增量

本节只记录当前工作树的新增事实；第 2、10 节是历史快照，其早期统计与本节不同时以带日期的本轮命令输出为准。**总体仍为 NO-GO；提现功能未交付。**

### 12.1 当前保护范围

- `POST /api/v2/withdrawals` 目前在进入 `WalletApplicationService.requestWithdrawal` 前返回 `503 CAPABILITY_NOT_CONFIGURED`。不会创建新的 `PENDING` 提现单，也不会冻结新的余额。有效性检查（身份、幂等键、请求格式）仍可能先返回对应的 4xx。
- `GET /api/v2/withdrawals` 和 `GET /api/v2/withdrawals/{id}` 保留历史读取；详情收敛到当前租户及钱包所有人，不能用同校其他人的单号取数。
- `packages/api-contract/openapi.yaml` 将创建操作标注为 `x-implementation-status: disabled`，写明 503 和禁用原因；生成的 TypeScript schema 已同步。客户端不能将 503 自动重试为一笔新的资金申请。
- 管理端及小程序的 `createWithdrawal` 封装现在均强制 `skipRetry: true`，调用方传入 `skipRetry: false` 也不能重新打开自动退避重试；已有回归用例分别锁定此行为。手动再次点击/第三方客户端重发仍须由服务端拒绝，不能只依赖客户端约束。
- 这只是防止继续新增冻结资金的临时安全措施，**不是**真实出款、拒付、解冻、审核或对账功能的实现。OpenAPI 保留了未来启用时的 201 形状，不能将其解读为当前可用。

### 12.2 存量 `PENDING` 提现单必须逐笔处置（P0）

关闭写入口不改变此前可能已落库的 `settlement_record(kind=WITHDRAWAL, state=PENDING)` 或 `wallet_account.frozen_minor`。在任何生产切换或重新开放申请之前，必须由有资金操作权限的人员按以下顺序办理，并在受控审计系统留存证据：

1. 在目标环境的**只读快照**中盘点提现单，按 `tenant_id`、`id`、`payer_account_id`、`amount_minor`、`currency`、`state`、`requested_at` 建台账；同时关联幂等记录、冻结分录、钱包余额及既有补偿单。不要仅凭当前代码推断生产中不存在存量单。
2. 对每笔单核查支付渠道或银行的真实出款事实、外部流水号、到账结果及潜在的在途回调；没有可核实的出款凭证，不得直接调用 `completeWithdrawal`。已经出款但账本未结的单先核清渠道金额和收款人，再经双人复核补记；不得重复打款。
3. 确认未出款且可撤销时，走有审计和幂等保护的拒绝/解冻流程；确认已经出款时，走经验证的结算流程；事实不清、金额不符或状态冲突时建立补偿案件并暂停自动处置。严禁通过手工改 `state` 或直接改 `frozen_minor` 代替账本双式分录。
4. 对每笔处理记录前后钱包可用/冻结余额、账本分录、结算状态、渠道凭证、执行人、复核人、时间及 trace ID；复跑资金总账与渠道对账，确保无重复出款、无悬挂冻结、无负余额。未完成的单继续纳入每日异常告警并明确负责人。
5. 新提现链路必须先具备受控的收款目标、渠道请求和回执、幂等出款、失败解冻、超时查询、重复回调保护、账本及渠道四方对账、隐私和权限保护；通过真实支付沙箱与故障注入后，方可修改该接口的禁用状态和 503 契约，并补客户端状态及端到端回归。

### 12.3 本轮命令与结论边界

| 命令或证据 | 本轮结果 | 边界 |
|---|---|---|
| `cd packages/api-contract; npm.cmd test` | 2 个文件、38/38 测试通过，退出码 0；包括提现禁用/503 契约及生成物同步 | 静态契约，不证明真实出款 |
| `git diff --check` | 退出码 0；输出仅有 Git 关于 LF/CRLF 的转换警告 | 不检查未跟踪文件，也不证明功能完成 |
| `node scripts/v2/check-contract-sync.mjs` | 退出码 0；119 个操作、91 条路径，B2 无处理器 0 | 仍有 8 处未解析调用、2 个参数 filter 缺口、4 条响应类型未判和 69 处响应必填发射点无法判定；不得称为全契约零盲区 |
| `cd server-v2; mvn test -DskipITs -q` 与 Surefire 报告复核 | 本轮此前执行为 1979 tests、0 failures、0 errors、0 skipped | 不包含需要 Docker/外部服务的 IT；与 §11 的历史 2205 数不是同一命令/批次，不可混加或替代 |
| `turbo test --force`、`turbo type-check --force`、`turbo build --force` | 本轮此前执行，均退出码 0 | 只证明本地前端包门禁；不包含微信真机及 staging E2E |
| Admin `vitest run src/v2/api/money.spec.ts src/v2/api/client.spec.ts`；Mini `vitest run src/v2/services/api/money.spec.ts src/v2/services/api/client.spec.ts` | 新增测试先各自因 `skipRetry: false` 按预期失败；修复后管理端 36/36、小程序 26/26，通过 | 定向验证调用端不自动重试提现；不证明网关、资金链路或真机体验 |
| Admin、Mini 分别执行 `npm.cmd run type-check` | 两端退出码均为 0 | 仅为本次增量的前端类型检查 |
| `npm.cmd exec -- turbo test --force` | 8 个包实际执行、8/8 通过；管理端 29 个文件/398 tests（新增 1 条） | 单元/组件测试，不包含真实供应商及部署验收 |
| `npm.cmd exec -- turbo type-check --force` | 9 个任务实际执行、9/9 通过 | 类型检查不覆盖运行时及生产环境 |

Docker daemon 当前不可连接；支付/通知/AI/对象存储等供应商沙箱、真库与 MQ 端到端、告警投递、staging 切换和回滚均无本轮通过证据。工作树已有大量未提交改动，本轮未执行提交、合并、清理或生产操作。上述代码级通过项不能证明“全部功能正常、没有 bug、行业领先”，保持 **NO-GO**。

## 13. 2026-09-24 管理端导出并发隔离增量

- 根因：原实现仅按状态 CAS；旧 RUNNING 租约被回收后，任务可经历 RUNNING→PENDING→RUNNING，旧 worker 仍可能提交 DONE/FAILED。所有轮次还共用 `<tenant>/<job>.csv`，旧 worker 的失败清理可能删除新 worker 已完成的文件。确定性交错回归先按预期失败（新 DONE 文件被删），修复后通过。
- 另发现历史 `tenant_id IS NULL` 的 DONE 平台级任务在下载时绕过租户判断：学校管理员能取得签名链接，回归先按预期失败；现要求平台管理员角色同时持有 `PLATFORM_SCOPE`，学校管理员与无该 scope 的平台角色均拒绝。历史平台级任务仍须按真实数据盘点和审计。
- V30 新增 `lease_token`、`artifact_key`。每次领取生成独立 UUID；RUNNING 的完成/失败/回收须同时匹配状态与租约；每次尝试写独立文件键，只有获胜的 DONE 把实际键落库，下载与过期回收读取该键。旧 DONE 行无 `artifact_key` 时仍按迁移前的键签名，保护既有下载。
- 上线前必须在真库执行 V29→V30 升级和回滚演练，对旧 DONE 行、旧 RUNNING 行、新旧 worker 交错、对象存储真实签名/删除做集成验证；发布时先停旧导出 worker 并等待在途执行结束，再迁移与启动新版。U30 只有在新版任务都过期、无新版 worker 运行后才可执行，否则新版 DONE 行会丢失产物定位字段。
- 租约过期后旧 worker 进程彻底崩溃，或文件写出后进程在 CAS 前崩溃，仍可能留下无数据库引用的独立文件。上线前须配置并验证仅针对 `admin-exports/` 的生命周期清理/对账扫描，保留时间须覆盖最大下载有效期、重试与审计窗口；不能盲删数据库仍引用的 DONE 文件。此项未获真实对象存储验收证据，保持 **NO-GO**。
- 本轮回归先看到旧实现删除新产物的断言失败，修复后定向 worker/仓储测试通过；另覆盖旧租约恢复时新租约仍处于 RUNNING 的 ABA、旧 DONE 文件键回退读取。`cd server-v2; mvn test -DskipITs -q` 退出码 0，Surefire 统计 11 个模块共 1983 tests、0 失败/错误/跳过；`node scripts/v2/check-v2-migrations.mjs` 确认 V1~V30 连续且 30/30 rollback，门禁自测 9/9；改动文件 `git diff --check` 退出码 0。以上均不是 MySQL/S3 实测：`docker info` 仍因 Docker Desktop Linux Engine named pipe 不存在而失败，故尚未运行 Docker-backed 迁移和并发 E2E。

## 14. 2026-09-24 导出状态查询权限与本轮复验

- `AdminQueryService.runExportJob` 虽无生产调用方，仍是公开服务方法；历史平台级导出任务的 `tenant_id IS NULL` 曾绕过权限判断并将 DONE 任务返回给学校管理员。新增 `legacyPlatformExportStatusRequiresPlatformScope` 回归，先观察到“期望抛错、实际返回任务”的失败，再要求平台角色同时持有 `PLATFORM_SCOPE`；学校管理员和缺少该 scope 的平台角色均不能读取历史任务。该路径的判断与 `AdminExportJobWorker.download` 一致，后者已有独立回归。保留服务方法的既有语义，其余行为不变。
- 修复后运行 `cd server-v2; mvn -q test`，退出码 0；`node scripts/v2/assert-surefire-ran.mjs --min-tests=1500 --max-skipped=2` 复核 11 个模块、1985 tests、0 failures、0 errors、0 skipped。此命令未启用 `-Pintegration`；不能将其计为真实 MySQL/MQ/对象存储 E2E。
- 前端执行 `pnpm exec turbo test --force`（8/8 任务，缓存命中 0）、`pnpm exec turbo type-check --force`（9/9，缓存命中 0）、`pnpm build`（3/3）、`pnpm exec turbo lint --force`（5/5），均退出码 0。执行环境的 `pnpm` 命令未在 PATH 中解析，通过已安装的 `pnpm.cmd` 绝对路径执行；lint 脚本部分含 `--fix`，运行前后 `git status --short` 的文件集合未变化。`pnpm build` 的 i18n 子任务命中缓存，不应称所有构建任务均重跑。
- `node scripts/p0-gate.mjs` 四项通过；`assert-v2-only --strict` 扫描 2527 文件、命中 0；V2 迁移 30/30；路由/契约、API 类型、指标契约和 CI 运行时检查均退出码 0。契约门禁仍容许 8 处动态调用点及 69 处必填响应发射点无法静态判定；门禁通过并不等于接口字段全面验收。
- `docker info` 当前失败：Docker Desktop Linux Engine 的 named pipe 不存在。Testcontainers、告警实际投递、真实迁移与回滚、对象存储导出并发和 staging 演练均未通过本轮验收。生产 Controller 仍含按状态筛选、媒体直传、部分内容类型、跑腿下单、提现出款、业务日对账等固定 `CAPABILITY_NOT_CONFIGURED` 路径；必须按第 10.4 节逐项实现并验证或从契约与 UI 同步移除。总体保持 **NO-GO**，不得将单元门禁等同于全部功能交付。

## 15. 2026-09-25 历史提现状态筛选与全量测试复验

- 历史提现列表的 `status=REQUESTED/PAID/FAILED` 现在分别映射到结算记录的 `PENDING/SETTLED/(FAILED, REVERSED)`。查询在数据库的 `tenant_id + payer_account_id + kind=WITHDRAWAL` 限制内先按状态过滤，再按结算单 ID 游标分页；没有钱包的用户仍返回空页。详情继续校验本人钱包归属。`APPROVED/REJECTED` 没有对应的审核领域事实，已从 OpenAPI 的 `WithdrawalStatus` 和生成类型中移除；旧取值现在返回 400，不能假装返回正确的筛选结果。
- 定向回归先观察到旧代码对 `status=PAID` 返回 503；修改后覆盖 PAID/FAILED 的接口映射、FAILED/REVERSED 的 SQL 谓词，以及失败记录之间穿插待处理记录时的跨页结果。`POST /api/v2/withdrawals` 仍然拒绝写入并返回 503；该筛选改动**不代表**出款能力已交付或可以重新开放申请。
- 管理端和小程序的 `listWithdrawals` 参数已改为引用生成的 `WithdrawalStatus`，不再允许调用端以任意字符串编译通过。两端各有独立 `.typecheck.ts` 断言签名与生成契约完全相同；改动前均观察到期望的类型错误，改动后 `npm.cmd run type-check` 均退出码 0。曾尝试放在 `.d.ts` 中，但 `skipLibCheck` 使负向变异错误地通过，已撤回该无效形式；小程序断言移至被类型检查覆盖的 `config/` 目录，避免误计入运行时覆盖率，移位后再次用负向变异证实会失败。
- `cd server-v2; mvn -q test` 本轮退出码 0；随后 `node scripts/v2/assert-surefire-ran.mjs --min-tests=1500 --max-skipped=2` 从 11 个模块的 234 份 Surefire 报告统计 1988 tests、0 failures、0 errors、0 skipped。此前定向 Java 测试与 API 契约测试 39/39 通过，契约生成物同步和 `git diff --check` 通过。这些都是代码级验证，本轮没有启用需要真实依赖的 integration profile。
- `node scripts/v2/check-contract-sync.mjs` 本轮退出码 0，确认契约 119 个操作、91 条路径、后端无缺处理器；但仍有 8 个动态客户端调用点未解析、管理端 `filter` 查询参数缺口 2 项、响应类型未判 4 条以及必填出参发射点无法判定 69 处。8 个未解析点目前均在两端 `client.ts` 的泛型分页封装内；不能把此门禁的通过解释为所有调用和字段已获全量验收。
- 上线阻断维持原判：Docker-backed E2E、真库迁移/回滚、真实对象存储、支付及通知供应商沙箱、告警实际投递、staging 切换/回滚和存量 `PENDING` 提现逐笔处置仍缺目标环境证据；其他固定 503 能力未逐项关闭。保持 **NO-GO**，不得执行生产切换。

## 16. 2026-09-25 AI 扣费认领与并发恢复复验

- 原因：先扣账本、后插入 `ai_usage_record` 的旧路径在数据库写入失败或结算回执丢失时，会出现真实扣费与用量事实失联；单靠 `business_event_id` 唯一键无法防止这种顺序错误。新增测试先复现该失败，然后调整为先持久化 `PENDING_CHARGE` 认领，再以认领 ID/幂等键调用结算，只有账本确认 `APPLIED` 且认领 CAS 成功才打开模型流。并发测试通过闩锁固定请求交错，证实同键两请求只产生一次账本扣费、一个成功回合及一条助手消息，另一请求返回冲突。
- V32 增加认领使用的 `wallet_account_id` 和 SHA-256 `request_fingerprint`，存储适配器写入并读回，两者在重试前比对；钱包、提问、模型及 RAG 参数等改变会拒绝复用原扣费结果。历史行没有原请求指纹，不能安全推断其付款钱包，因此旧行用同键重试会拒绝（上线迁移需明确告知客户端以新键重试，并对历史未完成扣费逐笔对账）。余额不足的认领改为 `CHARGE_REJECTED` 终态，同键加款不会意外重新发起旧扣款，新回合须使用新键。V32 回滚会删除这两个字段及新认领的恢复依据，只允许停写并完成对账后执行。
- 本轮 `mvn -q test` 退出码 0；随后 Surefire 反假绿门禁从 11 模块、234 份报告统计 2007 tests、0 failures、0 errors、0 skipped。通过本机 `C:\Users\Admin\AppData\Roaming\npm\pnpm.cmd` 执行的 `turbo test --force`（8/8）、`turbo type-check --force`（9/9）和 `turbo build --force`（3/3）均退出码 0、缓存命中 0；普通 `turbo` 命令因当前会话 PATH 找不到 pnpm 而无法启动。`check-v2-migrations` 验证 V1..V32 连续、32/32 回滚；`node scripts/p0-gate.mjs` 四项通过；`check-ledger-intact`、`check-contract-sync`、`git diff --check` 退出码均为 0。契约门禁仍容忍 8 处动态调用未解析和 69 处必填出参无法判定。
- **仍为 NO-GO**：`docker info` 无法连接 Docker Desktop Linux Engine，V32 真 MySQL/Flyway 升级与回滚、真实并发账本、容器 E2E 均未验收；`CHARGED` 但没有 `message_id` 的进程崩溃回合缺少超时追踪与自动回补，`completeTurn` 的多表写入/事件发布缺真实事务集成验证。上线前须实现可持久恢复的回合租约与逾期对账（按认领键查账本实况，确认没有活跃流后退款或补全，保留人工审计），以真库故障注入验证扣费成功后进程退出、消息落库中断、退款回执丢失和多实例竞争；同时完成前节列出的真实供应商、staging 与固定 503 验收。不能以本轮单元测试代替上线验收。
