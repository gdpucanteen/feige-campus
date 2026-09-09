# 文档审计报告（docs-audit）— 2026-09-09

- 审计对象：README.md、AGENTS.md、.env.example、docs/ 全部 21 份文档、docker/monitoring/README.md、k8s/ 说明与脚本、根目录历史审计报告（AUDIT-REPORT*.md、code-review-report、覆盖率提升报告）、audit-findings/ r01~r19 与 v2-d1~d5
- 代码基线：commit `d012df4`（fix(mini): 二轮复审修复+跑腿支付闭环接线）
- 审计方式：逐份通读文档 → 对每条"现状断言"在当前工作树中用 grep/读码核对 → 记录 文档:行 与 代码事实
- 约束：只读审计；本文件为唯一产出，未修改任何现有文档

---

## 0. 结论摘要

| 表 | 数量 | 说明 |
|---|---|---|
| A 表（已过时/与代码矛盾） | 12 | 其中 3 项为"引用不存在的文件/命令"，4 项为"时间点快照被误当现状" |
| B 表（上线必需缺失文档） | 6 | 全部无替代物，属于发布阻断级缺口 |
| C 表（值得新增的开发者文档） | 6 | 不阻断上线，但直接影响交接与迭代效率 |

**上线前必须补的 3 份文档**：B-02《发布与回滚手册》、B-03《数据库迁移说明（V1~V33 + sharding）》、B-05《已知问题与运维事项手册》。

---

## 1. A 表：已过时 / 与代码矛盾的文档段落

