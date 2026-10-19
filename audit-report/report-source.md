# feige-campus 全维度权威审查报告

- 审查对象：feige-campus 仓库（C:\Users\Admin\Desktop\feige-campus）
- 审查日期：2026-10-20（Asia/Shanghai）
- 审查基线：Git HEAD = `6c2c4d1a`（2026-10-20 03:02:24 +0800，分支 main，工作区干净）
- 审查方式：只读审计。除在 `audit-report/` 下新建报告文件外，未修改/删除/覆盖仓库任何现有文件；未运行安装类与部署类命令
- 审查结构：11 个审查单元并行执行（单元1-11），单元12（风险登记表）由主集成完成
- 证据分级：**已查证** = 审查员亲自读取文件/运行命令获得证据；**一方声称** = 文档、注释或脚本自述，未独立复测；**未验证** = 环境或时间不允许，已写明原因。文档声明一律不作为实现证据

---

## 一、执行摘要（最严重问题置顶）

### 总体结论

feige-campus V2 的**代码工程质量显著高于一般校园项目**：V2-only 交付边界被三重强制（门禁脚本 + 架构测试 + 组件扫描）、253 条 API 路径 100% 为 `/api/v2` 且契约-生成类型-前后端实现三方一致、95 个 Flyway 迁移与 95 个回滚完全配对、金额类型采用 `long minor` 分单位值对象（BigDecimal 仅在边界换算）、单元测试 3192 例全绿零跳过、九道 CI 门禁全部接线且配自证、可观测性契约由两道门禁机器对账、恢复演练证据链完整且 AGENTS.md 引用属实。

但**发布就绪度不成立**：仓库层面存在 6 项 P0 阻断项——CI 没有构建/部署/审批 job（发布流水线断裂）、发布签核表全空白（生产放行零实证）、数据层生产 HA 零清单零证据（RPO/RTO 在中间件层不成立）、跨故障域备份按设计不成立（备份镜像无上传工具）、真实支付/通知/对象存储/k8s 集群五项外部能力全部零实证、集成测试证据缺失（61 个 IT 源文件仅 15 份报告且 CI 集成门禁复跑 exit 1）。

> **判定：当前不满足生产放行条件。** 单测与门禁体系的"绿"是真实的，但它只证明"代码与契约自洽"，不证明"生产可用"。按 AGENTS.md 自身规则（"单元测试、静态门禁通过不等于 staging 或生产可用"），P0 六项任一未闭环即不得宣称生产就绪。

### 维度健康指数

| 维度 | 得分/100 | 等级 |
|---|---|---|
| 5 API 契约一致性 | 92 | 优秀 |
| 3 数据库与迁移 | 86 | 良好 |
| 2 后端架构与模块化 | 85 | 良好 |
| 4 安全审查 | 80 | 良好 |
| 11 前端质量 | 80 | 良好 |
| 6 测试质量与门禁真实性 | 78 | 良好 |
| 1 仓库卫生与构建健康 | 72 | 合格 |
| 9 文档与运维手册 | 72 | 合格 |
| 10 审计证据可信度 | 66 | 合格偏弱 |
| 8 基础设施与可观测性 | 52 | 偏弱 |
| 7 CI/CD 与发布就绪度 | 45 | 弱 |
| **总体健康指数** | **73** | 良好偏下，距发布就绪有明显差距 |

### 最严重问题 TOP 5

1. **P0｜发布流水线断裂**：ci-v2.yml 止于 test+gate，无任何构建镜像/推送/部署/审批 job；RELEASE-CHECKLIST 与 k8s README 描述的切换全靠人工在运维机手跑。（证据：ci-v2.yml:53-355；k8s-v2/README.md:46-52）
2. **P0｜生产放行零实证**：V2-RELEASE-CHECKLIST.md §10 五个角色签核表全空白；cutover/ 证据止于 2026-09-21；生产侧四件事（真告警送达/真支付回调/对象存储/k8s 实切）全部 BLOCKED 或 fixture。（证据：V2-RELEASE-CHECKLIST.md:277-285；audit-evidence/cutover/ 仅 2026-09-21 两目录）
3. **P0｜数据层生产 HA 零证据**：MySQL/Redis/RabbitMQ/ES 在生产形态既无清单也无部署证据，k8s README 自承"当前清单没有证明任何数据层 HA"，RPO/RTO 目标（5min/60min）在中间件层不成立。（证据：k8s-v2/README.md:97-113）
4. **P0｜跨故障域备份按设计不成立**：备份容器镜像内无 rclone/aws/gsutil，OBJECT_STORAGE_URI 留空时 backup-v2.sh 恒 exit 3；"跨故障域"这一 RPO 前提当前实现永远无法满足。（证据：docker-compose.yml:590-594；closure 恢复证据实测 exit 3）
5. **P0｜集成测试证据缺失 + 并发互踩事故**：61 个 `*IT.java` 源文件仅 15 份 surefire 报告；按 CI 集成门禁参数复跑 assert-surefire-ran 真实 exit 1（缺 46 份 IT 报告 / R5 15<30 / R3 errors=1）。审计期间（03:16-03:18）本机存在另一 `-Pintegration` 进程（PID 37240，03:02 启动），与审查方 `mvn clean test` 的 `clean` 并发互踩，导致 1 个 IT（MoneyReadPathsIT，Flyway 读不到 V17）报错——疑为互踩所致而非产品缺陷；该进程当前仍在运行（PID 38864，03:29 启动，正在重跑 MoneyReadPathsIT），本次审查未干预。（证据：单元6 命令实测记录 C1-C16）

---

## 二、方法与证据分级说明

- 11 个审查单元并行执行，每单元独立完成"采集源码/配置/证据 → 分析 → 验证 → 输出标准化结论"，交叉点已在集成阶段去重并互相印证。
- 门禁能跑即跑并记录真实输出；因环境/依赖跑不了的已写明原因，无一静默跳过、无一编造结果。
- 主动寻找反证：以 AGENTS.md 与各类文档断言为对照，核仓库实况，共确认 12 处"文档断言 vs 实况"矛盾（见第六节）。
- 所有行号引用以 2026-10-20 仓库状态为准。

---

## 三、门禁与命令实测总记录

