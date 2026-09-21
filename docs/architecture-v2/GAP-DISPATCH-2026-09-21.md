# V2 缺口派发清单（2026-09-21 独立复验）

> 依据：`docs/FEIGE-CAMPUS-V2-MASTER-EXECUTION-PLAN.md`（下称"主文档"）。
> 本清单只列**未达成项**及其可证伪判据；已达成项不重复登记。
> 基线：分支 `codex/v2-foundation`，复验起始 HEAD=`63117d2e`（成文时 HEAD 已前进到 `c37bb208`，
> 并行会话在写，读数按 §0 标注的时点解释）。工作树当时另有 21 个文件在飞未提交。

## 0. 本轮亲自复验的读数（不是引用台账旧数）

| 命令 | 实测 | 时点 |
|---|---|---|
| `mvn -B -ntp test`（server-v2 全 reactor） | BUILD SUCCESS，**1667 例 / 0 失败 / 0 错误**，3:16 | HEAD `63117d2e` + 工作树 |
| `mvn -B -ntp test -Pintegration` | BUILD SUCCESS，**feige-bootstrap 183 例 / 0 红 / 2 条 `@Disabled` 跳过**，16:22 | 同上；docker 29.8.0 |
| `node scripts/v2/assert-v2-only.mjs` | 1036 文件 / hits=0 / exempted=7 | 同上 |
| `node scripts/v2/check-schema-catalog.mjs` | 28 迁移 / 110 表 / problems=0 | 同上 |
| `node scripts/v2/check-contract-sync.mjs` | 116 操作 / 88 路径 / 未登记差异 0 | 同上 |
| V1 侧 `check-api-route-sync` / `check-api-types` / `check-migration-consistency` / `check-pii-masking` | 退出码均 0（migration 读到 V61） | 同上 |
| `docker build -f docker-v2/backend/Dockerfile` | **构建成功**，镜像 402MB；产物 `BOOT-INF/classes` 下只有 `com/feige/v2`，`com/feige/{service,web,common}` 命中 **0** | 本轮首跑（验证镜像已删除） |

**结论口径**：Task 0~13 的底座是真的，门禁今天复验仍绿；主文档**没有做完**——Task 15~17 零进度
（Task 14 于同日按 §0A.3 作废），且 0~13 内部有一批"schema/端口已建、实现与出口未建"的半落地项（§B）。
按主文档 §6 规则，当前为 **NO-GO**。

## A. Task 14~17：一次性切换链未做（2026-09-21 更新：Task 14 已作废，链子缩短一级）

> **口径变更**：技术负责人确认 **V1 库内只有演示数据，没有要迁移的历史事实**，主文档新增 §0A.3 记此决策。
> 因此 **Task 14 整段作废**（下表 A-14 行随之作废，不再派发），A-15 的输入从"生产脱敏快照"改为
> "V2 空库 + 造的样本数据"。作废只免数据面：故障注入、回调重复、退款并发、跨校越权、消息重放、
> ES 重建、客户端强更、支付回调切换与 24 小时值守，**一条不删**。

主文档点名的交付物逐个 `-e` 探过，除 A-14 作废外**全部不存在**；`audit-evidence/` 只有 `task-0`~`task-13` 与 `w2/w7/w8`。

