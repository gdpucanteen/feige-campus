# 肥哥校园 V2 全量重写与行业领先交付主执行文档

> 文档性质：唯一有效的工程执行基线。本文已收编本次架构评审、全量整改、V2 重写、P0 安全、页面构建器、编辑器和发布门禁计划。工程师只按本文执行；历史审计报告、运维手册和代码注释仍是参考资料，但不得产生与本文冲突的实施口径。
>
> 版本：V2-MASTER-2026-09-18
> 适用仓库：`C:\Users\Admin\Desktop\feige-campus`
> 最后整理：2026-09-18
> 负责人：架构负责人、后端负责人、前端负责人、DBA、QA、PM、SRE、安全/合规负责人共同签字

## 0A. 本次最终决策：V2 一次性切换，交付态彻底移除 V1

本节优先级高于本文此前收编的任何旧计划、附录和兼容性描述。用户已明确选择“不要 V1，直接把 V2 全部写完并上线”。因此最终执行口径如下：

1. **V1 不部署、不接流量、不参与运行时回滚、不作为 V2 的代码依赖。** 最终生产拓扑只包含 V2 服务、V2 数据库、V2 消息/缓存/搜索和 V2 前端。
2. **不做 V1/V2 双跑、影子流量、按比例灰度或 V1 回退。** 上线采用一次性停写、数据冻结、迁移校验、V2 单切和旧系统下线。V2 必须先在 staging 完成全量演练，再进入生产切换窗口。
3. **旧客户端必须强制升级。** V2 上线前发布最低版本门槛；旧版本请求统一返回 `CLIENT_UPGRADE_REQUIRED`，不得通过 `/v1` 兼容控制器继续提供旧业务。
4. **历史数据只允许一次性 ETL 导入 V2。** 导入完成后以 V2 数据库为唯一事实源；旧库保留加密只读快照，供审计和争议核验，不作为线上查询或写入依赖。
5. **外部支付机构已有回调不能被删除。** 仅保留一个位于 V2 的 `PaymentCallbackAdapter`，负责接收供应商既有回调格式、验签并转换为 V2 事件；它不是 V1 服务，也不承载任何 V1 业务逻辑。切换前必须在支付机构侧完成回调 URL、证书和重试窗口变更。
6. **不能回滚到 V1，不等于不能恢复。** 发布失败时只能执行 V2 的数据库快照恢复、事件补偿、入口关闭和人工清算；恢复目标是 V2 上一个已验证快照。资金、认证、审计事实一律通过反向分录/补偿恢复，禁止删除或覆盖事实。
7. **一次性切换允许短暂停机。** 计划中必须明确维护窗口、停写时长、用户公告、客服话术、支付渠道暂停策略和切换失败的 V2 恢复步骤。若业务要求零停机，则必须先完成供应商和客户端的 V2 协议切换，不能用 V1 兜底。
8. **最终默认分支和交付物只保留 V2。** 切换验收完成后，删除默认分支中的 V1 后端、旧 API、旧前端协议、旧部署清单、旧 CI 入口和旧运行配置；V2 目录收敛为标准目录，生产镜像不得包含迁移源代码。V1 只允许存在于不可变 Git 历史和受控加密审计归档中，不得作为可启动工程继续维护。

### 0A.1 工程硬门禁

- CI 失败条件：出现 `V1CompatibilityController`、`/v1` 业务路由、V1 DTO/Service 依赖、旧数据库线上连接、双写/影子流量开关或“回切旧应用”脚本。
- 允许在切换前临时保留的历史格式处理内容仅限：一次性 ETL、审计快照读取、支付供应商回调映射和数据校验脚本；它们必须位于 `scripts/v2/migration` 或 V2 的 external adapter，不能被生产应用依赖，并标注 owner、用途、到期时间和 `REMOVE_AFTER_CUTOVER`。
- 任何“兼容”字样都必须说明兼容的是外部协议/历史数据格式，而不是 V1 运行时。未标注 owner、删除日期和测试证据的兼容代码不得合并。
- Task 17 完成后，默认分支执行静态门禁：旧业务包、旧 Controller、旧 Service、旧前端 API、`/v1` 路由、旧构建任务和旧部署资源命中数必须为 0；一次性迁移工具转存到受控归档并从生产构建上下文排除。

### 0A.2 一次性切换顺序（工程师逐项执行）

1. 冻结 V1 写入、定时任务、MQ 生产者和管理后台写操作；记录冻结时间和数据库 GTID/binlog 位点。
2. ~~导出并加密保存 V1 快照，执行 ETL 到全新的 `feige_campus_v2`；导入用户、学校、认证、内容、订单、支付、钱包、账本、审计和运营数据。~~
   **（2026-09-21 作废：见 §0A.3。V1 库内只有演示数据，没有要迁移的历史事实。）**
3. ~~运行逐表行数、主键映射、金额汇总、账本平衡、状态分布、PII 脱敏、孤儿记录、索引和外键校验；任何差异均不得带病切换。~~
   **（2026-09-21 作废：同上。Task 14 的全部判据随之作废，`scripts/v2/check-schema-catalog.mjs` 已把 ETL 四张表登记为"ETL作废"孤儿表。）**
4. 在 staging 使用生产脱敏快照完整演练：停写、导入、回调切换、前端强更、V2 启动、核心交易、对账、故障恢复和快照恢复。
5. 生产维护窗口内切换 DNS/API 网关、支付回调 URL、WebSocket/SSE 入口和前端发布；V2 只读健康检查通过后开放写入。
6. 切换后执行 2 小时高频资金/权限/认证/消息巡检，随后 24 小时值守；发现异常立即关闭 V2 写入口并按 V2 快照/补偿 runbook 恢复。
7. 验收通过后销毁 V1 运行凭据、撤销 V1 网络入口、停用 V1 容器/任务/队列消费者；旧库仅按合规期限加密归档，最终按审批销毁。
8. 完成 Task 17 仓库收口：给切换前源码打只读审计标签，删除默认分支中的 V1 可运行实现，把 V2 目录收敛为标准目录，重写根构建、CI、部署和开发文档，并证明从全新 clone 只能构建、测试和启动 V2。

### 0A.3 决策记录：无历史数据要迁（2026-09-21）

决策人：技术负责人（架构负责人代签）。执行人：审计与整改各轮工程师。

1. **V1 库内是演示数据，没有任何需要保留的历史事实。** 因此 0A.2 第 2~3 步、附录 B **Task 14 整段作废**，
   第 4 步的 staging 演练不再需要"生产脱敏快照"，直接以 V2 空库 + 造的样本数据演练。
2. **作废只影响数据面，不影响任何安全/资金/租户门禁。** Task 15 的故障注入、回调重复、退款并发、
   跨校越权、消息重放、ES 重建、客户端强更，以及 Task 16 的支付回调切换与 24 小时值守，一条不删。
3. **V1 代码自 2026-09-21 起冻结隔离而非删除**：切换前源码打只读审计 tag，`server/`、V1 的 `docker/`
   与 `k8s/`、两个前端的 V1 页面族移入 `legacy-v1/` 并从 CI、构建、部署与开发文档中摘除；
   默认命令只能构建和启动 V2。Task 17 的"删除"在该隔离被确认无引用后执行。
   依据不变：不可逆动作要先有可逆的一步（tag + 归档），这是 Task 17 第 1 步的原意。
4. 由此，附录 B 的执行顺序改为：`Task 0~13 完成建设 → Task 15 staging 演练（无 ETL）→ Task 16 生产一次性切换 → Task 17 收口`。
   `historical_id_map` 等 ETL 表按第 3 条随 Task 17 一并处理，不得留在 V2 schema 里当"已交付"。

## 0. Goal

把现有肥哥校园完整重建为可验证、可恢复、可观测的模块化单体 V2。核心领域（身份与租户、学生认证、内容访问、资金账本、支付履约、二手、跑腿、实时通信和管理后台）全部重写；V2 是唯一线上应用和唯一业务事实源；旧客户端强制升级，旧 API/旧服务不再提供业务流量；历史数据只通过一次性 ETL 转换后导入，旧字段不得形成运行时分支；旧库仅加密归档；未成年人独立产品板块不再建设。

“最高质量”只能通过证据定义，不能承诺绝对零 Bug。任何涉及资金事实、租户隔离、隐私、认证内容可见性、支付回调、数据迁移和实时消息的缺陷，必须在发布前关闭或形成书面例外并由技术负责人、PM、法务/安全和 SRE 联签。

## Architecture

采用模块化单体：Web/REST、WebSocket 和 SSE 只负责适配；Application 层编排用例；Domain 层承载聚合、状态机和策略；Infrastructure adapter 负责 MySQL/jOOQ、Redis、RabbitMQ、Elasticsearch、OSS、微信/备用支付和教务系统。领域依赖方向只能是 `web -> application -> domain <- port <- adapter`，跨领域通过应用端口、查询模型或版本化领域事件通信。V2 使用独立 `server-v2/` 代码树和 `feige_campus_v2` 数据库；生产环境不部署旧系统、不提供 V1 adapter，只有一次性迁移脚本和外部供应商协议适配器。

## Tech Stack

保留 Java 21、Spring Boot 3.5、MySQL 8.4、Redis 7.4、RabbitMQ 3.13、可选 Elasticsearch 8.17、Taro 4.2 + Vue3、Vue3 + Vite + Element Plus、Docker/Kubernetes；V2 新增 jOOQ、Flyway、OpenAPI Generator、OpenTelemetry、Testcontainers、ArchUnit 和 Resilience4j。版本以仓库锁文件、Maven BOM 和 CI 构建输出为准，不允许工程师临时升级主框架来绕过测试失败。

## Global Constraints

- 本文是唯一执行计划；任何新增任务必须先更新本文并由架构负责人批准，不能在聊天记录或个人笔记中另立口径。
- 不删除历史用户数据、账务事实或审核证据；这些数据必须一次性转换导入 V2 或按合规要求加密归档。V2 不实现旧客户端入口；删除/下线功能必须有产品决策、离线迁移映射和 V2 恢复说明。
- 所有涉资、权限、隐私、租户、认证内容、支付回调和消息可靠性修改必须先测试后实现，并保留可审计证据。
- 不以 mock、截图、编译通过或单机成功代替真实数据库、并发、弱网、恢复和一次性切换证据。
- 任何命令失败都必须记录实际输出、根因、影响和修复；不得通过删除测试、放宽断言或静默降级掩盖失败。

## 1. 最终技术决策

- 采用“模块化单体 + 独立 V2 数据库 + 核心领域全量重写 + 一次性切换”，不直接拆微服务；不做 V1/V2 双跑、影子流量或 V1 回退。
- 保留 Java 21、Spring Boot 3.5、MySQL 8.4、Redis 7.4、RabbitMQ 3.13、可选 Elasticsearch 8.17、Taro 4.2 + Vue3、Vue3 + Vite + Element Plus、Docker/Kubernetes。
- V2 新增 jOOQ Repository adapter、OpenAPI Generator、OpenTelemetry、Testcontainers、ArchUnit、Resilience4j、Outbox/Inbox、不可变资金账本、TenantContext/AccessScope、ContentAccessPolicy。
- 任何新代码不得把 Redis 当最终余额、永久幂等事实或审计事实；不得把 `afterCommit` 当作资金履约唯一触发器。
- 学校租户由服务端上下文和授权范围决定，客户端 `schoolId` 不能改变安全租户。
- 学生认证由学校开关控制，用户自愿申请、管理员审核；认证开关打开后，未认证用户不能查看认证用户发布内容的正文、评论、回复、转发附言、搜索摘要、通知正文、WebSocket 正文或 AI 摘要。
- 不新增未成年人模式、年龄分层、未成年人支付额度和时段限制；保留通用实名、支付风控、内容审核、隐私协议和合规要求。
- 任何实际执行时的 Flyway 最新版本以 `node scripts/check-migration-consistency.mjs` 输出为准，不在计划中硬编码 V60/V61。

## 2. 工程师统一执行方式

每个任务都必须按以下顺序执行，不能只提交代码截图：

1. **读取任务边界**：确认任务所属阶段、前置任务、影响的 API、表、MQ、缓存、页面和定时任务。
2. **建立工作分支**：`git switch -c codex/v2-<task-id>-<short-name>`；禁止直接在发布分支开发。
3. **保存基线证据**：执行任务指定的现状测试、数据库行数/金额汇总、消息 backlog、接口样例和截图；结果保存到 `audit-evidence/<task-id>/<timestamp>/`。
4. **列出文件清单**：PR 描述必须列出将创建、修改、删除的每个文件；未列出的文件不得顺手修改。
5. **先写失败测试**：为正常、非法、权限、跨校、重复请求、重复回调、并发、超时、弱网和 V2 快照恢复/补偿场景建立测试，再实现代码。
6. **实现最小闭环**：先完成领域规则和事务边界，再接入 Controller、MQ、缓存、前端和外部渠道。
7. **执行验证命令**：保存完整命令、版本、输出、失败堆栈和测试数据集；命令失败不得用“本地环境问题”代替分析。
8. **进行数据检查**：迁移前后比较行数、唯一键、金额汇总、状态分布、孤儿记录、PII 脱敏和索引命中。
9. **做 PM 场景验收**：使用新用户、老用户、校级管理员、平台管理员和恶意调用者五类账号；正常、异常、并发、弱网、跨校和审计场景全部执行。
10. **提交交付包**：代码 PR、测试报告、迁移/恢复脚本、V2 API/MQ/Redis 契约矩阵、历史数据/外部协议映射说明、监控面板、告警阈值、一次性切换和 V2 恢复步骤、PM 截图/录屏、风险与例外签字。

### 2.1 每个任务的强制交付模板

任务负责人必须在 PR 描述中逐项填写：

- 任务 ID、负责人、审查人、预计窗口、影响面；
- 前置任务和当前基线结果；
- 创建/修改/删除文件的完整路径；
- API、事件、数据库表、缓存 key、定时任务和权限矩阵；
- 正常、异常、并发、重复、超时、跨校、弱网、V2 快照恢复和补偿测试证据；
- 运行命令与实际输出；
- 迁移前快照、迁移后校验和 V2 快照恢复验证；
- 监控指标、日志字段、traceId、告警阈值；
- 一次性切换维护窗口、观察时长、停止条件和 V2 恢复步骤；
- 已知风险、负责人、截止时间；
- PM、QA、DBA、安全/合规、SRE、技术负责人签字。

### 2.2 统一失败处理、V2 恢复和补偿

- 编译失败：保留失败输出，先修复依赖/生成代码/版本问题，再重跑；禁止删除测试来“通过”。
- 单测失败：定位到具体断言和数据夹具；禁止放宽断言或跳过测试。
- 集成失败：检查 Testcontainers、Flyway、事务和外部服务 stub；保存容器日志。
- 迁移失败：停止 V2 写入，保留 V2 数据库快照和 Flyway history；按 V2 恢复/补偿脚本恢复，禁止手改 `flyway_schema_history`，禁止回退到 V1。
- 资金事实异常：立即关闭 V2 写入口，冻结受影响业务写入，导出 ledger/outbox/payment snapshot，由 DBA 和支付负责人执行反向分录或补偿；禁止直接改余额。
- 越权/隐私异常：立即关闭 V2 写入口或认证内容开关，保留请求、审计和缓存证据，完成全量失效后再恢复；不得回退旧读路径。
- MQ backlog 或实时链路异常：暂停 V2 生产者或消费者，消息只允许按 eventId 重放，不允许人工重复点击业务接口；不得切回 V1 消费者。
- 前端回归：关闭 V2 入口并保留草稿和来源页，要求客户端升级或进入维护页；不得恢复旧客户端兼容 API。
- 所有 V2 恢复都必须在 staging 先演练，再在生产执行；恢复后 24 小时内完成复盘、对账和补偿计划，恢复目标只能是经账本校验的 V2 快照。

## 3. 统一验收门禁

### 3.1 代码和契约门禁

```powershell
# 根目录（2026-09-21 对账：命令名以 package.json 实际存在的脚本为准）
node scripts/check-api-route-sync.mjs
node scripts/check-api-types.mjs
node scripts/check-migration-consistency.mjs        # V1 的 server/ 目录
node scripts/v2/check-v2-migrations.mjs             # V2 的 Flyway 连续性（上一条管不到 server-v2）
node scripts/v2/check-schema-catalog.mjs            # V2 表分类 + 租户约束 + 孤儿表
node scripts/v2/check-contract-sync.mjs             # 契约 ↔ 前端 ↔ Controller ↔ 请求/响应字段
node scripts/v2/assert-v2-only.mjs
pnpm.cmd run api:generate                            # 重新生成 TS 类型；生成物有漂移就在 pnpm type-check 处显形
pnpm.cmd run lint
pnpm.cmd run type-check
pnpm.cmd run test
git diff --check

# V2 后端（server-v2/ 是当前唯一在开发的后端；V1 冻结隔离进 legacy-v1/ 的动作为 2026-09-21 决策、尚未执行，见 §0A.3 第 3 条）
Set-Location server-v2
mvn -B -ntp test                                     # 全 reactor 单测
mvn -B -ntp test -Pintegration                       # 真库/真 broker 的 IT（需要 docker）
node ../scripts/v2/assert-surefire-ran.mjs --min-tests=1500   # 反假绿：BUILD SUCCESS + 0 例是可能同时出现的
mvn -B -ntp spotbugs:check -Pci

# 返回仓库根目录后再跑一次 V1 侧前端门禁
Set-Location ..
node scripts/check-pii-masking.mjs
```

> 2026-09-21 勘误：本节原先写的 `npm.cmd run check:generated`、`npm.cmd run check:lint:strict`、
> `npm.cmd run check:api-route-sync` **在 package.json 里从来不存在**，照抄必失败；上面已换成真实命令。
> 另有两条"看着像开关其实是空转"的坑写进了命令本身：`-Pintegration` 只跑带 `@Tag("integration")`
> 的用例（11 个模块里 10 个报 `Tests run: 0` 也能 BUILD SUCCESS），所以紧跟一条读 surefire 报告的
> `assert-surefire-ran.mjs`；`mvn spotbugs:check -Pci` 在 `feige-platform` 的 2 条 `EI_EXPOSE_REP`
> 归零之前拿不到后段模块读数，那条必须归零、不得用豁免清单抹掉（台账 §51.5、§64）。


预期输出：所有门禁命令退出码为 0；路由断链、未脱敏 PII、迁移不连续、类型漂移、lint、编译、测试和 SpotBugs 均为 0。任何失败都必须记录根因、影响、修复提交和重跑输出。

### 3.2 质量阈值

**一次性切换门禁：** 下方历史计划中的比例灰度和回切 V1 不适用于本版本。生产必须先完成 staging 全量演练、生产停写、全量 ETL 校验、V2 只读健康检查和支付回调切换；任一门禁失败则不开写，不得把流量切回 V1。

- P0 资金、租户、隐私、认证访问、支付回调和普通私信实时链路问题为 0。
- 变更模块关键分支覆盖 100%；共享核心、资金、权限、状态机、幂等和迁移校验必须有单元 + 集成 + 并发证据。
- API、MQ、WebSocket、数据库、Redis key 和错误码契约测试全部通过。
- 真实 MySQL/Testcontainers 证据覆盖所有涉资和迁移任务；不得仅使用 mock。
- 关键 E2E 至少覆盖登录 -> 发帖 -> 评论/互动 -> 下单/支付 -> 履约 -> 退款/结算 -> 通知。
- 真机覆盖 Android/iOS、弱网、分享、支付沙箱、键盘、主题、下拉刷新、返回栈和离线恢复。
- 不做生产灰度、双跑或影子流量；staging 必须完成全量演练。生产采用一次性 V2 切换，切换后观察窗口只允许冻结 V2 写入并按 V2 快照恢复。

## 4. 执行总顺序

**下列编号与附录 B 完全一致，是唯一允许使用的执行顺序：** `Task 0~14 完成建设和数据准备 -> Task 15 staging 全量切换演练 -> Task 16 生产停写、一次性切换和旧运行环境下线 -> Task 17 默认分支与交付物收口`。本文任何位置出现“双跑、影子流量、10%/25%/50%/100% 灰度、回切旧应用、V1 adapter、旧客户端兼容窗口”等内容均为无效历史口径，不得执行。

`Task 0 基线与决策 -> Task 1 V2 模块边界 -> Task 2 Kernel 标准 -> Task 3 V2 数据库基线 -> Task 4 身份/租户/学生认证 -> Task 5 OpenAPI 与外部协议适配 -> Task 6 Outbox/Inbox/任务 -> Task 7 资金账本/支付 -> Task 8 二手/跑腿状态机 -> Task 9 内容/社交/访问策略 -> Task 10 媒体/审核/搜索/AI/通知 -> Task 11 课程/评价/运营/管理后台 -> Task 12 前端 API 与页面 -> Task 13 观测/限流/配置/发布 -> Task 14 一次性历史数据导入 -> Task 15 staging 全量演练 -> Task 16 生产一次性切换与旧运行环境下线 -> Task 17 仓库、构建和命名收口`。

不再安排现网 V1 P0 并行修复；切换前发现的缺陷必须直接在 V2 修复并重新完成门禁。

## 5. 功能完整性要求

以下每一项都必须在功能迁移矩阵中有历史数据来源、V2 入口、权限、事件、测试和一次性迁移/归档结果；不得保留 V1 运行入口：

- 登录、刷新/撤销 Token、设备会话、管理员 MFA、注销；
- 学校创建/编辑/启用/禁用、切校、跨校只读、平台管理员和校级管理员；
- 学生认证申请、审核、驳回、过期、撤销、学校开关、认证内容访问；
- 发帖、匿名、失物招领、媒体、草稿、编辑、删除、审核、评论、楼中楼、点赞、收藏、转发、举报；
- 板块、版主、话题、热门、推荐、阅读事实、搜索、热词和私密内容过滤；
- 私信、撤回、已读、离线消息、WebSocket、提醒、通知中心和跨实例路由；
- 活动、报名、候补、签到、抽奖、组局、悬赏和积分奖励；
- 跑腿下单、接单、骑手资质、配送、取消、提现、收入结算和对账；
- 二手发布、担保支付、发货、收货、退款、仲裁、物流、评价和争议处理；
- 钱包、充值、支付订单、微信/天阙/虚拟渠道适配、VIP、积分、AI Token、赞赏、账本和对账；
- 课程、单双周课表、教务导入、课程资料、教师实体、评价和题库；
- 动态页面、公告、广告、反馈、页面编辑器、草稿/发布/V2 恢复；
- AI 对话、RAG、SSE、审核、扣费、失败退款、引用和学校上下文；
- OSS 媒体上传、转码、审核、CDN、删除和回收；
- 管理后台 RBAC、学校隔离、批量操作、审计、导出、告警、配置和数据修复；
- 历史数据 ETL、校验、staging 全量切换演练、生产一次性切换、旧运行环境退役，以及默认分支/构建/部署只保留 V2。

## 6. 签字与发布结论

任何一个 P0 资金/租户/认证可见性/支付回调/实时链路未关闭，结论为 **NO-GO**。只有不影响资金、隐私、租户和核心体验的 P3 或有期限书面例外，才能带风险发布。发布负责人必须在主文档末尾的签字模板中填写真实版本、证据路径和签字时间。

---

## 7. 收编计划正文

以下附录只保留架构依据、功能需求、缺陷场景和验收指标，不能覆盖附录 B 的 V2 文件路径、Task 编号和切换方式。附录中涉及现有代码路径的内容仅用于定位历史问题和设计回归测试，不得在旧实现上修补后作为交付；工程实现一律落入 V2 模块。任何旧端点保留、旧客户端过渡、双轨、渐进替换、生产灰度或回切旧系统的语句均按“离线数据转换或 V2 原生重写”解释；无法这样解释的条目直接作废。


## 附录 A：V2 架构评审与全量重写原则

### 架构输入：肥哥校园全量重写评审

**评审日期：** 2026-09-18
**评审角色：** 架构工程师 / SRE / 安全与数据工程联合评审
**适用范围：** `server/`、`apps/`、`packages/`、`docker/`、`k8s/`、`scripts/`、Flyway 迁移及生产运维链路
**本文件性质：** 架构决策与迁移执行文档。本轮不直接修改业务代码。

## 1. 最终判断

### 1.1 结论

系统不需要立即拆成多个微服务，也不需要更换 Spring Boot、Taro/Vue 或 RabbitMQ；但 V2 会把主数据访问从旧 MyBatis-Plus 实现切换为 jOOQ adapter。当前最合适的目标是：

> **模块化单体（Modular Monolith）+ 明确领域边界 + 可靠事件 Outbox + 统一租户/访问策略 + 独立资金账本 + 可水平扩展的无状态 Web 层。**

当前架构可以继续承载校园社区、内容、社交、跑腿、二手、支付、课程、AI 和运营后台，但不能把现有 ServiceImpl 继续横向堆大。必须先解决数据安全、资金一致性和跨领域耦合，再考虑服务化。

### 1.2 分级决策

| 分类 | 处理方式 | 结论 |
|---|---|---|
| 保留 | 只保留成熟技术栈和已确认产品能力，不复制旧实现 | Java/Spring、Taro/Vue、RabbitMQ、可选 Elasticsearch、共享页面 Schema 的技术选择 |
| V2 原生重建 | 在新契约和新模块中一次完成 | API、缓存、ES adapter、任务调度、可观测性、备份恢复、前端页面 |
| 必须重写 | 直接建立新边界，不迁移旧调用链 | 租户上下文、支付/钱包/结算、跨域依赖、事件可靠性、内容访问策略、学生认证策略中心 |
| 暂不做 | 当前收益低且会扩大风险 | 立即微服务化、立即引入复杂 DDD 框架、重写前端框架、一次性更换数据库或 MQ |

### 1.3 不能带病上线的条件

以下任一项未关闭时，涉及生产资金或用户数据的发布为 `NO-GO`：

1. 二手担保存在绕过发货、重复放款或重复退款的路径。
2. 骑手收入、钱包入账、提现和退款不能用持久化事实追溯并对账。
3. `afterCommit` 仍承担唯一的资金履约触发责任。
4. 非认证用户可以通过详情、搜索、缓存、分享、WebSocket 或 AI 出口读到认证用户内容。
5. 普通用户可通过客户端 `schoolId` 改变实际数据租户。
6. 生产 MySQL、Redis、RabbitMQ、ES 没有经过恢复演练，或没有明确 RPO/RTO。

## 2. 当前架构事实

### 2.1 现状结构

```text
                +-----------------------------+
                |  Mini Program (Taro/Vue3)  |
                +--------------+--------------+
                               |
                +--------------v--------------+
                | Admin (Vue3/Element Plus)   |
                +--------------+--------------+
                               |
                    REST / SSE / WebSocket
                               |
+------------------------------v------------------------------+
| feige-web                                                     |
| Controller / DTO-VO / Security / WS / MQ Config / Flyway     |
+------------------------------+------------------------------+
                               |
+------------------------------v------------------------------+
| feige-service                                                  |
| content / social / payment / wallet / trade / errand / AI ... |
| Entity / Mapper / ServiceImpl / MQ Consumer / Scheduled Tasks  |
+------------------------------+------------------------------+
                               |
+------------------------------v------------------------------+
| feige-common                                                   |
| JWT / Security / Result / Error / Event / Redis / OSS / Web... |
+---------------------------------------------------------------+

MySQL + Redis + RabbitMQ + optional Elasticsearch + OSS + WeChat/third-party APIs
```

### 2.2 已核实的结构性问题

#### A. 模块边界名义清晰，职责实际混杂

- `feige-common` 不是纯公共内核，仍依赖 Web、Security、MyBatis-Plus、Redis、OSS、jsoup、JWT 等基础设施。
- `feige-service` 同时承担领域规则、数据库持久化、支付渠道、MQ、WebSocket、ES、OSS、短信、教务系统和定时任务。
- 约 47 个 ServiceImpl 直接继承 MyBatis-Plus `ServiceImpl`，领域服务直接暴露 Mapper、Wrapper 和实体。
- 典型 Controller 和 ServiceImpl 已达到数百至数千行，修改一个用例会触及多个无关职责。

#### B. Web 层仍有数据库和缓存直写技术债

架构约束测试中，以下规则仍被 `@Disabled`：

- Controller 禁止直接使用 MyBatis-Plus Wrapper。
- Controller 禁止直接使用 `RedisTemplate`。
- Controller 禁止直接实例化 `ObjectMapper`。