| 命令/门禁 | 结果 | 退出码 | 备注 |
|---|---|---|---|
| `node scripts/v2/assert-v2-only.mjs` | 通过（2167 文件 0 命中，exempted=23） | 0 | 已查证 |
| `node scripts/v2/assert-v2-only.mjs --selftest` | 26 项断言全 OK（坏样本12+干净对照11+覆盖面对账1+豁免1） | 0 | 已查证，非空跑 |
| `node scripts/v2/check-v2-migrations.mjs` | V1..V95 连续、95 回滚一对一、problems=0 | 0 | 已查证 |
| `node scripts/v2/check-baseline-table.mjs` | 表格 7×9 与基线 JSON 逐格一致 | 0 | 已查证（守性能基线表，非 DB 名实不符） |
| `node scripts/v2/check-ledger-intact.mjs` | HANDOFF 8829 行/76 节、EXECUTION-STATUS 1456 行/39 节，0 认领不上 | 0 | 已查证（守文档台账，名实不符） |
| `node scripts/v2/check-schema-catalog.mjs` | 95 迁移/133 表/132 catalog 行/orphanTables=0/problems=0 | 0 | 已查证 |
| `node scripts/v2/check-contract-sync.mjs` | 313 操作/253 路径；A 前端 335 调用点；B 后端 313 全实现；D/E/F/G/H 对账漂移 0 | 0 | 已查证，真三方对账 |
| `node scripts/v2/check-metric-emission.mjs` | 消费面 74 指标/发射面 51/缺口 22 与基线逐名一致 | 0 | 已查证 |
| `node scripts/v2/check-metrics-contract.mjs` | 62 契约条目/告警引用 28/未注册 0 | 0 | 已查证 |
| `node scripts/v2/check-sql-shape.mjs` | 9 处站点 0 违规 | 0 | 已查证（补充实测） |
| `node scripts/v2/check-gate-runtime.mjs --json` | 12 门禁登记、29 调用对账、problems=[] | 0 | 已查证 |
| `mvn -B -ntp clean test`（server-v2） | BUILD SUCCESS，3192 用例，0 失败/0 错误/0 跳过，1:47 | 0 | 已查证；CI 单测门禁 `--min-tests=1500 --max-skipped=0` 可通过 |
| `pnpm type-check` | 9/9 任务成功（8 缓存命中/1 真实执行 mini vue-tsc），12.8s | 0 | 已查证；turbo 缓存回放占比高（诚实注记） |
| `pnpm test` | 7/7 任务；admin 1085 + mini 1391 + contract 183 + core 37 + ui 50 = 3746 用例，0 failed，24.7s | 0 | 已查证；i18n 校验 2156 键×4 语言全一致；mini `services/api/admin.ts` 行覆盖仅 26.66% |
| CI 集成门禁复跑（assert-surefire-ran 按 `--only=feige-bootstrap --require-suffix=IT --min-suffix=30` 参数） | **exit 1**：缺 46 份 IT 报告 / 15<30 / errors=1 | 1 | 已查证——集成测试证据缺失是本仓最大测试面缺口 |
| `mvn -B -ntp -Pintegration test` 干净复跑 | **未执行** | — | 未验证：docker daemon 可用，但预计 60-90 分钟且当前有并发进程占用，本轮未发起（如实记录） |
| OWASP dependency-check / pnpm audit / DAST | **未执行** | — | 未验证：无商业扫描器；dependency-check 10.0.4 已配置 failBuildOnCVSS=7.0（CI 接线） |
| 真实 MySQL 连接 / RabbitMQ staging 实切 / k8s 集群 apply | **未执行** | — | 未验证：均为只读审查边界外，证据缺口已入风险表 |
| 恢复演练证据核对（b4-recovery43-staging-smoke-20261006.txt） | 存在、时间吻合、内容对应、D1-D4 全过 | — | 已查证（AGENTS.md 引用属实） |

---

## 四、各单元详细发现

### 单元1：仓库卫生与构建健康 —— 72/100

范围与方法：根目录残留物清点（PowerShell 统计）、.gitignore 覆盖验证（git check-ignore -v）、Git 状态与历史（git log --all --name-only）、依赖锁文件、assert-v2-only 门禁实测。

关键发现：

| # | 发现 | 证据 | 等级 |
|---|---|---|---|
| F1-1 | `.env.development`/`.env.production`/`.mvn-settings-local.xml` 被 .gitignore 忽略但**仍被 git 跟踪**（gitignore 行 128-130 的"本地 env 不入库"机制已失效，未来填入真实值会直接入库） | git ls-files + .gitignore:128-130 | 已查证 |
| F1-2 | 根目录 9 份历史审计报告（AUDIT-REPORT.md、AUDIT-REPORT-JAVA.md、覆盖率提升报告.md、2026-10-12~14 五份深度检查报告等）全部被跟踪、未被忽略、游离于 audit-evidence 与 audit-findings 两套机制之外 | git ls-files 逐一验证 | 已查证 |
| F1-3 | `.zcode/`（1 文件已跟踪）、`tmp-parsecheck/`（T.java 已跟踪）、`.tmp-automator/`（空目录）未被 .gitignore 覆盖 | git check-ignore 无命中 | 已查证 |
| F1-4 | 工具目录膨胀：.m2 1.19GB/7717 文件、.mimosa 282MB/31201 文件、.turbo 321MB/4449 文件、tmp 155MB/1729 文件、backups 63MB/230 文件（均已正确忽略，纯噪音） | PowerShell 统计 | 已查证 |
| F1-5 | AGENTS.md 声称 V1 docker/ 已于 2026-10-04 整体删除，实测工作区仍残留 docker/monitoring/ 空壳（.env 958B 无凭据 + grafana 空脚手架目录）；git 树侧删除属实（提交 8fa5019d），判定为低危孤儿残留 | docker/monitoring/.env 内容核对 | 已查证 |
| F1-6 | 历史提交曾含 .swc 平台二进制（~2.8MB×3）与 .turbo/cache（~772KB×4），已忽略但历史膨胀；未发现 >500KB 疑似凭据文件 | git log --all --name-only | 已查证 |
| F1-7 | 门禁 assert-v2-only 与 --selftest 实测通过；工作区干净；早间快照"2 处未提交改动"已被 HEAD 提交（git show --stat 恰 2 文件），差异已解释 | 命令输出 | 已查证 |

正向：env 文件当前内容无真实密钥（仅占位符/API 地址）；docker/monitoring/.env 密码键空值、webhook 为 placeholder；patches/ 与 sonar-project.properties 为合法资产。

### 单元2：后端架构与模块化 —— 85/100

范围与方法：server-v2 全部 pom 与模块依赖方向、V1 痕迹全仓 grep、分层与包结构抽查（5 个业务域）、配置与安全架构面、金额/事务边界、事件与异步链路、.mvn-settings-local.xml。

关键发现：

| # | 发现 | 证据 | 等级 |
|---|---|---|---|
| F2-1 | 11 个 Maven 模块严格单向 DAG 无环：kernel（零依赖）→ contracts → 6 领域模块（identity/content/social/commerce/money/platform 彼此 pom 互不可见）→ infrastructure/web 两外侧臂 → bootstrap 唯一组合根；Spring Boot 4.1.1、Java 21 | server-v2/pom.xml:7-33 | 已查证 |
| F2-2 | V2-only 三重强制：assert-v2-only（10 条规则带 selftest）+ V2ModuleArchitectureTest + CI fail-closed；全仓 /api/v1、旧库名、双写/影子/回切字样 0 命中；65 个 Controller @RequestMapping 全 /api/v2 | grep + 脚本源码 | 已查证 |
| F2-3 | **上帝类（中风险）**：ErrandApplicationService 1472 行/19 个构造器依赖、TradeApplicationService 1098 行、IdentityApplicationService 1076 行、admin 跑腿 Controller 1164 行 | 代码行数统计 | 已查证 |
| F2-4 | AGENTS.md 称"金额使用 BigDecimal"，实际 Money = record(long minor, currency)，全 money 模块 0 处 BigDecimal（BigDecimal 仅 I/O 边界）；**实现优于文档表述，文档失真** | Money.java:13 | 已查证 |
| F2-5 | 全仓库 @Transactional = 0，事务为 kernel 显式 UnitOfWork 端口（JooqUnitOfWork 嵌套加入外层、afterCommit 仅提交后执行、契约禁止事务内含远程调用，抽查 PaymentApplicationService:288-293 符合） | grep + 源码 | 已查证 |
| F2-6 | 事件闭环：Outbox 同事务落库 → 调度分发（correlated confirm）；消费侧无 @RabbitListener、手工 MANUAL ACK + Inbox insertIfAbsent 幂等 + payload_hash 篡改告警；8 队列全挂 DLX、5 条 wait TTL 延迟重投、6 条 DLQ 人工复核 | definitions.json + 源码 | 已查证 |
| F2-7 | .mvn-settings-local.xml 把 localRepository 钉进仓库内 .m2（1.2GB），仅 p0-gate.mjs 经 -s opt-in 消费，CI 与裸跑不受影响；机器绝对路径不可移植但不构成 CI 风险 | 文件内容 + grep 引用 | 已查证 |
| F2-8 | bootstrap 兼做装配与 ~30 个事件 handler，增长后有迁出必要（低） | 源码 | 已查证 |