| # | 缺什么 | 判据（怎么算完成） | 硬前置 |
|---|---|---|---|
| ~~A-14~~ | ~~ETL 四脚本 + `DATA-MIGRATION-RUNBOOK.md` + `fixtures/` 脱敏样例~~ | **作废（主文档 §0A.3）**：无历史数据可迁。`historical_id_map`/`import_batch`/`import_table_checkpoint`/`import_variance` 四表已在 `check-schema-catalog.mjs` 登记为 `ETL作废` 孤儿表，随 A-17 一并删表或归档 | — |
| A-15 | `scripts/v2/compare-read-results.mjs`、`CUTOVER-RUNBOOK.md` | staging 以 V2 空库 + 样本数据走完：停写→回调切换→强更→核心交易→故障注入→快照恢复，每步留命令+输出；比较报告关键读模型/权限/账务差异 0（无 ETL，§0A.3） | staging 环境（当前不可达） |
| A-16 | `scripts/v2/decommission-legacy.ps1`、`DECOMMISSION-RUNBOOK.md`；`CLIENT_UPGRADE_REQUIRED` 的网关侧验收记录 | `-DryRun` 列出全部旧路由/任务/消费者/表/回调，未登记依赖 0；支付机构侧回调 URL 变更单 + 切换后旧 URL 不再进流量的读数（0A.1 禁双跑，这里是"切过去"而不是"两边收"） | 发布窗口 + 支付/客服/SRE 联合值班 |
| A-17 | `audit-evidence/task-17/source-retirement-manifest.md`；`server-v2`→`server`、`docker-v2`→`docker`、`k8s-v2`→`k8s`、两个前端 `src/v2` 收敛；V1 可运行实现删除 | 全新 clone 后 `pnpm install --frozen-lockfile && pnpm api:generate && pnpm test && pnpm build && mvn -q clean verify` 只能构建/启动 V2；`assert-v2-only` 的扫描根不再是 `mode=v2-tree` 而是全仓且 hits=0 | A-16 完成并 24h 值守 + 首个结算日对账 |

> 注意 `assert-v2-only.mjs` 当前以 `mode=v2-tree` 运行（只扫 V2 目录）。这在 A-17 之前是正确的，
> 但它**不能**被引用为"旧实现已清零"的证据——V1 本轮 `grep -rl @RestController server --include=*.java`
> 数到 **86** 个（矩阵 2026-09-18 记的是 82，已过期），端点 549 个（`check-api-route-sync` 本轮读数）。

## B. Task 0~13 内部的实现缺口（可与 A 并行；B-1/B-2 必须在 A-15 之前收口）

### B-1 外部系统适配：12 个端口只有拒绝式实现

端口与降级路径都已定义，缺 adapter。`feige-web` 主代码里 `CAPABILITY_NOT_CONFIGURED` 共 **49** 处。

| 端口 | 现状（`server-v2/feige-infrastructure/.../`） | 主文档要求 |
|---|---|---|
| 检索读 | `search/UnavailableSearchAdapter`（永远 `available()=false`，降级 MySQL 镜像） | 附录 A §5.5 官方 ES Client；Task 10 |
| 检索写 | `search/UnconfiguredSearchIndexAdapter`（503） | 同上 |
| 对象存储 | `storage/UnconfiguredBlobStorageAdapter` | Task 10 `OssMediaAdapter.java`（该文件不存在） |
| 媒体签名读 | `storage/UnconfiguredMediaAccessAdapter` | 同上 |
| 病毒扫描 | `mediascan/UnconfiguredVirusScanAdapter` | Task 10 步骤"病毒扫描" |
| 认证材料 | `storage/UnconfiguredVerificationEvidenceAdapter` | Task 4 "签名 URL + 独立 ACL"（自助学生认证因此到不了 `VERIFIED`，见台账 §48） |
| AI 网关 | `ai/UnconfiguredAiGatewayAdapter` | Task 10 AI/RAG/SSE |
| 通知渠道 | `db/platform/UnconfiguredNotificationChannelAdapter` | Task 10 通知 |
| 支付网关默认 | `money/port/UnconfiguredPaymentGateway`、`UnconfiguredCallbackSignatureVerifier`（默认 Bean，微信真实现另装配） | Task 7 |
| 内容缓存 | `UnconfiguredContentCacheAdapter`（get/put 直接抛）→ `GET /contents/{id}` 在无 Redis 环境恒 503 | 台账 §31.4 第 1 条待口径 |
| 在线状态 | `UnconfiguredPresenceGateway` | §5 私信/在线 |
| 转码 | 无 adapter；`media.transcode` 任务在 dispatcher 里登记为未接队列 | Task 10 转码 |