现存例子包括 `AdminSecondhandController` 直接调用 `getBaseMapper()`，`ContentController` 直接注入 `StringRedisTemplate` 并自行处理首页缓存和 JSON。

#### C. 跨领域循环依赖已经影响可测试性和变更安全

当前已确认的依赖链：

```text
PaymentServiceImpl
  -> ErrandOrder / Secondhand / Wallet / User / Vip / Party / SignUp
  -> ClockIn / ScoreRecord / AI Token

ErrandOrderServiceImpl -> WalletService -> ErrandRiderService
ErrandOrderServiceImpl -> PaymentService (@Lazy)
SecondhandServiceImpl -> PaymentService (@Lazy)
VipServiceImpl -> PaymentService
```

`PaymentServiceImpl` 构造函数约 13 个依赖，并混合微信支付、天阙支付、虚拟支付、退款、积分、AI Token、VIP、跑腿、二手担保、MQ 和补偿。继续增加 `@Lazy` 只能延迟暴露问题，不能解决依赖方向。

#### D. 资金操作仍依赖提交后进程内回调

支付、提现、骑手入账、二手担保放款和通知存在 `afterCommit` 远程调用。代码注释已经承认以下崩溃窗口：

- 提现事务提交后、微信转账发起前进程崩溃。
- 骑手完成后，履约入账事件未执行。
- 二手订单已完成但担保放款事件未执行。

现有页面模板 Outbox 只覆盖模板发布，不是全局可靠事件机制。

#### E. MQ 幂等依赖 Redis TTL，事实不可永久追溯

`MqIdempotentService` 的 Redis 幂等记录默认 TTL 24 小时。TTL 到期后，历史消息再次到达可能被重复处理。事件 ID、版本、租户、聚合和追踪信息也没有统一 envelope，消费者规则分散在各 Consumer。

#### F. 学校租户由静态表名清单和客户端状态共同决定

MyBatis-Plus 租户拦截器依赖 `IGNORE_TABLES`、`CAMEL_CASE_TENANT_TABLES` 等静态名单。新增表或字段遗漏会导致 SQL 错列、查询误收窄或跨校语义错误。

小程序切换学校主要执行本地 `auth.setSchoolId(...)`，但 JWT 中的 `schoolId` 不同步刷新。当前“认证租户”“当前浏览学校”“跨校授权范围”没有清晰分离。

#### G. 学生认证可见性没有统一策略中心

现有认证、`alumniOnly`、内容详情、搜索、ES、Redis、分享、评论、通知和 WebSocket 各有自己的判断入口。用户产品决策是：

- 不建设未成年人模式。
- 学生认证由平台按学校开关。
- 用户自愿申请，管理员审核。
- 开启后，未认证用户无法查看认证用户发布的任何言论。

该规则必须成为统一的 `ContentAccessPolicy`，不能继续散落在 Controller、SQL、ES 和前端。

#### H. 生产数据平面仍有单点

Compose 与 Kubernetes 当前均以单实例 MySQL、Redis、RabbitMQ、单节点 ES 为主；后端可扩容，但关键状态存储没有同等级高可用。备份脚本是本地文件、Redis RDB 和 ES 索引列表导出，K8s CronJob 也主要是 `mysqldump`，缺少跨故障域存储和定期恢复证据。

## 3. 目标架构

### 3.1 目标模块图

```text
feige-web (delivery)
  - REST / SSE / WebSocket adapter
  - Auth filter / request context
  - DTO mapping / OpenAPI
            |
            v
application (use cases)
  - AuthApplication
  - ContentApplication
  - SocialApplication
  - ErrandApplication
  - TradeApplication
  - PaymentApplication
  - WalletApplication
  - OperationApplication
            |
            v
domain (business rules, no framework persistence)
  - content / social / errand / trade / payment / wallet / identity
  - aggregate, command, domain event, policy, state machine
            |
            +--------------------+
            |                    |
            v                    v
contracts                     infrastructure adapters
  - API contracts              - MySQL repositories
  - event envelope             - Redis cache/lock
  - internal ports             - RabbitMQ publisher/consumer
  - generated shared types     - WeChat/Tianque/OSS/ES/Coze
                               - Outbox/Inbox/ledger
```

目标不是新增大量 Maven 模块，而是先在现有单体内建立包级边界。只有当某个上下文满足独立数据、独立发布、独立运维和独立团队条件时，才允许以后抽成服务。

### 3.2 推荐目录

```text
server/feige-service/src/main/java/com/feige/service/
  context/
    identity/
      domain/ application/ port/ adapter/
    content/
      domain/ application/ port/ adapter/
    social/
    errand/
    trade/
    payment/
    wallet/
    operation/
  shared/
    event/ outbox/ inbox/ tenant/ access/ money/ idempotency/
server/feige-web/src/main/java/com/feige/web/
  adapter/rest/<context>/
  adapter/ws/
  adapter/sse/
  security/
packages/shared-types/src/generated/
packages/shared-types/src/manual/
```

### 3.3 依赖规则

1. `web -> application -> domain`，禁止反向依赖。
2. `domain` 不依赖 MyBatis-Plus、Redis、RabbitMQ、ES、Spring Web 或第三方 SDK。
3. `application` 只依赖端口接口，不直接构造外部客户端。
4. `adapter` 实现端口，负责 DTO、实体、SQL、序列化、重试和外部错误映射。
5. 跨上下文只允许通过 application port、领域事件或查询读模型交互。
6. 禁止通过 `getBaseMapper()`、跨域注入 ServiceImpl、共享可变实体实现协作。
7. 每个新用例必须声明：租户范围、操作者、幂等键、事务边界、事件和审计要求。

## 4. 优化与重构矩阵

| 领域 | 当前问题 | 决策 | 目标结果 | 优先级 |
|---|---|---|---|---|
| 认证与学校 | JWT schoolId、本地 schoolId、跨校参数混用 | 重构上下文 | `TenantContext + AccessScope`，客户端不能改变安全租户 | P0 |
| 内容可见性 | 匿名、认证、学校、缓存、ES 各自判断 | 重构策略中心 | 所有出口统一 `ContentAccessPolicy` | P0 |
| 支付/钱包 | 一个 ServiceImpl 负责渠道、退款、履约、积分、钱包 | 重构账务边界 | 支付订单、资金账本、业务结算、渠道适配分离 | P0 |
| Outbox/Inbox | afterCommit 触发关键履约，Redis TTL 幂等 | 重构可靠事件 | DB 事实 + Outbox + Inbox + 可重放事件 | P0 |
| 二手/跑腿结算 | 跨域回调和状态机耦合 | 重构状态机 | 订单状态、支付状态、结算状态独立且可对账 | P0 |
| Controller/Service | Controller 直写 DB/Redis，ServiceImpl 超大 | V2 原生重写 | Web 只做适配，Application 承载用例 | P1 |
| ES | Service 直接探活、建索引、写索引、查询、降级 | 优化为 adapter | 版本化索引模板、可重建、可校验 | P1 |
| 定时任务 | 任务散落在 ServiceImpl，失败策略不统一 | 优化为 worker | 游标、重试、超时、告警、人工介入统一 | P1 |
| 前端 API | modules.ts 过大，Java DTO 与 shared-types 分裂 | 优化契约 | OpenAPI 生成类型，按上下文拆 API | P1 |
| 前端页面 | 多个 Vue 页面 500~1200 行 | 优化拆分 | container/composable/presentational | P1 |
| MQ | envelope、ack、死信和幂等分散 | 优化并纳入 Outbox | 统一事件协议和消费状态 | P1 |
| 部署与灾备 | 中间件单副本，备份未做恢复演练 | 生产重构 | 托管 HA 或自建集群，明确 RPO/RTO | P0 |
| `feige-common` | 混入基础设施依赖 | V2 Kernel/Contracts 替换 | Kernel 只保留纯 Java 值对象、安全原语和稳定合约 | P2 |

## 5. 重点重构设计

### 5.1 租户上下文与访问范围

#### 目标模型

```text
AccountHomeSchool       账号归属学校，不等于当前浏览范围
ActiveTenant             服务端签发的当前安全租户
AuthorizedViewScope      显式授权的跨校浏览集合
ContentSchool            内容事实归属学校，不由请求参数覆盖
```

#### 执行方式

1. 新增 `TenantContext`、`AccessScope` 和 `TenantResolver`。
2. JWT 增加 `tenantVersion`、`homeSchoolId`；不再把任意客户端 `schoolId` 当作安全依据。
3. 新增切校接口：服务端检查用户是否被允许访问目标学校，签发短期 active-tenant token 或建立服务端 session。
4. 普通接口从认证上下文取得学校；请求中的 `schoolId` 只保留给明确标注的跨校查询 DTO。
5. 设计四类表：
   - `tenant-owned`：强制 `school_id`、强制索引和外键。
   - `user-owned`：通过 `user_id` 和账号归属校验，不依赖客户端学校。
   - `global`：显式标注不带学校，不进入租户拦截器黑名单推断。
   - `cross-school read model`：只读、专用查询接口、显式授权。
6. 用 schema lint 检查新迁移是否声明租户分类；ArchUnit 检查 Controller 不得读取原始学校参数决定权限。
7. 历史请求中的 `schoolId` 只在一次性 ETL/核验工具中读取；V2 业务接口由服务端上下文决定租户，不保留旧接口字段或运行期兼容入口。

#### 恢复

冻结 V2 写入并恢复最近一次通过账本、租户和审计校验的 V2 快照；不保留旧 JWT、旧接口或 `legacy` 读路径，不回退到 V1。

### 5.2 学生认证与内容访问策略

#### 产品规则固化

- 删除未成年人产品板块和年龄分层作为产品目标；历史字段仅在一次性 ETL/归档中读取，禁止形成运行期分支或新增业务依赖。
- 每所学校有 `student_verification_enabled` 开关。
- 认证状态至少包含 `PENDING / VERIFIED / REJECTED / EXPIRED / REVOKED`。
- 管理员记录审核人、时间、原因、证据类型、认证来源和版本。
- 学校开启后，非认证用户不能读取认证用户发布的内容正文、评论、回复、转发附言、搜索摘要、AI 摘要、通知正文和 WebSocket 正文。

#### 策略接口

```text
ContentAccessPolicy.canRead(viewer, content, context)
ContentAccessPolicy.canList(viewer, query, context)
ContentAccessPolicy.canInteract(viewer, content, action)
ContentAccessPolicy.mask(content, viewer)
```

所有 REST、ES、Redis、分享、通知、WebSocket、AI、评论和跨校查询必须调用同一策略。策略输入必须包括认证状态快照、学校策略版本、内容作者和内容可见性。

#### 数据和缓存

1. 新增 `verification_type`、`verification_source`、`verified_at`、`expires_at`、`revoked_at`、`reviewer_id`、`review_reason`、`version`。
2. 学号使用密文 + HMAC 索引；原始学生证/证明材料走独立权限和保留周期。
3. 内容写入时保存 immutable visibility snapshot；策略变更通过事件使详情、列表、搜索和分享缓存失效。
4. Redis key 必须包含 `schoolId + policyVersion + viewerVerificationClass`；认证状态改变时按用户和学校批量失效。
5. ES 文档只存允许检索的脱敏字段；查询前执行 policy filter，不能只在结果返回后过滤。

#### 验收

至少覆盖：开关 OFF、全站 VERIFIED_ONLY、同校 VERIFIED_SAME_SCHOOL、认证过期、撤销、待审核、用户切校、详情、搜索、分享、评论、通知、WS、AI、缓存命中和 ES 降级。

### 5.3 支付、钱包与结算重构

#### 目标边界

```text
PaymentOrder       记录支付意图、渠道订单和支付状态
MoneyLedger        资金不可变流水，借贷/余额变更可追溯
Wallet             用户可用余额、冻结余额、版本号
BusinessSettlement 二手/跑腿/赞赏等业务结算状态
PaymentGateway     微信/天阙/虚拟支付 adapter
Compensation       无法自动完成的人工补偿事实
```

#### 执行要求

1. 先建立不可变 `money_ledger`，每次余额变化必须有唯一 `business_event_id`、`account_id`、`direction`、`amount`、`balance_after`、`source_type`、`source_id`。
2. `PaymentServiceImpl` 拆为 `PaymentOrderApplication`、`RefundApplication`、`PaymentGatewayPort`、`SettlementApplication`、`WalletApplication`。
3. 二手订单状态、支付状态、发货状态、担保状态、放款状态分开建模；禁止用一个枚举覆盖所有事实。
4. 骑手入账使用 `(order_id, settlement_type)` 唯一键；退款、积分冲销、VIP 权益回收使用流水粒度幂等键。
5. 所有外部支付调用都由 Outbox/command worker 发起；HTTP 请求只创建本地事实，不在事务提交回调里承担唯一动作。
6. 渠道回调先写入 `payment_callback_inbox`，校验签名、金额、商户号、原订单和状态迁移，再发布内部事件。
7. 钱包冻结、解冻、入账和提现采用 CAS/版本号 + ledger；Redis 只做限流和加速，不能作为最终账务事实。
8. 对账任务按支付订单、ledger、渠道账单、业务结算四方比对；差异进入补偿队列，禁止静默修正余额。

#### 一次性迁移

1. 在 V2 独立库建立 ledger、settlement、inbox/outbox 表，旧库仅作为离线 ETL 输入。
2. 导出并逐笔校验旧余额、PayRecord、订单和渠道账单；任一差异阻断发布，不得双写或静默修正。
3. 将已核验事实一次性导入 V2，完成余额、账本、订单和结算平衡校验。
4. V2 切换后所有资金写入只进入 V2 ledger；旧 PayRecord 只保留加密归档和争议核验，不提供旧 API 响应。

### 5.4 Outbox、Inbox 与事件协议

#### 统一 envelope

```json
{
  "eventId": "uuid",
  "eventType": "SecondhandSettlementRequested",
  "eventVersion": 1,
  "aggregateType": "secondhand_order",
  "aggregateId": "order-id",
  "tenantId": 12,
  "occurredAt": "2026-09-18T10:00:00Z",
  "traceId": "trace-id",
  "producer": "trade",
  "payload": {}
}
```

#### 规则

1. 业务事实和 Outbox 记录在同一数据库事务提交。
2. Publisher 使用租约、批量、指数退避、最大重试和死信状态。
3. Consumer 先写 Inbox 唯一键，再执行业务；同一事件重复到达必须安全返回。
4. Redis 幂等键只做热点去重，不删除数据库 Inbox 事实。
5. 每个 V2 事件声明 schema version 和 owner；不设置 V1 运行期兼容窗口，禁止消费者从业务字段拼接 message ID。
6. 资金事件与通知、搜索索引、统计事件分队列和优先级；资金失败不能被普通通知阻塞。
7. 事件必须支持按 aggregate、tenant、时间范围重放；重放默认 dry-run，资金事件必须人工授权。

### 5.5 Controller、Service 与前端契约

#### 后端

1. 新用例先写 application service 和 command/query DTO。
2. Controller 只负责认证上下文、参数校验、调用 application、映射响应。
3. V2 Controller 按业务切片实现，禁止引入 V1 Controller、旧 ServiceImpl 或旧 API 入口。
4. ArchUnit/CI 必须阻断 V1 DTO、Service、路由和旧数据库运行时依赖。

#### 前端

1. 以 OpenAPI 作为 contract source；生成 `packages/shared-types/src/generated`。
2. 保留手写 `manual` 类型，仅用于 UI 状态和本地模型，不复制后端 DTO。
3. `apps/admin/src/api/modules.ts` 按 auth/content/social/payment/trade/errand/operation 拆分。
4. 页面按 container、composable、presentational component 拆分；先拆高风险聊天、内容详情、动态编辑器。
5. 逐步删除普通请求中的 `schoolId`，跨校接口改用明确命名和授权响应。
6. 每次契约变更生成 V2 客户端/服务端矩阵；历史协议仅记录在支付回调和 ETL 映射清单中。

## 6. 分阶段执行计划

### 阶段 0：冻结边界与基线（1 周）

**目标：** 不改变业务行为，建立可测量基线。

- 维护领域目录、依赖图、API 清单、事件清单、表租户分类和资金状态机。
- 给所有请求补充 `traceId`、`tenantId`、`actorId`、`eventId` 维度。
- 建立资金、跨校越权、认证可见性、WS、搜索和缓存的回归数据集。
- 禁止新增 `@Lazy` 跨领域依赖、Controller 直写 Mapper/Redis、裸 `afterCommit` 资金调用。
- 输出 ADR-001（不立即微服务化）、ADR-002（Outbox）、ADR-003（租户模型）、ADR-004（学生认证策略）。

**门禁：** 基线测试可重复；所有 P0 现状均有 owner、指标和 V2 恢复/补偿开关。

### 阶段 1：可靠性底座（2~3 周）

**目标：** 先建立可追溯事实，不切换业务读写。

- 创建 `outbox_event`、`inbox_event`、`payment_callback_inbox`、`operation_audit`、`compensation_case`。
- 实现统一 envelope、Publisher、Consumer template、重试和死信。
- 为关键支付/履约事件接入 V2 Outbox；禁止 shadow publish、双消费者或旧 MQ 运行时链路。
- 把通知、ES 索引、页面发布迁移到新 Outbox，验证重放。

**恢复：** 暂停 V2 Publisher/Consumer，保留 Outbox 记录，修复后按 eventId 重放；不得启动旧消费者。

### 阶段 2：租户与学生认证策略（3~4 周）

**目标：** 关闭跨校越权和认证内容旁路。

- 建立 `TenantContext/AccessScope`，在 staging 对照历史快照核验，不在生产 dual-read。
- 增加学校认证开关、认证状态版本和策略版本。
- 实现 `ContentAccessPolicy`，接入详情、列表、用户主页、搜索、ES、缓存、评论、分享、通知、WS、AI。
- 增加策略变更事件，失效缓存并触发 ES 重索引。
- 历史 `alumniOnly` 值只在一次性 ETL 中转换为 V2 学生认证策略；V2 表、DTO、缓存和前端不保留该字段，文案统一为“学生认证”。

**恢复：** 关闭受影响 V2 读/写入口并恢复经验证的 V2 快照；任何恢复都继续执行安全过滤，不存在 `legacy`/`dual` 生产模式。

### 阶段 3：支付/钱包账本与履约状态机（5~8 周）

**目标：** 资金从 ServiceImpl 和 afterCommit 中移出。

- 建立 ledger、钱包版本、结算状态、渠道回调 Inbox 和账务对账。
- 先迁移退款、骑手入账、二手放款，再迁移充值、提现、VIP、积分和 AI Token。
- 所有资金动作由 durable command/outbox worker 执行。
- 对旧 PayRecord 建立一次性 ETL 映射和只读核验工具，V2 domain 不依赖旧实体，不提供旧 API。
- 完成支付沙箱、重复回调、超时、渠道成功本地失败、进程崩溃、补偿重放测试。

**恢复：** 冻结 V2 资金写入，使用 V2 快照、反向分录和补偿工单恢复；已写入 ledger 的事实不删除，不切回 V1。

### 阶段 4：领域应用层与依赖解环（4~6 周）

**目标：** 取消跨域 ServiceImpl 互相注入。

迁移顺序：

1. `Payment` 与 `Wallet` 先通过端口隔离。
2. `Trade`、`Errand` 只发布结算命令，不直接调用支付实现。
3. `Vip`、`ClockIn`、`SignUp`、`Party`、`AI Token` 消费支付完成事件。
4. `Content`、`Social` 使用用户查询端口和访问策略，不注入 UserService 实现。
5. 删除字段注入和 `@Lazy`，恢复 ArchUnit 循环依赖门禁。

**门禁：** 领域包不再出现 MyBatis-Plus Wrapper；跨上下文依赖只能指向 port 或 event。

### 阶段 5：搜索、任务与前端契约治理（3~5 周）

- 把 ES 拆为 `SearchPort`、内容索引 adapter、二手索引 adapter。
- 索引模板、mapping 和版本由发布脚本管理；提供 rebuild、verify、catch-up。
- 定时任务统一为 worker：批次、游标、幂等键、超时、重试、告警和人工介入。
- 先迁移资金对账和补偿任务，再迁移统计、热度和清理任务。
- OpenAPI 生成 shared types；前端 API 和大页面按上下文拆分。

### 阶段 6：生产高可用与灾备（并行，4~8 周）

**目标：** 让部署能力与业务一致性等级匹配。

- 优先采用托管 MySQL、Redis、RabbitMQ、ES；若自建，分别使用 MySQL 主从/Group Replication、Redis Sentinel/Cluster、RabbitMQ quorum queues/cluster、ES 多节点。
- 备份写入跨故障域对象存储，启用加密、生命周期、校验和和不可变保留。
- MySQL 做全量 + binlog/PITR；Redis 明确仅缓存还是需要恢复的状态；RabbitMQ 备份定义、队列重建和消息重放 SOP；ES 只备份可重建索引或使用快照仓库。
- 每月至少一次 staging 恢复演练，每季度一次生产级灾备演练。
- 明确目标：核心账务 RPO <= 5 分钟、RTO <= 60 分钟；普通内容 RPO <= 30 分钟、RTO <= 120 分钟。若基础设施达不到，必须在发布说明中明确降级目标。

### 阶段 7：服务化评估（完成上述阶段后再做）

只有同时满足以下条件，才评估拆独立服务：

- 上下文已有独立数据所有权和稳定事件契约。
- 可由独立团队发布和值班。
- 有独立容量、SLO、故障隔离和成本收益证明。
- 不需要跨服务分布式事务才能完成核心用例。

优先候选通常是搜索/索引、通知、AI 适配器，其次是教务导入；支付和钱包必须最后评估，不能因为代码文件大就优先拆出。

## 7. 数据迁移与 Flyway 方案

### 7.1 迁移原则

1. V2 使用独立数据库和独立 Flyway history，从空库创建完整 schema；不得在旧库上继续叠加核心模型，也不得让 V2 启动时连接旧库。
2. 旧库到 V2 的结构差异只能由离线 ETL 处理；禁止生产 dual-read、dual-write、兼容视图和跨库业务查询。
3. 大表导出、转换、导入、建索引和重算使用可暂停批处理，生产维护窗口内禁止不可控长事务。
4. 每个 V2 迁移必须提供：前置检查、正向 SQL、空库安装测试、升级测试、校验 SQL、V2 快照恢复/补偿说明、负责人和预计锁时间。
5. 敏感数据迁移只在脱敏 staging 副本上演练；学生证、身份证、手机号不得进入普通日志和测试快照。

### 7.2 推荐新增迁移顺序

```text
V1__v2_baseline.sql                 完整 V2 基础表、约束、账务与审计结构
V2__schema_catalog.sql              表分类、租户归属和数据保留元数据
V3__historical_id_map.sql           一次性历史 ID 到 V2 PublicId 的映射
V4__outbox_inbox_jobs.sql           Outbox / Inbox / callback inbox / durable job
V5__search_and_read_models.sql       搜索、通知、统计和管理端读模型
```

这里的 `V1/V2/V3` 是 **Flyway 数据库迁移序号**，不是产品 V1，也不代表保留旧应用。后续迁移按 V2 新库连续编号，并以 `scripts/v2/check-migration-consistency.mjs` 的实际输出为准；旧库迁移文件不得复制进 V2 migration 目录。

### 7.3 回填与校验

- 认证：检查同一用户/学校是否存在重复有效记录、过期记录和缺失审核人。
- 租户：逐表统计 `school_id` 空值、跨校外键、全局表误加租户列。
- 账务：PayRecord、钱包余额、收入流水、退款和业务订单四方汇总必须一致；差异不自动抹平。
- Outbox：业务事实数量与事件数量、唯一键冲突、失败状态和重试次数每日对账。

## 8. V2 API、MQ、缓存与外部协议边界

### 8.1 API

- V2 契约由 OpenAPI 唯一生成；字段是否可选由 V2 客户端和 ETL 验收决定，不为旧客户端保留运行期窗口。
- 错误码不复用旧含义；新增 `STUDENT_VERIFICATION_REQUIRED`、`TENANT_SCOPE_REQUIRED`、`SETTLEMENT_PENDING` 等稳定错误码。
- 旧 `schoolId` 只在一次性 ETL 和迁移核验中读取；V2 API 不接受其作为租户权限依据。
- 认证内容不可见时返回统一业务错误或脱敏空结果，不能因详情、搜索、ES 降级而泄露。
- V2 API 直接调用 V2 application；不得保留旧 API、V1 Controller 或双写业务逻辑。

### 8.2 MQ

- V2 只发布 V2 事件，使用明确的唯一 eventId；禁止新旧事件并行、shadow/dry-run 或旧消费者执行链。
- 事件 schema 采用显式版本，历史事件只在离线迁移/重放工具中转换，禁止无版本修改字段含义。
- 死信必须有 owner、告警、重放工具和人工确认记录。

### 8.3 Redis

- key 命名包含领域、租户、策略版本和数据版本，例如 `content:{tenant}:{policyVersion}:{viewerClass}:{id}`。
- V2 只读写 V2 key；历史 key 仅在一次性迁移时读取，导入完成后全量失效并删除运行时访问。
- Redis 不承担支付余额、永久幂等和唯一审计事实。
- 认证撤销、学校策略变更、内容删除必须有按用户/学校/内容维度的失效任务。

## 9. 测试与验证要求

### 9.1 自动化测试矩阵

| 类型 | 必测内容 | 通过标准 |
|---|---|---|
| 单元 | 状态机、访问策略、幂等、金额、权限、错误码 | 变更分支 100% 覆盖；无未处理异常 |
| 集成 | MySQL、Redis、RabbitMQ、Flyway、Outbox、回调 | Testcontainers 可重复，重启后可恢复 |
| 契约 | OpenAPI、shared-types、MQ envelope、WS/SSE | V2 客户端和外部支付供应商协议均通过；旧客户端必须升级 |
| 并发 | 退款、发货、放款、提现、签到、投票、配对 | 100/500/1000 并发无重复资金事实 |
| 安全 | 跨校越权、未认证读取、匿名、JWT、PII、回调伪造 | P0/P1 越权为 0 |
| E2E | 登录 -> 发帖 -> 互动 -> 支付 -> 履约 -> 退款 -> 通知 | 至少一条真实全链路，不全 mock |
| 灾备 | MySQL PITR、Redis/Rabbit 恢复、ES 重建 | 满足 RPO/RTO，有日志和截图/报告 |

### 9.2 必跑命令

```powershell
node scripts/check-api-route-sync.mjs
node scripts/check-api-types.mjs
node scripts/check-migration-consistency.mjs
node scripts/check-pii-masking.mjs
./scripts/security-gate.sh
npm.cmd run check:lint:strict
npm.cmd run type-check
npm.cmd run test

cd server
mvn test
mvn test -Dgroups=integration
mvn spotbugs:check -Pci
```

每次迁移、事件协议或共享请求层变更，都必须记录命令版本、数据集、通过/失败、日志路径和责任人。

## 10. 发布、一次性切换与 V2 恢复

### 10.1 一次性切换顺序

1. staging 完整链路、ETL、支付回调、恢复演练和 V2 独立门禁全部通过。
2. 生产维护窗口冻结旧写入，导出校验并导入 V2；任何无法迁移的数据阻断发布。
3. 切换支付回调签名适配器、DNS/网关、WebSocket/SSE 和 V2 客户端最低版本门槛。
4. 冒烟后开放 V2 写入并进入观察窗口；不做生产 10%/25%/50% 灰度，不保留 V1 回流入口。

### 10.2 自动止损阈值

出现以下任一情况立即冻结 V2 写入口并执行 V2 快照恢复评估：

- 资金分录重复或对账差异非预期增长。
- 退款、放款、提现 backlog 连续两个窗口增长。
- 未认证用户读取到认证内容的安全告警。
- 跨校 403/数据缺失异常上升。
- Outbox、Inbox、死信积压超过预设阈值。
- WebSocket 投递失败率、通知延迟或 ES 重建差异超阈值。

### 10.3 V2 恢复原则

- 恢复只使用通过不可变账本校验的 V2 数据库/对象存储快照；禁止回退到 V1 或恢复旧 API。
- 账务问题使用反向分录和补偿工单，不直接改余额。
- 事件问题暂停消费者、保留消息、修复后按 eventId 重放。
- 策略误封通过修复 V2 policy 或恢复 V2 快照处理，不能关闭认证安全过滤或切回 `legacy/dual`。
- 恢复后 24 小时内完成日志、trace、快照、资金/订单/认证/审计差异复盘和补偿。