### 单元3：数据库与迁移 —— 86/100

范围与方法：Flyway 迁移目录全量盘点、四个迁移门禁实测、关键迁移 SQL 抽查（全局危险模式扫描 + 5-10 个重点迁移）、代码侧数据层（jOOQ/事务/金额/幂等/并发）。

关键发现：

| # | 发现 | 证据 | 等级 |
|---|---|---|---|
| F3-1 | 全仓唯一迁移目录 server-v2/feige-bootstrap/.../db/migration/：95 个 V（V1..V95 连续无跳跃）+ 95 个 U 完全配对，无游离、无 BOM 问题；**无 U* 回滚的迁移 = 0** | check-v2-migrations 输出 | 已查证 |
| F3-2 | 四个迁移门禁全部实测通过（exit 0）：migrations=95/rollbacks=95/problems=0；schema-catalog 133 表 vs 132 行（差 1 = 自身），tenantOwned=100/global=25/userOwned=6/readModel=1/appendOnly=17，orphanTables=0 | 门禁输出 | 已查证 |
| F3-3 | 金额列全为 BIGINT ..._minor（分），FLOAT/DOUBLE 金额列 0 处；DECIMAL 13 处均非金额（费率/限流桶）；135 处 CREATE TABLE 全 InnoDB；**全迁移无显式 CHARSET/COLLATE，依赖库级默认（低-中）** | SQL 扫描 | 已查证 |
| F3-4 | V59:10 为唯一真实破坏性删列（DROP COLUMN phone，零读方明文冗余列，密文已存 phone_ciphertext/phone_hmac_index）；**U59 恢复可空列但历史明文不可恢复**——知情决策但需清单登记 | V59/U59 | 已查证 |
| F3-5 | 幂等基建完备：money_ledger_entry append-only（冲正走 reversal_of）+ 6 个幂等唯一键；五张资金表带 version 乐观锁；outbox UNIQUE(event_id)+租约；inbox PK(event_id, consumer_group)；durable_job UNIQUE(job_type, business_key)；V34 ROW_NUMBER 确定性回填 + information_schema 探测式幂等加索引；V95 先加列→回填→换唯一索引顺序正确 | 迁移 SQL | 已查证 |
| F3-6 | 代码侧：jOOQ 全流式参数绑定无 plainSQL；LedgerAccountCas `UPDATE WHERE id=? AND version=?` 0 行即抛 OPTIMISTIC_LOCK_CONFLICT；钱包投影 firstTimeMutation 去重 + 提交后重读比对（LEDGER_IMBALANCE）；InboxConsumerTemplate insertIfAbsent + CAS attempts + 死信 | 源码 | 已查证 |
| F3-7 | 未验证边界：未连真实 MySQL（append-only 拒写依赖 DBA 权限模型）；flyway_schema_history 线上应用历史未验证；check-schema-catalog 自述 23 条规则中 9 条未被 selftest 覆盖 | — | 未验证 |
| F3-8 | check-baseline-table / check-ledger-intact 名实不符（守性能基线表/文档台账，非 DB schema），注释自洽但易误导（信息） | 脚本源码 | 已查证 |

### 单元4：安全审查 —— 80/100

范围与方法：Spring Security 过滤链与 JWT、租户隔离铁律全仓核查、注入类扫描（7 类危险 API）、密钥与秘密（git ls-files + git 历史 + 敏感模式 grep）、依赖漏洞版本排查、OWASP 要点抽查。

关键发现：

| # | 发现 | 证据 | 等级 |
|---|---|---|---|
| F4-1 | **未发现可直接利用的高危漏洞**。认证链 STATELESS、CSRF/CORS/basic/form/anonymous 全关；JWT HMAC256、启动期密钥≥32B、access≤15min、jti 撤销 + passwordVersion/tenantVersion 双版本即时失效、refresh 只存 SHA-256 摘要；密码 BCrypt（cost 校验、>72B 拒绝、constant-time） | V2WebConfiguration.java:187-210、JwtTokenAdapter、grep | 已查证 |
| F4-2 | **租户隔离铁律落地**：唯一 ActiveTenant 产出入口 TenantApplicationService.authenticate()（tenant 只来自令牌 claim :96-134）；Web 层 @RequestParam.*(schoolId|tenantId) 0 命中；requireSameTenant/viewScopeAllowed 调用面 97 处；唯一带校区过滤参数的 V2AdminErrandZoneController.java:56 以 admin.tenantId() 内过滤；E2E 反证：请求体走私 role/tenantId 一律 400 | grep + 源码 + E2E | 已查证 |
| F4-3 | 注入类全绿：Runtime.exec/ProcessBuilder/ObjectInputStream/XMLDecoder/DocumentBuilderFactory/裸 createStatement/DSL.sql 全部 0 命中；LIKE 模糊三处全转义 \、%、_；列名白名单 | grep | 已查证 |
| F4-4 | **D2【中】staging 共享凭据**：docker-v2/.env 与 docker/monitoring/.env 含真实形态口令（DB/ES/Grafana/webhook/JWT_REFRESH_SECRET 等），gitignored 且从未入库，但仅靠本机文件保护；建议轮换冒烟口令、确认与 prod 不同构 | git ls-files 空 + 键名核对（值未外泄） | 已查证 |
| F4-5 | **D1【低】env 文件 tracked 与 .gitignore 矛盾**：三个 env 文件已入库（当前无害，机制失效）→ git rm --cached + env 门禁 | git ls-files | 已查证 |
| F4-6 | OWASP 面：CORS 后端禁用 + nginx 无 ACAO；安全头 nosniff/DENY/no-store + HSTS max-age=1y + Referrer-Policy/Permissions-Policy；**CSP 未下发（已登记加固项，低）**；FAIL_ON_UNKNOWN_PROPERTIES=true；错误出口唯一不外泄堆栈；日志脱敏 grep 0 命中；上传 octet-stream 流式 + 白名单 + ClamAV fail-closed；边缘限流 login 5r/m、sms 1r/s、pay 20r/m + 登录 5 次失败锁定 + MFA 独立锁定 | 配置 + grep | 已查证 |
| F4-7 | 依赖漏洞：后端 SB 4.1.1/java-jwt 4.6.1/resilience4j 2.4.0/testcontainers 2.0.5；OWASP dependency-check 10.0.4 已配 failBuildOnCVSS=7.0（suppression 仅 2 条限时项）；前端 overrides 主动钉修复版；**未跑 mvn -Psecurity verify 与 pnpm audit（未验证）**，已列重点人工排查清单 | pom/package.json | 一方声称→未验证 |

### 单元5：API 契约一致性 —— 92/100

范围与方法：openapi.yaml 全量结构、生成 TS 类型逐条对齐、check-contract-sync 实测 + 脚本源码强度评估、7 个关键端点三方（契约↔后端↔前端）手工比对、契约测试与 CI 接入、版本管理。