判据（逐条）：接真 adapter 后，**该 adapter 在 Testcontainers 真后端上有一条 IT**（上传→回读签名 URL 可下载；
发布→ES 有该 doc→`swapReadAlias` 后搜索命中；投毒样本被扫出并拒绝）；且降级路径仍保留一条 IT。
"ES 全量重建"要有真索引可证：删索引→rebuild→verify→catch-up 一次跑通并留 `IndexBuildRun` 记录。

### B-2 实时链路：V2 没有 WebSocket / SSE（附录 C Task P0-4 实质未做）

- `server-v2` 全仓无 `WebSocketHandler` / `SseEmitter` / `@ServerEndpoint`（只有 `feige-web/pom.xml:61` 的 websocket starter 依赖）。
- 契约声明 `GET /api/v2/ws/chat`（openapi.yaml:2125）与 `GET /api/v2/sse/remind`（:2140），**两条都在
  `scripts/v2/check-contract-sync.mjs:85-86` 的豁免名单里**，理由写"由 ws 通道实现使用"——那个实现不存在。
  ⇒ 契约门禁对这两条路由完全不设防，每轮"未登记差异 0"不包含它们。
- 跨实例路由：`infrastructure/realtime/InMemoryRealtimeDelivery.java:28` 注释"跨实例路由待 rabbit 传输轮"，
  他实例收件人直接落 `OFFLINE_QUEUED`。
- `reminder.due` 事件无生产者（`contracts/event/EventKind.java:41` + `V2EventBusinessHandlerConfiguration.java:36`）。
- V1 侧的 WS/SSE 实现（`server/feige-web/.../ws/*`、`controller/AIController`）按红线不得复用。

判据：修 `check-contract-sync` 的豁免语义——豁免只免"JSON 客户端调用点"，**不免"后端必须有对应处理器"**；
然后双实例真容器 E2E：REST 发送后在线端 2 秒内收到、重复事件不双投、推送异常不关闭发送者连接、
断网重连补齐、chat/remind 两队列互不串（附录 C P0-4 验收原文）。

### B-3 §5 功能清单里"schema 已建、代码与出口未建"的一族

这些表在 V2 迁移里存在且被 schema-catalog 登记为合规（所以 `problems=0` 会给人错觉），
但主代码里**零引用**（`grep -rl <表名> server-v2 --include=*.java`，排除 test 与 migration）：

| 能力（§5 原文） | 空壳表 | 出口 | 备注 |
|---|---|---|---|
| 活动报名 | `activity_signup` | 无 | `POST /api/v2/admin/activities` 硬 503（`V2AdminOperationController.java:254`）；`ActivityApplicationService` 不存在；`ACTIVITY_FEE` 结算类型除枚举/规划器外零调用方 |
| 抽奖 | `lottery_draw` | 无 | 无领域类 |
| 组局 | `party_group` / `party_member` | 无 | 无领域类 |
| 签到/打卡 | `clock_in_record` | 无 | 无领域类 |
| 积分奖励/兑换 | `score_entry` | 无 | `SCORE` 账本类型与 `SCORE_REDEEM` 结算已定义，无驱动用例 |
| 版主 | `board_moderator` | 无 | `POST /api/v2/admin/boards` 硬 503（:246） |
| VIP 权益 | `vip_subscription` | 无 | 表存在但**零写入方**；`VIP_PURCHASE` 结算无调用方 ⇒ 买了没有权益 |
| 候补/悬赏 | — | 无 | 表与代码都无 |

**失物招领是同一族的另一种形态**（领域与库都有、出口没有）：`content/domain/LostAndFoundInfo.java` +
`V12` 的 `lost_found_ciphertext/orientation` 列 + `JooqContentRepository`/`LostFoundJson` 都在，但
`openapi.yaml`、`feige-web`、两个前端 `src/v2` 里 `lostAndFound` **0 命中** ⇒ 从 HTTP 面写不进也读不出。