## 11. 角色、交付物与质量门禁

### 11.1 角色责任

| 角色 | 责任 |
|---|---|
| 架构师 | ADR、依赖边界、状态机、事件协议、迁移顺序 |
| 后端负责人 | application/domain/adapter 拆分、账本和 Outbox 实现 |
| 前端负责人 | V2 API 契约、认证可见性、页面拆分、强制升级和维护页 |
| DBA | Flyway、回填、索引、PITR、数据校验和恢复演练 |
| SRE | HA、监控、告警、容量、发布、V2 恢复和灾备 |
| 安全/合规 | 学生认证、PII、跨校权限、支付和审计 |
| PM/QA | 竞品验收、异常路径、真实用户和可用性指标 |

### 11.2 每个重构 PR 必须附带

- ADR 编号、变更边界和未解决风险。
- V2 API/MQ/Redis/数据库契约，以及外部支付供应商回调格式映射。
- 迁移脚本、回填和校验 SQL、V2 恢复/补偿方案。
- 单元、集成、契约、并发、E2E 和故障演练报告。
- 监控指标、告警阈值、一次性切换开关和 V2 恢复负责人。
- PM 对正常、异常、并发、跨校、认证和退款脚本的验收记录。

### 11.3 GO/NO-GO

`GO` 需要同时满足：

- P0 资金、租户、认证可见性和可靠事件问题已关闭。
- 所有关键事件可追溯、可重放、可补偿。
- API、MQ、数据库和缓存契约/映射矩阵通过；不包含 V1 运行时兼容项。
- 生产恢复演练达到目标 RPO/RTO。
- staging 全量切换演练没有未解释的数据差异和安全告警。

任何一个条件不满足，结论为 `NO-GO`，只能继续 staging 演练，不得进入生产切换。

## 12. 架构决策摘要

1. **保留模块化单体，先治理边界，不立即微服务化。** 当前最大风险是事务、权限、租户和事件可靠性，不是进程数量；V2 生产不包含 V1 运行时。
2. **支付、钱包、二手结算和跑腿结算必须重构。** 这是资金事实和履约状态的共同边界，不能继续由一个 PaymentServiceImpl 统筹。
3. **统一 TenantContext 和 ContentAccessPolicy。** 学校切换和学生认证都属于访问上下文，必须由服务端统一判定。
4. **所有跨上下文副作用进入 Outbox/Inbox。** `afterCommit` 只能做轻量通知或指标，不能是资金履约的唯一触发器。
5. **前端和 ES 先优化，不重写。** 通过 OpenAPI、adapter、页面拆分和索引重建能力解决契约与可维护性。
6. **先有恢复证据，再宣称高可用。** 单副本可以作为开发或低风险环境配置，不能作为高可用生产事实。

本文件的执行顺序固定为：**基线与门禁 -> 可靠事件 -> 租户/学生认证 -> 资金账本与结算 -> 领域解耦 -> 搜索/任务/前端契约 -> 灾备高可用 -> 服务化评估。**


## 附录 B：V2 全量重写执行计划

### 原计划：肥哥校园 V2 全量重构执行计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在不丢失历史用户、内容、订单和账务事实的前提下，重建一个模块边界清晰、资金可对账、租户可验证、事件可重放、前后端契约可生成、生产可恢复的 Feige Campus V2。

**Architecture:** 采用同一 JVM 内运行的模块化单体，不立即拆微服务。V2 使用独立代码树和独立数据库；旧系统只作为一次性 ETL、离线校验和合规归档来源，不进入 V2 运行时。核心域使用 application/domain/port/adapter 分层，跨域副作用统一通过 Outbox/Inbox 和 RabbitMQ 执行，资金使用不可变账本。

**Tech Stack:** Java 21、Spring Boot 3.5.x、Spring Security、Maven、MySQL 8.4、Flyway、jOOQ（V2 新代码主数据访问）、RabbitMQ quorum queues、Redis 7.4、Elasticsearch 官方 Java API Client、OpenAPI Generator、OpenTelemetry、Micrometer、Prometheus/Grafana/Alertmanager、Taro 4.2 + Vue 3、Vue 3 + Vite + Element Plus、JUnit 5、Testcontainers、Playwright、Docker/Kubernetes。

## Global Constraints

- V2 代码必须位于独立 `server-v2/` 代码树；旧 `server/` 在切换完成前不得删除或改成 V2 的隐式依赖。
- V2 使用独立数据库 `feige_campus_v2`，不直接复用旧库表作为新领域模型；历史数据通过显式 ETL 导入。
- Java 保持 21；Spring Boot 保持 3.5.x；本次重构不同时升级 Spring Boot 大版本。
- MySQL 8.4 是业务事实来源；Redis 不能保存最终余额、永久幂等或唯一审计事实。
- RabbitMQ 是可靠事件传输层；不引入 Kafka、GraphQL、Service Mesh 或微服务作为本计划的前置条件。
- 所有新代码禁止直接继承 MyBatis-Plus `ServiceImpl`，禁止领域代码使用 MyBatis-Plus Wrapper。
- 所有资金变化必须先产生持久化账本事实，再执行外部渠道或业务副作用。
- 所有读取接口必须经过服务端租户和内容访问策略；客户端 `schoolId` 不能决定安全范围。
- 产品不建设未成年人模式；历史兼容字段不再产生新业务依赖，学生认证是唯一的校园身份能力。
- 任何任务不得使用未定义的待办标记、后续补充语句或无验收标准的描述。
- 任何阶段未通过该阶段门禁，不得进入下一阶段。

---

## 1. 重构决策

### 1.1 采用“全量重写核心 + 外部协议适配”，执行 V2-only 一次性切换

本计划允许重写全部业务实现，并通过一次性迁移和边界适配保留必要的外部事实；不保留旧客户端或旧 API 的运行期兼容窗口。

必须保留的外部协议/数据边界（均不得引入 V1 运行时）：

1. 外部支付机构既有回调格式在 V2 `PaymentCallbackAdapter` 中验签并转换。
2. 历史用户、帖子、评论、订单、支付记录、钱包流水和认证记录通过一次性 ETL 导入或加密归档并可追溯。
3. 旧分享链接、消息深链和管理后台书签在切换前完成 V2 路由映射；切换后不回流旧服务。

可以彻底重写的内部实现：

- 所有 Controller、ServiceImpl、Mapper 组织方式；
- 支付、钱包、二手、跑腿状态机；
- 缓存 key 和索引结构；
- MQ 消费者和定时任务；
- 前端页面内部组件和状态管理；
- 旧的 `schoolId` 推断逻辑、`@Lazy` 循环依赖和 Controller 直写数据库。

### 1.2 不能承诺“绝对没有错误”，必须建立可验证门禁

没有系统可以通过文档保证零错误。本计划用以下方式把未发现错误的概率降到可接受范围：

- 每个领域拥有独立状态机和不变量；
- 每个外部副作用拥有幂等键、重试和补偿；
- 每个迁移拥有回填校验和反向补偿；
- 每个 API、MQ、数据库表和缓存 key 都有契约版本；
- 每个高风险用例都有并发、故障、恢复和对账测试；
- 任何未解释的数据差异都阻断发布；
- 生产恢复演练作为上线条件，而不是上线后的补救措施。

## 2. 当前系统作为一次性迁移输入（非运行时依赖）

当前系统已经具备大量产品能力，但存在以下必须被 V2 隔离的结构性问题：

- `feige-common` 混入 Web、Security、MyBatis-Plus、Redis、OSS 等基础设施依赖。
- `feige-service` 同时承载领域规则、Mapper、支付渠道、MQ、WebSocket、ES、教务系统和定时任务。
- 约 47 个 ServiceImpl 直接暴露 MyBatis-Plus 能力；Controller 仍有 `getBaseMapper()`、Wrapper 和 Redis 直写。
- `PaymentServiceImpl` 依赖多个业务域，支付、退款、VIP、积分、AI Token、跑腿、二手和补偿混在同一实现中。
- 多个资金动作通过 `afterCommit` 调用外部服务，进程在提交后崩溃会产生履约缺口。
- MQ 幂等主要依靠 Redis TTL，缺少持久化 Inbox、统一事件 envelope 和可重放协议。
- 学校租户依赖表名清单和客户端学校状态；认证租户、当前浏览学校和跨校权限没有统一模型。
- 学生认证可见性尚未覆盖详情、搜索、ES、缓存、分享、评论、通知、WebSocket 和 AI 的所有出口。
- 当前工作区 Flyway 最新迁移为 `V61__user_security_questions.sql`；V2 使用独立迁移目录，不在旧 V1~V61 上继续堆叠核心模型。

旧系统的功能清单、审计结论和 PM 差距清单作为 V2 的验收输入，不作为 V2 的代码结构模板：

- `audit-findings/final-full-review-2026-09-18.md`
- 本文第 7 节附录 C（全功能整改）和附录 A（架构评审）
- `docs/admin-api.md`
- `docs/operations/RELEASE-AND-ROLLBACK.md`
- `docs/operations/DATABASE-MIGRATIONS.md`

## 2.1 全量功能平移矩阵

下表是 V2 的功能基线。没有出现在 `REWRITE` 或 `PORT` 中的旧功能不得被默默遗漏；`REMOVE` 和 `DEFER` 必须由产品负责人单独签字。

| 旧能力 | V2 归属 | 决策 | 验收重点 |
|---|---|---|---|
| 微信/手机号登录、Token、注销、管理员 MFA | `feige-identity` | REWRITE | 登录、刷新、重放吊销、设备会话、管理员 MFA |
| 学校、校区、切校、跨校广场 | `feige-identity` + `feige-content` | REWRITE | 租户隔离、显式跨校授权、V2 客户端升级 |
| 学生/校友认证、认证审核 | `feige-identity` | REWRITE | 开关、审核、过期、撤销、证据 ACL、审计；旧记录仅 ETL |
| 未成年人模式和年龄分层 | 无 | REMOVE | 历史字段仅在一次性 ETL 中读取后归档，不再有新 UI、API 和业务依赖 |
| 发帖、编辑、删除、匿名、失物招领、媒体 | `feige-content` | REWRITE | 内容状态机、匿名脱敏、媒体审核、可见性策略 |
| 评论、子评论、点赞、收藏、转发、举报 | `feige-social` | REWRITE | 事实表、幂等、权限和通知链路 |
| 板块、版主、话题、热门和推荐 | `feige-content` | REWRITE | 学校范围、排序、计数重算、缓存失效 |
| 私信、WebSocket、提醒、订阅消息 | `feige-social` + `feige-platform` | REWRITE | envelope、离线恢复、撤回、已读、跨实例推送 |
| 活动、报名、签到、核销码 | `feige-social` | REWRITE | 名额 CAS、付费报名、取消、退款、核销和通知 |
| 打卡活动、奖励、抽奖、奖品核销 | `feige-social` | REWRITE | 支付、奖励幂等、开奖、公平性和核销 |
| 组局、报名审批、性别/人数限制 | `feige-social` | REWRITE | 容量、资格、退出、自动结束和通知 |
| 悬赏、领取、完成、审核、结算 | `feige-social` + `feige-money` | REWRITE | 资金托管、完成证据、结算和仲裁 |
| 跑腿订单、骑手、凭证、评价、提现 | `feige-commerce` + `feige-money` | REWRITE | 状态机、骑手准入、结算账本、提现回调 |
| 二手商品、议价、担保、物流、退款、仲裁 | `feige-commerce` + `feige-money` | REWRITE | 发货/收货/退款/放款不变量和对账 |
| 钱包、充值、VIP、积分、AI Token、赞赏 | `feige-money` | REWRITE | ledger、权益回收、退款冲销、唯一业务事件 |
| 课程表、教务导入、课程/教师评价 | `feige-platform` | REWRITE | Excel/JSON、教务凭证、单双周、评分唯一性 |
| 通知、反馈、公告、广告、动态页面 Builder | `feige-platform` | REWRITE | 版本、发布 Outbox、权限、审计、V2 恢复 |
| AI 会话、RAG、摘要、内容审核 | `feige-platform` | REWRITE | 授权读取、token 计量、失败回补、人工复核 |
| ES 内容/二手搜索、热词、联想 | `feige-platform` + `feige-infrastructure` | REWRITE | policy filter、重建、追平、MySQL 降级 |
| OSS 上传、图片/视频/证明材料 | `feige-platform` | REWRITE | 魔数、病毒扫描、签名 URL、生命周期和 ACL |
| 管理后台统计、审核、仲裁、导出、发布 | `feige-web` + `feige-platform` | REWRITE | RBAC、学校范围、双人审批、完整审计 |
| 历史用户、内容、订单、账务、认证数据 | `scripts/v2` ETL | PORT | ID 映射、逐笔对账、脱敏、可重跑 |

### 2.2 “最高质量”的定义

V2 不能以“代码已重写”作为完成标准。每个功能必须同时满足：

1. 正常流程可用；
2. 权限、租户、学生认证和隐私边界正确；
3. 并发、重复请求、超时和进程崩溃可恢复；
4. API、事件、数据库和缓存契约已登记；
5. 有可观测指标、告警和人工补偿路径；
6. PM、QA、安全、DBA、SRE 和发布负责人有独立验收记录。

## 3. V2 技术栈最终决策

### 3.1 保留的技术

| 层 | V2 选型 | 处理原则 |
|---|---|---|
| JVM | Java 21 | 使用 LTS 能力，不引入 Kotlin/Scala 混合语言 |
| Web | Spring Boot 3.5.x | 固定补丁版本，框架升级另立项目 |
| 安全 | Spring Security + JWT/JWK | Access/Refresh 分离，密钥轮换和设备会话持久化 |
| 构建 | Maven | 使用 reactor 管理 V2 模块，不改用 Gradle |
| 关系库 | MySQL 8.4 | 事务和业务事实唯一来源 |
| 迁移 | Flyway | V2 采用新数据库的新基线迁移 |
| 消息 | RabbitMQ quorum queues | Outbox 发布，Inbox 消费，关键队列独立隔离 |
| 缓存 | Redis 7.4 | 只做缓存、限流、短租约和热点加速 |
| 搜索 | Elasticsearch | 官方 Java API Client，索引别名和版本化 mapping |
| 小程序 | Taro 4.2 + Vue 3 | 重写页面和 API 层，不更换运行框架 |
| 管理后台 | Vue 3 + Vite + Element Plus | 采用生成客户端和领域化页面目录 |
| 部署 | Docker/Kubernetes | 保留 Kustomize 方式，补齐 HA 和恢复演练 |

### 3.2 V2 新增工程能力

1. **jOOQ：** V2 的 Repository adapter 主数据访问方式，生成代码只在 adapter 层使用；旧 MyBatis-Plus 代码不迁移到 domain。
2. **OpenAPI Generator：** `packages/api-contract/openapi.yaml` 作为契约源，生成 TypeScript 客户端和共享类型。
3. **OpenTelemetry：** HTTP、DB、RabbitMQ、Redis、外部支付和 WebSocket 使用统一 trace context。
4. **Testcontainers：** MySQL、Redis、RabbitMQ、Elasticsearch 在集成测试中使用真实容器。
5. **ArchUnit：** 强制模块依赖、禁止 Controller 直写数据库、禁止领域依赖基础设施。
6. **Resilience4j：** 外部支付、OSS、ES、AI 和教务系统使用明确的超时、重试、熔断和舱壁策略。

### 3.3 明确不引入的技术

- Kafka：当前可靠事件使用 RabbitMQ + Outbox 已足够；只有经过容量证明才重新评估。
- GraphQL：校园社区的权限、缓存和审计更适合明确的 REST 用例。
- 微服务：在 V2 模块达到独立数据、独立 SLO、独立团队和稳定事件契约之前不拆进程。
- 全量事件溯源：只对资金账本采用不可变分录，不把所有内容和社交实体事件化。
- Keycloak 等外部 IAM：当前微信、手机号和管理员认证不需要引入新的运维系统。
- 前端框架迁移：后端重写不构成更换 Taro/Vue 的理由。

## 4. V2 目标代码结构

```text
server-v2/
  pom.xml
  feige-kernel/
    src/main/java/com/feige/v2/kernel/
      id/ money/ time/ error/ pagination/ result/
  feige-contracts/
    src/main/java/com/feige/v2/contracts/
      api/ event/ internal/
  feige-identity/
    domain/ application/ port/ adapter/
  feige-content/
    domain/ application/ port/ adapter/
  feige-social/
    domain/ application/ port/ adapter/
  feige-commerce/
    trade/ errand/ domain/ application/ port/ adapter/
  feige-money/
    payment/ wallet/ ledger/ settlement/ reconciliation/
  feige-platform/
    notification/ search/ ai/ media/ operation/ jobs/
  feige-infrastructure/
    mysql/ redis/ rabbitmq/ elasticsearch/ oss/ observability/
  feige-web/
    rest/ websocket/ sse/ security/ exception/ config/
  feige-bootstrap/
    src/main/resources/db/migration/
    src/main/resources/application-v2.yml

packages/api-contract/
  openapi.yaml
  events/
  generated/typescript/

apps/admin/src/v2/
apps/mini-program/src/v2/
```

### 4.1 依赖方向

```text
web -> application -> domain -> kernel
adapter -> port
infrastructure -> port/contracts
contracts -> kernel
domain -X-> Spring / MyBatis / Redis / RabbitMQ / ES / OSS SDK
```

领域模块之间禁止互相注入实现类。跨域协作只能使用：

- application port；
- 查询专用 read port；
- 已版本化 domain event；
- durable command。

## 5. 核心数据标准

### 5.1 ID、时间和金额

- V2 新实体使用 UUIDv7 作为外部 ID，数据库使用 `BINARY(16)` 存储；旧 ID 只在一次性 ETL 的受控映射表中转换，导入完成后该映射表移出生产构建上下文，不参与 V2 运行时查询。
- API 不暴露数据库自增序列和内部索引值。
- 领域时间使用 UTC `Instant`；数据库使用 `TIMESTAMP(6)`，展示层按用户 locale 转换。
- 账务使用 `amount_minor BIGINT` + `currency CHAR(3)`；不得在数据库中用浮点数保存金额。
- 积分、次数和数量使用有符号整数，所有扣减使用数据库条件更新并检查影响行数。
- 每个可并发修改的聚合拥有 `version BIGINT` 和 `updated_at`。

### 5.2 通用字段

业务表按需要使用以下字段，不允许无意义地复制到全局表：

```text
id
tenant_id
created_at
updated_at
version
deleted_at
created_by
updated_by
```

账务表禁止物理删除；内容、评论和运营配置使用软删除并保留删除原因。

### 5.3 租户表分类

每张表在 `schema_catalog` 中声明分类：

```text
TENANT_OWNED
USER_OWNED
GLOBAL
CROSS_TENANT_READ_MODEL
```

新增迁移如果没有分类声明，CI 失败。禁止通过 `IGNORE_TABLES` 推断表是否属于租户。

## 6. 领域模型和核心不变量

### 6.1 Identity / Tenant

核心聚合：`Account`、`DeviceSession`、`School`、`StudentVerification`、`AccessScope`。

不变量：

1. 普通用户不能通过请求参数改变安全租户。
2. 同一用户同一学校最多一个有效学生认证版本。
3. `REVOKED` 和 `EXPIRED` 认证不能读取认证内容。
4. 管理员审核必须记录操作者、原因和时间。
5. Refresh Token 必须轮换；旧 token 重放会吊销对应设备会话。

### 6.2 Content / Social

核心聚合：`Content`、`Comment`、`Topic`、`Plate`、`Reaction`、`Report`。

不变量：

1. 内容的学校归属由服务端确定。
2. 所有读取先经过 `ContentAccessPolicy`。
3. 匿名作者的详情、搜索、分享和 AI 输出均不得还原真实身份。
4. 点赞、收藏、转发和评论计数必须由事实表或可重算读模型产生。
5. 删除、折叠、审核和人工恢复都是状态迁移，不能直接覆盖状态。

### 6.3 Commerce

核心聚合：`SecondhandOrder`、`ErrandOrder`、`Rider`、`Evidence`、`Arbitration`。

不变量：

1. 发货、收货、退款和放款必须按照状态机迁移。
2. 任何结算动作都有唯一 `settlement_event_id`。
3. 骑手入账不能因重复完成、仲裁、补偿或管理员操作重复执行。
4. 证据文件和仲裁记录不可被普通用户删除。

### 6.4 Money

核心聚合：`PaymentOrder`、`RefundOrder`、`WalletAccount`、`LedgerEntry`、`Settlement`、`CompensationCase`。

不变量：

1. 账本分录不可更新和删除，只能追加反向分录。
2. 钱包余额等于分录聚合结果或有可验证的余额快照。
3. 渠道回调重复到达不会重复入账。
4. 渠道成功、本地失败、回调丢失都能通过对账和补偿恢复。
5. 管理员强制退款、放款和余额调整必须有权限、审批和审计。

## 7. 统一访问和学生认证策略

### 7.1 服务接口

```java
public interface ContentAccessPolicy {
    AccessDecision evaluate(ViewerContext viewer, ContentSnapshot content, AccessAction action);
    QueryScope scope(ViewerContext viewer, ContentQuery query);
    MaskedContent mask(ViewerContext viewer, ContentSnapshot content);
}
```

`AccessDecision` 必须包含 `allowed`、`reasonCode`、`policyVersion` 和 `auditRequired`。

### 7.2 学校策略

每所学校配置：

```text
student_verification_enabled
student_content_visibility_mode = OFF | VERIFIED_ONLY | VERIFIED_SAME_SCHOOL
verification_expiry_days
content_policy_version
```

推荐默认 `VERIFIED_SAME_SCHOOL`。学校策略变更必须产生事件并失效详情、列表、搜索、ES、分享、通知和 WebSocket 缓存。

### 7.3 认证数据

认证记录包含：

```text
verification_type
verification_source
state
student_number_ciphertext
student_number_hmac
evidence_object_id
reviewer_id
review_reason
verified_at
expires_at
revoked_at
version
```

原始证明材料不能进入普通日志、测试快照和导出文件。

## 8. 事件、Outbox 和任务平台

### 8.1 事件 envelope

```json
{
  "eventId": "uuidv7",
  "eventType": "SecondhandSettlementRequested",
  "eventVersion": 1,
  "aggregateType": "secondhand_order",
  "aggregateId": "uuidv7",
  "tenantId": "uuidv7",
  "occurredAt": "2026-09-18T10:00:00Z",
  "traceId": "trace-id",
  "producer": "commerce",
  "payload": {}
}
```

### 8.2 Outbox 状态

```text
PENDING -> PUBLISHED -> ACKED
PENDING -> RETRYING -> PUBLISHED
PENDING -> DEAD_LETTER
```

每条 Outbox 记录包含 `event_id` 唯一键、payload hash、attempt count、next_attempt_at、last_error 和 lease_owner。

### 8.3 消费规则

1. 消费者先插入 Inbox 唯一键，再执行副作用。
2. 业务处理成功和 Inbox 状态更新在同一事务。
3. 可重试错误使用指数退避；不可重试错误进入死信。
4. 资金事件和普通通知使用独立队列、独立告警和独立容量。
5. 重放默认 dry-run，资金重放必须人工授权并记录审批。

## 9. 资金账本和支付架构

### 9.1 模块边界

```text
PaymentOrderApplication
RefundApplication
WalletApplication
LedgerApplication
SettlementApplication
ReconciliationApplication
PaymentGatewayPort
CompensationApplication
```

业务域只能发出支付或结算命令，不能直接调用微信 SDK、钱包 Mapper 或余额表。

### 9.2 资金操作流程

```text
HTTP command
  -> local order + ledger reservation + outbox (one DB transaction)
  -> worker calls gateway
  -> callback inbox verifies provider facts
  -> state transition + ledger finalization
  -> domain event -> notification/search/business read model
```

### 9.3 对账

每日对账比较：

1. V2 `PaymentOrder`；
2. V2 `LedgerEntry`；
3. 钱包余额快照；
4. 微信/备用渠道账单；
5. 二手/跑腿业务结算记录。

任何差异进入 `compensation_case`，禁止直接更新余额抹平差异。

## 10. API、前端和实时协议

### 10.1 API 版本

- V2 客户端使用 `/v2`；V2 是唯一业务 API。
- 旧客户端不得调用 V2 业务接口；网关按最低版本门槛统一返回 `CLIENT_UPGRADE_REQUIRED`，不保留 `/v1` compatibility adapter。
- V2 API 响应新增字段必须可选；删除字段只需满足 V2 客户端发布和数据迁移验收，不以旧客户端周期为前提。
- 支付供应商的历史回调格式仅由 V2 `PaymentCallbackAdapter` 接收、验签并转换为 V2 事件；旧业务 URL 在供应商切换完成后立即撤销。
- 错误码稳定，不复用旧错误码含义。

### 10.2 OpenAPI 文件

主契约文件：`packages/api-contract/openapi.yaml`。

生成命令：

```powershell
pnpm api:generate
pnpm type-check
```

脚本必须校验：路由存在、HTTP method 一致、请求字段一致、响应字段一致、错误码存在。

### 10.3 WebSocket/SSE

统一消息 envelope：

```json
{
  "type": "chat.message.created",
  "version": 1,
  "eventId": "uuidv7",
  "cursor": "server-cursor",
  "data": {}
}
```

消息推送失败不能丢失业务事实；离线消息从数据库或可靠队列恢复，WebSocket 只负责实时加速。

## 11. 媒体、审核、搜索和 AI

### 11.1 媒体

媒体上传统一经过 `MediaApplication`，依次执行扩展名、MIME、魔数、大小、配额、病毒扫描、内容审核、转码和签名 URL。

### 11.2 内容审核

审核状态必须独立于内容发布状态：

```text
PENDING_REVIEW -> APPROVED
PENDING_REVIEW -> REJECTED
PENDING_REVIEW -> MANUAL_REVIEW
APPROVED -> REMOVED
```

AI 审核失败默认进入人工复核或安全降级，不得静默放行高风险媒体。

### 11.3 搜索

内容和二手分别使用版本化 index：

```text
content-v{schemaVersion}-{date}
secondhand-v{schemaVersion}-{date}
```

发布流程为 create index -> bulk rebuild -> verify counts/visibility -> alias switch -> catch-up -> old index retention。

## 12. 生产基础设施和灾备

### 12.1 目标

| 级别 | RPO | RTO | 适用 |
|---|---:|---:|---|
| 核心账务 | <= 5 分钟 | <= 60 分钟 | 支付、钱包、退款、结算 |
| 用户和内容 | <= 30 分钟 | <= 120 分钟 | 用户、帖子、评论、认证 |
| 搜索和缓存 | 可重建 | <= 180 分钟 | ES、Redis 缓存 |

### 12.2 生产要求

- MySQL 使用托管 HA 或主从/Group Replication，启用 binlog/PITR。
- Redis 区分缓存、锁、短期状态；锁和幂等不以单实例 Redis 为最终事实。
- RabbitMQ 使用 quorum queues 和持久化卷，支付队列独立容量。
- ES 使用快照仓库或可验证重建，不把 ES 当唯一数据源。
- 备份写入跨故障域对象存储，启用加密、校验和、生命周期和不可变保留。
- 每月一次 staging 恢复演练，每季度一次生产级故障演练。

## 13. 分阶段执行任务

以下任务按顺序执行；每个任务完成后必须提交代码、测试报告、迁移说明和风险记录。

### Task 0：建立 V2 分支、基线和决策记录

**Files:**

- Create: `docs/architecture-v2/ADR-001-modular-monolith.md`
- Create: `docs/architecture-v2/ADR-002-v2-database.md`
- Create: `docs/architecture-v2/ADR-003-money-ledger.md`
- Create: `docs/architecture-v2/ADR-004-tenant-and-student-policy.md`
- Create: `docs/architecture-v2/DEPENDENCY-RULES.md`
- Create: `docs/architecture-v2/MIGRATION-MATRIX.md`

**Steps:**

