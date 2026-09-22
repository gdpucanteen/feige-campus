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