| 编号 | 文档:行 | 文档现状（引用） | 代码事实（核对依据） | 严重度 | 处置建议 |
|---|---|---|---|---|---|
| A-01 | README.md:68、README.md:81、AGENTS.md:226 | 引用 `交接文档.md`（"完整项目交接文档(安全审计/Bug清单/性能优化/部署指南)"） | 文件不存在（`ls 交接文档.md` → No such file；全仓 find 无命中）。README/AGENTS 的文档索引第一条即死链 | 高 | 删除引用，或以本次 B/C 表新文档群替代其职责 |
| A-02 | README.md:17-21、AGENTS.md:76 | 后端启动：`cd server && mvn spring-boot:run`（"默认端口 8082"） | server/pom.xml:17 为 `<packaging>pom</packaging>` 聚合工程；spring-boot-maven-plugin 仅注册在 feige-web/pom.xml:121。在 server/ 根执行 `mvn spring-boot:run` 会因插件前缀无法解析到 pom 工程而失败 | 高 | 改为 `mvn spring-boot:run -pl feige-web -am`（或 `cd server/feige-web && mvn spring-boot:run`）；端口 8082 与 application.yml:2 一致，无矛盾 |
| A-03 | docs/论坛功能PM审查报告-2026-09-06.md:9-14（TL;DR）、44-91（P0-1~P0-10） | "出现了新一代断链……其中 3 个是 bug 级"；P0 十项断链（投票不可用/审核状态码冲突/板块详情断链/私密字段空架/图片机审是桩/人审队列无消费/推荐未接线/版主无 UI/热帖库无页/话题计数恒 0） | 十项在 09-07~09-09 提交中已全部落地：① 投票 `content-detail/index.vue:42` 已挂 VotePanel + `services/api/auxiliary.ts:22-24`；② `AIContentModerationService.java:78,97` 改用 `ContentState.PENDING_REVIEW/TAKEN_DOWN`，`admin review.vue:105` 查 `state:2`；③ `package_misc/pages/plate-detail/` 已存在；④ `ContentServiceImpl.java:411,621-623,694` 读取过滤 visibleRange；⑤ `WeChatContentModerationService.java:180` 落地 mediaCheckAsync；⑥ `ManualReviewQueueWorker.java` 已存在；⑦ `ContentServiceImpl.java:345` `"recommend".equals(requestType)`；⑧ `composables/useContentModeration.ts`；⑨ `admin/views/content/hot-posts` + api/modules.ts；⑩ `ContentServiceImpl.java:207-213` postCount 回写 + search 页渲染 `topic.count` | 高（文档结论已整体失效） | 在报告头部加"2026-09-09 状态注记：P0 十项已于 09-07~09-09 批次修复，P1/P2 仍有效"，避免误导后续排期 |
| A-04 | docs/authoritative-audit-report-2026-09-03.md:18、256-258；docs/complete-bug-inventory-2026-09-03.md:11 | "feige-web 编译失败 11 处；管理端 vue-tsc 3148 行错误；API 扫描 17 条断链"；"### P1-08 后端没有测试文件：扫描 server 三模块 src/test 得到 0 个文件" | 当前 server/src/test 存在数百个测试（如 AdminOpsServiceTest 573 行、PaymentServiceImplCoverage2Test、9 个 admin Controller 新增测试等）；score-update-2026-09-04.md 记录 Maven 全量回归 0 失败、admin Vitest 1112 用例、mini Vitest 900 用例；编译与 vue-tsc 均已清零（remediation-progress-2026-09-04） | 高（作为"现状"引用时严重失真） | 文档头部加显式"时间点快照（2026-09-03），不代表当前状态"声明；P1-08 等已被推翻的条目加删除线或注记 |
| A-05 | docs/p0-remediation-progress-2026-09-03.md:32（49/100）、docs/remediation-progress-2026-09-04.md:29（66/100）、docs/score-update-2026-09-04.md:36（92/100） | 三份评分文档并存（49→66→92），互不引用；92 分之后又发生五轮 Bug 修复批次（README 第五轮 83~100 号）、两轮全库审计（audit-findings r01~r19、v2-d1~d5）及其修复，评分无后续更新 | 读者无法判定"哪个分数/哪份阻塞清单是最终事实"；audit-findings/ 目录也不在任何文档索引中 | 中 | 补一份"质量状态终版"页（可从 score-update + v2 统计节提炼），并在三份旧文档顶部互相链接"已被 X 取代" |
| A-06 | .env.example:8、:178 | "BUG-20修复: 删除无任何代码消费的幽灵变量（… WORKER_ID …）" | `application-sharding.yml:260`（feige-web）与 `:244`（feige-service）读取 `${WORKER_ID:1}`（雪花 workerId）。有默认值不配也能跑，但"无消费方"表述已失实；sharding profile + 多实例部署时必须配置否则 ID 冲突 | 中 | 从"幽灵变量"清单中移除 WORKER_ID，并在 sharding 分节补一句"多实例部署须配置" |
| A-07 | docker/monitoring/README.md:17、:45、:46 | "监控栈架构 (10 个容器)"；"5 块仪表盘自动加载"；"16 条告警规则" | `grafana/dashboards/` 实际 6 个 JSON（overview/blackbox/business/infra/loki-alerts/mysql-redis）；组件表列出 9 个容器（缺 mysqld-exporter? 已列 MySQL Exporter，故标题 10 与表格 9 不符）；告警规则数未随 alerts.yml 变更同步 | 低 | 重新计数并更正；建议补一行"以 provisioning 目录实际文件为准" |
| A-08 | AGENTS.md:11 | 技术栈"数据库：MySQL 8.4 + Redis 7.4 + Elasticsearch 8.17" | docker-compose.yml:141 还有 `rabbitmq:3.13-management-alpine`（支付回调/ES 索引/通知/AI 审核/DLX 五类队列都依赖），技术栈未提 RabbitMQ；CI 还有 SonarQube（sonar-project.properties）与 ZAP 扫描（.github/workflows/zap-scan.yml） | 中 | 技术栈行补 RabbitMQ 3.13；消息队列是支付与审核的关键链路，交接必知 |
| A-09 | AGENTS.md:24-31 | packages/ 列表仅 i18n、page-renderer-schema、shared-types、ui 四个 | 实际存在第五个 `packages/api-core`（前端 API 核心，admin/mini 共享请求层，见 apps/admin/src/api/core.spec.ts 引用） | 低 | 模块结构图补 api-core 一行 |
| A-10 | AGENTS.md:90 vs .env.example:89-91 | AGENTS.md：`docker compose up -d mysql redis elasticsearch`；.env.example："启用 ES: docker compose --profile es up -d 并设置 ES_ENABLED=true" | docker-compose.yml:101-102 elasticsearch 挂 `profiles: ["es"]`。Compose v2 显式指定服务名会自动激活其 profile，故两条命令都能启动容器，但语义不同：不设 `ES_ENABLED=true` 时后端仍走 MySQL LIKE 降级。两处文档口径不一致，新人易误以为"起了 ES 容器 = 搜索用了 ES" | 中 | 统一为"--profile es + ES_ENABLED=true"双条件表述 |
| A-11 | AUDIT-REPORT.md（08-15）、AUDIT-REPORT-JAVA.md（08-16）、docs/code-review-report.md（08-16，283KB）、覆盖率提升报告.md（09-08，根目录） | 均以"权威/全维度报告"自居，无时间点快照声明；README/AGENTS 文档索引均未收录或标注为历史档案 | 其中的大量结论已被后续五轮修复 + 两轮审计推翻（如 code-review-report 时代的假 CRUD、PII 暴露等），但根目录未做任何"过期"标注，搜索时极易被当现状引用 | 中 | 每份顶部加一行"> 历史快照：截至 YYYY-MM-DD，后续修复见 audit-findings/ 与 README 修复记录"；根目录散落的 *.log / fix-b9*.ps1 / controller-map.txt 等建议移入未跟踪目录或清理（另行处理，非本文档任务） |
| A-12 | README.md:84-213 | 五轮修复记录（100+ 条 Bug 表）是 README 的主体内容，但没有指向 audit-findings/（24 份）与 docs/ 六份审查报告的任何交叉引用；"当前还有什么已知问题"在 README 中不可判定 | audit-findings/v2-d3 统计节仍列出 P1×6/P2×6（其中部分已在同 commit 修复，但无汇总页声明余量）；文档体系缺"入口 → 现状"路由 | 中 | README 文档节改为三层索引：当前状态（新）→ 变更日志（现有五轮表）→ 历史审计归档（docs/ + audit-findings/） |