判据（这一族通用）：每条要有 (a) 契约里的路径与请求/响应 schema，(b) 一个 Application 用例的真实调用方，
(c) 一条真库 IT 证明资金/状态事实落地（VIP/积分必须有账本分录与权益行），(d) 前端至少一个页面调用。
**只有表不算交付**：建议给 `check-schema-catalog.mjs` 增加一条"孤儿表"检查——迁移里建的表若主代码零引用，
打印表名并计入告警，避免 110/0 这种读数继续掩盖它。

### B-4 §5 要求但 V2 完全没有出口的能力

| 能力 | 现状 |
|---|---|
| 学校创建/编辑/启用/禁用 | 契约只有 `/api/v2/auth/schools/switch` 与 `/api/v2/admin/schools/{id}/access-policy`（:278/:482）；无建改停路由 |
| 用户侧课表/课程资料/教师/题库 | 领域与仓储齐（`ScheduleApplicationService`、`Course/CourseSession/CourseMaterial/Teacher`、`JooqQuestionBankRepository`），**教务导入已接**（`POST /api/v2/admin/courses` → `importTerm`，控制器 :161/:173）；但学生侧无任何路由 |
| 管理端举报裁决 | `ReportApplicationService.decide()` 零生产调用方，契约无 `/admin/reports/**`（台账 §31.4 第 2 条已登记） |
| 管理端批量操作 | 契约无 batch/bulk 端点 |
| 管理端数据修复 | 完全没有 |
| 管理端导出 | 只建任务行，无 worker、无文件、无下载路由；`V2AdminOperationController.java:146-170` 自陈"今天没有任何一种格式会真的产出文件"，9 个取值中 4 个 503 |
| 天阙渠道 | §5/Task 7 要求"微信/天阙/虚拟渠道"。微信真实（`channel/WechatPayGateway` + V3 验签/加解密）；**天阙零实现**：契约有 `/api/v2/callbacks/tianque/pay`，`V2WalletController.java:142` 一律 503；所谓"备用渠道"是第二个微信商户号（`MerchantRouting`） |

判据：产品/PM 先给口径——上表哪些是本期必交付、哪些转 `DEFER` 并带期限。
`MIGRATION-MATRIX.md` 目前把它们全标 `REWRITE`（即本期交付），与实际不符。

## C. 门禁与流程缺口（不影响功能，但影响"能不能签字放行"）

| # | 问题 | 建议 |
|---|---|---|
| C-1 | 主文档 §3.1 的 `npm.cmd run check:generated`、`check:lint:strict`、`check:api-route-sync` 在 `package.json` 里**不存在**（现有脚本只有 `api:generate`/`test:contract`/`check:contract-sync`/`check:migrations`/`p0:gate` 等） | 要么补这三条脚本，要么改主文档 §3.1 的命令清单；不能留着让下一个人照抄必失败 |
| C-2 | §3.1 的 `mvn spotbugs:check -Pci` 全 reactor **跑不通**：停在 `feige-platform` 的 2 条 `EI_EXPOSE_REP`（`AiApplicationService$AiUsagePage`） | 台账已登记"切换前必须归零、不用豁免抹掉"；本清单只提醒它是唯一让后段模块拿不到读数的阻塞 |
| C-3 | `-Pintegration` 的"0 例也 BUILD SUCCESS"坑（11 模块里 10 模块 `Tests run: 0`）——`server-v2/pom.xml:178` 有注释但无强制 | 给 `run-e2e-suite.mjs` 之外再加一条断言：`-Pintegration` 汇总例数不得低于一个下限 |
| C-4 | 2 张 `@Disabled` P0 卡：`V2ConcurrencyGuardIT:149`（同键并发充值错误分类，**资金面**）、`V2EventBackedE2EIT:318`（无 ES 时每次发布产一条死信，归 B-1） | 主文档 §3.2 要求"P0 资金/实时链路为 0" ⇒ 这两条不关就是 NO-GO |
| C-5 | **`codex/v2-foundation` 没有 upstream、从未 push**：无 PR ⇒ 主文档 §2.1 强制交付模板无处填；附录 C §13 签字块全空；Task 0 的"PM/架构师/QA 签字"未填；`ci-v2.yml` 只触发 `main`/PR ⇒ 本分支一次 CI 都没跑过 | 推送 + 开 PR + 让 CI-V2 真跑一轮，是任何签字的前置 |
| C-6 | `MIGRATION-MATRIX.md` 第 36 行声称 V2 入口含 `/api/v2/activities/*`：契约与控制器 **0 命中** | 矩阵是 Task 0 交付物，错了要改；同时按 B-3/B-4 把每行的"V2 入口/测试"两列重新对账 |
| C-7 | §3.2 的"真机覆盖 Android/iOS、弱网、支付沙箱、键盘、离线恢复"无任何证据（本机亦无设备） | 归入 A-15 的 staging 演练窗口，或书面例外 + 联签 |