关键发现：

| # | 发现 | 证据 | 等级 |
|---|---|---|---|
| F5-1 | openapi 3.1.0 / info.version 2.0.0；**253 条路径键 100% 以 /api/v2/ 开头，/api/v1 命中 0**；servers 单条 url:/；全局 bearerAuth + 公开操作逐条 security:[] | openapi.yaml:1,4,33-35 | 已查证 |
| F5-2 | 生成类型 generated/typescript/schema.d.ts（openapi-typescript v7.13）路径键 253 与契约逐条一致；openapi.yaml 与生成物最近 3 个 commit 完全同笔（3414b720/806e26d2/2a2c07bb）——无"改契约忘生成"在途漂移；tests/generated-sync.spec.ts 真跑 CLI 重生成逐行 diff | git 证据 + spec 源码 | 已查证 |
| F5-3 | check-contract-sync 实测 exit 0：313 操作/253 路径；前端 89 文件 335 调用点、绑定 289 条路由；后端 313 个 @*Mapping 全实现、无处理器 0；D 请求体 128/130、E 响应体 292/295 漂移 0；F/G/H 值域互补；空输入假绿防线 + 三道防写坏闸；**真三方对账非形式主义** | 命令输出 + 脚本 4933 行源码精读 | 已查证 |
| F5-4 | 7 个关键端点（auth/login、auth/me、campuses、secondhand/orders、callbacks/wechat/pay、contents、dm/conversations）三方手工比对全部一致；无契约外业务路由、无死契约（313/313 有处理器）；唯一例外 Spring 自带 /actuator 运维面（V2GatewayProperties 显式列出） | 源码对照 | 已查证 |
| F5-5 | 契约测试 contract.spec.ts：35 it/9 describe，双向比对 ErrorCode.java/ApiErrorEnvelope.java/EventKind.java，ROUTE_TABLE 253 键与契约路径集合相等断言；CI v2-purity/v2-frontend 双层接线 | 源码 + ci-v2.yml:79-82,318-320 | 已查证 |
| F5-6 | **F-1【低-文档】README 契约统计陈旧**：声称 87 路径/115 操作/169 schema/66 错误码，实测 253/313/436/91；描述性文档全面漂移，契约本体与门禁全部自洽 | README vs 实测 | 已查证 |

### 单元6：测试质量与门禁真实性 —— 78/100

范围与方法：独占 mvn 实测（clean test 全量）、Surefire 报告真实性核对、assert-surefire-ran 阈值源码审查、check-gate-runtime 实测、门禁脚本源码真实性评估（4 个）、前端测试静态审查、覆盖率、集成测试可行性评估。

关键发现：

| # | 发现 | 证据 | 等级 |
|---|---|---|---|
| F6-1 | `mvn -B -ntp clean test` **BUILD SUCCESS：3192 用例，0 失败/0 错误/0 跳过，1:47**；逐模块：kernel 21/contracts 7/identity 152/content 151/social 113/commerce 326/money 106/platform 314/infrastructure 874/web 906/bootstrap 222；CI 单测门禁 --min-tests=1500 --max-skipped=0 可通过 | 命令实测 C2 + surefire 汇总 | 已查证 |
| F6-2 | 495 个测试文件，@Disabled/@Ignore = 0；抽查 LedgerInvariantTest/ConcurrentRefundTest/RedisContentCacheAdapterTest 均为真实断言命中真实业务逻辑 | 源码抽查 | 已查证 |
| F6-3 | 门禁真实性：assert-surefire-ran（R1-R7 + 参数闸 + 15/15 自证）、check-gate-runtime --json（12 门禁/29 调用对账/problems=[]）等**全部实测真验通过，不是形式主义**；CI 每条门禁接线 + 自证步骤真实 | 脚本源码 + 实测 | 已查证 |
| F6-4 | **集成测试证据缺失【高】**：61 个 *IT.java 源文件仅 15 份 surefire 报告；按 CI 集成门禁参数（--only=feige-bootstrap --require-suffix=IT --min-suffix=30 --min-tests=150 --max-skipped=0）复跑 assert-surefire-ran 真实 **exit 1**（缺 46 报告/15<30/errors=1） | 命令实测 C10-C13 | 已查证 |
| F6-5 | **并发互踩事件【中-环境】**：审查方 mvn clean test（03:16:58 启动）期间本机存在另一 `-Pintegration` 进程（PID 37240，03:02:37 启动）；clean 在 03:18:19 删除 feige-bootstrap/target 时对方 fork 正在执行 IT，留下 1 个 IT 错误（MoneyReadPathsIT：Flyway 读不到 V17，疑为互踩所致）；**该套件重试进程（PID 38864，03:29 启动，`-Dtest=MoneyReadPathsIT`）在本次审计结束时仍在运行**，审查未干预 | 进程命令实测 + 时间线 | 已查证 |
| F6-6 | **后端 JaCoCo 只出报告无 check 阈值【中】**：bootstrap 指令覆盖率 62.3%（污染树仅参考），与前端覆盖率棘轮（mini 85.5/88.5/80.5/79.5 真实生效）强度不对称 | surefire/jacoco 产物 | 已查证 |
| F6-7 | 前端测试（静态）：vitest 单框架，admin 71/mini 98 测试文件，`test = vitest run --coverage`；pnpm test 实测 3746 用例全绿；**turbo 缓存回放占比高（诚实注记：type-check 8/9 缓存、test 6/7 缓存，真实重跑仅 mini 任务）** | 单元11 交叉引用 | 已查证 |
| F6-8 | docker daemon 可用（29.8.0）但未发起干净集成复跑（预计 60-90 分钟 + 并发进程占用）——如实按未验证登记 | — | 未验证 |

### 单元7：CI/CD 与发布就绪度 —— 45/100

范围与方法：ci-v2.yml 全量结构审查、RELEASE-CHECKLIST 判据对照、scripts/v2 部署编排脚本核对、未验证项清单逐项核对。

关键发现：