补充核对（无矛盾，供信任）：.env.example 覆盖 application.yml 全部 73 个 env 引用（脚本比对 0 缺失；ES_APP_PASSWORD/FEIGE_APP_PASSWORD/MYSQL_* /GRAFANA/VITE_API_BASE 为 compose/监控栈专用，合理）；AGENTS.md 的 `mvn test -Dgroups=integration`、`spotbugs:check -Pci`、`dependency-check` 均与 pom 一致；README:36-54 sharding 前置条件章节为近期新增，内容与 `V_sharding_001`、`application-sharding.yml` 分片列一致。

---

## 2. B 表：缺失的关键文档（上线必需）

| 编号 | 文档（建议路径） | 为什么是上线阻断级 | 内容来源（可直接提炼） |
|---|---|---|---|
| B-01 | `docs/operations/ENVIRONMENT.md` — 全量环境变量说明 | 生产配置 70+ 变量，现仅 .env.example 注释式散落；无"必填/可选、默认值、影响面、生成命令"矩阵；k8s `backend-configmap/secret` 与 compose 的变量一致性无说明；`scripts/check-env-consistency.sh` 存在但无人知如何用 | .env.example 全文改写为表格；docker-compose.yml 各 service environment 段；k8s/base/backend-configmap.yaml、backend-secret.yaml |
| B-02 | `docs/operations/RELEASE-AND-ROLLBACK.md` — 发布与回滚手册 | 蓝绿部署（scripts/blue-green-deploy.sh、blue-green-rollback.sh、docker-compose.blue/green.yml、nginx-blue-green.conf）与 K8s 双轨（overlays/staging+production、canary-deployment.yaml、verify-deploy.sh 8 步校验）全部零文档；回滚窗口（脚本保留旧环境 10 分钟）、健康检查路径 /actuator/health 等关键参数只存在于脚本内 | 脚本头注释（已写明 7 步流程）；r19-infra.md 部署配置节；v2-d1 复查表 |
| B-03 | `docs/operations/DATABASE-MIGRATIONS.md` — V1~V33 + V_sharding_001 迁移说明 | 33 个 Flyway 迁移 + sharding DDL + docker/mysql/init/02~06 SQL 三套并存，"新库走哪条路、init SQL 与 Flyway 职责边界、哪个先执行"无任何文档；V20/V25/V32 为 information_schema+PREPARE 动态 DDL（全表 collation 转换），执行时长/锁风险需评估说明；V33（refund_num 加宽）是最新资金字段变更；回滚策略（check-migration-consistency.mjs 强制最新迁移有回滚）无说明 | 各 V*.sql 文件头注释；docs/migration-localization-and-score-2026-09-03.md 第三节（迁移残留 10 条）；v2-d1 复查表 V32/U32 行；README:36-54（sharding 四步，应收编） |
| B-04 | `docs/api/ADMIN-API-CHANGES.md` — 管理端接口清单与新接口变更说明 | 近两个 commit（e59da45、a091c12）新增/扩展 8 个管理端控制器：AdminInviteCodeController、AdminMonitorController、AdminPartyController、AdminScoreController、AdminSevenDayController、AdminTaskOrderController（新增）+ AdminRewardController、AdminSecondhandController（扩展）；admin 侧 api/modules.ts 同步接线。无接口清单、无权限级别说明、无"对外承诺"文档；`scripts/export-openapi.sh` 存在但未形成产物 | 控制器源码 @RequestMapping 注解；commit e59da45/a091c12 改动清单；audit-findings/v2-d4-admin.md |
| B-05 | `docs/operations/KNOWN-ISSUES-OPS.md` — 已知问题与运维事项手册 | 两轮审计留下大量"需要运维动作/人工介入"的事项，目前散落在 24 份报告里，无人汇总：密钥轮换、RabbitMQ 队列参数变更需删队列重建、PAYMENT_DLX/TRANSFER_RECONCILE"仅人工"补偿记录的处理 SOP、二手 ES 索引全量重建、sharding 启用前置、教务系统 HTTPS 破坏性默认、HTTP_SSL_INSECURE 生产禁令等（详见第 4 节清单） | r09-web-controllers.md:44（轮换密钥）；v2-d1:97,116（sharding 迁移步骤、队列重建维护窗口）；v2-d3:105-141（D3-07/08/09/11/12 人工对账与补偿）；r06:96（ES 重建）；v2-d2:150-151（D2-10 发布说明义务）；.env.example:102-105 |
| B-06 | `docs/LAUNCH-CHECKLIST.md` — 正式上线检查清单 | 本文第 4 节为草案，需评审后定稿为可勾选文档，作为发布门禁的执行载体 | 本文第 4 节 + audit-findings 各报告"统计"节 |