## D. 派发顺序建议

1. **立刻可并行**（不需要环境）：B-2 的门禁改法（已做：`check-contract-sync` 新增 B2，四条逐条点名）、
   B-3 的孤儿表检查（已做：`check-schema-catalog` 20 条分四类点名）、
   C-1 §3.1 命令清单（已做）、C-6 矩阵逐行对账（已做）、B-4 天阙是否还接（要产品口径）。
2. **需要环境/凭据**：B-1 的 12 个 adapter（每项要真后端 IT）、A-15。
3. **需要产品口径**：B-4 与 B-3 的整族——先定"本期做/DEFER 带期限"，再决定 `MIGRATION-MATRIX` 怎么改。
4. **串行硬链**（Task 14 作废后缩短一级）：A-15 → A-16 → A-17，不可压缩、不可并行抢跑。
5. **资金两项优先**：C-4 的 `Idempotency-Key` 同键并发卡片、B-4 的天阙口径（影响回调 URL 切换计划）。

### D.1 V1 冻结隔离（2026-09-21 决策，尚未执行）与它的工作树约束

主文档 §0A.3 第 3 条定了处置方式：**tag + `legacy-v1/`，不进 CI/构建/部署；不做不可逆删除**。
这一步**没有**在本文档成文的这一轮做掉，原因是执行环境而不是方案：当前 `codex/v2-foundation` 工作树里
有 4 个并行会话的 30+ 个在飞文件、索引里还有 11 个别人已暂存的文件。移动 `server/`（622 个主 Java 文件）
与两个前端的 V1 页面族属于"大批量 `git mv` + 改 CI/文档引用"，在这种树上一次失误就会连带别人的在制品
（本轮已经实际发生一次：一次 `git commit -- <路径>` 把另一会话的台账整节提交走了，见 §67）。

因此隔离动作要在**独立 worktree** 里做完并验证四件事再合回来：
1. 先 `git tag` 打只读审计标签，记录 commit；
2. `server/`、V1 的 `docker/`、`k8s/`、两个前端 V1 页面族 → `legacy-v1/`，且 `git mv` 后 V2 全 reactor 单测与
   三道 V2 门禁仍绿（证明 V2 对它没有任何编译期依赖）；
3. `ci.yml`（V1 job）停掉或改道，`ci-v2.yml` 成为唯一 CI 入口；根 `AGENTS.md`/`README.md` 只留 V2 命令；
4. 一条新门禁断言"默认命令只能构建/启动 V2"——建议直接扩展 `assert-v2-only.mjs`：加一个 `mode=repo`，
   在 A-17 之前只判"`server/` 之外不得有对 `com.feige.{service,web,common}` 的 import"。