- [ ] 建立 `codex/v2-foundation` 分支和独立构建目录 `server-v2/`；旧源码在切换验收前仅作为只读需求/数据来源，禁止被 V2 编译依赖。
- [ ] 从现有审计报告导入功能清单、API 清单、事件清单、表清单和 P0/P1 风险清单。
- [ ] 为每个旧功能标记 `REWRITE`、`PORT`、`REMOVE` 或 `DEFER`，并由 PM、架构师和 QA 签字。
- [ ] 运行 `check-migration-consistency.mjs` 生成历史数据源 schema manifest 和 checksum；V2 不硬编码或延续历史 Flyway 版本号。
- [ ] 建立 V2 CI 空壳，执行编译、架构测试和文档检查。

**Verification:**

```powershell
git status --short
cd server-v2
mvn -q test
```

Expected: V2 空壳构建成功；V2 Maven dependency tree 不包含旧 `server/` 产物，旧目录不参与 V2 CI 和制品构建。

### Task 1：创建 V2 Maven 模块和依赖边界

**Files:**

- Create: `server-v2/pom.xml`
- Create: `server-v2/feige-kernel/pom.xml`
- Create: `server-v2/feige-contracts/pom.xml`
- Create: `server-v2/feige-identity/pom.xml`
- Create: `server-v2/feige-content/pom.xml`
- Create: `server-v2/feige-social/pom.xml`
- Create: `server-v2/feige-commerce/pom.xml`
- Create: `server-v2/feige-money/pom.xml`
- Create: `server-v2/feige-platform/pom.xml`
- Create: `server-v2/feige-infrastructure/pom.xml`
- Create: `server-v2/feige-web/pom.xml`
- Create: `server-v2/feige-bootstrap/pom.xml`
- Test: `server-v2/feige-bootstrap/src/test/java/com/feige/v2/architecture/V2ModuleArchitectureTest.java`

**Interfaces:**

- `kernel` exports pure value objects and errors.
- `contracts` exports API/event records only.
- Domain modules depend on `kernel` and their own ports.
- `infrastructure` implements ports.
- `web` calls application services and never calls repositories directly.

**Steps:**

- [ ] 固定 Java 21、Spring Boot 3.5.x、jOOQ、Flyway、RabbitMQ、Redis、OpenTelemetry 和 Testcontainers 版本。
- [ ] 写 ArchUnit 规则，拒绝 domain 依赖 Spring、MyBatis、Redis、RabbitMQ、ES 和第三方 SDK。
- [ ] 写 ArchUnit 规则，拒绝 `Controller -> Mapper`、`Controller -> RedisTemplate` 和跨域 `ServiceImpl -> ServiceImpl`。
- [ ] 写依赖反向检查，禁止任何模块通过反射或静态工具绕过边界。

**Verification:**

```powershell
cd server-v2
mvn -q test -Dtest=V2ModuleArchitectureTest
```

Expected: 首次执行必须通过；引入违规依赖时测试必须失败。

### Task 2：建立 Kernel、错误码、ID、时间、金额和分页标准

**Files:**

- Create: `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/id/PublicId.java`
- Create: `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/money/Money.java`
- Create: `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/time/TimeProvider.java`
- Create: `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/pagination/CursorPage.java`
- Create: `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/error/ErrorCode.java`
- Test: `server-v2/feige-kernel/src/test/java/com/feige/v2/kernel/MoneyTest.java`
- Test: `server-v2/feige-kernel/src/test/java/com/feige/v2/kernel/PublicIdTest.java`

**Interfaces:**

```java
public record Money(long minor, String currency) {}
public record CursorPage<T>(List<T> items, String nextCursor, boolean hasMore) {}
public interface TimeProvider { Instant now(); }
```

**Steps:**

- [ ] 实现 UUIDv7 PublicId 的生成、解析、排序和字符串格式校验。
- [ ] 实现 Money 的币种校验、加减、比较、非负校验和序列化。
- [ ] 固定所有领域时间从 `TimeProvider` 读取，测试禁止使用系统时钟。
- [ ] 定义稳定错误码，包括认证、租户、学生认证、幂等、支付、结算和限流错误。
- [ ] 定义游标编码签名，拒绝客户端伪造排序游标。

**Verification:**

```powershell
cd server-v2
mvn -q test -pl feige-kernel
```

Expected: 金额溢出、币种不一致、负数扣减、非法 ID、过期游标测试全部通过。

### Task 3：建立 V2 数据库基线和 Schema Catalog

**Files:**

- Create: `server-v2/feige-bootstrap/src/main/resources/db/migration/V1__v2_baseline.sql`
- Create: `server-v2/feige-bootstrap/src/main/resources/db/migration/V2__schema_catalog.sql`
- Create: `server-v2/feige-bootstrap/src/main/resources/db/migration/V3__historical_id_map.sql`
- Create: `scripts/v2/check-schema-catalog.mjs`
- Test: `server-v2/feige-bootstrap/src/test/java/com/feige/v2/db/FlywayBaselineTest.java`

**Steps:**

- [ ] 创建 `feige_campus_v2` 的账号、学校、内容、订单、支付、账本、Outbox、审计和作业基础表。
- [ ] 每张表声明 `TENANT_OWNED`、`USER_OWNED`、`GLOBAL` 或 `CROSS_TENANT_READ_MODEL`。
- [ ] 所有租户表使用 `tenant_id`，所有聚合表使用 `version`，所有时间字段为 UTC 精度。
- [ ] 创建 `historical_id_map(source_system, source_type, source_id, v2_id, checksum)` 唯一约束；该表只供导入审计和争议追溯，不允许在线业务查询依赖。
- [ ] 脚本检查表分类、租户字段、主键、唯一约束、敏感字段和账务表不可删除约束。

**Verification:**

```powershell
node scripts/v2/check-schema-catalog.mjs
cd server-v2
mvn -q test -pl feige-bootstrap
```

Expected: V2 新库从空库执行迁移成功；迁移重复执行不会产生不可预期结构。

### Task 4：重写身份、设备会话、租户和学生认证

**Files:**

- Create: `server-v2/feige-identity/src/main/java/com/feige/v2/identity/domain/Account.java`
- Create: `server-v2/feige-identity/src/main/java/com/feige/v2/identity/domain/StudentVerification.java`
- Create: `server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/IdentityApplicationService.java`
- Create: `server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/TenantApplicationService.java`
- Create: `server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/StudentVerificationApplicationService.java`
- Create: `server-v2/feige-identity/src/main/java/com/feige/v2/identity/port/AccountRepository.java`
- Create: `server-v2/feige-identity/src/main/java/com/feige/v2/identity/port/VerificationEvidencePort.java`
- Create: `server-v2/feige-web/src/main/java/com/feige/v2/web/security/V2SecurityFilter.java`
- Test: `server-v2/feige-identity/src/test/java/com/feige/v2/identity/TenantIsolationTest.java`
- Test: `server-v2/feige-identity/src/test/java/com/feige/v2/identity/StudentVerificationLifecycleTest.java`

**Steps:**

- [ ] 实现 Access Token 15 分钟有效期、Refresh Token 轮换、设备会话和重放吊销。
- [ ] 实现 `TenantContext`、`ActiveTenant` 和 `AuthorizedViewScope`，普通请求不接受客户端租户覆盖。
- [ ] 实现学校级认证开关和 `OFF/VERIFIED_ONLY/VERIFIED_SAME_SCHOOL` 策略。
- [ ] 实现 `PENDING/VERIFIED/REJECTED/EXPIRED/REVOKED` 状态迁移及审核审计。
- [ ] 学号使用密文 + HMAC；证明材料使用签名 URL 和独立 ACL。
- [ ] 删除新产品中的未成年人流程；历史年龄字段只由离线 ETL 读取并忽略/归档，V2 代码、表、DTO 和策略不得引用。
- [ ] 为管理员启用强制 MFA、权限变更审计和高风险操作二次确认。

**Verification:**

```powershell
cd server-v2
mvn -q test -pl feige-identity,feige-web
```

Expected: 未授权切校、认证过期、撤销、跨校访问、Refresh Token 重放、管理员无 MFA 均被拒绝。

### Task 5：建立 OpenAPI、错误协议和外部协议适配器

**Files:**

- Create: `packages/api-contract/openapi.yaml`
- Create: `packages/api-contract/events/content-access.yaml`
- Create: `server-v2/feige-web/src/main/java/com/feige/v2/web/payment/PaymentCallbackAdapter.java`
- Create: `scripts/v2/check-contract-sync.mjs`
- Modify: `package.json`
- Modify: `pnpm-workspace.yaml`
- Test: `packages/api-contract/tests/contract.spec.ts`

**Steps:**

- [ ] 将登录、用户、内容、社交、交易、支付、钱包、管理后台和回调 API 写入 OpenAPI。
- [ ] 仅为外部支付供应商建立历史回调格式到 V2 application command 的映射；禁止建立 V1 业务路由、V1 Controller 或 V1 Service 依赖。
- [ ] 定义统一错误 envelope、分页、幂等、trace 和租户头。
- [ ] 生成 TypeScript 类型和客户端，前端禁止手写重复 DTO。
- [ ] 契约脚本检查方法、路径、请求、响应、错误码和权限标记。

**Verification:**

```powershell
pnpm api:generate
node scripts/v2/check-contract-sync.mjs
pnpm type-check
```

Expected: OpenAPI、后端 Controller 和两个前端客户端无未登记差异。

### Task 6：建立 Outbox、Inbox、回调 Inbox 和任务平台

**Files:**

- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/OutboxEvent.java`
- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/InboxEvent.java`
- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/OutboxPublisher.java`
- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/InboxConsumerTemplate.java`
- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/jobs/DurableJobRunner.java`
- Create: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/rabbit/RabbitEventPublisher.java`
- Test: `server-v2/feige-platform/src/test/java/com/feige/v2/platform/OutboxCrashRecoveryTest.java`
- Test: `server-v2/feige-platform/src/test/java/com/feige/v2/platform/InboxIdempotencyTest.java`

**Steps:**

- [ ] 创建 Outbox、Inbox、回调 Inbox、死信和补偿工单表。
- [ ] 实现统一事件 envelope、唯一 eventId、payload hash、租约和重试状态。
- [ ] 使用 RabbitMQ quorum queue；支付、通知、索引、AI 和统计队列分离。
- [ ] 实现消费者模板：先 Inbox，再业务事务，成功后 ACK，失败按错误类型重试或死信。
- [ ] 实现 durable job：游标、批次、租约、超时、重试、手动重放和告警。
- [ ] 先迁移页面发布、通知和 ES 索引，验证重放后再迁移资金事件。

**Verification:**

```powershell
cd server-v2
mvn -q test -pl feige-platform
```

Expected: 进程在事务提交前、Outbox 发布前、消费者 ACK 前分别崩溃，重启后最终只执行一次业务副作用。

### Task 7：重写支付、钱包和账本

**Files:**

- Create: `server-v2/feige-money/src/main/java/com/feige/v2/money/ledger/LedgerEntry.java`
- Create: `server-v2/feige-money/src/main/java/com/feige/v2/money/wallet/WalletAccount.java`
- Create: `server-v2/feige-money/src/main/java/com/feige/v2/money/payment/PaymentOrder.java`
- Create: `server-v2/feige-money/src/main/java/com/feige/v2/money/payment/RefundOrder.java`
- Create: `server-v2/feige-money/src/main/java/com/feige/v2/money/application/PaymentApplicationService.java`
- Create: `server-v2/feige-money/src/main/java/com/feige/v2/money/application/RefundApplicationService.java`
- Create: `server-v2/feige-money/src/main/java/com/feige/v2/money/application/ReconciliationApplicationService.java`
- Create: `server-v2/feige-money/src/main/java/com/feige/v2/money/port/PaymentGatewayPort.java`
- Create: `server-v2/feige-money/src/main/java/com/feige/v2/money/port/LedgerRepository.java`
- Test: `server-v2/feige-money/src/test/java/com/feige/v2/money/LedgerInvariantTest.java`
- Test: `server-v2/feige-money/src/test/java/com/feige/v2/money/ConcurrentRefundTest.java`
- Test: `server-v2/feige-money/src/test/java/com/feige/v2/money/CallbackReplayTest.java`

**Steps:**

- [ ] 实现账本追加分录、反向分录、余额快照和唯一 business event ID。
- [ ] 实现支付订单、退款订单和渠道回调 Inbox，校验商户号、签名、订单、金额和状态迁移。
- [ ] 实现微信和备用支付渠道 adapter，设置连接超时、读取超时、重试上限和熔断。
- [ ] 实现充值、VIP、AI Token、积分、赞赏、跑腿和二手结算的统一支付 port。
- [ ] 通过一次性 ETL 将历史 PayRecord 转换为 V2 payment import record、ledger opening entry 和审计映射；V2 在线读模型不得查询历史实体或旧库。
- [ ] 实现每日渠道账单导入、差异检测和补偿工单。

**Verification:**

```powershell
cd server-v2
mvn -q test -pl feige-money
```

Expected: 重复支付回调、重复退款、并发退款、渠道成功本地失败、进程崩溃、补偿重放均无重复资金事实。

### Task 8：重写二手和跑腿交易状态机

**Files:**

- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/trade/SecondhandOrder.java`
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/errand/ErrandOrder.java`
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/TradeApplicationService.java`
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandApplicationService.java`
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/port/SettlementCommandPort.java`
- Test: `server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/SecondhandStateMachineTest.java`
- Test: `server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/ErrandSettlementIdempotencyTest.java`

**Steps:**

- [ ] 将订单、支付、发货、收货、退款、担保和结算状态拆分。
- [ ] 所有状态迁移使用条件更新和 version CAS，拒绝重复完成和逆向迁移。
- [ ] 发货后禁止绕过担保直接退款；收货、仲裁和超时规则统一进入状态机。
- [ ] 骑手收益通过 settlement command 和 ledger 结算，不能直接修改骑手余额。
- [ ] 管理员强制动作进入审批和审计，并经过同一状态机的强制迁移方法。

**Verification:**

```powershell
cd server-v2
mvn -q test -pl feige-commerce
```

Expected: 发货/退款并发、重复完成、重复放款、仲裁重试和管理员强制操作都能得到单一终态。

### Task 9：重写内容、评论、社交和访问策略

**Files:**

- Create: `server-v2/feige-content/src/main/java/com/feige/v2/content/domain/Content.java`
- Create: `server-v2/feige-content/src/main/java/com/feige/v2/content/application/ContentApplicationService.java`
- Create: `server-v2/feige-content/src/main/java/com/feige/v2/content/application/ContentAccessPolicy.java`
- Create: `server-v2/feige-social/src/main/java/com/feige/v2/social/application/CommentApplicationService.java`
- Create: `server-v2/feige-social/src/main/java/com/feige/v2/social/application/NotificationApplicationService.java`
- Test: `server-v2/feige-content/src/test/java/com/feige/v2/content/StudentContentVisibilityTest.java`
- Test: `server-v2/feige-content/src/test/java/com/feige/v2/content/AnonymousContentMaskingTest.java`
- Test: `server-v2/feige-social/src/test/java/com/feige/v2/social/CommentAccessTest.java`

**Steps:**

- [ ] 所有内容读取统一调用 `ContentAccessPolicy`，包括列表、详情、用户主页、搜索、分享、通知、WS 和 AI。
- [ ] 匿名内容在所有出口返回匿名快照，不将真实 userId 交给前端。
- [ ] 评论、子评论、反应、收藏、转发和举报使用事实表和幂等键。
- [ ] 内容删除、折叠、审核和恢复通过状态机处理。
- [ ] 学生认证策略变更产生缓存失效和搜索重建事件。

**Verification:**

```powershell
cd server-v2
mvn -q test -pl feige-content,feige-social
```

Expected: 非认证用户无法通过详情、搜索、分享、缓存、通知、WS、AI 和 ES 降级读取认证内容。

### Task 10：重写媒体、审核、搜索、AI 和通知

**Files:**

- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/media/MediaApplicationService.java`
- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/search/SearchPort.java`
- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/ai/AiGatewayPort.java`
- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/notification/NotificationApplicationService.java`
- Create: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/search/ElasticsearchSearchAdapter.java`
- Create: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/media/OssMediaAdapter.java`
- Test: `server-v2/feige-platform/src/test/java/com/feige/v2/platform/SearchVisibilityTest.java`
- Test: `server-v2/feige-platform/src/test/java/com/feige/v2/platform/NotificationIdempotencyTest.java`

**Steps:**

- [ ] 实现媒体类型、魔数、大小、配额、病毒扫描、内容审核、转码和签名 URL。
- [ ] 使用官方 ES Java Client；索引模板、alias、rebuild、verify 和 catch-up 全部自动化。
- [ ] 搜索查询先构造 policy filter，不允许先全量召回再靠前端过滤。
- [ ] AI 摘要、RAG 和搜索扩展只能读取已授权内容，并记录 token 消耗和失败回补。
- [ ] 通知使用稳定 `eventId` 幂等；评论、点赞、关注等不同操作者不能被错误合并。

**Verification:**

```powershell
cd server-v2
mvn -q test -pl feige-platform,feige-infrastructure
```

Expected: ES 失效时 MySQL 降级仍执行访问策略；索引删除后可从 MySQL 全量重建；重复通知只落一条事实。

### Task 11：重写课程、评价、运营和管理后台

**Files:**

- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/OperationApplicationService.java`
- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/AdminAuditService.java`
- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/schedule/ScheduleApplicationService.java`
- Create: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/rating/RatingApplicationService.java`
- Create: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminController.java`
- Test: `server-v2/feige-platform/src/test/java/com/feige/v2/platform/AdminAuditTest.java`
- Test: `server-v2/feige-web/src/test/java/com/feige/v2/web/AdminTenantScopeTest.java`

**Steps:**

- [ ] 运营配置、公告、广告、动态页面和模板发布全部使用版本和发布 Outbox。
- [ ] 管理后台所有列表、统计、导出和批量操作经过租户策略。
- [ ] 强制退款、放款、余额调整、封禁和认证审核写入审计表并支持查询。
- [ ] 课程导入、评价和题库迁移为独立 application use case，不再直接共享 UserService 实现。
- [ ] 删除新后台对旧实体字段和旧 Mapper 的依赖。

**Verification:**

```powershell
cd server-v2
mvn -q test -pl feige-platform,feige-web
```

Expected: 学校管理员不能查询或操作其他学校数据；平台级操作有完整审计链。

### Task 12：重建前端 API 层和关键页面

**Files:**

- Create: `apps/admin/src/v2/api/client.ts`
- Create: `apps/admin/src/v2/api/auth.ts`
- Create: `apps/admin/src/v2/api/content.ts`
- Create: `apps/admin/src/v2/api/money.ts`
- Create: `apps/mini-program/src/v2/services/api/client.ts`
- Create: `apps/mini-program/src/v2/services/api/content.ts`
- Create: `apps/mini-program/src/v2/services/api/money.ts`
- Modify: `packages/api-contract/generated/typescript/*`
- Test: `apps/admin/src/v2/api/client.spec.ts`
- Test: `apps/mini-program/src/v2/services/api/client.spec.ts`

**Steps:**

- [ ] 使用生成客户端替换手写 API 聚合文件。
- [ ] 统一 401 刷新队列、请求去重、缓存隔离、租户上下文和错误提示。
- [ ] 重写聊天、内容详情、发布、二手订单、跑腿订单、认证和学校切换页面。
- [ ] 页面只依赖 application API，不直接拼接旧路由和旧字段。
- [ ] 对认证内容、支付状态、通知、WS 和弱网重连做真实设备测试。

**Verification:**

```powershell
pnpm type-check
pnpm test
pnpm build:admin
pnpm build:mini
```

Expected: 生成类型无手写重复；关键页面通过登录、刷新、弱网、退出和重新进入流程。

### Task 13：建立观测、限流、配置和发布平台

**Files:**

- Create: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/observability/TraceConfig.java`
- Create: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/ratelimit/RateLimitPolicy.java`
- Create: `docker-v2/docker-compose.yml`
- Create: `k8s-v2/base/`
- Create: `k8s-v2/overlays/staging/`
- Create: `k8s-v2/overlays/production/`
- Create: `scripts/v2/blue-green-deploy.ps1`
- Create: `scripts/v2/restore-drill.ps1`
- Test: `scripts/v2/verify-deploy.ps1`

**Steps:**

- [ ] 为 API、数据库、Redis、RabbitMQ、ES、外部支付和 WebSocket 接入 trace、metrics 和结构化日志。
- [ ] 为登录、短信、认证、发帖、搜索、支付、退款、提现、管理操作设置分层限流。
- [ ] 配置通过 Secret/KMS 注入，禁止密钥写入镜像、日志和 Git。
- [ ] 部署后端无状态多副本；状态服务使用 HA 或托管服务。
- [ ] V2 一次性发布、自动停止、V2 快照恢复和数据库迁移检查全部脚本化；禁止生产灰度和回切 V1。
- [ ] 备份写入跨故障域对象存储，恢复脚本必须在 staging 执行并保存报告。

**Verification:**

```powershell
docker compose -f docker-v2/docker-compose.yml config
powershell -File scripts/v2/verify-deploy.ps1 -Environment staging
powershell -File scripts/v2/restore-drill.ps1 -Environment staging
```

Expected: 部署配置通过；恢复后的账务、用户和内容对账无差异。

### Task 14：历史数据导入和一致性校验

**Files:**

- Create: `scripts/v2/export-historical-snapshot.ps1`
- Create: `scripts/v2/transform-historical-snapshot.ps1`
- Create: `scripts/v2/import-v2.ps1`
- Create: `scripts/v2/verify-import.ps1`
- Create: `docs/architecture-v2/DATA-MIGRATION-RUNBOOK.md`
- Test: `scripts/v2/fixtures/` 脱敏样例数据

**Steps:**

- [ ] 从旧库导出脱敏 staging 快照，计算表级和文件级 checksum。
- [ ] 建立用户、学校、内容、评论、订单、支付、钱包、认证和运营对象 ID 映射。
- [ ] 先导入用户和学校，再导入内容，再导入订单和账务，最后导入搜索读模型。
- [ ] 对每个领域执行数量、唯一性、状态分布、金额汇总、余额汇总和外键校验。
- [ ] 账务导入必须逐笔校验 PayRecord、钱包流水、骑手流水、退款和业务订单。
- [ ] 导入失败只允许删除整个 staging V2 数据库重跑，不允许人工修改导入中间结果。

**Verification:**

```powershell
powershell -File scripts/v2/verify-import.ps1 -Source historical-snapshot -Target feige_campus_v2
```

Expected: 用户、内容、订单和账务校验均有报告；任何差异都有明确原因、负责人和补偿 SQL。

### Task 15：staging 全量切换演练（禁止生产双跑）

**Files:**

- Create: `scripts/v2/compare-read-results.mjs`
- Create: `docs/architecture-v2/CUTOVER-RUNBOOK.md`

**Steps:**

- [ ] 使用生产脱敏快照在 staging 完整执行停写、ETL、回调切换、V2 启动、核心交易、对账、故障注入和快照恢复。
- [ ] 仅比较冻结的历史数据快照与 V2 导入结果的数量、字段、权限和账务事实；禁止启动旧应用影子服务、双写或双读。
- [ ] 演练必须覆盖支付回调重复、退款并发、认证撤销、跨校越权、消息重放、缓存失效、ES 重建和客户端强更。
- [ ] 演练失败时销毁整个 staging V2 数据库并重跑，不得修改中间结果或把失败带入生产。

**Verification:**

```powershell
node scripts/v2/compare-read-results.mjs --environment staging --sample 10000
```

Expected: 关键读模型、权限和账务差异为 0；允许差异必须在迁移矩阵中有记录并由 DBA、QA、PM 签字。

### Task 16：生产一次性切换和 V1 运行环境下线

**Files:**

- Modify: `nginx/` or V2 ingress configuration
- Create: `docs/architecture-v2/DECOMMISSION-RUNBOOK.md`
- Create: `scripts/v2/decommission-legacy.ps1`

**Steps:**

- [ ] 发布最低客户端版本；旧客户端和 `/v1` 业务请求统一返回 `CLIENT_UPGRADE_REQUIRED`。
- [ ] 在维护窗口冻结 V1 写入、定时任务、MQ 生产者和管理后台写操作，记录 GTID/binlog 位点并完成最终 ETL。
- [ ] 切换 V2 ingress/API gateway、WebSocket/SSE 和支付供应商回调 URL；V2 健康检查、账务平衡和权限探针全部通过后开放写入。
- [ ] 连续 2 小时高频巡检并完成首个结算日对账；异常时关闭 V2 写入口，按 V2 快照和补偿 runbook 恢复，不得回切 V1。
- [ ] 撤销 V1 密钥、网络入口、容器、定时任务、MQ 消费者和数据库账号；V1 代码不得出现在生产制品中。
- [ ] 旧数据库保留加密只读归档和合规期限内的审计快照，不提供线上查询；到期后按审批销毁。

**Verification:**

```powershell
powershell -File scripts/v2/decommission-legacy.ps1 -Environment production -DryRun
```

Expected: Dry-run 列出所有旧路由、旧任务、旧消费者、旧表和旧回调，未登记依赖为 0。

### Task 17：默认分支、构建、部署和命名最终收口

**前置条件：** Task 16 已完成，生产 V2 通过 24 小时值守和首个结算日对账，PM、QA、DBA、安全/合规、SRE 和技术负责人共同签字。未满足前置条件不得删除任何迁移证据。

**Files:**

- Delete: `server/` 中旧应用的可运行源码、旧测试、旧 Flyway、旧配置和旧 Docker 构建入口
- Move: `server-v2/` -> `server/`
- Move: `docker-v2/` -> `docker/`
- Move: `k8s-v2/` -> `k8s/`
- Move: `apps/admin/src/v2/` -> `apps/admin/src/` 的规范业务目录
- Move: `apps/mini-program/src/v2/` -> `apps/mini-program/src/` 的规范业务目录
- Modify: 根 `pom.xml`、`package.json`、`pnpm-workspace.yaml`、CI workflow、构建脚本、部署脚本和 `README.md`
- Create: `scripts/v2/assert-v2-only.mjs`
- Create: `audit-evidence/task-17/source-retirement-manifest.md`

**Steps:**

- [ ] 给生产切换前最后一份源码创建只读审计 tag，并记录 commit、数据库快照 checksum、对象存储位置、访问审批人和销毁期限；tag 不参与任何构建或部署。
- [ ] 删除默认分支中的旧 Java 包、Controller、Service、Mapper、旧前端 API、旧路由、旧部署资源、旧 CI job 和旧运行配置；只保留 V2 实现、通用非业务资产及受控审计引用。
- [ ] 将 `server-v2/docker-v2/k8s-v2` 收敛为标准 `server/docker/k8s` 目录；将两个前端的 `src/v2` 内容按领域移动到标准目录，更新全部 import、别名、测试、代码生成目标和脚本路径。
- [ ] 一次性迁移工具生成带 checksum 的只读归档包并移出生产构建上下文；生产镜像、运行 classpath、前端 bundle 和容器 volume 均不得包含导出脚本、源库凭据或历史快照读取器。
- [ ] `assert-v2-only.mjs` 扫描 `/v1` 业务路由、V1 Controller/Service/DTO、旧数据库连接、旧队列消费者、旧客户端适配、dual-read/dual-write、影子流量、回切脚本和旧构建任务；除决策文档与审计清单中的禁止性文字外，命中数必须为 0。
- [ ] 从全新 clone 执行依赖安装、代码生成、全量测试、生产构建、镜像 SBOM/漏洞扫描和 staging 部署；证明默认命令只能生成和启动 V2。
- [ ] 更新开发、测试、运维、值班、灾备和新员工文档，只保留 V2 命令、V2 架构和 V2 故障处理；删除任何会指导工程师启动旧应用的说明。

**Verification:**

```powershell
node scripts/v2/assert-v2-only.mjs
pnpm install --frozen-lockfile
pnpm api:generate
pnpm lint
pnpm type-check
pnpm test
pnpm build
Set-Location server
mvn -q clean verify
Set-Location ..
docker compose -f docker/docker-compose.yml config
powershell -File scripts/v2/verify-deploy.ps1 -Environment staging
```

Expected: `assert-v2-only` 违规命中为 0；全新 clone 的唯一后端、前端、镜像、部署清单和运行文档均为 V2；生产制品 SBOM 不含旧应用模块、迁移源库驱动配置或历史业务包。

## 14. 测试和质量门禁

### 14.1 测试层级