---

## 3. C 表：值得新增的开发者文档

| 编号 | 文档（建议路径） | 内容要点 | 现成素材 |
|---|---|---|---|
| C-01 | `docs/dev/ARCHITECTURE.md` — 架构文档（文字版架构图） | 分层（common→service→web）；请求链路 nginx→backend→MySQL/Redis/ES；MQ 拓扑（payment 回调、ES 索引、通知、AI 审核、DLX 五类队列 + ACK 模式差异：AI 队列 AUTO、其余手动）；WebSocket 双通道（chat/remind）+ SessionRegistry；sharding 数据流（逻辑表→16/8 分表）；多租户（TenantLine + IGNORE_TABLES 白名单机制） | v2-d1 复查表（RabbitMQConfig/CacheConfig/WebSocket 行）；application-sharding.yml；MybatisPlusConfig |
| C-02 | `docs/dev/MODULE-MAP.md` — 模块地图 | 后端 10 个业务域 → 域内 entity/mapper/service/controller 对应表；admin 62 视图/59 路由清单；小程序主包 + 7 分包（package_ai/errand/misc/trade…）与 services/api/ 模块对应；packages 五包职责 | 根目录 controller-map.txt（84KB 原始扫描，可提炼）；docs/authoritative-audit-report 第二节功能清单 |
| C-03 | `docs/dev/LOCAL-SETUP.md` — 本地启动指南 | 后端裸跑（dev profile 全默认值可直接起，见 README:20 前提说明）vs compose dev（docker-compose.dev.yml 暴露 3306/6379/9200/15672/8082）；ES 可选启用双条件；小程序 dev.ts/prod.ts 的 TARO_APP_API 硬编码机制（.env.example:172-177 说明的扩展方向）；微信开发者工具 appid（project.config.json）；常见故障（端口 8082、Maven 本地仓库权限——docs/p0-remediation 曾踩坑） | docker-compose.dev.yml；apps/mini-program/config/*.ts；AGENTS.md 常见问题节 |
| C-04 | `docs/dev/TESTING.md` — 测试如何跑 | 三端命令（mvn test / -Dgroups=integration / turbo test / vitest / playwright）；门禁脚本索引（scripts/ 下 20+ 检查器：check-api-route-sync、check-api-types、check-migration-consistency、check-pii-masking、check-public-api、check-html-sanitizer、p0-gate、security-gate、regression-guard、audit-test-quality 等，目前零文档）；覆盖率工具（jacoco-*.cjs 系列）与覆盖率提升报告.md 的衔接 | scripts/ 目录；docs/bug-prevention-guide*.md；覆盖率提升报告.md |
| C-05 | `docs/dev/CONVENTIONS-UPDATE.md` — 开发规范手册增补 | docs/开发规范手册.md（分层/CAS/Redis null 检查）已优秀但止于 08 月；需增补：两轮审计固化的新规则（DTO 收口防 Mass Assignment、afterCommit 远程调用模式、"仅人工"补偿类型、枚举状态码单一权威来源、IGNORE_TABLES 白名单流程） | audit-findings r01~r10 各"修复"节；README 五轮修复表的高频模式 |
| C-06 | `packages/api-core/README.md` | api-core 包零文档；其缓存隔离（按 token 指纹+school）、请求去重、401 刷新队列等行为是两端的隐形契约 | v2-d4 BUG-1/后续修复说明；score-update-2026-09-04 缓存隔离段落 |

---

## 4. 上线检查清单（Launch Checklist 草案）

> 来源标注：[r##]=audit-findings/r##*.md，[v2-##]=二轮报告，[PM]=论坛功能PM审查报告，[env]=.env.example，[score]=docs/score-update-2026-09-04.md（92 分时明确列出的"最后 8 分"阻塞项）。

### 4.1 功能

- [ ] 门禁四件套全绿：`node scripts/check-api-route-sync.mjs`（0 断链）、`check-api-types.mjs`（0 违规）、`check-mini-program-bugs.mjs`、`check-frontend-bugs.mjs` [score]
- [ ] `node scripts/check-migration-consistency.mjs` 通过（V1~V33 版本连续、最新迁移有回滚）[score]
- [ ] 后端全量 `mvn test` 0 失败（以 09-08 基线后重跑为准）；admin / mini Vitest 全量通过；admin Playwright e2e 通过 [score]
- [ ] 论坛 P0 十项端到端验收（投票可投、审核页查出真待审、板块可点进、私密帖真私密、图片有机审回调、人审队列有消费、推荐流服务端出、版主可操作、热帖库可运营、话题计数回写）[PM→已修复，需验收]
- [ ] 跑腿支付闭环真机回归：发布→支付（CLAIM 认领）→接单→完成→骑手入账 [v2-d3 D3-06 → d012df4 接线]
- [ ] 二手担保闭环回归：支付→escrow→确认收货→打款；管理员强制放款含真实打款 [r06 / v2-d3 D3-11（P2-11 已修）]
- [ ] 8 个管理端新接口逐一联调（邀请码/监控/组局/积分/七日/任务单/二手/赏金），并核对 admin 页面按钮可见性与权限 [e59da45 / a091c12 / v2-d4]
- [ ] 小程序重构页面回归：ai-chat（SSE/中断）、errand-publish（支付）、lottery、recharge、sign-up、plate-detail、content-detail（点赞数/收藏初始化）[d012df4 / r14-r17]
- [ ] V33 迁移后多次部分退款场景验证（refundNum 加宽）[V33 / v2-d3 D3-03]
- [ ] 多次重复支付/退款/转账回调幂等回归（PaymentCallbackConsumerIdempotencyTest 通过 + 沙箱实测）[score 阻塞(2)]

### 4.2 安全

- [ ] .env 全部为生产新值，逐项核对无样例残留（JWT 双 secret、PHONE_HMAC_SECRET、RSA_PRIVATE_KEY、DB/Redis/ES/RabbitMQ 密码、OSS、SMS、COZE、WECHAT_API_V3_KEY、SCHOOL_ENCRYPT_AES_KEY、MYSQL_MONITOR_PASSWORD、GRAFANA_ADMIN_PASSWORD）[env]
- [ ] 排查并轮换历史可能泄露的密钥（微信 AppSecret、Coze AI Key——曾可经配置接口读出）[r09-BUG-1 建议 4]
- [ ] `PAYMENT_CALLBACK_IP_WHITELIST` 已配置（生产必填）[env:152-154 / r19]
- [ ] `TRUSTED_PROXY_PREFIXES` 已按 nginx/ingress 拓扑配置（ClientIpUtils 防伪造依赖它，admin-login/sms/payment 限流才真实生效）[r01 / r10 / r19 / env:110-113]
- [ ] `SPRINGDOC_ENABLED=false`（生产）[env:156-158]
- [ ] ES 若启用：HTTPS + trustStore 信任证书，禁止长期 `HTTP_SSL_INSECURE=true`（仅限自签开发场景）[env:102-105]
- [ ] ProductionSecurityValidator / matchesProfiles("prod") 在 prod 与 prod,sharding 两 profile 下均通过 [v2-d1 复查表]
- [ ] `/api/internal/**` 维持 denyAll 确认 [authoritative-report P1-07 / v2-d1]
- [ ] 微信消息推送回调 POST /v1/wx/push 验签生效（图片机审回调依赖，伪造回调=恶意下架他人帖）[r09-BUG-2 / PM P0-5]
- [ ] zap-scan 工作流对预发环境完整跑一轮 [.github/workflows/zap-scan.yml]
- [ ] `mvn dependency-check:check` + `pnpm security:audit` 通过 [pom:474 / package.json:23]
- [ ] `node scripts/check-pii-masking.mjs` 通过；骑手/认证等接口返回最小 VO 抽查 [r04 / complete-bug-inventory P0-10]
- [ ] admin-login / sms-send / payment 等限流在真实 IP 下生效验证 [r01-BUG / r10]

### 4.3 性能

- [ ] V19/V24 性能索引迁移已在类生产数据量下执行，核心 SQL explain 抽查 [V19/V24]
- [ ] V25 全表 collation 转换的执行窗口与锁影响评估（动态 DDL 无在线变更预算）[migration-localization 三.4]
- [ ] ES 启用决策落地：启用则 `--profile es` + `ES_ENABLED=true` + create_es_user.sh + 索引初始化 + **feige_secondhand 索引写入/全量重建任务确认**；不启用则确认 LIKE 降级压测可接受 [r06-BUG-15 / env:89-96]
- [ ] RabbitMQ：从旧环境升级时 payment 队列参数变更需"删队列重建"的维护窗口已排期 [v2-d1 复查表]
- [ ] AI 审核队列消费不积压（aiListenerContainerFactory AUTO ACK 验证；历史积压消息清理）[r10-BUG-1 修复确认]
- [ ] MySQL 慢查询日志目录可写（`install -d -o 999 -g 999 ./logs/mysql` 或等效）[r19:248]
- [ ] 监控栈告警阈值复核（Prometheus rules 16 条 + Grafana alerts），黑盒探针覆盖 api/域名证书 [docker/monitoring/README]
- [ ] 备份恢复演练一次：docker/backup.sh 或 k8s backup-cronjob → 恢复到干净库并校验行数 [k8s/base/backup-cronjob.yaml]
- [ ] 核心链路压测：feed/详情/搜索/支付回调（score 阻塞(3) 真实中间件契约测试的一部分）[score]

### 4.4 运维

- [ ] 发布轨道选型并各演练一次：compose 蓝绿（deploy/rollback 脚本，旧环境保留 10 分钟回滚窗）或 K8s（staging→production overlay、canary、verify-deploy.sh 8 步）[scripts/ / k8s/]
- [ ] Flyway 从空库 V1→V33 全量 dry-run + V33 回滚演练，行数/索引断言 [score 阻塞(1)]
- [ ] sharding 策略声明：默认不启用；如启用严格按 README:36-54 四步（建分表→按 HASH_MOD 迁移存量→停写/双写→校验行数→切 profile），并设 `SHARDING_CONSISTENCY_CHECK_ENABLED=true` 观察期、多实例配置 WORKER_ID [v2-d1 SHARD / env:132-133]
- [ ] "仅人工"资金补偿 SOP：PAYMENT_DLX 与 TRANSFER_RECONCILE 记录的人工复核入口与处理流程（findPending 已排除，不会自愈，必须人工闭环）[v2-d3 D3-07/09 → PaymentServiceImpl:1736,2136 已落库]
- [ ] 对账扫描确认：REFUNDING 提现单超时、FINISHED 跑腿单未入账、escrow=1 未打款的兜底任务是否已实现；未实现则写入 B-05 已知问题 [v2-d3 D3-08]
- [ ] PENDING 支付单锁死商品的释放上限策略确认（关单 closeOrder 或超时释放）[v2-d3 D3-12]
- [ ] 定时任务清单化并确认 @SchedulerLock 生效（PaymentScheduledTasks、PaymentCompensation 5 分钟重放、UserScheduledTasks、autoConfirmEscrow 7 天）[v2-d2 复查表]
- [ ] 日志体系：LOG_LEVEL、Sentry DSN、Loki/Promtail 采集验证、日志轮转 [env:107-108,162]
- [ ] 教务系统对接：HTTP 教务地址 + 未配 rsa 模式的存量部署升级会 SERVICE_UNAVAILABLE（有意破坏性默认），发布说明醒目标注三个处置选项 [v2-d2 D2-10]
- [ ] 回滚演练：按 B-02 手册真实回滚一次（不是纸面推演）

### 4.5 合规

- [ ] 隐私政策/用户协议 config 键（privacy*）配置且小程序可读 [r07 CommonApi 白名单]
- [ ] 未成年人模式（minor_* 配置键）启用状态明确 [CommonApiController 白名单 / v2-d1 复查表]
- [ ] UGC 治理闭环：文本 msgSecCheck fail-closed、图片 mediaCheckAsync 回调联通（需在微信后台配置消息推送 URL/Token）、人审队列处理 SLA、举报→下架→通知举报人 [PM 三/七 / r09]
- [ ] 账号注销与冷静期行为确认（PII set-null、refreshToken 吊销、冷静期不可登录）[v2-d2 复查表]
- [ ] 数据保留策略成文：loginrecord 分表保留、Analytics Redis TTL 7 天、备份保留周期 [migration-localization 二/三]
- [ ] 域名与证书：api.feige-campus.com 证书有效且被 blackbox 监控；WECHAT_NOTIFY_URL/REFUND/TRANSFER 三回调域名与实际一致 [env:59-61]
- [ ] 微信支付商户资质：证书路径/序列号/V3Key 与商户平台一致，回调域名已加白 [env:53-62]
- [ ] 短信签名与模板已报备通过（SMS_ALIYUN_SIGN_NAME=肥哥校园）[env:123-130]
- [ ] 发布说明包含 v2-d2 D2-10 破坏性默认与 RabbitMQ 队列重建窗口两项强制披露

---

## 5. 文档更新方案（按文档 → 二级标题结构）

### 5.1 修订现有文档

**README.md**
- ## 快速开始（保留；修正后端启动命令为 `-pl feige-web -am`；ES 启用补"双条件"）
- ## 项目结构（packages 补 api-core；删除交接文档.md 行）
- ## 文档（重写为三层索引：当前状态 → 变更日志 → 历史审计归档 docs/ 与 audit-findings/）
- ## 深度审计与修复记录（五轮表格保留为变更日志，节首加"以下为历史批次记录"）
- ## 已知问题与运维事项（新增，一段式摘要 + 指向 B-05）

**AGENTS.md**
- ## 技术栈（补 RabbitMQ 3.13；数据库行加 Flyway V1~V33）
- ## 项目结构（packages 补 api-core；相关文档节删 交接文档.md，补 docs/operations/ 与 audit-findings/）
- ## 构建和运行命令（后端启动命令修正；补门禁脚本四件套一行）
- ## 模块职责（补 packages/api-core；补 mq/ 五类队列说明）
- 其余（约定/测试策略）与代码一致，不动

**.env.example**
- 头部注释（BUG-20 清单中移除 WORKER_ID）
- 新增分节"===== Sharding（可选）====="：WORKER_ID 说明 + 指向 README sharding 节与 B-03
- SHARDING_CONSISTENCY_CHECK_ENABLED 注释补"启用 sharding 观察期建议 true"

**docker/monitoring/README.md**
- ## 监控栈架构（更正容器数与仪表盘数，注明"以 provisioning 目录为准"）
- ## 快速启动（补与根 .env 的 MYSQL_MONITOR_PASSWORD/GRAFANA_ADMIN_PASSWORD 一致性提醒）
- 其余保留

**docs/论坛功能PM审查报告-2026-09-06.md**
- 文档头部加"## 2026-09-09 状态注记"（P0 十项已修复对照表可直接取自本文件 A-03 的证据列；P1/P2 与第七、八节仍有效）

**历史审计报告组**（AUDIT-REPORT*.md、docs/authoritative-*、complete-bug-inventory、p0/remediation/score 四份进度文档、code-review-report）
- 每份头部插入统一模板：`> 历史快照（YYYY-MM-DD）。其中的编译/测试/断链/评分数字不代表当前状态；当前状态见 audit-findings/docs-audit.md 与 README 文档节。`（无需改正文）

### 5.2 新建文档章节结构

**B-01 docs/operations/ENVIRONMENT.md**
- ## 变量总表（名称/必填性/默认值/影响面/生成命令）[源: .env.example 全文改写]
- ## 数据库与连接 [源: env MySQL 分节 + compose]
- ## 密钥与证书（JWT/HMAC/RSA/AES/V3Key/证书路径）[源: env + r09 轮换建议]
- ## 中间件（Redis/ES/RabbitMQ，含 --profile es 双条件）
- ## 外部服务（微信/支付/OSS/SMS/Coze/教务）[源: env + v2-d2 D2-10]
- ## compose 与 k8s 的变量注入对照 [源: docker-compose.yml + k8s/base]
- ## 一致性校验（check-env-consistency.sh 用法）

**B-02 docs/operations/RELEASE-AND-ROLLBACK.md**
- ## 发布轨道总览（compose 蓝绿 vs K8s，选型建议）
- ## 发布前置检查（指向 LAUNCH-CHECKLIST）
- ## Compose 蓝绿发布流程（7 步，deploy 脚本注释提炼）
- ## 蓝绿回滚流程（10 分钟窗口 + rollback 脚本）
- ## K8s 发布（staging/production overlay、canary、verify-deploy.sh 8 步）
- ## 数据库变更的发布顺序（先迁移后切流；指向 B-03）
- ## 失败场景与应急预案（健康检查失败自动回滚、Nginx upstream 切换失败）

**B-03 docs/operations/DATABASE-MIGRATIONS.md**
- ## 迁移机制总览（Flyway 唯一权威 + init SQL 的边界）
- ## V1~V33 迁移清单表（版本/主题/风险级别/是否动态 DDL）[源: 文件名+各文件头注释；V32/V33 说明取自 v2-d1 复查表]
- ## docker/mysql/init 与 Flyway 双轨说明（01~07 各脚本职责）
- ## 高风险迁移操作指南（V20 动态 DDL、V25 全表 collation、V32 幂等 ALTER）
- ## 回滚策略（最新迁移回滚约定 + check-migration-consistency.mjs）
- ## Sharding 迁移专节（收编 README:36-54 四步 + 一致性校验 + WORKER_ID）[源: README + v2-d1]

**B-04 docs/api/ADMIN-API-CHANGES.md**
- ## 管理端接口总览（按域分组清单，权限级别标注）[源: controller/admin/ 23 个控制器扫描]
- ## 2026-09 第二批新增接口（8 个控制器的路径/方法/参数/权限）[源: commit e59da45/a091c12]
- ## 前端接线对照（api/modules.ts ↔ Controller）[源: a091c12]
- ## OpenAPI 导出与维护（export-openapi.sh 用法）

**B-05 docs/operations/KNOWN-ISSUES-OPS.md**
- ## 资金类人工介入 SOP（PAYMENT_DLX / TRANSFER_RECONCILE / 重复支出对账）[源: v2-d3 D3-07/08/09]
- ## 队列运维（AI 队列 ACK 模式、payment 队列重建窗口、DLX 告警阈值）[源: r10 / v2-d1]
- ## ES 运维（索引重建、降级行为、APP 账号）[源: r06 / env]
- ## Sharding 运维（启用前置/观察期/回滚）[源: README/v2-d1]
- ## 密钥轮换规程 [源: r09]
- ## 已知未修问题登记簿（v2 各报告统计节余量项，逐条标注 修复中/已修/接受风险）

**B-06 docs/LAUNCH-CHECKLIST.md**：直接采用本文第 4 节，评审后勾选。

**C-01~C-06**：按第 3 节内容要点建立骨架即可，素材列已给出，均可在不新写分析的前提下从现有材料提炼。

---

## 6. 汇总

- **A 表：12 项**（高严重 4：A-01 死链、A-02 启动命令、A-03 论坛 PM 报告整体失效、A-04 审计机器证据失效）
- **B 表：6 项**（全部为上线必需）
- **C 表：6 项**（开发者体验类）
- **上线前必须补的 3 份文档**：
  1. **B-02《发布与回滚手册》** — 两套发布轨道零文档，回滚是资金类系统的生命线；
  2. **B-03《数据库迁移说明（V1~V33 + sharding）》** — 33+1 个迁移与三套建表路径并存，升级行为不可预测是最大部署风险；
  3. **B-05《已知问题与运维事项手册》** — 两轮审计的"待运维"事项（密钥轮换、队列重建、人工补偿 SOP、对账缺口）目前散落在 24 份报告中，不汇总就等于没交代。