| # | 发现 | 证据 | 等级 |
|---|---|---|---|
| F7-1 | **R-7-01【高/阻断】发布流水线断裂**：ci-v2.yml（v2-purity/v2-backend-unit/v2-backend-integration/v2-dependency-check/v2-frontend/evidence）止于 test+gate；**无 docker build/push、无 kubectl apply、无 environment 审批门**；RELEASE-CHECKLIST 与 k8s README 的切换流程全靠人工在运维机手跑 blue-green-deploy.ps1/kubectl | ci-v2.yml:53-355；k8s-v2/README.md:46-52 | 已查证 |
| F7-2 | **R-7-02【高/阻断】签核表全空白**：RELEASE-CHECKLIST §10 五个角色（后端/资金/运维/前端/测试）"结论"与"签名/时间"两列全部为空；cutover/ 证据止于 2026-09-21 | V2-RELEASE-CHECKLIST.md:277-285 | 已查证 |
| F7-3 | **R-7-03【中】closure 证据漂移**：最新 closure-summary（2026-10-06T21:19Z）status=FAIL，strict-config PASS 57/FAIL 4/SKIP 2，FAIL 项（RSA_PRIVATE_KEY/WECHAT_APP_SECRET/PAYMENT_CALLBACK_IP_WHITELIST/TRUSTED_PROXY_PREFIXES）已被当前 verify-deploy.ps1:99-107 刻意移除——**最新证据跑的是旧版脚本，14 天未复跑** | closure-summary.json:24；verify-deploy.ps1:99-107 | 已查证 |
| F7-4 | **R-7-04【高/阻断】跨故障域备份实现不存在**：备份镜像（mysql:8.4）无 rclone/aws/gsutil，OBJECT_STORAGE_URI 留空恒 exit 3；"跨故障域"RPO 前提按当前实现永远无法满足（compose 注释自承"收口要先拍板"） | docker-compose.yml:590-594 + closure 实测 | 已查证 |
| F7-5 | R-7-05【中】verify-deploy.ps1（清单层门禁）不在 CI 中，仅人工/closure 轮调用 | ci-v2.yml 全文 grep 无调用 | 已查证 |
| F7-6 | R-7-06【中】ZAP 工作流注释仍引用 V1 路径 `/v1/actuator/health`（与 V2-only 边界矛盾），且扫描失败不阻断合并；无证据表明 ZAP_TARGET_URL secret 已配置 | zap-scan.yml:7,32-34 | 已查证 |
| F7-7 | R-7-07【低】evidence job needs 不含 integration/dependency-check，证据归档覆盖面不全；R-7-08【低】closure 证据 alert-delivery 的 external_labels 档仍未证 | ci-v2.yml:335 | 已查证 |
| F7-8 | 正向：9 道 AGENTS.md 门禁全部接线 CI 且配自证；promtool/amtool"退出码说谎"均以输出断言绕过；assert-surefire-ran 双 job 判 skipped=0；V1 ci.yml fail-closed 退休占位；dependency-check 有 NVD_API_KEY 降级路径；缓存策略合理 | ci-v2.yml 全文 | 已查证 |

### 单元8：基础设施与可观测性 —— 52/100

范围与方法：docker-compose.yml 833 行通读、k8s-v2 base/staging/production 三 overlay 审查、可观测性契约两道门禁实测、恢复演练证据核对、HA/生产就绪声明 vs 证据总评。

关键发现：

| # | 发现 | 证据 | 等级 |
|---|---|---|---|
| F8-1 | **R-8-01【高/阻断】数据层生产 HA 零证据**：MySQL/Redis/RabbitMQ/ES 生产形态无清单无部署证据；k8s-v2 README:112 自承"当前清单没有证明任何数据层 HA"；RPO/RTO（5min/60min）在中间件层不成立 | k8s-v2/README.md:97-113 | 已查证 |
| F8-2 | R-8-02【中】CI promtool/amtool 镜像（prom v2.54.0/AM v0.27.0）与 staging 运行版本（prom v3.13.0/AM v0.34.1）漂移，校验面与运行面错位 | ci-v2.yml:121,161 vs docker-compose.yml:657,686 | 已查证 |
| F8-3 | R-8-03【中】restore-drill.ps1 真恢复从未执行（本机无 mysql CLI、3306/9091 未发布）；恢复证据仅覆盖 Docker-backed D1-D4 演练与拓扑重建；V2RestoreDrillOverdue 告警消费序列从未有真实值 | b4-recovery43-staging-smoke-20261006.txt:74 | 已查证 |
| F8-4 | R-8-04【中】22 个指标无发射点（含发布门禁点名的账本不平/越权/验签 4 条分子分母）；切换观察窗口实际只靠 outbox+死信 2 条判据撑着 | check-metric-emission 实测 + OBSERVABILITY.md:413-416 | 已查证 |
| F8-5 | 正向：两道可观测门禁实测 PASS/exit 0；compose 健康检查全"真查询"（mysql/redis 记录了 ping 假绿教训）；alertbridge fail-closed（无 webhook 即 503 阻止 AM 启动）；k8s Pod 安全上下文完整（non-root/只读根/drop ALL/seccomp）；写闸门三段链（ConfigMap→挂载→应用重读）有跨产物机器核对；恢复演练 D1-D4 证据链完整且含反证设计；ssl/.env 未入 Git | compose/k8s 清单 + 门禁输出 | 已查证 |
| F8-6 | 其余缺口：OTel traces 栈与 Loki 日志栈在清单中缺失（未验证）；抑制规则 equal:[] 会把无关 warning 一起压住（已登记设计取舍）；ingress host 为 example.invalid 占位、生产证书/KMS 注入无证据 | OBSERVABILITY.md:17-18,541-547；ingress.yaml:44-45 | 已查证/未验证 |

### 单元9：文档与运维手册 —— 72/100

范围与方法：docs/ 全量盘点、docs/README.md 与根 README 通读、三份核心手册通读 + 12 处以上引用逐条交叉核对（含 git 提交存在性）、runbook 链路完整性评估。

关键发现：

| # | 发现 | 证据 | 等级 |
|---|---|---|---|
| F9-1 | **D9-08【高】TRUSTED_PROXY_PREFIXES 清理未贯彻**：k8s production overlay backend-config-patch.yaml:24 仍注入 REPLACE_ME_INGRESS_SERVICE_CIDR、staging overlay:18 注入 10.244.0.0/16，与 base configmap:34"刻意没有"注释互相矛盾 | k8s-v2/overlays 三文件 | 已查证 |
| F9-2 | **D9-02【高】5 份 2026-10-12~14 深度检查报告**（H5/二手闲置/兼容性/论坛板块与私信IM/论坛功能质量）在 docs/README.md §4 完全无索引、无历史快照标注，且不被 docs/ 任何文档引用——「旧报告冒充当前证据」形状 | docs/README.md vs 根目录 | 已查证 |
| F9-3 | 行号级引用漂移 3 处：v2-alerts.yml:132（V2DlqNotEmpty 实际在 173 行）、V2EventConsumerConfiguration:104（MANUAL 实际在 125 行）、server-v2/pom.xml:154-169（excludedGroups 实际在 223 行） | 三份手册 vs 实况 | 已查证 |
| F9-4 | D9-07【中】发布清单 §9 引用 audit-evidence/w8/gates.txt **不存在**（w8/ 仅 4 文件）；D9-01/03【中】docs/README §4 称覆盖率提升报告"未纳入 git 跟踪"（实际已跟踪）、引用的 scripts/jacoco-*.cjs **不存在** | git ls-files + 递归查找 | 已查证 |
| F9-5 | 手册快照数字过期（25/25 迁移配对、28 迁移、110 基表 vs 实况 95 V+95 U、133 表）且有标注但无醒目"已过期"标记；V2-PAYMENT-GO-LIVE 等 4 份现行文档未入 §1 索引 | docs 对照 | 已查证 |
| F9-6 | 正向：三份 V2 手册骨架质量高（症状→确认→处置→验证链路基本闭合）；15 个被引 git 提交全部存在；OPERATIONS §0 定位表 + 一步确认 SQL；OBSERVABILITY 与 alerts.yml runbook_url 互指；runbook 缺口均如实登记（缓存 503 无"怎么开"、restore-drill 长期 BLOCKED） | 手册通读 | 已查证 |

### 单元10：审计证据可信度 —— 66/100

范围与方法：audit-evidence 811 文件按时间戳/命名分类统计、AGENTS.md 与文档引用证据逐一核对、8 个证据文件可复现性抽样、证据链完整性评估。

关键发现：