| 层级 | 覆盖内容 | 门禁 |
|---|---|---|
| Kernel 单元 | Money、ID、时间、游标、错误码 | 关键分支 100% |
| Domain 单元 | 状态机、访问策略、权限、幂等 | 每个状态迁移有正反例 |
| Repository 集成 | MySQL、唯一键、CAS、事务 | Testcontainers 可重复 |
| 事件集成 | Outbox、Inbox、重试、死信、重放 | 重启后最终一致 |
| 契约 | OpenAPI、MQ、WS、SSE | V2 客户端和外部支付供应商协议均通过；旧客户端必须升级 |
| 并发 | 退款、放款、提现、完成、收藏、投票 | 无重复资金事实 |
| 安全 | 越权、跨校、PII、JWT、回调伪造 | P0/P1 问题为 0 |
| E2E | 登录、发帖、认证、支付、履约、退款 | 至少一条真实全链路 |
| 真实设备 | 微信支付、分享、弱网、重连、文件上传 | iOS/Android/微信工具通过 |
| 灾备 | MySQL PITR、Rabbit 恢复、ES 重建 | 达到 RPO/RTO |

### 14.2 必跑命令

```powershell
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-contract-sync.mjs
node scripts/check-pii-masking.mjs
./scripts/security-gate.sh

pnpm lint
pnpm type-check
pnpm test
pnpm build

cd server-v2
mvn -q test
mvn -q test -Dgroups=integration
mvn -q spotbugs:check -Pci
```

任何命令失败都必须记录完整输出、影响范围和修复提交；不能用“环境问题”替代结论。

## 15. 可观测性和 SLO

初始生产目标：

- REST 读请求 P95 <= 500ms，写请求 P95 <= 800ms，不含第三方渠道等待。
- 核心 API 可用性 >= 99.9%。
- 支付回调从接收到本地状态落库 P95 <= 5 秒。
- Outbox 正常 backlog < 1000，死信必须有告警和负责人。
- WebSocket 消息到达率 >= 99.9%，失败消息可从离线事实恢复。
- 认证策略变更后，内容可见性缓存和索引在 60 秒内收敛。
- 核心账务 RPO <= 5 分钟、RTO <= 60 分钟。

## 16. 团队和交付物

### 16.1 最小团队

- 1 名总架构师；
- 2 名后端领域负责人；
- 1 名账务/支付负责人；
- 1 名安全与身份负责人；
- 2 名后端工程师；
- 2 名小程序工程师；
- 1 名管理后台工程师；
- 1 名 DBA；
- 1 名 SRE；
- 1 名 QA 自动化工程师；
- 1 名 PM/运营验收负责人。

### 16.2 每个任务必须交付

1. 代码和数据库迁移；
2. ADR 或设计变更记录；
3. V2 API/MQ/DB/Redis 契约矩阵，以及历史数据/外部供应商协议的离线映射矩阵；
4. 单元、集成、契约、并发或 E2E 测试；
5. 监控指标、告警和 V2 恢复开关；
6. PM 验收脚本和 QA 报告；
7. 数据校验和未解决风险清单；
8. 小步提交记录，禁止一个 PR 覆盖多个未验收领域。

## 17. 发布、V2 恢复和补偿规则

### 17.1 发布前必须满足

- V2 所有 P0/P1 安全、租户、认证和资金问题已关闭。
- V2 最低客户端版本门槛和强制升级流程通过；不存在 V1 业务兼容路由。
- 支付沙箱和真实回调测试通过。
- 迁移在脱敏生产副本和 staging 真实 MySQL 8.4 上成功。
- 备份恢复演练达标。
- staging 全量切换演练的迁移、权限和账务差异为 0，且已有恢复证据。
- 所有核心指标和告警已验证真实触发。

### 17.2 一次性切换停止条件

- 任何重复入账、重复放款、重复退款或余额无法解释的差异；
- 非认证用户读取认证内容；
- 学校管理员跨校读取或操作；
- Outbox、Inbox 或死信持续增长；
- 支付回调验证失败率异常；
- WebSocket/通知事实丢失；
- 恢复演练无法达到目标 RPO/RTO。

### 17.3 V2 恢复原则（禁止回切 V1）

- 关闭 V2 写入口并恢复到上一个已验证的 V2 快照；不回滚不可逆数据库事实，也不回切 V1。
- 资金异常使用反向分录和补偿工单。
- 事件异常暂停消费者，保留消息，修复后按 eventId 重放。
- 内容策略误封只能回到 V2 的受控安全降级模式，不得关闭服务端安全过滤。
- 恢复后 24 小时内完成数据库快照、trace 保全、资金/订单/认证/审计差异对账和复盘。

## 18. 最终 GO/NO-GO 清单

### GO

- [ ] 所有功能有 V2 实现、迁移结果和验收证据。
- [ ] 所有核心领域状态机和不变量有测试。
- [ ] 所有资金变化都有账本分录、唯一键和对账能力。
- [ ] 所有跨域副作用都通过 Outbox/Inbox 或 durable job。
- [ ] 所有内容读取经过租户和学生认证访问策略。
- [ ] OpenAPI、前端类型、MQ envelope 和数据库分类检查通过。
- [ ] 真实设备、弱网、支付、回调、恢复和并发测试通过。
- [ ] staging 全量切换和 V2 快照恢复演练通过，负责人签字齐全。
- [ ] Task 17 完成，默认分支、全新 clone、生产镜像、CI 和部署清单只能构建与启动 V2。

### NO-GO

- [ ] 仍存在资金 `afterCommit` 唯一触发路径。
- [ ] 仍使用 Redis 作为永久幂等或余额事实。
- [ ] 仍有 Controller 直接 Mapper/Redis 写入。
- [ ] 仍允许客户端学校参数覆盖租户权限。
- [ ] 学生认证内容存在详情、搜索、分享、缓存、通知、WS 或 AI 旁路。
- [ ] 仍有未解释的账务差异、跨校差异或迁移差异。
- [ ] 没有完成恢复演练或无法达到 RPO/RTO。
- [ ] 默认分支或生产制品仍包含可运行的旧业务实现、旧客户端入口、旧数据库在线连接或回切脚本。

## 19. 计划自审结果

- **需求覆盖：** 已覆盖全量重写决策、技术栈、代码模块、数据模型、学生认证、租户、支付账本、事件、前端、搜索、AI、部署、一次性迁移、测试、V2 恢复、旧运行环境退役和默认分支收口。
- **兼容性覆盖：** 仅覆盖外部支付回调格式、历史数据 ETL、MQ/数据库迁移校验；旧客户端和 V1 运行时不纳入 V2。
- **安全覆盖：** 已覆盖认证、租户、PII、管理员、高风险操作、媒体、内容可见性和审计。
- **可靠性覆盖：** 已覆盖 Outbox、Inbox、重试、死信、补偿、对账、备份和恢复。
- **质量覆盖：** 已定义代码边界、自动化测试、真实设备、并发、故障演练和 GO/NO-GO 门禁。
- **完整性检查：** 本计划不包含未定义待办标记或无负责人、无验收标准的任务。

执行顺序固定为：

> **V2 基线与边界 -> Kernel 与契约 -> 身份/租户/学生认证 -> 数据库 -> Outbox/任务 -> 资金账本 -> 交易状态机 -> 内容与社交 -> 平台能力 -> 前端 -> 基础设施 -> 一次性数据迁移 -> staging 全量演练 -> 生产一次性切换 -> 旧运行环境下线与归档 -> 默认分支/构建/部署只保留 V2。**


## 附录 C：全功能整改与行业领先交付