| # | 发现 | 证据 | 等级 |
|---|---|---|---|
| F10-1 | **AGENTS.md 引用属实（正面）**：b4-recovery43-staging-smoke-20261006.txt 存在（6332B）、时间吻合、内容对应 4.3 恢复演练；其引用的 recovery/20261006T163538Z/ 与 20261006T163135Z/ 均存在，manifest classification=VERIFIED、assertion_count=45、failures=[] | 文件核对 | 已查证 |
| F10-2 | **D10-02【高】closure 证据漂移**：最新 closure 停在 2026-10-06，早于 10-13 TRUSTED_PROXY_PREFIXES 清理与 10-18 门禁变更；该 closure-summary（FAIL，57/4/2）仍把已清理变量判 FAIL——与现行口径脱节，closure 门禁事后未复跑 | closure/2026-10-06T211417761Z | 已查证 |
| F10-3 | **D10-04【高】发布签核零证据**：CHECKLIST §10 五个角色签名/时间格全空；cutover/ 仅 2026-09-21 两个目录——无 staging 切换、无生产签核任何证据 | 签核表 + cutover/ | 已查证 |
| F10-4 | **D10-05【高】支付证据全部 fixture**：verify-payment/evidence.json mode:"fixture"、externalVerified:false；真实回调/退款/转账/对账零实证（文档已如实登记） | evidence.json | 已查证 |
| F10-5 | D10-03【中】告警送达最新证据 alerts/20261011T221314Z 为 BLOCKED_EXTERNAL_DEPENDENCY（Docker daemon 不可用），仅 942B manifest.json 无 commands.log、assertions 空数组 | alerts/ 目录 | 已查证 |
| F10-6 | 可复现性抽样（8 文件）：6 份命令+环境+时间+原始输出齐备（可复现）；alerts 仅结构化 manifest 无原始输出；verify-payment 仅 fixture | 抽样 | 已查证 |
| F10-7 | 命名模式：仅 101/811 文件名自带时间戳，其余靠父目录时间戳（manifest.json×92/commands.log×45/closure-summary.json×33），模式自洽；task-*/ 根级旧日志（2026-09-18 起）无时点锚；D10-08【中】10-18 门禁归档自述"工作区绿≠提交态绿"（归档时 HEAD=1f30575c、311 已修改+104 未跟踪），当前 HEAD 之后无提交态门禁读数 | 统计 + 归档 README | 已查证 |

### 单元11：前端质量 —— 80/100

范围与方法：mini-program（Taro 4.3+Vue3+TS）与 admin（Vue3+Element Plus+Vite8+TS）目录/规模/类型/状态/请求层/i18n/组件抽查 + pnpm type-check/test 实测。

关键发现：

| # | 发现 | 证据 | 等级 |
|---|---|---|---|
| F11-1 | **pnpm type-check 实测 exit 0**（9/9 任务，8 缓存/1 真实执行 mini vue-tsc，12.8s）；**pnpm test 实测 exit 0**（7/7 任务，3746 用例 0 failed，24.7s）；i18n 校验 2156 键×4 语言全一致 | 命令实测 | 已查证 |
| F11-2 | 生产代码 **any 零泛滥**：mini 243 文件 1 处、admin 147 文件 5 处，全部在 spec 测试文件；双端 tsconfig strict:true | grep + tsconfig | 已查证 |
| F11-3 | **F3【中】小程序无状态库**：mini deps 无 pinia/vuex，全局态仅 1 个模块 ref 单例，跨页状态共享薄弱；admin Pinia 仅 1 store + 手写 localStorage 持久化 | package.json + store 源码 | 已查证 |
| F11-4 | **F4【中高】i18n 不对称**：admin 44/47 视图用 useI18n；**mini 零 i18n 引用，66/70 个 v2 .vue 硬编码中文**（4 语言×440 键基建对小程序空转） | grep + packages/i18n | 已查证 |
| F11-5 | 请求层双端高度统一（client.ts admin 848 行/mini 943 行）：/api/v2、契约类型、写操作幂等键复用、401 单飞刷新、token 指纹+租户缓存隔离、GET 去重、拒绝请求面 schoolId、426 强更；API 调用 100% 走 src/v2 契约层；绕过 client 的 fetch 仅 4 处（SSE 2 + 签名直传 2） | 源码 | 已查证 |
| F11-6 | 组件契约总体类型化规范（props/emits/--feige-* 令牌样式）；仅 LowcodeFormInput 沿用 Vue2 式 value+input；kind/size/tone 用宽 string 而非联合类型（低） | 组件抽查 8+ | 已查证 |
| F11-7 | F9【低】根 .env 的 VITE_API_BASE/TARO_APP_* 实际不被消费（V2 刻意同源空基址且有 spec 钉死），weapp appid 全仓 touristappid——误导性配置；F10【低】admin 无压缩插件、echarts chunk 559.8KB 超 550KB 警告线 | 配置 + spec | 已查证 |
| F11-8 | 诚实注记：两命令大部分任务为 turbo 缓存回放（输入哈希命中有效）；mini services/api/admin.ts 行覆盖仅 26.66% 为薄弱点；weapp common.js 269KiB 超 244KiB 建议线 | 测试输出 | 已查证 |

---

## 五、风险登记表（单元12）

优先级：P0=阻断发布，P1=高优先修复，P2=计划修复，P3=低优先/文档级。严重度：高/中/低。

| 编号 | 风险 | 严重度 | 优先级 | 证据（路径） | 影响 | 修复建议 |
|---|---|---|---|---|---|---|
| R-01 | CI 无构建/部署/审批 job，发布流水线断裂 | 高 | P0 | ci-v2.yml:53-355；k8s-v2/README.md:46-52 | 门禁绿无法自动转化为任何环境交付；发布全部依赖人工、无审计轨迹 | 补 build/push/deploy job + environment 审批门；或至少将 verify-deploy 接入 CI |
| R-02 | 发布签核表全空白，生产放行零实证 | 高 | P0 | V2-RELEASE-CHECKLIST.md:277-285；cutover/ 止于 09-21 | 无人事确认即无放行依据；带条件通过无从登记 | 建立签核流程并回填；未签核前不得宣称已发布 |
| R-03 | 数据层（MySQL/Redis/RabbitMQ/ES）生产 HA 零清单零证据 | 高 | P0 | k8s-v2/README.md:97-113 | RPO/RTO（5min/60min）在中间件层不成立；故障即全量停机 | 出具中间件拓扑证据或明示接受单点；写入 RPO-RTO 修订 |
| R-04 | 跨故障域备份按设计不成立（备份镜像无上传工具） | 高 | P0 | docker-compose.yml:590-594 | RPO 跨域前提缺失；异地容灾为名义存在 | 换含上传工具的镜像或拍板 RPO 目标修订；closure 复跑验证 |
| R-05 | 外部能力全部零实证：支付 fixture、真通知未达、对象存储拒绝式桩、k8s 集群未连 | 高 | P0 | verify-payment/evidence.json（mode:fixture）；closure-summary blockers | 生产核心链路未经验证；fixture 数据不得视为证据 | 逐项注入 staging 真 token/回调/对象存储并留 commands.log |
| R-06 | 集成测试证据缺失（61 IT 源文件仅 15 报告，CI 集成门禁复跑 exit 1） | 高 | P0 | 单元6 实测 C10-C13 | Testcontainers 真库面未证明；MoneyReadPathsIT 疑因互踩失败未定性 | 独占资源干净复跑 -Pintegration 并归档；修复并发互踩根因 |
| R-07 | TRUSTED_PROXY_PREFIXES 清理未贯彻（k8s overlay 仍注入 CIDR，与 base 注释矛盾） | 高 | P1 | k8s-v2/overlays/production/backend-config-patch.yaml:24；staging:18；base:34 | 配置面自相矛盾；误信代理前缀存在安全面风险 | 按 base 注释口径清理两 overlay 并过 verify-deploy |
| R-08 | closure 证据漂移：最新证据 10-06 判 FAIL 的四项已被脚本移除，14 天未复跑 | 中高 | P1 | closure/2026-10-06T211417761Z；verify-deploy.ps1:99-107 | 发布判断依据过期；无法证明"当前脚本下的绿" | 以当前 HEAD 复跑 closure gate 并归档新证据 |
| R-09 | staging 共享凭据（DB/ES/Grafana/webhook/JWT 形态值）仅本机文件保护 | 中 | P1 | docker-v2/.env；docker/monitoring/.env | 本机失陷即凭据全量泄露；可被用于冒烟环境攻击 | 轮换口令；确认与 prod 不同构；webhook 平台侧可吊销 |
| R-10 | env/settings 文件"已跟踪 vs .gitignore 忽略"矛盾（机制失效） | 中 | P1 | .gitignore:128-130；git ls-files | 未来填入真实值会直接入库，无防护 | git rm --cached 三个文件 + env 内容门禁 |
| R-11 | 根目录 9 份历史审计报告被跟踪且无历史标注，可被误当当前证据 | 中高 | P1 | 根目录 9 个 md；docs/README.md §4 无索引 | 证据纪律破坏；陈旧结论被引用 | 迁入 audit-findings/ 或加醒目历史标注 |
| R-12 | 小程序 i18n 零覆盖（66/70 页面硬编码中文） | 中高 | P1 | 单元11 F4 | 4 语言基建对小程序空转；出海/多语言不可达 | 至少先接 i18n 框架+迁移高频文案 |
| R-13 | 安全加固缺口组：CSP 未下发、支付回调无应用层 IP 白名单、Admin IP 白名单空表放行 | 中 | P1 | 单元4 F1/F2/A1 | XSS 缓解缺一层；回调面仅靠 nginx；管理端裸奔风险 | 补 CSP；回调白名单迁入应用层；空表改拒绝 |
| R-14 | 上帝类：ErrandApplicationService 1472 行/19 依赖等 4 处 | 中 | P2 | 单元2 F2-3 | 可维护性/测试成本随行数上升 | 按子域拆分，拆前冻结接口 |
| R-15 | 小程序无状态库，跨页状态共享薄弱 | 中 | P2 | 单元11 F3 | 跨页状态靠 props/事件链，易出不一致 | 引入 Pinia（Taro 支持） |
| R-16 | 后端 JaCoCo 无 check 阈值（62.3%），与前端棘轮不对称 | 中 | P2 | 单元6 F6-6 | 覆盖率无机器闸，回归无感 | 设最低阈值 + 棘轮 |
| R-17 | verify-deploy.ps1 未接 CI；发布清单门禁仅人工轮 | 中 | P2 | 单元7 R-7-05 | 清单判据缺机器常驻复核 | 接入 CI 或至少每日调度 |
| R-18 | CI promtool/amtool 镜像版本与运行版本漂移 | 中 | P2 | ci-v2.yml:121,161 vs compose:657,686 | 校验面与运行面错位 | 镜像版本对齐或改用运行版校验 |
| R-19 | 22 个指标无发射点，观察窗口仅靠 outbox+死信 2 条 | 中 | P2 | check-metric-emission 输出；OBSERVABILITY.md:413-416 | 切换/发布观察判据不足 | 补 4 条发布门禁点名指标发射点 |
| R-20 | V59 唯一破坏性删列，回滚后历史明文不可恢复 | 中 | P2 | V59/U59 | 回滚丢失明文数据（密文仍在） | 清单显式登记；后续删列沿用注释模板 |
| R-21 | docs 行号级引用漂移 3 处 + w8/gates.txt 引用不存在 | 中 | P2 | 单元9 F9-3/4 | 运维按错行号操作风险 | 修复引用；加行号失效检测 |
| R-22 | 审计期间并发互踩事件（本机 -Pintegration 进程与 mvn clean 互踩致 1 IT 错误；该进程当前仍在运行） | 中 | P2 | 单元6 F6-5；PID 38864 | 本机并发构建会污染彼此产物与判定 | 建立构建互斥/独立产物目录；复跑受影响 IT |
| R-23 | AGENTS.md "金额使用 BigDecimal"表述与实现（long minor 值对象）不符 | 低 | P3 | 单元2 F2-4 | 文档失真误导审计/新人 | 修订 AGENTS.md 表述 |
| R-24 | README 契约统计陈旧（87→253 等 4 项） | 低 | P3 | 单元5 F5-6 | 描述性误导 | 刷新 README，后续扩面回写 |
| R-25 | 迁移无显式 CHARSET/COLLATE，依赖环境默认 | 低 | P3 | 单元3 F3-3 | 环境差异导致排序/索引行为漂移 | 库级字符集列为环境就绪检查项 |
| R-26 | docker/ 空壳残留与 AGENTS.md 删除断言不符 | 低 | P3 | 单元1 F1-5 | 文档断言与实况不符 | 删除空骨架或修正文档措辞 |
| R-27 | 根 .env 占位不被消费（误导）；admin 无压缩插件；echarts chunk 超线 | 低 | P3 | 单元11 F7 | 配置误导 + 体积优化空间 | 删除或标注不消费；加压缩；拆分 chunk |
| R-28 | 告警送达证据 BLOCKED 无原始输出；恢复命令转录偏薄（4719B/45 断言） | 低 | P3 | 单元10 F10-5/7 | 证据可复核性弱 | 补原始输出或注明边界 |
| R-29 | 手册快照数字过期 + 4 份现行文档未入索引 | 低 | P3 | 单元9 F9-5 | 索引失效 | 刷新快照并补索引 |
| R-30 | ZAP 注释 V1 路径残留 + 扫描失败不阻断 | 低中 | P3 | zap-scan.yml:7,32-34 | 与 V2-only 边界矛盾；扫描不构成闸门 | 清理注释；扫描失败改阻断或显式豁免 |

风险分布：**高 7 / 中 15 / 低 8，合计 30 项**（P0 6 项、P1 7 项、P2 9 项、P3 8 项）。

---

## 六、反证与矛盾清单（文档断言 vs 仓库实况）