### V2 功能验收与行业领先交付执行清单

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:subagent-driven-development` or `superpowers:executing-plans` to implement this plan task-by-task. Every task must end with its own tests and evidence.

**版本：** 2.0
**日期：** 2026-09-18
**审计基线：** `audit/L-frontend-full-review@80fd725`
**适用对象：** 产品经理、技术负责人、后端、管理后台、小程序、QA、DBA、安全/合规、SRE、发布负责人
**权威依据：** `audit-findings/final-full-review-2026-09-18.md`、`docs/operations/RELEASE-AND-ROLLBACK.md`、`docs/operations/DATABASE-MIGRATIONS.md`、`docs/operations/KNOWN-ISSUES-AND-OPS.md`

**目标：** 将当前已经具备广泛功能覆盖的校园平台，整改为能够在资金安全、隐私合规、跨校隔离、实时通信、可观测性、异常恢复和真实端到端验收方面达到行业领先产品交付标准的系统。

**架构原则：** 所有功能以附录 B 的 V2 模块、OpenAPI、事件和数据模型为唯一实现目标；本附录的旧文件路径只用于定位缺陷和设计回归场景，不得在旧实现上打补丁后交付。历史数据由离线 ETL 转换，外部支付仅允许在 V2 内保留供应商协议适配器，禁止任何隐式双轨逻辑。

**交付技术栈：** Java 21、Spring Boot 3.5、jOOQ、Flyway、MySQL 8.4、Redis 7.4、RabbitMQ 3.13、Elasticsearch 8.17、Taro 4.2、Vue 3、TypeScript、Vitest、Playwright、JUnit 5、Testcontainers、OpenTelemetry、Prometheus/Grafana。

**实现边界：** 本附录中列出的 `server/`、旧 Controller、旧 Service、旧 Mapper、旧 API 和旧表名是审计定位信息。工程师必须把验收项实现到附录 B 的 `server-v2/`、V2 OpenAPI、V2 schema 和 V2 前端；任务关闭前不得把旧目录重新加入 V2 编译、运行或部署。

## 1. 使用规则

### 1.1 当前事实基线

- 当前可追踪问题编号：`P0×4`、`P1×22`、`P2×47`、`P3×45+`。
- 审查基线上的后端编译、admin/mini 类型检查、API 路由对账、API 泛型检查、历史 schema 校验和回归门禁均已通过；这些只是问题定位基线，不是 V2 上线证据。
- P0-1、P0-2、P0-3 只有代码候选修复，尚未完成真实 MySQL 迁移、并发回归和生产验收；P0-4 普通私信实时链路仍然阻断。
- 当前已有 `UserSchool` 学校认证申请和管理员审核，但认证状态尚未成为全链路内容读取门槛；本计划的 AUTH-01 是在现有认证事实之上补齐策略、开关和所有出口。
- 当前项目不能评为行业顶尖。学生身份认证、认证内容访问控制、资金二清风险、租户隔离、真实 E2E、灾备和告警是发布前独立门槛，不得因单元测试通过而豁免。

### 1.2 产品决策：大学生校园社区，不建设独立未成年人板块

- 平台业务定位为大学生校园社区；本执行计划不建设年龄分层、青少年模式、未成年人支付限额或未成年人时段模块。
- 工程师必须下线 `MinorProtectionService`、`minor_*` 配置键、相关 Controller/页面/测试、监控指标和文档入口；数据库中已有历史配置只能迁移为无效并保留审计，不得继续参与权限或支付决策。
- 平台不采集、推断或人工标记用户年龄。通用的内容审核、实名/学生身份、支付风控、隐私同意和法律文本仍然保留；若法务要求统一年龄提示，只能放在用户协议和通用风险控制中，不能重新引入独立年龄业务分支。
- 学生认证是可配置能力：平台负责人可以按学校打开/关闭认证门槛；开关关闭时不阻断现有浏览，开关打开后按本计划的认证内容可见性执行。
- 用户可以自愿提交学生认证；未认证用户仍可使用允许匿名的基础功能，但不能读取认证用户发表的受限内容。

### 1.3 问题状态机

每个问题必须按以下状态流转，并在 issue、PR 和发布单中使用同一编号：

`发现 → 已复现 → 方案评审 → 开发中 → 单测通过 → 集成通过 → PM 验收 → staging 全量演练 → 一次性切换观察 → 已关闭`

以下状态不可代替关闭：`代码已提交`、`接口返回 200`、`单元测试通过`、`前端暂时隐藏`、`catch 后降级`。

### 1.4 严格完成定义（Definition of Done）

一个任务只有同时满足下列条件才可以标记“已关闭”：

1. 代码、迁移、配置、API 类型和文档已在同一 PR 中更新。
2. 正常、异常、并发、超时、重复请求、重复回调、跨校和弱网场景均有测试证据；涉资任务必须有真实 MySQL 或 Testcontainers 证据。
3. 前端能看到服务端最终状态，失败路径不会显示成功。
4. 关键写操作具备唯一业务键、幂等语义、审计记录和可重放补偿。
5. 发布前 V2 独立门禁和 staging 全量切换演练通过，生产观察窗口指标无回归，PM、QA、技术负责人和发布负责人完成签字。

## 2. V2 强制边界与重构政策

出现下列任一情况时，工程师必须重构边界，不得用 `if/else`、静默 catch、类型断言或前端隐藏长期掩盖问题。

### 2.1 API 契约冲突

- 先定义唯一 DTO、HTTP 方法、请求体、响应体、错误码和鉴权要求，再修改 Controller、Service、两端 API builder 和测试。
- 所有线上客户端必须在切换前升级到 V2；旧版本统一返回 `CLIENT_UPGRADE_REQUIRED`。外部支付回调如无法同步升级，只能由 V2 adapter 兼容其签名格式，禁止保留旧业务 API。
- 禁止同一业务同时接受多个不带版本标识的字段别名；历史字段转换必须在离线 ETL 或外部协议 adapter 中完成，领域服务只接收规范 DTO。
- `CommonResult`、`PageResult`、分页字段、错误码和空值语义必须统一，禁止通过 `as any`、字符串匹配错误文案或 `undefined` 猜测协议。

### 2.2 数据库与实体冲突

- V2 独立数据库采用 `建立 schema → 一次性 ETL/transform → 校验 → 切换`；禁止旧系统/V2 dual-read 或 dual-write 作为生产运行方案。
- 每个 V2 `V*.sql` 必须有空库安装、升级校验和 V2 快照恢复说明，并通过 `node scripts/v2/check-migration-consistency.mjs`；不得把旧库迁移序列复制进 V2。
- 迁移前检查存量重复数据、索引长度、字符集、时区和锁窗口；迁移后检查行数、唯一性、checksum 和应用读写。
- `@TableField(exist=false)` 只能用于明确的计算字段，不能把用户可编辑、运营可配置或跨请求需要持久化的字段标成非表字段。

### 2.3 消息、WebSocket 和异步兼容

- MQ 消息必须包含 `eventId、eventType、eventVersion、aggregateId、schoolId、occurredAt、traceId`；消费者按 `eventId` 幂等。
- WebSocket 必须统一 envelope：`{version,type,data,messageId,serverTime}`；连接握手协商版本，未知版本拒绝并记录指标。
- Redis Pub/Sub 不是事实存储。实时推送失败必须落库或进入有界离线队列；订阅者、跨实例路由和重试均需可观测。
- 定时任务、MQ 消费者和 Controller 必须调用同一个领域 Service，不得在旁路直接 `updateById` 改业务状态。

### 2.4 前端兼容性

- TypeScript 严格模式下禁止通过 `any`、`@ts-ignore`、字符串错误文案匹配绕过契约；必要时新增明确的类型守卫和 adapter。
- API 变更先更新 `packages/shared-types`，再更新 `packages/api-core`、admin、mini；两端测试必须同一 PR 运行。
- 页面状态必须区分 `loading/empty/error/success/submitting`，401 重登录不得丢失表单草稿。
- renderer、主题、分享、支付和 WebSocket 只实现 V2 契约；外部支付签名适配必须有 owner、删除日期和真机验收记录，临时回退到旧客户端不能被视为迁移完成。

## 3. 组织、职责与节奏

| 角色 | 必须负责的结果 | 不得委托的签字 |
|---|---|---|
| PM | 用户价值、竞品基线、验收场景、上线/下线决策 | 关键路径 PM 结论 |
| 技术负责人 | 架构边界、状态机、外部协议适配、代码质量 | 方案评审和技术关闭 |
| 后端负责人 | Controller/Service/Mapper/MQ/任务/迁移实现 | 资金、权限、幂等证明 |
| 前端负责人 | admin/mini 契约、状态、弱网、真机体验 | 页面最终状态和错误路径 |
| QA 负责人 | 单测、集成、契约、E2E、并发和回归证据 | QA 关闭 |
| DBA | 一次性 ETL、索引、V2 快照恢复和数据核对 | 数据安全签字 |
| 安全/合规 | 实名、学生认证、PII、支付二清、内容审核和隐私权利 | 合规放行 |
| SRE | 监控、告警、一次性切换、备份、灾备、SLO 和 V2 恢复 | 生产放行 |
| 发布负责人 | 发布单、门禁、变更窗口、V2 恢复和复盘 | Go/No-Go |

每周固定一次“问题燃尽 + PM 竞品对标 + 风险评审”，每个 P0 每日更新，每个 P1 至少每两个工作日更新一次。没有负责人、验收标准和 V2 恢复/补偿方案的问题不得进入开发中。

## 4. 分批执行顺序

### Wave 0：冻结基线与建立证据链

**目标：** 防止修复过程中继续产生分支漂移和数据风险。

实施步骤：

1. 以 `audit/L-frontend-full-review@80fd725` 建立整改分支，禁止直接在 `main` 上改动。
2. 生成 API OpenAPI、数据库迁移清单、实体/Service/Controller 映射表和 P0~P3 问题清单。
3. 在 CI 中强制运行：

```powershell
node scripts/check-api-route-sync.mjs
node scripts/check-api-types.mjs
node scripts/check-migration-consistency.mjs
node scripts/check-pii-masking.mjs
./scripts/security-gate.sh
npm.cmd run check:lint:strict
npm.cmd run type-check
npm.cmd run test
```

4. 建立测试数据：至少两个学校、两个平台管理员、两个校级管理员、买家/卖家/骑手、已封禁用户、匿名帖、私密帖、支付成功/失败/退款中订单。
5. 对所有资金和权限任务记录 `before` 快照、请求、数据库变更、消息、通知和最终状态。

**验收：** 同一提交在干净工作树可复现；所有后续 PR 都引用问题编号和测试证据；任何未提交工具状态文件不得进入提交。

### Wave 1：P0 资金与实时通信

必须全部完成后才允许 V2 一次性生产切换和真实交易写入。

### Wave 2：P1 隐私、租户、审计与支付补偿

P1 和 AUTH-01 关闭前不得扩大管理员权限、启用跨校运营或打开认证内容访问门槛；开启前必须先完成影响面预览和 V2 快照恢复演练。

### Wave 3：P2 契约、半成品和体验质量

每个半成品必须做完、显式降级或下线，不能继续展示假入口。

### Wave 4：行业领先能力

补齐合规资质、灾备、可观测性、客服 SLA、增长分析、无障碍、真实 E2E 和竞品实测，完成后才可使用“行业领先”对外表述。

## 5. Wave 1 详细实施任务：P0

### Task P0-1：二手担保退款与发货并发安全

**问题：** 买家退款路径曾允许已发货订单在 `escrowState=0` 时直退，可能造成货款两得。当前已有候选守卫，必须完成并发和双渠道验证。

**涉及文件：**

- `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java`
- `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java`
- `server/feige-web/src/main/java/com/feige/web/controller/SecondhandController.java`
- `server/feige-web/src/main/java/com/feige/web/controller/admin/AdminSecondhandController.java`
- 新增或扩展 payment/secondhand 并发测试与迁移校验、V2 恢复测试

**实施步骤：**

1. 把退款资格判断集中到 `SecondhandRefundPolicy`，输入订单快照、当前用户、渠道和退款原因，输出明确拒绝码；Controller 不再自行判断。
2. 退款事务内对二手订单执行 `SELECT ... FOR UPDATE` 或等价 CAS，重新读取 `deliveryNo、escrowState、orderState、refundState`，禁止使用请求参数旧快照。
3. 规则固定为：已发货必须先进入售后/卖家审批；未发货且未托管允许按业务规则退款；已托管退款必须走唯一退款单；管理员强制退款也复用同一 Policy 并记录审计。
4. 发货和退款必须使用同一订单行锁/版本号，任一事务提交后另一方重新判断并返回可解释错误码。
5. 微信和天阙渠道统一映射到 `RefundCommand`，不得各自绕过领域规则。
6. 增加状态机测试：`PAID→SHIPPED→REFUNDING`、`PAID→REFUNDING`、重复退款、退款回调重放、管理员仲裁、自动退款任务。
7. 生产前清查历史 `escrowState=0 + deliveryNo非空 + refund成功` 订单，生成对账清单，禁止自动修改资金事实。

**V2 契约：** 退款命令保留明确错误包装并将新增错误码写入 shared-types；V2 客户端按错误码渲染，旧客户端请求统一返回 `CLIENT_UPGRADE_REQUIRED`，不提供旧路径。

**验收：** 1000 轮发货/退款并发测试无双成功；每个订单最多一个有效退款单；微信/天阙沙箱回调重复 10 次仍只有一笔资金结果；管理员强制操作可在审计页查询；失败不扣错、不显示成功。

### Task P0-2：骑手收入订单幂等与迁移

**问题：** `WalletServiceImpl.addIncome` 可能因重复完成、仲裁或补偿重放而重复入账。

**涉及文件：**

- `server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/WalletServiceImpl.java`
- `server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandOrderServiceImpl.java`
- `server/feige-service/src/main/java/com/feige/service/mq/*Consumer.java`
- `server/feige-web/src/main/resources/db/migration/V59__rider_income_idempotency.sql`

**实施步骤：**

1. 统一收入命令为 `(riderId, orderId, changeType, amount, sourceEventId)`，Service 内部只接受该命令。
2. 先清查并归并历史重复流水，再执行 V59 唯一索引；清查结果必须由 DBA 和财务签字。
3. 数据库唯一键 `uk_rider_income_order` 与应用预查同时保留：预查优化重复请求，唯一键作为最终并发防线。
4. DuplicateKey 必须被识别为幂等成功或明确冲突，不能把整个补偿批次标为成功，也不能静默吞掉异常。
5. 骑手封禁、资质失效、订单学校和订单所有权在每次补偿消费时再次验证。
6. 结算事件使用 outbox 或持久化补偿记录，确保“已记幂等标记但未入账”可被扫描和重放。
7. 运行真实 MySQL：V2 schema 升级、重复执行迁移、并发插入、V2 快照恢复演练和补偿重放。

**验收：** 同一 `orderId` 任意重试只产生一笔收入；并发 100 线程只有一个成功写入；补偿中间崩溃可继续恢复；封禁骑手不能通过 MQ 补偿入账；迁移在 staging 成功且 checksum 可追溯。

### Task P0-3：仲裁继续履行的完成时间不变量

**问题：** 仲裁从争议状态恢复为继续履行时不写 `finishTime`，后续退款会误判未结算并造成双向出账。

**涉及文件：**

- `server/feige-service/src/main/java/com/feige/service/domain/errand/service/impl/ErrandOrderServiceImpl.java`
- `server/feige-web/src/main/java/com/feige/web/controller/ErrandController.java`
- `server/feige-web/src/main/java/com/feige/web/controller/admin/AdminErrandController.java`

**实施步骤：**

1. 明确状态不变量：`finishTime != null` 只表示订单已完成/已进入结算事实，不允许后续路径把它当成可重复结算授权。
2. 仲裁“继续履行”在同一事务内 CAS 更新状态并用 `COALESCE(finish_time, now())` 写入完成时间。
3. 仲裁“退款”与“继续履行”使用同一状态白名单和版本条件，重复仲裁返回幂等结果。
4. 结算失败必须进入补偿，不得回滚已经确认的订单状态后再次自动结算。
5. 禁止管理端把 `FINISHED` 回退到可结算状态；管理端状态修改改为显式业务命令。

**验收：** 重复仲裁、仲裁与完成并发、结算后再次退款、事务提交后第三方失败、补偿重放均无重复入账或错误退款；订单状态、`finishTime`、钱包流水和审计记录一致。

### Task P0-4：普通私信实时链路重构

**问题：** 后端推送 `type=message` 平铺结构，前端只处理 `chat_message/data`；REST 发送不触发 WS；Redis 频道无订阅者，实时消息和通知不可用。

**涉及文件：**

- `server/feige-web/src/main/java/com/feige/web/ws/ChatWebSocketHandler.java`
- `server/feige-web/src/main/java/com/feige/web/ws/RemindWebSocketHandler.java`
- `server/feige-web/src/main/java/com/feige/web/ws/WebSocketPushService.java`
- `server/feige-web/src/main/java/com/feige/web/controller/ChatController.java`
- `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ChatServiceImpl.java`
- `server/feige-service/src/main/java/com/feige/service/mq/NotificationConsumer.java`
- `apps/mini-program/src/composables/useChatWebSocket.ts`
- `apps/mini-program/src/pages/chat/index.vue`
- `apps/mini-program/src/pages/message/index.vue`

**实施步骤：**

1. 定义 `ChatEventV2`：`version=2,type=chat_message,data={messageId,conversationId,senderId,receiverId,contentType,content,state,createdAt}`。
2. 后端 REST 发送成功后发布 outbox 事件；事件消费者负责本实例和跨实例推送，推送失败进入离线消息表/有界队列。
3. 增加 Redis Stream 或持久化路由表，记录 `userId→instanceId`；实例订阅统一频道并在断连时清理租约。
4. 将 chat 和 remind 离线队列拆分，禁止一个 endpoint drain 另一个 endpoint 的消息。
5. 消费者推送异常必须隔离，不能关闭发送者连接；失败事件有重试上限和死信告警。
6. 前端只解析 V2 envelope；旧客户端必须升级并在网关收到 `CLIENT_UPGRADE_REQUIRED`。不发送、不读取 V1 消息，V1 兼容代码不得进入生产制品。
7. 历史分页改为倒序取最新页，向上加载更旧消息；撤回消息服务端过滤原文并返回 `state=RECALLED`。
8. 增加 `ping/pong` 空闲超时、连接代际、重连抖动和消息去重。

**验收：** 单实例、双实例、后台切换、弱网、断网重连、重复事件、推送失败和离线恢复均通过；REST 发送后在线接收端 2 秒内收到；消息不重复、不丢失、不复活；通知、私信和交易消息互不串队列。

## 6. Wave 2 详细实施任务：P1

### Task P1-01/P1-02：支付补偿与事件生产

1. 将 `retryCompensations` 从整批单事务拆为“每条记录独立事务 + 批次游标”；一条确定性失败不能回滚已成功记录。
2. 对 `PAY_SUCCESS/REFUND_SUCCESS/TRANSFER_SUCCESS` 建立生产者清单和契约测试；没有生产者的事件删除死代码或补齐业务入口，不允许消费者单方面假设事件存在。
3. 支付事件统一 `eventId/orderNo/bizType/schoolId`，支付回调、退款和转账均由同一幂等表守护。
4. `clawbackScoreForRefundSuccess` 只有在存在可核对的原始返分流水时执行；余额不足进入人工补偿，不得静默扣成负数。

**验收：** 50 条补偿中第 17 条失败不会影响其他 49 条；事件重复 20 次只产生一条业务结果；失败退款、返分和人工补偿账务可对账。

### Task P1-03：二手闪送决策

1. 若保留闪送：为配送创建统一订单、支付入口、骑手接单、状态查询、取消/退款和通知；`feige:secondhand:delivery:{orderId}` 只能作为缓存，事实写入数据库。
2. `deliveryFee` 必须由服务端计价，前端只提交地址和服务选项；不能信任客户端金额。
3. 若本周期不完成，删除发布入口和 API builder，返回明确“功能暂未开放”，并保留迁移脚本和产品下线记录。

### Task P1-04/P1-05/P1-06：匿名内容统一掩码

1. 建立唯一 `PublicContentViewMapper`，详情、主页、搜索、ES 回查和跨校流全部复用。
2. `contentType=2` 强制返回匿名虚拟用户，禁止返回可关联的真实 `userId`、头像、昵称和作者主页链接。
3. 搜索索引只存脱敏作者字段；旧索引全量重建并验证匿名帖子样本。
4. 增加“详情/主页/搜索/分享/缓存命中/ES 降级”六路测试。

### Task P1-07：收藏夹可见性

1. 收藏前调用内容可见性策略，拒绝私密、已下架、无权限内容。
2. 收藏夹读取再次校验内容状态和当前用户，不信任历史收藏记录。
3. Redis 收藏和数据库事实使用 outbox/dirty set 双向补偿，设置脏集合监控。

### Task P1-08/P1-09/P1-10：通知、收藏和楼中楼契约

1. 通知幂等键改为 `type,bizId,toUserId,fromUserId`；历史键只在一次性迁移/对账中转换，不在 V2 运行时读取，且不覆盖不同操作者。
2. 收藏写入 `feige:like:dirty` 或直接进入持久化队列，补跑历史 Redis 集合并核对数量。
3. 主评论接口统一返回 `children、childCount、hasMoreChildren`；子评论分页和删除状态服务端过滤，前端不得从 `undefined` 猜测有无回复。

### Task P1-11/P1-12：私信历史和撤回

1. 后端按 `createdAt DESC,id DESC` 分页，前端首屏取最新消息并保持滚动锚点。
2. 撤回后服务端所有历史接口只返回“内容已撤回”提示，不返回原文；缓存、ES、离线队列同步清理。
3. 重连只补齐缺失消息，不整体覆盖本地已确认列表。

### Task P1-13/P1-14：七日匹配

1. 前端增加 `judge-like` API，Like back 不得调用普通 like。
2. 服务端以 `(batchNum, userId, targetUserId)` 唯一键和事务 CAS 保证互赞只产生一对 couple。
3. batchNum、付费资格和学校从服务端会话推导；前端参数只作为筛选，不作为权限依据。
4. `selectOne` 改为唯一键查询或显式处理历史重复数据，先清理重复 couple 再上线约束。

### Task P1-15：组局确认

1. 确认成员前锁定组局行，检查申请状态、容量、性别/资格、付款状态和活动状态。
2. 已退出成员不能被确认；确认计数由事实表重算，不能信任缓存计数。
3. 关闭/解散必须通知所有成员并按规则退款或生成待处理清单。

### Task P1-16：VIP 续费与退款归属

1. 在期购买采用顺延：`effectiveFrom=max(now, currentExpireAt)`，记录原订单和新订单。
2. 退款只撤销对应订单授予的权益，不得吊销存量会员；退款失败执行恢复补偿。
3. 增加时间边界、重复退款、跨订单和时区测试。

### Task P1-17：管理后台租户隔离

**必须覆盖的控制面：** `AdminExamineController`、`AdminAdvertisementController`、`AdminPartyController`、`AdminPaymentController`、`AdminErrandController`，以及审计报告列出的其他 14 个 Controller。

**实施步骤：**

1. 建立 `AdminTenantContext`：平台管理员允许显式跨校，校级管理员学校从 JWT/服务端上下文推导，禁止信任请求体 `schoolId`。
2. 所有 Service 查询、更新、删除均带 `schoolId` 条件；资源 ID 也必须二次校验所属学校。
3. 列表分页、导出、统计、详情和批量接口统一经过 tenant guard；不能只修前端筛选。
4. 资金强制退款、放款、跑腿状态修改、广告下架和题库删除必须复用领域 Service，写操作审计。
5. 为两个学校建立越权测试矩阵：校管读、写、删、导出、批量、资源 ID 猜测均应 403/404，平台管按授权成功。

### Task P1-18/P1-19：操作审计和旧 AdminController

1. 封禁、解封、强放款、强退款、结算切换、内容审核、导出和配置发布写入 `bbs_operation_record`，记录 operator、schoolId、targetType、targetId、before、after、reason、traceId、ip。
2. 修复 `logs.vue` 与实体字段绑定，增加分页、筛选和导出审计测试。
3. 旧 `/v1/admin` 状态和批量接口全部下线并返回 `CLIENT_UPGRADE_REQUIRED`/版本错误；V2 管理接口必须有租户和审计，禁止保留无租户、无审计的后门路径。
4. 封禁后吊销 access JWT 或在每次鉴权检查用户状态，增加缓存失效和多端测试。

### Task P1-20：打卡活动删除与退款

1. 删除改为逻辑删除，保留付费记录、打卡记录和退款依据。
2. CLOCK_IN 退款按已履约天数、奖励发放和活动状态计算，不得一刀切禁止。
3. 建立 `(user_id,activity_id,day_index)` 唯一键，清理历史重复后再迁移。
4. 删除、退款、奖励和自动任务并发测试必须覆盖。

### Task P1-21/P2 AI 失败扣费

1. AI/RAG 扣费采用预授权或可补偿账本：上游未开始、配置缺失、连接失败、流中断均触发退款/释放反向分录。
2. 每次扣费关联 `requestId/sessionId`，消费和退款幂等。
3. 输出经过内容安全审核、AIGC 标识和敏感信息脱敏；第三方留存事实写入隐私告知和同意版本。

### Task P1-22：主页隐私服务端闭环

1. `getPublicUserInfo` 明确返回隐私策略或由服务端直接判定，不把策略判断交给前端。
2. `getPublicProfile` 在非本人且 `noHomepageView=1` 时返回统一隐私错误或最小化隐私提示，不递增浏览量。
3. 帖子、圈子、关注和搜索入口全部调用相同的主页可见性策略。
4. 增加本人、他人、未登录和缓存命中测试；缓存键必须包含隐私策略版本。旧客户端只验证收到 `CLIENT_UPGRADE_REQUIRED`，不进入业务回归矩阵。

### Task AUTH-01：学生认证总开关与认证内容访问控制

**产品目标：** 平台按大学生校园社区运营。平台负责人可以按学校开启或关闭学生认证；用户自愿提交认证。认证开关开启后，非认证用户不能读取认证用户发表的任何内容，包括帖子、评论、回复、转发附言、商品/活动附言和实时消息正文。

#### A. 规则定义

1. 使用现有 `bbs_userschool` 作为认证事实源，认证资格必须是“当前用户、当前学校、`state=1`、未过期、未撤销”。`PENDING`、`REJECTED`、`EXPIRED`、`REVOKED` 均按未认证处理。
2. 业务名称统一为“学生认证”。V2 只使用新的身份领域和 `/v2` API；历史 `bbs_userschool` 记录仅通过一次性 ETL 映射，旧 `/v1/user/verification` 不部署、不提供业务流量。用户界面、运营文案和新 API 不再使用“校友认证”。教职工/校友等其他身份若未来需要，必须建立独立身份类型和独立可见性策略，不能混入学生认证。
3. 在 `BbsConfigService` 中新增按学校配置：
   - `student_verification_enabled`：`0/1`，平台负责人可按学校开关；默认 `0`，开启前必须完成影响面预览。
   - `student_content_visibility_mode`：`OFF`、`VERIFIED_ONLY`、`VERIFIED_SAME_SCHOOL`；默认推荐 `VERIFIED_SAME_SCHOOL`，即认证用户只能读取同学校认证用户内容，平台管理员和内容审核角色可按授权查看。
4. 开关关闭时，不改变现有正常可见性规则；开关打开时，认证作者的历史内容也立即纳入策略，不允许只限制新帖造成绕过。
5. 认证用户仍可发布普通内容；本需求不强制“认证才能发帖”，只限制未认证用户读取认证作者内容。是否把发帖也设为认证门槛，另设独立配置，不得隐式改变本规则。
6. 作者本人、平台合规管理员、同校有权限的审核员可以查看原文；所有例外必须写审计并经过权限校验。
7. 对未认证读者：信息流、搜索、热词、推荐和榜单直接过滤；详情/分享链接返回统一 `STUDENT_CONTENT_RESTRICTED`，不返回标题、摘要、作者、图片、评论正文或可用于枚举的敏感字段；客户端只显示“完成学生认证后可查看”。
8. 评论和回复按作者分别判定。父帖可见但认证用户写的评论对未认证读者只显示“已受访问控制”提示和数量，不返回正文、图片、引用内容或用户主页跳转；通知、推送、WebSocket、AI 摘要和搜索高亮同样不得带出受限正文。

#### B. 后端重构范围

**涉及文件：**

- `server/feige-service/src/main/java/com/feige/service/domain/user/service/UserSchoolService.java`
- `server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserSchoolServiceImpl.java`
- `server/feige-service/src/main/java/com/feige/service/domain/content/service/BbsConfigService.java`
- `server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/ContentServiceImpl.java`
- `server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/SearchServiceImpl.java`
- `server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/CommentServiceImpl.java`
- `server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/HotPostServiceImpl.java`
- `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ChatServiceImpl.java`
- `server/feige-service/src/main/java/com/feige/service/mq/EsIndexConsumer.java`
- `server/feige-web/src/main/java/com/feige/web/controller/UserController.java`
- `server/feige-web/src/main/java/com/feige/web/controller/ContentController.java`
- `server/feige-web/src/main/java/com/feige/web/controller/SearchController.java`
- `server/feige-web/src/main/java/com/feige/web/controller/admin/AdminCertificationController.java`
- `server/feige-web/src/main/java/com/feige/web/controller/admin/AdminContentController.java`
- `server/feige-web/src/main/java/com/feige/web/controller/CommonApiController.java`

**实施步骤：**

1. 新增 `StudentVerificationPolicy` 和 `ContentAccessDecision` 两个领域组件。所有内容读取先调用 Policy，再进入 DTO 映射；Controller、Mapper、ES 回查和前端不得各自实现一份判断。
2. 新增服务方法 `isVerifiedStudent(String userId, int schoolId)`、`canReadVerifiedContent(ViewerContext viewer, Content content)` 和 `assertCanReadContent(...)`。方法只接受服务端推导的学校和用户，不接受客户端伪造的认证状态；认证提交、审核、撤销和查询均必须校验当前用户与学校的绑定关系。
3. 将 `getHomeContents、getCrossContents、getContentDetail、getUserContents、searchContents、globalSearch、getHotContents、getTopicDetail、pageMainComments、getCommentReplies` 全部接入 Policy；任何新增内容读取接口必须通过架构测试检查是否调用 Policy。
4. ES 文档增加 `authorVerificationRequired` 和 `schoolId`，查询阶段按 viewer 资格过滤；MySQL 降级查询使用 `EXISTS`/`NOT EXISTS` 同等条件，不能因 ES 故障而放开受限内容。
5. 受限内容的 Redis 缓存键必须包含 `schoolId、viewerClass、policyVersion`；认证审核通过、撤销、过期或开关切换时，发布缓存失效事件并触发 ES 增量更新。
6. `alumniOnly` 只继续表示活动/报名业务，不得复用为学生认证内容开关；避免已有活动客户端和数据库语义被悄悄改变。
7. 认证审核通过/撤销必须使用 CAS、记录审核员、时间和原因；撤销后 60 秒内所有新请求都按未认证处理，缓存失效延迟必须监控。
8. 分享、转发、引用、商品/活动卡片和 AI 摘要在生成前进行 Policy 检查；禁止先生成公开 URL 或摘要再依赖前端隐藏。
9. 私信和通知只在消息作者/内容作者为受限认证用户时脱敏正文；会话列表可以保留最小元数据，但不得返回标题、摘要、图片 URL 或原文。
10. 认证申请支持手工审核，学校教务自动核验作为可选 provider；provider 必须通过接口抽象，不能把某一所学校或某一家教务系统写死在 Controller。默认认证有效期按学校配置，未配置时按一个学年处理，过期前发送提醒并支持重新申请。

#### C. 一次性历史认证数据转换（不是运行期兼容层）

旧认证表只是 V2 导入的历史输入。工程师不得在 V2 中继续使用 `bbs_config`、`bbs_userschool`、旧 `V60` 迁移或旧实体；先导出脱敏快照，再转换为 V2 `student_verification`、`school_policy` 和 `verification_audit` 表，校验通过后切换。

1. 从历史配置表读取每校认证开关和可见范围，无法确定的学校写入 V2 默认 `student_verification_enabled=0`、`student_content_visibility_mode=OFF`，并记录 `source_row_id` 和转换原因。
2. 将历史认证状态映射为 V2 `PENDING/VERIFIED/REJECTED/EXPIRED/REVOKED`，补齐 `verified_at、expires_at、revoked_at、reviewer_id、review_reason、version`；无法证明有效期的记录不得导入为 `VERIFIED`。
3. 将历史学号转换为 V2 `stu_num_ciphertext` 和 `stu_num_hash`，密钥来自 KMS/Secret；任何明文只存在于受控内存，不进入日志、临时文件、测试快照或导入报告。
4. 清理同一用户/学校重复认证记录：保留可证明的最新有效记录，其余转为历史拒绝/撤销并保留证据；同一学校同一学号 HMAC 不得绑定多个活跃账号。
5. 导入前检查重复、孤儿用户/学校、状态分布和锁时间；导入后核对认证人数、学校策略、审计行数和内容可见性样本。
6. ETL 必须可重跑且输出确定性 checksum；失败时销毁整个 staging V2 数据库并重跑，不得手改 V2 Flyway history 或在线表。转换脚本和原始快照在 Task 17 后移出生产构建上下文。

#### C.1 认证开关的生效与配置版本恢复

- 开启流程：平台负责人选择学校 → 查看预计受限内容/用户数 → 二次确认 → 写审计 → 预热 Policy 缓存 → 发布配置版本 → 观察 15 分钟。
- 关闭流程：关闭读取门槛并保留认证记录，不删除审核证据；缓存和 ES 只恢复普通可见性，不恢复已删除/私密内容。
- 任意恢复只切换已审计的配置版本，不回滚认证事实和审核记录；应用恢复仍只能使用 V2 快照。配置变更必须有 `effectiveAt、operatorId、schoolId、policyVersion`，并能查询历史版本。

#### D. 管理端与用户端

**管理端：**

- 在 `apps/admin/src/views/users/verification-review.vue` 增加认证状态、到期/撤销、审核原因和学校范围；证件图片只在有权限的审核详情中短时展示。
- 在平台配置页增加“学生认证开关”和“认证内容可见范围”，只有平台管理员可修改；校级管理员只能查看本校状态，不能替平台开启跨校策略。
- 开关开启前展示受影响内容数量、认证用户数量和预计不可见用户数，要求二次确认并写 `bbs_operation_record`。
- 提供认证通过、拒绝、撤销、重新申请、到期提醒和审计查询；所有按钮使用后端返回的权限和状态，不用角色字符串前端猜测。

**小程序：**

- 在设置/认证页展示当前学校、认证状态、审核原因、过期时间和重新提交入口；提交前明确说明“未认证用户无法查看认证用户内容”。
- 信息流、详情、搜索、评论、通知、分享和 AI 摘要统一处理 `STUDENT_CONTENT_RESTRICTED`，提供跳转认证页和返回入口。
- 认证开关关闭时隐藏强制提示；开关打开但用户未认证时，不丢失草稿，不把受限内容当成加载失败。
- 不把学生证号、身份证号、审核原因或认证状态原文写入日志、埋点、URL 和分享参数。

#### E. 认证与内容访问测试

必须至少建立以下测试账号和场景：两个学校、每校已认证/待审/拒绝/撤销/过期用户、未认证用户、作者本人、校级管理员、平台管理员。

| 场景 | 期望结果 |
|---|---|
| 开关 OFF，任意正常公开内容 | 按原有 visibleRange 规则可见 |
| 开关 ON，未认证读者读取认证作者帖子 | 列表过滤；详情/分享返回 `STUDENT_CONTENT_RESTRICTED`，无正文和元数据 |
| 开关 ON，同校认证读者读取认证作者内容 | 按 visibleRange 正常可见 |
| 开关 ON，跨校认证读者读取 `VERIFIED_SAME_SCHOOL` 内容 | 拒绝并记录跨校策略命中 |
| 作者本人读取自己的内容 | 正常可见，不受自身认证状态影响 |
| 认证撤销后读取旧帖子 | 立即按未认证处理，ES/MySQL/缓存结果一致 |
| 评论、回复、图片、转发附言、通知、WS、AI 摘要 | 受限正文不返回，不可从摘要/高亮/推送恢复 |
| ES 正常与 MySQL 降级 | 两条路径结果集合一致 |
| 开关切换并发读取 | 不出现旧缓存泄露，策略版本单调生效 |
| 旧客户端请求 V2 | 网关返回 `CLIENT_UPGRADE_REQUIRED`，不进入业务接口 |

**验收标准：** 通过 100% 跨校和角色矩阵；受限内容在 API、缓存、ES、分享、通知、WebSocket 和 AI 任何一处均不可被未认证用户获取；认证撤销后 60 秒内全链路生效；管理员开关有审计和可回滚配置；新增内容读取接口架构测试不能绕过 Policy。

## 7. Wave 3：P2 全量任务矩阵

表中“迁移/边界动作”是强制要求；“验收证据”必须由 QA 作为附件提交。不得据此保留 V1 运行时入口。

| 编号 | 工程动作 | 迁移/边界动作 | 验收证据 |
|---|---|---|---|
| P2-01 | 合并二手自动确认/退款任务为单一 ShedLock 任务，按状态 CAS | 旧任务只作为一次性数据核验输入，V2 切换后仅运行 V2 worker | 同订单只执行一次，任务指标无重复 |
| P2-02 | 结算模式切换增加在途订单预检、二次确认和冻结窗口 | 旧配置仅作迁移基线，新模式通过版本化配置启用；生产不读取旧配置 | 在途订单清单、切换前后资金对账 |
| P2-03 | 管理强制状态修改改为带 escrow/支付/在途守卫的命令 | V2 未登记的状态命令返回明确的 `UNSUPPORTED_STATE_COMMAND`，不再静默接受，也不暴露迁移入口 | 一物双卖和资金错位测试 |
| P2-04 | 天阙实现独立回调、验签、重试和对账，或删除入口 | 配置启用前 fail-fast，不能指向微信端点 | 沙箱回调和禁用验证 |
| P2-05 | 收货必须已发货；自动退款锁定 deliveryNo 快照 | ETL 补齐缺失字段；V2 客户端强制传递规范字段 | 发货/收货/自动退款并发测试 |
| P2-06 | MQ 补偿再次验证骑手资质，幂等标记和入账同事务 | 历史消息仅作一次性 ETL/离线核验；V2 eventVersion 不依赖旧消费者 | 封禁骑手补偿被拒且可重放 |
| P2-07 | 管理指派复用支付和资质门槛，禁止生成卡死 ACCEPTED 单 | V2 管理端显示明确业务错误；不恢复旧管理 UI | 未支付、无资质指派测试 |
| P2-08 | 地址更新采用 PATCH 语义，未传 isDefault 不覆盖 | ETL 映射旧地址；V2 只提供 PATCH | 默认地址保持不变测试 |
| P2-09 | 前端补齐 PAID/ACCEPTED 取消入口，后端统一退款状态 | API 保持 canCancel 字段 | 用户可取消且资金状态最终一致 |
| P2-10 | 悬赏明确积分账本、领取、完成、结算和 schoolId | 未完成时隐藏入口并返回下线码 | 积分流水和跨校测试 |
| P2-11 | 任务单建立支付/金额服务端定价/学校隔离，或下线支付类型 | V2 详情按功能状态返回 `FEATURE_DISABLED`/`UNSUPPORTED_OPERATION`；不提供旧详情迁移入口 | 非法定价和跨校读取测试 |
| P2-12 | AI 审核使用人工处置版本号和 CAS，禁止复活下架内容 | 旧审核结果作为低优先级事件丢弃 | 人工先审、AI 后到达测试 |
| P2-13 | 合并 admire/like 路径，统一 upNum、激励和幂等 | ETL 合并历史事实；V2 只保留规范路径 | 历史事实与 V2 结果一致 |
| P2-14 | 成长值按事实事件唯一键记账，取消点赞反向抵扣 | 历史重复流水只对账不直接删除 | 循环点赞无法刷分 |
| P2-15 | 敏感词接口改为权限保护，服务端归一化匹配 | 前端预检不再拉全量字典 | 未授权 403、变体词命中 |
| P2-16 | 图片/评论图片/视频统一送审，失败 fail-closed 或进入人工队列 | V2 客户端显示审核中状态；非最低版本请求在网关被拒绝 | 待审不公开，失败不放行 |
| P2-17 | 匿名帖子投票归属使用真实 ownerId 服务端判断 | 对外仍返回匿名作者 | 匿名作者可创建，外部不可识别 |
| P2-18 | 阅读事实持久化或可靠批量写入，推荐公式启用真实权重 | 旧 read_num 作为迁移字段不再直接排序 | 热度排序对账 |
| P2-19 | 搜索建议和热词按 visibleRange/userId 过滤 | 切换前清空历史缓存；V2 缓存键按学校和权限版本隔离 | 私密标题不可枚举 |
| P2-20 | WS 接收者异常隔离并写离线队列 | 已建立的 V2 连接按 envelope 处理；单个接收者失败不影响发送者 | 接收者断线发送者仍成功 |
| P2-21 | 跨实例路由改为共享注册表/消息总线 | 共享路由是 V2 必选能力；故障时关闭跨实例写入并告警 | 双实例在线收发 |
| P2-22 | chat/remind 分离队列和 drain API | 历史混合键迁移脚本只读 | 跨端点不串消息 |
| P2-23 | 活动创建从 JWT 推导 schoolId，删除使用逻辑删除 | V2 请求忽略客户端 schoolId，仅使用服务端上下文 | 本校列表可见、跨校不可见 |
| P2-24 | 发送消息校验收件人存在、状态、拉黑和学校策略 | V2 客户端收到统一错误码；非最低版本请求统一升级 | 不向封禁/不存在用户落库 |
| P2-25（产品弃用） | 删除未成年人专门额度/时段/模式代码；保留通用支付风控、内容审核和用户协议 | 历史 `minor_*` 配置仅在 ETL 中读取后失效；V2 端点返回功能下线码 | 代码、配置、页面、测试和监控均无年龄分支；通用风控回归通过 |
| P2-26 | 注销增加撤销端点、Token 失效和成员/抽奖退款编排 | 注销后所有旧 token 在 V2 网关层拒绝并提示重新登录 | 注销全链路和清理审计 |
| P2-27 | 积分商品查询、兑换、库存均带 schoolId | 旧全校商品迁移为明确公共商品 | 跨校商品不可兑换 |
| P2-28 | 兑换锁同时检查 isActive、价格版本和库存 | V2 过期价格请求返回冲突码 | 下架/改价并发无旧价成交 |
| P2-29 | 任务奖励使用唯一领取键和原子锁；锁冲突不得提示成功 | 历史领取记录仅作 ETL/对账；V2 API 返回明确重复/处理中 | 100 并发只有一份奖励 |
| P2-30 | 评分对象创建需权限、查重、类型和事务 | 历史对象在 ETL 中映射到 V2 归并表 | 垃圾对象和重复对象被拒 |
| P2-31 | 评分列表按当前学校过滤，搜索参数由上下文补齐 | 历史深链仅在切换前一次性映射到 V2；V2 忽略客户端 schoolId 并从上下文补齐 | 自增 ID 枚举无法跨校读取 |
| P2-32 | 解析单双周为结构化周规则 | 历史课表一次性回填默认全周并标记待确认 | 单双周周视图正确 |
| P2-33 | 真正支持 `.xls` 或移除文案承诺 | 错误码区分格式不支持 | xls/xlsx 各一组导入证据 |
| P2-34 | 验证码接口按 IP/账号/学校限流并设出站预算 | V2 调用统一返回 Retry-After 和稳定错误码 | 压测不形成无限代理 |
| P2-35 | admin JWT 使用标准 base64url 解码和 schema 校验 | 非 V2 token 统一失效并强制刷新/重新登录 | role 解析 100% 稳定 |
| P2-36 | 告警阈值持久化，评估移到服务端任务，发通知 | 内存配置只作为只读缓存 | 重启、多实例告警一致 |
| P2-37 | Dashboard 日期参数贯穿 API、Service、SQL 和导出 | V2 导出端点未传日期保持默认窗口 | 两个日期区间结果不同 |
| P2-38 | 页面回滚增加草稿确认；Jsoup 清理按字段策略；配置发布限平台管理员 | 历史 schema 版本仅一次性迁移映射，不进入 V2 运行时 | URL/纯文本不被破坏，权限测试通过 |
| P2-39 | 所有页面成对调用 stopPullDownRefresh，清理全局泄漏 | V2 页面统一 hook；旧页面仅作离线迁移对照 | 48 页逐页真机下拉证据 |
| P2-40 | 充值明细使用充值/支付记录而非积分流水 | 旧字段仅由一次性 ETL 映射并明确标注 | 充值和积分流水分别正确 |
| P2-41 | 登录回跳保存来源页，栈底使用首页兜底 | 旧 deep link 无法恢复时进入安全首页 | 过期重登不困登录页 |
| P2-42 | 统一主题源和 token，修复 AI 气泡及 `.theme-light` | 旧主题字段转一次性映射 | 明暗/强制主题真机截图 |
| P2-43 | 发布/下单前登录守卫和草稿持久化 | 401 后恢复草稿，不改变接口语义 | 填写内容不丢 |
| P2-44 | i18n 同步读取 store 解码后的 token，禁止直读编码 storage | 切换前一次性迁移旧明文/编码值，V2 只读规范格式 | 切换语言后重登/换设备仍保留 |
| P2-45 | 题库 schoolId 从认证上下文推导，提交重新校验题目归属 | V2 忽略客户端 schoolId 并以认证上下文校验 | 跨校题库读取/提交均拒绝 |
| P2-46 | 为广告 `linkUrl` 增加真实列、迁移、白名单和更新路径 | 旧广告无链接显示空值，不伪造成功 | 保存、刷新、跨实例读取仍可跳转 |
| P2-47 | RAG 统一 POST/SSE/鉴权/学校上下文并接入页面，或彻底下线死接口 | V2 端点直接接入页面并监控；不保留运行期 adapter | 实际页面调用成功或 API/菜单/文档全移除 |

+### 7.1 P2 逐项执行卡（工程师必须逐行完成）

P2 矩阵中的每一行都按以下固定流程执行，不允许只修改前端或只修改数据库：

1. 在仓库根目录执行该行“定位命令”，把命令输出保存到 `audit-evidence/P2-xx/file-inventory.txt`；输出中的文件才允许列入 PR。
2. 先为正常、越权、跨校、重复、并发、超时和客户端强制升级场景各写一个失败测试；前端任务同时写 Vitest/Playwright，后端任务同时写 JUnit/Testcontainers。
3. 按“事务事实 -> Outbox/Inbox -> API/Controller -> Redis/ES -> 前端”顺序实现；金额和状态不得由前端决定。
4. 运行该行验证命令及第 3 节全量门禁；把日志、SQL 校验、截图/录屏和 traceId 保存到同一任务目录。
5. 仅在 staging 打开对应 feature flag 并完成全量演练；生产切换失败时关闭 V2 写入口并按 V2 快照恢复，不得恢复旧读路径或删除历史数据。

| 编号 | 定位命令（根目录执行） | 必做实现顺序 | 必测场景与命令 | 边界/恢复 |
|---|---|---|---|---|
| P2-01 | `rg -l "autoConfirm|refund|ShedLock" server apps` | 合并为一个按订单状态 CAS 的 V2 worker；历史任务仅作一次性核验输入 | 同订单并发 100 次、任务崩溃重启；`cd server; mvn -q test` | staging 演练指标异常则不开启 V2 写入，按 V2 快照恢复；不保留旧开关 |
| P2-02 | `rg -l "settlement.*mode|结算模式|Settlement" server apps` | 加在途订单查询、二次确认、冻结窗口和版本化配置；切换前生成清单 | 在途/空单/并发切换、四方资金对账；集成测试 | 旧配置仅作迁移基线；差异时停止切换并恢复 V2 快照，不恢复旧模式 |
| P2-03 | `rg -l "force.*status|强制.*状态|Admin.*Order" server` | 把管理修改改为带 escrow、支付、在途守卫的命令；记录审批和审计 | 一物双卖、已退款再发货、越权管理员；管理端回归 | V2 未登记命令返回 `UNSUPPORTED_STATE_COMMAND`；保留审计，禁止静默 updateById |
| P2-04 | `rg -l "天阙|Tianque|callback" server docker` | 独立回调 URL、验签、Inbox、重试和账单对账；未配置时启动 fail-fast | 沙箱成功/伪造签名/重复回调/禁用配置；回调集成测试 | 未完成则删除入口和菜单；禁止把天阙回调指向微信端点 |
| P2-05 | `rg -l "receive|收货|deliveryNo|auto.*refund" server apps` | 收货前强制 SHIPPED；自动退款锁定 deliveryNo 快照并走状态机 | 发货/收货/退款并发、V2 DTO 缺字段；真实 MySQL 测试 | 生产只接受 V2 请求；异常关闭 V2 自动退款 worker并按补偿工单处理 |
| P2-06 | `rg -l "rider.*income|骑手.*收入|compensation" server` | V2 MQ 消费时重新验证资质；幂等标记与 ledger 入账同事务；失败留补偿记录 | 封禁骑手、重复消息、入账前崩溃；RabbitMQ/Testcontainers | 历史消息仅离线核验/ETL；V2 eventVersion 不回退旧消费者，补偿可重放但不可重复入账 |
| P2-07 | `rg -l "assign.*rider|指派|ACCEPTED" server apps` | 管理指派复用支付和资质门槛；拒绝生成无支付 ACCEPTED 单 | 未支付、无资质、跨校指派；Controller/Service 集成测试 | V2 UI 显示明确错误码；异常关闭指派入口并按 V2 快照恢复 |
| P2-08 | `rg -l "address|地址|isDefault" server apps` | 新增 PATCH DTO；只在字段存在时更新 isDefault；唯一默认地址约束 | 未传字段、并发设默认、跨用户修改；API 契约测试 | 旧 PUT 仅用于迁移核验；V2 生产只接受 PATCH |
| P2-09 | `rg -l "canCancel|PAID|ACCEPTED" server apps` | 后端返回 canCancel；取消命令检查支付和履约状态并创建退款 | PAID/ACCEPTED 取消、重复点击、退款失败；E2E 支付沙箱 | V2 客户端按 canCancel 展示；异常关闭入口并返回明确错误，不伪造成功 |
| P2-10 | `rg -l "悬赏|bounty|积分.*奖励" server apps` | 建立积分 ledger、领取唯一键、完成审批、结算 Outbox 和 schoolId | 100 并发领取、跨校领取、取消后奖励；MySQL 并发测试 | 未完成隐藏入口并返回下线码，历史流水只读 |
| P2-11 | `rg -l "任务单|task.*order|amount|price" server apps` | 服务端定价、支付订单和学校隔离；不能接受客户端金额 | 篡改金额、跨校读取、支付取消；接口和数据库测试 | 无法补齐则下线支付类型并返回 `FEATURE_DISABLED`；不提供旧详情入口 |
| P2-12 | `rg -l "AI.*review|审核|moderation|version" server` | 人工处置版本号 + CAS；AI 结果低优先级，不能复活下架内容 | 人工先审/AI 后到、重复审核、撤回后回调；事件集成测试 | 旧 AI 事件丢弃并记录，不回滚人工决定 |
| P2-13 | `rg -l "admire|like|upNum|点赞" server apps packages` | 合并 V2 命令、唯一键、计数事件和激励流水；历史点赞事实一次性 ETL 映射 | V2 命令重复调用、取消点赞、重复事件；API/ledger 测试 | 不部署旧接口；计数异常从 V2 事实表重算 |
| P2-14 | `rg -l "growth|成长值|score.*like" server` | 以事实事件唯一键记账；取消点赞产生反向事实，不直接改总分 | 循环点赞、重复消费、历史重复流水；积分对账 | 历史流水不删除；关闭激励只停止新事件 |
| P2-15 | `rg -l "sensitive|敏感词|keyword" server apps` | 字典接口加管理员权限；服务端 Unicode 归一化和版本化匹配 | 未授权 403、大小写/同形字/空白变体；安全测试 | 前端不再拉全量字典；错误版本回退上一词库 |
| P2-16 | `rg -l "media|图片|video|审核中" server apps` | 所有媒体统一审核状态；失败 fail-closed 或人工队列；公开读取加状态过滤 | 图片/评论图/视频成功、失败、重试、越权 URL；OSS+DB 集成测试 | V2 客户端显示审核中；审核系统故障关闭公开而不放行 |
| P2-17 | `rg -l "anonymous|匿名|vote|投票" server` | 服务端用真实 ownerId 判定投票资格；Public VO 永不返回 ownerId | 匿名创建/重复投票/跨接口关联；API、ES、缓存测试 | 对外继续匿名；发现泄露立即失效缓存并重建索引 |
| P2-18 | `rg -l "read_num|阅读|hot|推荐" server apps` | 持久化阅读事实或可靠批写；推荐公式使用真实权重并版本化 | 重复上报、离线补写、热度对账；批处理集成测试 | 旧 read_num 只作迁移字段；排序异常时关闭推荐或恢复 V2 快照，不切回旧排序 |
| P2-19 | `rg -l "suggest|热词|hot.*word|search" server apps` | 查询先计算 visibleRange/userId，再读 V2 缓存/ES；key 加学校和策略版本 | 私密标题枚举、认证开关切换、跨校查询；搜索契约测试 | 切换前清空历史缓存；搜索降级同样执行 policy |
| P2-20 | `rg -l "WebSocketPush|receiver|offline" server` | V2 接收者异常隔离；写离线队列；发送者事务不回滚 | 接收者断线、推送异常、重复消费；WS 集成测试 | V2 连接超过重试上限进死信并告警；不保留旧连接 |
| P2-21 | `rg -l "SessionRegistry|instanceId|Redis.*channel" server` | 共享注册表/消息总线记录 userId、实例和租约；断线清理 | 双实例在线收发、租约过期、实例宕机；两节点 E2E | 共享路由失败则关闭跨实例写入并告警，恢复 V2 快照后重试；不切回单实例旧 adapter |
| P2-22 | `rg -l "chat|remind|drain" server apps` | 分离 chat/remind 队列、表和 drain API；迁移混合 key | 端点互不串消息、断线恢复、重复 drain；消息契约测试 | 历史混合 key 只读迁移；新写入禁止混用 |
| P2-23 | `rg -l "Activity|活动|schoolId" server` | 创建/删除均从 TenantContext 推导；删除改逻辑删除并审计 | 客户端伪造 schoolId、跨校列表/删除；租户集成测试 | V2 忽略客户端 schoolId；异常关闭跨校入口 |
| P2-24 | `rg -l "sendMessage|收件人|blocked|拉黑" server` | 发送前查存在、状态、拉黑和学校策略；验证通过才落库 | 不存在/封禁/拉黑/跨校用户；API+事务测试 | V2 客户端收到统一错误码；已落库历史消息不物理删除 |
| P2-25 | `rg -l "minor|未成年人|age.*limit|年龄" server apps packages` | 删除新业务年龄分支、额度、时段、页面和监控；保留通用风控 | 全仓无新年龄分支、通用支付/审核回归；静态扫描+E2E | 历史配置仅 ETL 后失效；V2 客户端收到功能下线码 |
| P2-26 | `rg -l "注销|deactivate|withdraw|抽奖|成员" server apps` | 撤销 access/refresh、清理会话、编排成员和抽奖退款、保留审计 | 注销中断恢复、重复注销、退款失败；E2E+账务对账 | 网关立即拒绝旧 token；补偿任务可重放 |
| P2-27 | `rg -l "score.*商品|商品|redeem|兑换" server apps` | 查询、兑换、库存全带服务端 schoolId；公共商品显式标记 | 跨校商品读取/兑换、库存并发；MySQL 测试 | 旧全校商品迁移为公共商品；禁止删除历史兑换 |
| P2-28 | `rg -l "isActive|price.*version|库存|stock" server` | 锁内检查上下架、价格版本和库存；冲突返回明确错误码 | 下架/改价/兑换并发；100 并发集成测试 | V2 过期价格请求返回冲突，不按旧价成交 |
| P2-29 | `rg -l "reward|奖励|claim|领取" server` | 唯一领取键 + 原子锁；锁冲突只返回处理中/重复 | 100 并发、重复 MQ、锁过期；并发测试 | 历史领取记录只作 ETL/对账；不部署旧 API，绝不在锁冲突时提示成功 |
| P2-30 | `rg -l "rating|评分|评价对象" server` | 创建需权限、类型校验、查重和事务；建立对象归并表 | 垃圾对象、重复对象、跨校对象；API+DB 测试 | 历史对象仅一次性映射到归并表；拒绝无法归属的对象 |
| P2-31 | `rg -l "rating.*list|评分列表|search.*school" server` | 列表从 TenantContext 补学校条件；历史深链在切换前映射，V2 不信任 URL schoolId | 自增 ID 枚举、跨校搜索、导出；安全测试 | 未登记深链返回安全首页/版本错误；发现越权立即关闭导出 |
| P2-32 | `rg -l "单双周|week.*type|schedule|课表" server apps` | 解析为结构化周规则、起止周和节次；查询按周计算 | 单周/双周/全周、跨学期导入；导入集成测试 | 历史课表一次性回填全周并标记待确认 |
| P2-33 | `rg -l "\.xls|xlsx|导入" server apps` | 明确支持 xls/xlsx；解析失败返回格式错误码并清理临时文件 | 两格式各一组、恶意文件、超大文件；上传安全测试 | 不支持的格式移除文案和入口，不伪造成功 |
| P2-34 | `rg -l "验证码|captcha|Retry-After" server apps` | IP/账号/学校三维限流；设置出站预算和 Retry-After | 压测、代理轮换、重复验证码；限流集成测试 | 超预算 fail-closed；保留审计和封禁记录 |
| P2-35 | `rg -l "base64|admin.*JWT|role" apps/admin server` | 标准 base64url 解码和 schema 校验；失败强制刷新并清理状态 | 变体 token、缺 role、过期 token；前端/后端契约测试 | 不接受旧 token；统一升级/重新登录，失败不静默放行 |
| P2-36 | `rg -l "alert|告警|threshold|阈值" server apps` | 阈值持久化；服务端任务评估；通知幂等和审计 | 重启、多实例、重复告警、阈值修改审计；集成测试 | 内存值只作只读缓存；任务故障告警 SRE |
| P2-37 | `rg -l "Dashboard|dashboard|date|日期" server apps/admin` | 日期参数贯穿 Controller、Service、SQL、导出；统一时区和边界 | 两日期区间、空参数、跨日时区；API+SQL 测试 | 未传日期使用 V2 默认窗口；历史导出仅作 ETL 校验 |
| P2-38 | `rg -l "rollback|回滚|Jsoup|schema.*version" server apps/admin` | V2 恢复先确认草稿；按字段清理 HTML；发布限平台管理员 | URL/纯文本/脚本、历史 schema、越权发布；E2E | 历史 schema 仅一次性迁移映射；失败恢复 V2 快照且不覆盖当前草稿 |
| P2-39 | `rg -l "stopPullDownRefresh|onPullDownRefresh" apps/mini-program` | 每个页面 finally 成对停止刷新；清理全局监听/定时器 | 48 页真机下拉、异常请求、返回后台；真机录屏 | V2 hook 一次性收敛；局部失败不得卡死全局刷新 |
| P2-40 | `rg -l "充值|积分流水|recharge|payment record" apps server` | 充值页读取充值/支付事实；积分页读取积分 ledger；VO 字段明确命名 | 充值、积分、退款三类流水对照；API+截图 | 旧字段仅由一次性 ETL 映射；发现串账立即关闭明细入口 |
| P2-41 | `rg -l "redirect|deep link|登录回跳|来源页" apps/mini-program apps/admin` | 保存签名来源页；过期/非法来源回首页；登录成功一次性消费 | 过期 token、恶意 URL、栈底返回、换设备；E2E | 来源校验失败固定首页，不进入死循环 |
| P2-42 | `rg -l "theme-light|主题|AI.*bubble|token" apps packages` | 单一主题源、语义 token 和明暗/强制模式；AI 气泡复用 token | 明暗切换、系统跟随、强制主题、AI 页面截图；真机测试 | 旧主题字段一次性映射；异常回退默认主题 |
| P2-43 | `rg -l "草稿|401|登录守卫|publish|下单" apps/mini-program apps/admin` | 发布/下单前守卫；401 刷新失败保存草稿和来源；恢复后幂等提交 | 填写中失效、重登恢复、重复提交、弱网；E2E | 接口语义不变；刷新失败只回登录，不清空草稿 |
| P2-44 | `rg -l "i18n|storage|token|语言" apps packages` | 从 store 读取解码 token；一次性迁移历史明文/编码值后只接受 V2 格式 | 切语言、重登、换设备、损坏 token；前端测试 | 迁移失败清理坏值并重新登录，不读取原始编码 |
| P2-45 | `rg -l "题库|question.*bank|schoolId" server apps` | 读取从认证上下文推导学校；提交再次校验题目归属 | 伪造 schoolId、跨校题目提交、题目删除并发；安全测试 | V2 忽略客户端 schoolId；越权返回统一错误码 |
| P2-46 | `rg -l "linkUrl|广告|advert" server apps/admin` | 增加真实列、迁移、HTTPS/域名白名单和更新路径；缓存带版本 | 保存、刷新、跨实例跳转、恶意协议；API+真机测试 | 旧广告无链接显示空值；迁移失败不伪造跳转 |
| P2-47 | `rg -l "RAG|SSE|rag|AI.*context" server apps packages` | 统一 V2 POST/SSE、鉴权、TenantContext、限流和页面调用；未完成则彻底下线 | 首 token 超时、断流恢复、跨校、扣费/退款；E2E+账务测试 | 不保留运行期 adapter；失败关闭菜单/API，按 V2 快照和补偿恢复 |

## 8. P3 批处理与长期质量

P3 不得被理解为“可以不修”，而是按用户影响和数据风险分批完成。每个批次仍需测试和 PM 验收。

### 8.1 二手、跑腿和内容体验批

- 二手：补齐 `userId` 判空、推荐按用户与可解释信任指标排序、议价买家锁价、响应时长、物流轨迹、评价晒图/追评和纠纷后评价。
- 跑腿：修正状态文案、提现统计全量化、接单学校隔离、限额回滚下限、单笔/日上限、ACCEPTED 超时、钱包统一或明确转账边界、撤回时间窗和 XSS 规则。
- 内容：评论总数事实源、删主评论级联/软删、子评论分页、表情回应持久化、版主评论处置、热帖权重、多选投票上限和结果隐私。

### 8.2 课程、AI、国际化和运营批

- 课程：学号日志脱敏、单双周结构化、课程资料/教师实体、教务出站预算、错误码和 `console.warn` 清理。
- AI：SSE 空闲超时、分页上限、统一 POST body、AIGC 标识、输出审核、失败退费、RAG 学校隔离和供应商抽象层。
- 国际化：建立硬编码扫描清单，dynamic renderer、seven-day 和 pay-config 全部使用 key；i18n 门禁进入 CI。
- 运营：广告投放归因、成本/预算、反馈 SLA、客服会话、通知授权和可靠重试。

### 8.3 小程序质量批

- 全局错误处理接入 `Taro.onError`、`onUnhandledRejection`、`onPageNotFound` 和 Vue error handler，并关联 traceId。
- 真机修复键盘、安全区、虚拟列表、分享覆盖、tabBar 暗色图标、骨架屏、栈底返回、已读请求风暴。
- 离线队列要么接入真实重试和幂等，要么删除“自动重试”承诺；死 composable 和调试日志清理。

## 9. 数据库、迁移与数据修复执行规程

### 9.1 迁移前

1. DBA 在 staging 克隆生产 schema 和脱敏数据。
2. 执行重复数据、空值、长度、字符集、时区、索引和外键检查。
3. 评估锁时间和在线 DDL 能力；高风险 DDL 拆成 expand/contract 两次发布。
4. 为每个迁移准备正向脚本、回滚说明、校验 SQL、备份点和负责人。

### 9.2 迁移中

```powershell
node scripts/check-migration-consistency.mjs
cd server
mvn -q -DskipTests compile
mvn -q test -Dgroups=integration
```

先在 staging 执行 V2 迁移，再执行应用读写和 V2 快照恢复演练。禁止手工改 `flyway_schema_history`；checksum 不一致按 `flyway:repair` 规程处理并记录原因。

### 9.3 迁移后

- 比较迁移前后表行数、唯一性、关键金额汇总和状态分布。
- 随机抽样支付、退款、钱包、匿名帖、隐私设置、广告和题库记录。
- 观察锁等待、慢查询、错误率、MQ backlog 和补偿数量至少一个完整业务周期。

## 10. 测试与证据矩阵

### 10.1 测试层级

| 层级 | 必须覆盖 | 通过标准 |
|---|---|---|
| 单元测试 | 状态机、Policy、权限、幂等、错误码、金额 | 变更模块 100% 分支关键路径；无未处理异常 |
| 集成测试 | MySQL、Redis、RabbitMQ、Flyway、事务 | Testcontainers 可重复运行；失败可定位 |
| 契约测试 | OpenAPI、shared-types、MQ、WS、分页、错误码 | 前后端和消费者版本矩阵全部通过 |
| E2E | 登录→发帖→互动→支付→订单→退款→通知 | 至少一条真实全栈链路，不允许全 mock |
| 并发测试 | 退款/发货、结算、奖励、库存、互赞、核销 | 100/500/1000 并发按风险设阈值，无重复资金事实 |
| 安全测试 | 越权、跨校、匿名、JWT、PII、限流、SSRF、XSS | 高危问题为 0；中危有明确例外和期限 |
| 学生认证访问 | 开关、认证状态、历史内容、搜索、缓存、分享、评论、通知、WS、AI | 未认证用户无法取得认证内容正文；撤销后 60 秒内全链路生效 |
| 真机测试 | iOS/Android、弱网、分享、支付、键盘、主题 | P0/P1 页面通过录屏/截图和日志证据 |
| 灾备演练 | 备份、恢复、Redis/Rabbit/MySQL 故障 | RTO/RPO 达标，恢复后账务可对账 |

### 10.2 必跑命令

```powershell
# 根目录
node scripts/check-api-route-sync.mjs
node scripts/check-api-types.mjs
node scripts/check-migration-consistency.mjs
node scripts/check-pii-masking.mjs
./scripts/security-gate.sh
npm.cmd run check:lint:strict
npm.cmd run type-check
npm.cmd run test

# 后端
cd server
mvn test
mvn test -Dgroups=integration
mvn spotbugs:check -Pci

# 发布前
cd ..
npm.cmd run check:generated
git diff --check
```

任何命令失败都必须记录真实输出和影响范围；不能以“本地环境问题”替代分析。

## 11. PM 行业领先对标与验收方法

### 11.1 对标对象

| 领域 | 主要对标 | 不得只看界面，必须比较 |
|---|---|---|
| 社区 | 小红书、即刻、贴吧 | 推荐、审核、匿名、举报 SLA、搜索和内容安全 |
| 二手 | 闲鱼 | 担保、物流、纠纷、信用、退款、反诈和资金合规 |
| 跑腿 | 美团跑腿、顺丰同城 | 计价、骑手准入、轨迹、证据、保险、赔付和结算 |
| 私信/通知 | 微信 | 实时性、离线、已读、撤回、跨端、反骚扰和送达率 |
| 活动/组局 | Meetup、Keep 活动 | 报名、候补、核销、退款、成员管理和通知 |
| 课程 | 超级课程表、WakeUp | 历史课表一次性导入、单双周、提醒、资料、学期和教师数据 |
| AI | 豆包、通义、ChatGPT | 流式稳定性、上下文、审核、引用、成本和失败退费 |
| 管理后台 | Ant Design Pro、阿里云、Shopify | RBAC、租户、审计、批量操作、导出和灾备 |

### 11.2 PM 验收步骤

1. 每个验收单元准备“新用户、老用户、校级管理员、平台管理员、恶意调用者”五类脚本。
2. 竞品执行同一脚本，记录完成时间、点击数、错误恢复、可见性、通知到达和资金结果；不得只凭截图打分。
3. 每个关键路径至少 10 名真实用户试用，记录成功率、完成时长、误操作率、SUS 和主观信任评分。
4. 形成差距表：`能力 → 竞品证据 → 当前实现 → 风险 → 改造任务 → 验收指标`。
5. PM 只有在正常、异常、并发、弱网、跨校、审计和退款脚本均通过后，才能把“达标偏下”提升为“良好”；“行业领先”还需要真实运营指标达到目标并经过连续两个发布周期观察。

### 11.3 行业领先最低门槛

- 资金：无双重放款/退款；所有资金事实可对账、可追溯、可补偿；支付合规路径经过法务确认。
- 隐私：匿名、主页隐私、私密内容、PII、数据导出/删除权利全链路有效。
- 多租户：任何资源 ID、列表、统计、导出、MQ 和缓存都不能跨校越权。
- 实时：在线消息可靠到达，离线可恢复，跨实例可用，送达率和延迟有指标。
- 可靠性：关键依赖不再是无告警单点；备份可恢复并完成演练；SLO 有公开报表。
- 体验：关键流程无假成功、无丢表单、无不可解释错误；无障碍和弱网通过验收。
- 工程：真实全栈 E2E、契约测试、并发测试和安全门禁进入 CI；仅外部协议适配和一次性 ETL 工具允许存在，并且必须有 owner、删除日期和测试证据。

## 12. SRE、合规与生产发布

### 12.1 必须先解决的生产门槛

1. 二手平台代持、平台余额和商家转账的二清风险由法务/支付机构确认；未确认前不得扩大担保交易。
2. 实名、学生认证、手机号、骑手身份证 PII 加密、隐私同意版本和数据导出/删除完成评审；年龄分层不是本项目功能范围。
3. MySQL、Redis、RabbitMQ 建立高可用或明确的 RTO/RPO；Alertmanager、RabbitMQ exporter 和关键业务告警接入通知渠道。
4. `docker/backup.sh` 和 K8s CronJob 至少完成一次恢复演练；生产备份不得与主库同域单副本。
5. 容器镜像使用不可变 digest，禁止 `latest` 和示例仓库地址；CI 构建产物必须直接部署，禁止服务器 `git pull + docker compose build`。

### 12.2 发布前门禁

- Wave 1 P0 全部关闭或有经过技术负责人、PM、法务和 SRE 的书面例外；P0-4 不得带病上线。
- 所有新增迁移在 staging 和生产演练环境成功；V59 唯一键和历史重复数据清查有签字。
- API、MQ、WS、数据库契约/映射矩阵通过；前后端不得存在未登记的旧字段或错误方法。
- 真机、支付沙箱、跨校越权、弱网和恢复演练全部有证据。
- 选择 Compose 蓝绿或 K8s 单一路径，严格遵循 `docs/operations/RELEASE-AND-ROLLBACK.md`；RabbitMQ 参数变化必须在维护窗口删除并重建队列。

### 12.3 一次性切换与 V2 恢复（历史灰度方案作废）

1. staging 全链路通过后，生产进入维护窗口停写并一次性切换到 V2；不执行 10%/25%/50%/100% canary。
2. 观察 HTTP 5xx、支付回调失败、退款 backlog、重复幂等冲突、MQ backlog、WS 到达率、P95 延迟、Redis 错误和跨校 403。
3. 触发阈值或资金事实异常立即关闭 V2 写入口，恢复上一个已验证的 V2 快照并执行补偿；禁止切回旧应用。
4. V2 恢复后保留日志、trace、数据库快照和事件清单，24 小时内完成复盘和补偿计划。

## 13. 交付物与签字模板

每个任务必须提交以下材料：

- PR 链接、问题编号、变更文件、迁移编号、API/事件版本。
- 设计说明和兼容性决策：为什么需要 adapter、何时删除、如何监控。
- 测试报告：命令、版本、数据集、并发参数、通过/失败、日志路径。
- PM 验收记录：脚本、竞品对照、截图/录屏、用户反馈和未解决项。
- 发布和回滚步骤、负责人、窗口、告警阈值和数据修复方案。

**关闭签字：**

```text
问题编号：
变更版本/提交：
PM：已验证用户价值、异常路径和竞品差距
技术负责人：已验证架构、状态机、兼容性和代码质量
QA：已验证单元、集成、契约、E2E、并发和回归
DBA：已验证迁移、数据清查、备份和回滚
安全/合规：已验证权限、PII、支付和隐私
SRE：已验证监控、告警、staging 全量演练、V2 恢复和容量
发布负责人：已完成 Go/No-Go 决策
结论：已关闭 / 有期限例外 / 不得发布
```

## 14. 最终发布结论规则

- 任一 P0 资金或实时链路未关闭：`NO-GO`。
- 主页隐私、匿名内容、学生认证访问控制、跨校管理、支付二清或实名合规未关闭：`NO-GO`，不能用“仅校内测试”规避。
- 只有 P3 或明确接受风险项未关闭，且不影响资金、隐私、租户和核心体验时，才可以带期限发布。
- “行业领先”不是代码量、实体数量或单元测试覆盖率的同义词。必须同时具备可验证的用户价值、稳定的跨端契约、可恢复的资金事实、可观测的生产质量和连续运营指标。

本计划的执行顺序必须保持：先锁定事实和数据安全，再修复资金与实时链路，再收紧隐私/租户/审计和学生认证访问控制，之后处理半成品和体验，最后用真实竞品实测、真机、支付沙箱和灾备演练完成行业领先验收。

## 15. 本版本产品决策变更记录

- 删除独立的未成年人模式、年龄分层、未成年人支付额度和时段限制作为产品建设目标；对应历史代码按 P2-25 产品弃用任务处理。
- 学生认证改为按学校可开关、用户自愿申请、管理员审核的身份能力；历史认证记录仅一次性 ETL 导入/离线核验，不保留运行期兼容层，业务文案统一为“学生认证”。
- 新增认证用户内容访问控制：认证开关开启后，非认证用户不能读取认证用户发表的帖子、评论、回复、转发附言、商品/活动附言和实时消息正文；所有 API、缓存、搜索、分享、通知、WebSocket 和 AI 出口必须一致执行。


## 附录 D：P0 契约与安全加固

> **V2-only 适用声明：** 本附录是历史审计问题的验收清单，不是独立的旧系统实施入口。所有任务必须按附录 B 的 V2 模块、jOOQ、V2 OpenAPI、V2 schema 和 V2 前端目录重新实现；这里出现的旧路径只用于定位缺陷和生成回归场景，禁止直接把旧目录编译、部署或接入生产流量。

### 原计划：P0 Contract and Security Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans or superpowers:subagent-driven-development to implement this plan task-by-task.

**Goal:** 清零当前阻断发布的编译、API 契约、跨校越权、PII、2FA、RAG 和用户态缓存问题。

**Architecture:** 以认证上下文为唯一 schoolId 来源；以 OpenAPI/共享类型为唯一契约；以最小 VO 和白名单 DTO 取代实体直出。先建立失败测试和静态门禁，再逐域修复。

**Tech Stack:** Java 21/Spring Boot 3.5/jOOQ；Vue3/Taro/TypeScript；JUnit 5/Vitest/Playwright；Flyway。

## Global Constraints

- 只在 `C:\Users\Admin\Desktop\feige-campus` 内工作。
- 不删除或覆盖其他协作变更。
- 生产基线固定 Java 21、Node 22 LTS、pnpm 10、MySQL 8.4、Redis 7.4。
- 不新增旧字段或旧端点兼容分支。

### Task 1: 建立可重复的 P0 门禁基线

**Files:**
- Create: `scripts/p0-gate.mjs`
- Modify: `package.json`
- Modify: `server/pom.xml`
- Test: `scripts/p0-gate.spec.mjs`

**Steps:**

- [ ] 写失败测试：断言脚本在 route sync 非 0、mini bug 非 0 或 Maven 编译失败时退出码非 0，并打印每个门禁名称。
- [ ] 运行 `node --test scripts/p0-gate.spec.mjs`，确认新脚本尚不存在而失败。
- [ ] 实现脚本：依次运行 route sync、API types、mini bug、`mvn -pl feige-web -am -DskipTests compile`，收集退出码并在任一失败时退出 1。
- [ ] 在根 `package.json` 增加 `p0:gate` 命令；不得把失败结果吞掉。
- [ ] 运行 `node --test scripts/p0-gate.spec.mjs` 与 `pnpm p0:gate`，记录当前红灯基线。

### Task 2: 修复后端编译错误

**Files:**
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/AnalyticsController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/ExchangeController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/admin/AdminBadgeController.java`
- Test: corresponding controller tests under `server/feige-web/src/test/java`

**Steps:**

- [ ] 为 Map 类型转换、ExchangeItem 字段、Badge icon 行为分别写失败单测。
- [ ] 运行对应 Maven 测试确认失败。
- [ ] 使用显式 DTO/VO 映射和实体实际字段修复，不使用 raw cast。
- [ ] 运行 `mvn -pl feige-web -am -DskipTests compile`，预期 exit 0。

### Task 3: 统一认证租户上下文

**Files:**
- Create: `server/feige-common/src/main/java/com/feige/common/security/TenantContext.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/security/JwtAuthenticationFilter.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/ActivityController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/ClockInController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/ExamineQuestionController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/CommonApiController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/PartyController.java`
- Test: cross-school authorization tests for each controller

**Steps:**

- [ ] 写双学校测试：JWT school=1 请求 school=2 的列表、详情、创建、报名、配置和搜索必须返回 403；无 school claim 返回 401/403。
- [ ] 运行测试确认当前至少一条越权用例失败。
- [ ] 实现 TenantContext，并在请求 finally 清理；Controller 删除客户端 schoolId 作为权限依据。
- [ ] 对 SUPER_ADMIN 增加显式跨租户权限检查和审计事件。
- [ ] 运行全部跨校测试并检查 route sync 无新增端点。

### Task 4: 收紧 RAG、PageBuilder 和 2FA 权限

**Files:**
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/RagController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/PageBuilderController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/AuthController.java`
- Create/Modify: corresponding security tests

**Steps:**

- [ ] 写测试：普通用户读取 dataset、草稿模板、执行 cleanup、setup2FA 必须被拒绝；管理员只能操作本校。
- [ ] 运行测试确认失败。
- [ ] 增加资源级 `@PreAuthorize`/服务层校验、pending token、备份码哈希与 TTL；cleanup 按租户过滤并软删除。
- [ ] 运行 `mvn -pl feige-web -am test` 的安全测试集。

### Task 5: PII VO 与支付回调校验

**Files:**
- Create: `server/feige-web/src/main/java/com/feige/web/vo/RiderPublicVO.java`
- Modify: `ErrandRiderController.java`
- Modify: `PaymentServiceImpl.java`
- Modify: payment callback DTO/parser and tests

**Steps:**

- [ ] 写测试：普通用户永远看不到 idCard/studentId/qualificationImg/balance；伪造金额/币种/AppID/商户号回调不得履约。
- [ ] 运行测试确认当前失败。
- [ ] 用最小 VO 映射；支付回调比较分、币种、商户、AppID、SUCCESS 状态后再 CAS 履约。
- [ ] 运行支付和 PII 测试，检查日志不包含密钥和证件。

### Task 6: 修复小程序缓存与认证存储门禁

**Files:**
- Modify: `apps/mini-program/src/services/api/core.ts`
- Modify: `apps/mini-program/src/composables/useNetworkStatus.ts`
- Modify: `apps/mini-program/src/composables/useShareCenter.ts`
- Modify: `apps/mini-program/src/composables/useThemeTokens.ts`
- Modify: `apps/mini-program/src/package_rating/pages/share-poster/index.vue`
- Modify: `apps/mini-program/src/services/api/auth-di.ts`
- Modify: `apps/mini-program/src/stores/auth.ts`
- Test: corresponding Vitest specs

**Steps:**

- [ ] 写双账号缓存测试：用户 A 读取余额/未读/点赞后，用户 B 不得命中 A 的响应；写注销测试验证缓存清空。
- [ ] 运行 Vitest 确认失败。
- [ ] 鉴权 GET 默认不缓存，或把稳定 userId 纳入 key；所有 token 读取改为 auth store；`substr` 改 `slice`；FormData 使用 `typeof FormData !== 'undefined'` 防护。
- [ ] 运行 `node scripts/check-mini-program-bugs.mjs`，预期错误为 0。

### Task 7: 修复 P0 前端动态组件和媒体上传断链

**Files:**
- Modify: `apps/mini-program/src/package_cross/pages/publish/index.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/RewardListBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/ScheduleTableBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/RiderRankingBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/SevenDayEntryBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/RatingCardBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/ActivitySignupListBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/SecondhandListBlock.vue`
- Test: renderer contract/E2E specs

**Steps:**

- [ ] 为每个 block 写 API 200、403、404、空态和点击路由测试；媒体上传写 image/video endpoint 测试。
- [ ] 运行测试确认当前断链失败。
- [ ] 对不存在的后端能力删除入口或新增真实只读 endpoint；统一 `id/objectId/activityId`；按 mediaType 调用 V2 `/v2/upload/image|video`；错误态必须可见并埋点，禁止新增 `/v1` 上传入口。
- [ ] 运行 route sync、renderer tests 和小程序 type-check。

### Task 8: 删除/替换管理端假 CRUD

**Files:**
- Modify: `apps/admin/src/views/settings/announcements.vue`
- Modify: `apps/admin/src/views/settings/schools.vue`
- Modify: `apps/admin/src/views/users/roles.vue`
- Modify: `apps/admin/src/views/business/course.vue`
- Modify: `apps/admin/src/views/business/clock-in.vue`
- Modify: `apps/admin/src/views/business/signup.vue`
- Modify: `apps/admin/src/views/business/seven-day.vue`
- Test: corresponding view specs

**Steps:**

- [ ] 为每个页面写真实 API 调用断言和字段映射测试。
- [ ] 运行测试确认至少公告/角色/活动创建失败。
- [ ] 切换到 admin 专用 API；删除 disabled 假按钮或实现完整 CRUD；七日页面无真实接口时下线菜单而不是展示假统计。
- [ ] 运行 admin lint/type-check/Vitest。

## 完成门禁

- [ ] `pnpm p0:gate` exit 0。
- [ ] `mvn -pl feige-web -am test` exit 0。
- [ ] admin/mini lint、type-check、Vitest、关键 Playwright/E2E exit 0。
- [ ] route sync、API types、mini bug、PII/cross-school security scans 全为 0。


## 附录 E：全覆盖收口

> **V2-only 适用声明：** 本附录只规定测试覆盖和证据要求。覆盖率任务必须针对 V2 源码和 V2 契约执行；不得为了复用旧测试而恢复 V1 API、旧数据库连接或旧运行时依赖。

### 原计划：Full Coverage Closure Implementation Plan

> **For agentic workers:** Execute the tasks inline with test-first verification.

**Goal:** Raise real line and branch coverage across backend and frontend modules to the requested threshold while fixing defects exposed by tests.

**Architecture:** Use existing Vitest and Maven/JUnit suites. Add behavior-level tests beside the owning module, run focused red-green cycles for defects, then regenerate clean aggregate reports before any claim.

**Tech Stack:** Java 21, Spring Boot, JUnit 5, Maven JaCoCo, Vue 3, TypeScript, Vitest, V8 coverage.

## Global Constraints

- Do not modify coverage exclusions or thresholds to inflate results.
- Do not add tests that only assert mocks, call methods without assertions, or use placeholder data.
- Preserve unrelated user changes in the dirty worktree.
- Every production bug fix requires a regression test that demonstrates the behavior.

### Task 1: Stabilize Admin Coverage

**Files:** Existing admin specs and uncovered page-builder sources identified by the latest V8 report.

- [ ] Add assertions for observable behavior on uncovered branches.
- [ ] Run the focused spec and then the full admin coverage command.
- [ ] Keep iterating until the command exits successfully without changing thresholds.

### Task 2: Refresh Backend Baseline

**Files:** Existing backend tests and JaCoCo reports.

- [ ] Run `mvn clean test` with the local offline settings.
- [ ] Parse all module `jacoco.csv` files and rank uncovered production lines.
- [ ] Add focused tests for the highest-risk uncovered behavior, fixing only defects proven by failing tests.

### Task 3: Full Verification

- [ ] Run all frontend coverage suites and quality gates.
- [ ] Run clean backend tests and aggregate coverage parsing.
- [ ] Run anti-pattern audits and type checks.
- [ ] Report exact fresh metrics and any residual gap honestly.


## 附录 F：本地整改收口

> **V2-only 适用声明：** 本附录是本地可验证缺陷的验收清单。所有修复都落入 V2 application/domain/adapter 和 V2 前端，不保留旧公共响应、旧端点或运行期兼容分支。

### 原计划：Local Remediation Closure Plan

> **For agentic workers:** Execute task-by-task with test-first verification. External provider and device checks remain environment-gated.

**Goal:** Close the highest-risk PM findings that can be verified locally without Docker, provider credentials, or a real device.

**Architecture:** Enforce tenant and input invariants at the V2 web/application boundary, make payment session ownership atomic, and serialize analytics through the V2 Jackson infrastructure. Publish only the V2 response envelope; do not preserve a V1 public response contract.

**Tech Stack:** Java 21, Spring Boot 3.5, jOOQ, JUnit 5/Mockito, Vue 3, TypeScript, Vitest.

## Global Constraints

- Work only under `C:\Users\Admin\Desktop\feige-campus`.
- Keep Java 21, Node 22+, pnpm 10+, and existing project conventions.
- Do not weaken authorization to satisfy tests.
- Every production behavior change requires a regression test written and observed failing first.
- Do not claim provider, database, or device integration without live evidence.

### Task 1: Payment session atomicity

**Files:** `PaymentServiceImpl.java`, payment service tests, and the relevant secondhand mapper/schema if required.

- Add a failing concurrency/idempotency test showing two pending payments for the same buyer/item cannot replace each other.
- Implement compare-and-set ownership of an empty `orderPayNumber`; reuse the existing pending `PayRecord` for the same buyer/item.
- Cover both WeChat and TianQue entry paths and preserve rollback on provider failure.

### Task 2: Lottery tenant enforcement

**Files:** `LotteryServiceImpl.java`, `LotteryController.java`, lottery service/controller tests.

- Add failing tests for cross-school participation, detail, prize, and participation-status reads.
- Derive school scope from authenticated context at the controller boundary and enforce it again in service methods.
- Keep explicit administrator cross-school access auditable and fail closed for missing school context.

### Task 3: Activity signup input contract

**Files:** `ActivityController.java`, `ActivitySignupListBlock.vue`, corresponding tests.

- Add failing tests for blank/invalid phone values and dynamic-block submissions.
- Validate phone format and length server-side; make the block navigate to the form instead of submitting an empty phone.
- Keep the existing activity state and school checks intact.

### Task 4: Follow/follower page envelope

**Files:** `UserController.java`, mini-program user API/page, controller/API tests.

- Add a failing contract test asserting `list`, `page`, `pageSize`, and `hasMore` are present.
- Return the shared page envelope while retaining `records` for old callers.
- Remove frontend assumptions that can silently render an empty list.

### Task 5: Analytics event serialization

**Files:** `AnalyticsController.java`, controller tests.

- Add a failing test proving stored events are valid JSON with server-owned actor and timestamp fields.
- Use Jackson serialization, validate event name/shape, and preserve bounded batch/TTL behavior.
- Keep ingestion best-effort but expose malformed input as a 400 response instead of silently accepting it.

### Task 6: Verification

- Run focused Java and Vitest tests for each task.
- Run `git diff --check` and the migration consistency gate.
- Run available workspace lint/type/test commands after all changes.
- Record Docker/provider/device blockers without treating static tests as integration evidence.


## 附录 G：页面构建器发布收口

> **V2-only 适用声明：** 页面构建器任务必须实现为 V2 schema、V2 revision、V2 outbox 和 V2 管理端能力；历史迁移文件和旧页面路径只作为一次性 ETL/回归输入，不得成为 V2 运行时依赖。

### 原计划：Page Builder Release Closure Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn the page builder from a single mutable schema row into a validated, versioned, auditable and recoverable release pipeline shared by the Admin editor and Mini Program renderer.

**Architecture:** Keep `bbs_page_template` as the tenant-scoped page aggregate and current draft index. Add immutable revision rows and an outbox-backed release worker; all writes use optimistic locking and all reads select a school-specific published revision before the global fallback. The shared TypeScript schema package owns runtime validation and normalization while each platform keeps its renderer.

**Tech Stack:** Java 21, Spring Boot 3.5, jOOQ, MySQL/Flyway, Redis, RabbitMQ-compatible outbox worker, Vue 3, TypeScript, Taro 4, Vitest, JUnit 5, Playwright.

## Global Constraints

- Work only inside `C:\Users\Admin\Desktop\feige-campus`.
- Preserve unrelated user changes and do not use destructive git reset/checkout commands.
- Node.js must remain `>=22.0.0`; pnpm must remain `>=10.0.0`.
- New page schemas must reject unknown block types, invalid action URLs, malformed JSON, excessive depth/count/size, and unsafe media protocols.
- Every write endpoint must enforce school scope, admin authorization, optimistic locking, and idempotency where a client mutation id is provided.

### Task 1: Shared Schema Runtime Contract

**Files:**
- Modify: `packages/page-renderer-schema/src/types.ts`
- Modify: `packages/page-renderer-schema/src/index.ts`
- Create: `packages/page-renderer-schema/src/validation.ts`
- Test: `packages/page-renderer-schema/src/validation.spec.ts`

**Interfaces:**
- Produces `CURRENT_SCHEMA_VERSION`, `parsePageSchema(input: unknown): SchemaParseResult`, `normalizeImportedSchema(input: unknown): unknown`, and `validateActionUrl(url: string): boolean` for V2 Admin and Mini Program. `normalizeImportedSchema` is used only by the one-time ETL/import command; runtime pages accept canonical V2 schemas only.

- [ ] Write tests for canonical schemas, imported historical block arrays (ETL-only), unknown blocks, malformed JSON, unsafe URLs, depth/size limits, and hidden block normalization.
- [ ] Run the focused Vitest test and confirm the new tests fail before implementation.
- [ ] Implement unknown-safe parsing and normalization without `any`; keep block props typed as `unknown` at the boundary.
- [ ] Export the runtime contract and update both consumers to parse before rendering or saving.
- [ ] Run `pnpm --filter @feige/page-renderer-schema test` and `pnpm --filter @feige/page-renderer-schema type-check`.

### Task 2: Database Revision and Outbox Model

**Files:**
- Create: `server/feige-web/src/main/resources/db/migration/V29__page_template_revisions.sql`
- Create: `server/feige-web/src/main/resources/db/migration/rollback/U29__rollback_page_template_revisions.sql`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/entity/PageTemplateRevision.java`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/entity/PageTemplateReleaseOutbox.java`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/mapper/PageTemplateRevisionMapper.java`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/mapper/PageTemplateReleaseOutboxMapper.java`
- Modify: `server/feige-service/src/main/java/com/feige/service/domain/operation/entity/PageTemplate.java`

**Interfaces:**
- Revision fields: `id`, `templateId`, `revisionNo`, `schema`, `schemaHash`, `source`, `createdBy`, `createdAt`.
- Outbox fields: `id`, `releaseId`, `templateId`, `revisionId`, `schoolId`, `state`, `attempts`, `nextAttemptAt`, `lastError`, `createdAt`, `processedAt`.

- [ ] Add migration tests that assert V29 is ordered after V28, is idempotent, and backfills one revision per existing template.
- [ ] Implement tables, indexes, foreign-key-safe references, pointer columns, and a unique `(template_id, revision_no)` constraint.
- [ ] Implement MyBatis entities and mappers with the existing logical-delete and timestamp conventions.
- [ ] Run migration consistency checks and Maven compilation.

### Task 3: Versioned Page Template Service

**Files:**
- Modify: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/PageTemplateService.java`
- Modify: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/PageTemplateServiceImpl.java`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/PageTemplateReleaseOutboxService.java`
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/PageTemplateReleaseOutboxServiceImpl.java`
- Test: `server/feige-service/src/test/java/com/feige/service/PageTemplateServiceVersioningTest.java`

**Interfaces:**
- `saveDraft(PageTemplateDraftCommand command): PageTemplateDraftResult`
- `publish(PageTemplatePublishCommand command): PageTemplateReleaseResult`
- `listVersions(long templateId, int page, int pageSize, int schoolId): PageResult<PageTemplateRevision>`
- `rollback(PageTemplateRollbackCommand command): PageTemplateDraftResult`
- `getPublishedByKey(String pageKey, Integer schoolId): PageTemplatePublishedResult`

- [ ] Add failing tests for stale version conflicts, school-specific precedence, revision immutability, idempotent publish, rollback-as-new-revision, and cache failure isolation.
- [ ] Implement transactional draft save with schema hash, revision increment, expected-version update, and client mutation deduplication.
- [ ] Implement publish pointer switching plus an outbox row in the same transaction; reject a non-current draft revision.
- [ ] Implement revision listing/detail and rollback by copying the selected revision into a new draft revision.
- [ ] Implement deterministic school ordering (`schoolId` exact match before `0`/null) and version-keyed Redis reads/writes.
- [ ] Run focused service tests and Maven module tests.

### Task 4: Controller and API Type Contract

**Files:**
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/PageBuilderController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/MiniAppController.java`
- Modify: `apps/admin/src/api/modules.ts`
- Modify: `apps/admin/src/api/types.ts`
- Modify: `apps/mini-program/src/services/api/pageBuilder.ts`
- Test: `server/feige-web/src/test/java/com/feige/web/controller/PageBuilderControllerTest.java`
- Test: `apps/admin/src/api/modules-supplement.spec.ts`
- Test: `apps/mini-program/src/services/api/pageBuilder.spec.ts`

**Interfaces:**
- Add typed DTOs for `expectedVersion`, `revisionId`, `clientMutationId`, `releaseNote`, release status, version summaries, and validation errors.
- Add `GET /{id}/versions`, `GET /{id}/versions/{revisionId}`, and `POST /{id}/rollback`.

- [ ] Add controller tests for HTTP 409 conflicts, HTTP 422 schema errors, HTTP 403 school violations, and release polling responses.
- [ ] Replace untyped `Record<string, unknown>` page-builder calls with shared interfaces and normalized response envelopes.
- [ ] Keep the existing publish-page endpoint as a thin call to the same service command, with no duplicate release logic.
- [ ] Run API route/type synchronization checks and controller tests.

### Task 5: Admin Editor Release State Machine

**Files:**
- Modify: `apps/admin/src/views/page-builder/composables/usePageEditor.ts`
- Modify: `apps/admin/src/views/page-builder/components/EditorToolbar.vue`
- Modify: `apps/admin/src/views/page-builder/editor.vue`
- Modify: `apps/admin/src/views/page-builder/list.vue`
- Create: `apps/admin/src/views/page-builder/components/VersionHistoryDialog.vue`
- Test: `apps/admin/src/views/page-builder/editor-views.spec.ts`
- Test: `apps/admin/src/views/page-builder/version-history.spec.ts`

**Interfaces:**
- Expose `editorState`, `serverVersion`, `currentRevision`, `releaseId`, `validationIssues`, `retrySave`, `retryPublish`, `loadVersion`, and `rollbackVersion` from `usePageEditor`.

- [ ] Add failing tests for debounced save status, conflict preservation, blocked publish on validation errors, release polling, version preview, and rollback confirmation.
- [ ] Integrate shared schema parsing before save and show actionable field/block errors.
- [ ] Send expected version and client mutation id; handle 409 without discarding local blocks.
- [ ] Add version history, release note, publish progress, cache sync status, retry, and rollback controls.
- [ ] Remove preview `noop` behavior by routing actions through a preview event resolver; remove example post data from production-facing states.
- [ ] Run Admin unit tests, type-check, and ESLint with zero warnings.

### Task 6: Mini Program Renderer/Data/Action Parity

**Files:**
- Modify: `apps/mini-program/src/pages/dynamic/index.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/LayoutRenderer.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/rendererMap.ts`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/SearchBarBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/composables.ts`
- Create: `apps/mini-program/src/pages/dynamic/dataResolver.ts`
- Test: `apps/mini-program/src/pages/dynamic/dataResolver.spec.ts`
- Test: `apps/mini-program/src/pages/dynamic/renderers/action-parity.spec.ts`

**Interfaces:**
- `resolveBlockData(blocks: BlockData[], context: PageRenderContext): Promise<Record<string, unknown>>`
- `handleAction(props: ActionProps, t?: I18nFn): void`

- [ ] Add tests for schema rejection, request deduplication, dynamic block loading errors, allowed/blocked actions, and search-bar navigation.
- [ ] Parse only published canonical schemas and render `UnknownBlock` for unsupported data without crashing.
- [ ] Centralize block data resolution with per-block loading/error state and school context; deduplicate identical requests.
- [ ] Wire all action-capable blocks to the shared action resolver, including search-bar and grid items.
- [ ] Run Mini Program tests, type-check, and build.

### Task 7: Release Worker, Observability, and E2E Gates

**Files:**
- Create: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/PageTemplateReleaseWorker.java`
- Modify: `server/feige-service/src/main/java/com/feige/service/config/BusinessMetrics.java`
- Create: `apps/admin/e2e/page-builder-release.spec.ts`
- Modify: `scripts/p0-gate.mjs`
- Modify: `scripts/check-api-types.mjs`

**Interfaces:**
- Worker processes pending outbox rows with bounded exponential backoff, idempotent Redis pointer writes, and terminal failure after the configured retry limit.

- [ ] Add worker tests for success, duplicate delivery, Redis failure, retry exhaustion, and alert metric emission.
- [ ] Implement scheduled/locked outbox processing and metrics for save latency, publish latency, conflict count, validation failures, and cache lag.
- [ ] Add Playwright coverage for create/edit/save/publish, concurrent conflict, version preview, and rollback.
- [ ] Make P0 gate assert renderer/schema/registry parity and page-builder API route synchronization.
- [ ] Run full frontend tests/build/lint/type-check and Maven test/compile; run integration tests when Docker is available.

### Task 8: Verification and Handoff

**Files:**
- Modify: `docs/pm-industry-benchmark-review-2026-09-04.md`
- Create: `docs/page-builder-release-closure-2026-09-05.md`

- [ ] Run `git diff --check` only on files changed in this implementation and record unrelated historical whitespace findings separately.
- [ ] Run `pnpm test`, `pnpm type-check`, `pnpm lint`, `pnpm build`, `pnpm p0:gate`, migration checks, and Maven tests.
- [ ] Record Docker-dependent integration gaps explicitly if middleware is unavailable.
- [ ] Update the PM score with measured evidence, remaining risks, and the next product sub-project.


## 附录 H：页面编辑器 UI 修复

> **V2-only 适用声明：** 本附录只保留 UI 行为和测试场景。编辑器、历史记录和动态页面必须使用 V2 schema 与 V2 API；“兼容”仅指组件内部输入归一化，不指向旧客户端或旧服务。

### 原计划：Page Editor UI Fixes Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Make page editor changes durable and predictable, align editor control events, and reduce dynamic-page countdown timer overhead.

**Architecture:** Route all page-settings edits through the V2 editor state pipeline so dirty state, history, autosave, and navigation protection share one source of truth. Extend the history composable with an optional settings snapshot synchronized to the block history index. Keep reusable picker/editor components input-normalized within the V2 schema while adding a semantic `change` event. Extract countdown scheduling into one page-level ticker with lifecycle cleanup and typed view models.

**Tech Stack:** Vue 3 Composition API, TypeScript, Vitest, Taro mini-program runtime.

## Global Constraints

- Use only the V2 API envelope and V2 schema version; do not preserve a V1 public contract.
- Do not change forum business behavior outside the targeted UI/editor and dynamic-page fixes.
- Every behavior change must have a failing regression test before production code changes.
- All existing targeted tests, type checks, and frontend builds must remain green.

### Task 1: Page-settings editor state pipeline

**Files:**
- Modify: `apps/admin/src/views/page-builder/composables/usePageEditor.ts`
- Modify: `apps/admin/src/views/page-builder/composables/useEditorHistory.ts`
- Test: `apps/admin/src/views/page-builder/composables/useEditorHistory.spec.ts`
- Test: `apps/admin/src/views/page-builder/composables/usePageEditorV2.spec.ts`

**Interfaces:**
- `usePageEditor` continues exposing `pageSettings` as a `Ref<PageSettings>`.
- Add an internal settings watcher that applies dirty state, debounced history, and autosave scheduling without treating server hydration as user input.

- [x] Write a failing test proving a page-settings edit marks the editor dirty and enters history after the debounce.
- [x] Run the focused Vitest test and confirm it fails because page-settings edits are currently invisible to the watcher.
- [x] Implement the smallest shared change path; the existing `editor.vue` v-model update now flows through the settings watcher.
- [x] Run the focused test and the existing `usePageEditor*` suite.

### Task 2: Semantic change events for editor controls

**Files:**
- Modify: `apps/admin/src/views/page-builder/rich-text-editor.vue`
- Modify: `apps/admin/src/views/page-builder/icon-picker.vue`
- Modify: `apps/admin/src/views/page-builder/link-picker.vue`
- Test: `apps/admin/src/views/page-builder/rich-text-editor-coverage.spec.ts`
- Test: `apps/admin/src/views/page-builder/picker-events.spec.ts`

**Interfaces:**
- Each control emits `update:modelValue` for value changes and `change` after a committed user action.
- Existing consumers remain valid when they only listen to `update:modelValue`.

- [x] Add failing tests for change emission from rich-text commit, icon selection, and preset link selection.
- [x] Run the focused tests and confirm the missing event failures.
- [x] Add typed emits and emit `change` exactly once per committed action; keep continuous text input on `update:modelValue`.
- [x] Run focused component tests and type-check.

### Task 3: Single countdown ticker and typed dynamic state

**Files:**
- Modify: `apps/mini-program/src/pages/dynamic/index.vue`
- Create: `apps/mini-program/src/pages/dynamic/countdown-ticker.ts`
- Test: `apps/mini-program/src/pages/dynamic/countdown-ticker.spec.ts`

**Interfaces:**
- `createCountdownTicker(getTargets, onUpdate, now?, endedText?)` returns `start()`, `stop()`, and `refresh()`.
- Dynamic page stores `ContentVO[]` and `CountdownViewModel` instead of explicit `any` maps.

- [x] Add failing tests proving multiple countdowns use one interval and stop releases it.
- [x] Run the focused test and confirm current per-block scheduling cannot satisfy it.
- [x] Implement the ticker and wire page load/unmount/background cleanup through it.
- [x] Run ticker tests, dynamic renderer tests, mini-program type-check, and build.

### Task 4: Verification and handoff

**Files:**
- No production changes.

- [x] Run admin page-builder tests, mini-program dynamic tests, workspace type checks, and relevant builds.
- [x] Inspect the diff for unrelated changes and document residual browser/real-device verification requirements.


## 附录 I：论坛发布报告与门禁

> **V2-only 适用声明：** 本附录只定义论坛发布报告的审计证据和门禁。历史报告、旧脚本和旧路径不得作为 V2 运行依赖；所有当前门禁必须指向 V2 构建、V2 部署和 V2 恢复流程。

### 原计划：Forum Release Report and Gates Implementation Plan

> **For agentic workers:** Execute this plan task-by-task with fresh verification after each task. Do not treat historical audit entries as current evidence.

**Goal:** Turn the forum release report into an auditable execution runbook and make every locally executable release gate match the documented policy.

**Architecture:** Keep the historical report as an audit trail, add a current release dashboard near the top, and make repository gates fail closed. Local checks prove source-level behavior; pre-release checks prove real dependencies, devices, capacity, and recovery.

**Tech Stack:** Markdown, Node.js gate scripts, Bash/Git Bash, Maven, Vitest, TypeScript, Spring Boot.

## Global Constraints

- Forum scope only; do not add office approval workflows.
- Preserve existing user and historical changes; do not reset, delete unknown files, commit, push, or merge.
- Every production behavior change requires a regression test before implementation.
- A green local gate does not certify production readiness without real-environment evidence.

### Task 1: Make the report executable

**Files:**
- Modify: `上线完美度评估与执行报告-2026-09-12.md`
- Modify: `C:\Users\Admin\Desktop\上线完美度评估与执行报告-2026-09-12.md`

- [ ] Add a current release dashboard with status, owner, evidence, and blocking criteria.
- [ ] Separate current facts, historical audit, and environment-only work.
- [ ] Add a single release decision rule and command matrix.
- [ ] Verify both report copies have the same SHA-256 hash.

### Task 2: Close source-level security gate drift

**Files:**
- Modify: `scripts/check-pii-masking.mjs`
- Modify: `scripts/security-gate.sh`

- [ ] Keep request-side password validation out of false-positive results while detecting direct response exposure.
- [ ] Run strict PII mode and the complete Git Bash security gate.
- [ ] Run environment variable consistency validation.

### Task 3: Re-run release regression gates

**Files:**
- No production file changes unless a reproducible failure is found.

- [ ] Run P0 gate, route sync, migration consistency, deprecated API, test-quality, and anti-pattern checks.
- [ ] Run targeted tests for changed security and payment paths.
- [ ] Record exact counts, exit codes, warnings, and unverified external checks in the report.

### Task 4: Handoff boundary

- [ ] Record remaining real-environment evidence: dependency CVEs, MySQL/Redis/RabbitMQ/ES, OSS/CDN, WeChat, devices, load, backup/restore, and rollback.
- [ ] Do not claim zero bugs or production readiness until those artifacts exist.