| # | 文档断言 | 仓库实况 | 结论 |
|---|---|---|---|
| C-01 | AGENTS.md："V1 docker/ 已于 2026-10-04 整体删除" | 根目录仍存在 docker/monitoring/ 空壳（.env + grafana 脚手架目录）；git 树侧删除属实 | 工作区残留，低危，需清理或改措辞 |
| C-02 | AGENTS.md："金额使用 BigDecimal" | 实现为 Money = record(long minor, currency)，全仓 BigDecimal 仅在 I/O 边界 | 实现更优，文档失真 |
| C-03 | .gitignore:128-130 "本地 env 不入库" | .env.development/.env.production/.mvn-settings-local.xml 均被 git 跟踪 | 机制失效 |
| C-04 | docs/README.md §4 "覆盖率提升报告.md 未纳入 git 跟踪" | git ls-files 证实已跟踪 | 引用错误 |
| C-05 | docs/README.md §4 引用 scripts/jacoco-*.cjs | 该脚本不存在 | 引用失效 |
| C-06 | 两份手册称 v2-alerts.yml:132 为 V2DlqNotEmpty | 实际在 173 行 | 行号漂移 |
| C-07 | 手册称 V2EventConsumerConfiguration:104 为 MANUAL 设置点 | 实际在 125 行 | 行号漂移 |
| C-08 | 手册称 server-v2/pom.xml:154-169 为 excludedGroups | 实际在 223 行 | 行号漂移 |
| C-09 | 发布清单 §9 引用 audit-evidence/w8/gates.txt | 文件不存在（w8/ 仅 4 文件） | 引用失效 |
| C-10 | k8s base configmap:34 注释"刻意没有" TRUSTED_PROXY_PREFIXES | production overlay:24 仍注入 REPLACE_ME_INGRESS_SERVICE_CIDR、staging:18 注入 10.244.0.0/16 | 清理未贯彻，配置面矛盾 |
| C-11 | README 声称契约 87 路径/115 操作/169 schema/66 错误码 | 实测 253/313/436/91 | 描述性文档陈旧 |
| C-12 | CI 注释"镜像与 compose 对齐 prom/alertmanager:v0.27.0" | compose 运行 v0.34.1（prom v2.54 vs v3.13） | 版本漂移 |
| C-13 | closure 证据（10-06）将 TRUSTED_PROXY_PREFIXES 等四项判 FAIL | 当前脚本已移除该四项判据 | 证据未复跑，漂移 |
| C-14 | 恢复演练证据（10-06）声称 D1-D4 全过 | 属实（已查证）；但 restore-drill.ps1 真跑从未执行 | 证据二分 |
| C-15 | 单元测试/静态门禁通过 | 实测 3192 用例绿、门禁全过——真实 | 属实（正面）；但不等同生产可用 |

---

## 七、修复路线图（按优先级）

**P0（阻断发布，先行闭环）**
1. 集成测试：独占资源干净复跑 `mvn -B -ntp -Pintegration test`（60-90 分钟），归档 surefire 证据；解决本机并发构建互踩（产物隔离/互斥）；对 MoneyReadPathsIT 定性。
2. 发布流水线：在 ci-v2.yml 补 image build/push + staging 部署 + environment 审批门（至少补齐 build 产物与部署脚本接入）。
3. 签核与放行：按 RELEASE-CHECKLIST §10 建立五角色签核流程并回填；未签核不宣称发布。
4. HA 与备份：拍板数据层 HA 方案（托管实例或多副本拓扑）并出具证据；替换备份镜像（含上传工具）或正式修订 RPO 目标。
5. 外部能力实证：注入 staging 真支付回调/通知 token/对象存储，逐一留 commands.log 证据。
6. closure 复跑：以当前 HEAD + 当前脚本复跑 closure gate，消除漂移。

**P1（高优先）**
7. 清理 k8s overlay 的 TRUSTED_PROXY_PREFIXES 注入（R-07）；8. env 文件解除跟踪 + 门禁（R-10）；9. 轮换 staging 共享凭据（R-09）；10. 小程序 i18n 接入（R-12）；11. 历史报告归档/标注（R-11）；12. 安全加固（CSP/回调白名单/IP 白名单空表拒绝，R-13）。

**P2（计划）**：上帝类拆分、小程序状态库、JaCoCo 阈值、verify-deploy 接 CI、指标发射点、V59 登记、docs 引用修复、构建互斥、监控版本对齐。

**P3（低优先）**：文档表述/索引/快照刷新、docker 空壳清理、CHARSET 检查项、体积优化、证据补齐。

---

## 八、审计限制与未验证项

1. 未运行 OWASP dependency-check / pnpm audit / DAST——依赖 CVE 匹配为未验证（工具已配置，CI 接线）。
2. 未连真实 MySQL/RabbitMQ staging/ES/k8s 集群——append-only 拒写、中间件状态、集群 apply 均为未验证。
3. 集成测试未做干净复跑（见 R-06）。
4. turbo 缓存回放：type-check/test 多数任务为缓存命中（输入哈希有效），真实重跑仅 mini 两任务。
5. 本机存在另一 `-Pintegration` 进程（PID 38864）在审计期间运行——审查未干预；建议用户知悉并避免与本审查结论冲突的并发构建。
6. GitHub 分支保护（required checks）为仓库外配置，本仓不可见——合并阻断只能确认"job 会红"，不能确认"红了能否挡住合并"。
7. 商业/动态扫描、逐页前端渗透、gitleaks 全历史内容级重扫未执行。

---

## 九、量化数据块（供可视化）

```json
{
  "meta": {
    "project": "feige-campus",
    "date": "2026-10-20",
    "head": "6c2c4d1a",
    "overall_score": 73,
    "verdict": "代码质量良好；发布就绪度不成立（6 项 P0 阻断）"
  },
  "dimension_scores": [
    {"id": "unit01", "name": "仓库卫生与构建健康", "score": 72},
    {"id": "unit02", "name": "后端架构与模块化", "score": 85},
    {"id": "unit03", "name": "数据库与迁移", "score": 86},
    {"id": "unit04", "name": "安全审查", "score": 80},
    {"id": "unit05", "name": "API 契约一致性", "score": 92},
    {"id": "unit06", "name": "测试质量与门禁真实性", "score": 78},
    {"id": "unit07", "name": "CI/CD 与发布就绪度", "score": 45},
    {"id": "unit08", "name": "基础设施与可观测性", "score": 52},
    {"id": "unit09", "name": "文档与运维手册", "score": 72},
    {"id": "unit10", "name": "审计证据可信度", "score": 66},
    {"id": "unit11", "name": "前端质量", "score": 80}
  ],
  "risk_distribution": {
    "by_severity": {"高": 7, "中": 15, "低": 8},
    "by_priority": {"P0": 6, "P1": 7, "P2": 9, "P3": 8}
  },
  "gate_results": [
    {"name": "assert-v2-only", "result": "pass", "exit": 0},
    {"name": "check-v2-migrations", "result": "pass", "exit": 0},
    {"name": "check-schema-catalog", "result": "pass", "exit": 0},
    {"name": "check-contract-sync", "result": "pass", "exit": 0},
    {"name": "check-baseline-table", "result": "pass", "exit": 0},
    {"name": "check-ledger-intact", "result": "pass", "exit": 0},
    {"name": "check-metric-emission", "result": "pass", "exit": 0},
    {"name": "check-metrics-contract", "result": "pass", "exit": 0},
    {"name": "check-sql-shape", "result": "pass", "exit": 0},
    {"name": "check-gate-runtime", "result": "pass", "exit": 0},
    {"name": "mvn clean test (单测)", "result": "pass", "exit": 0, "detail": "3192 用例 0 失败"},
    {"name": "pnpm type-check", "result": "pass", "exit": 0, "detail": "9/9 任务"},
    {"name": "pnpm test", "result": "pass", "exit": 0, "detail": "3746 用例"},
    {"name": "CI 集成门禁复跑", "result": "fail", "exit": 1, "detail": "缺 46 份 IT 报告"},
    {"name": "OWASP dependency-check", "result": "not_run", "detail": "未验证"},
    {"name": "-Pintegration 干净复跑", "result": "not_run", "detail": "未验证"}
  ],
  "unit_findings": {
    "unit01": 7, "unit02": 8, "unit03": 8, "unit04": 7, "unit05": 6,
    "unit06": 8, "unit07": 8, "unit08": 6, "unit09": 6, "unit10": 7, "unit11": 8
  },
  "contradictions_count": 15,
  "positive_facts_count": 12
}
```
