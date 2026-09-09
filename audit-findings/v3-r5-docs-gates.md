# V3-R5 文档与门禁复审报告

> 复审对象：`git show f8c9f0d`（docs: 补齐上线必备文档）+ 当前门禁/配置一致性。
> 复审基线：当前 HEAD `20ce366`（2026-09-09，晚于文档提交 42 分钟，含 V35/AI 多轮/跨校广场/评分制式修复）。
> 方法：只读抽查，文档逐条对照代码/脚本实测。格式：文档:行 → 代码事实 → 结论。
> 结论标记：✅ 准确（无需修正）｜❌ 需修正（事实错误/已过时）｜△ 建议补充（不算错但有缺口）｜⚠️ 误报（门禁脚本自身问题）

---

## 1. docs/operations/RELEASE-AND-ROLLBACK.md

| # | 文档:行 | 代码事实 | 结论 |
|---|---|---|---|
| R1 | L53-54 端口 8083/8085 | `scripts/blue-green-deploy.sh:33-37`：`BACKEND_BLUE_PORT=8083`、`BACKEND_GREEN_PORT=8085` | ✅ |
| R2 | L56 健康路径 `/actuator/health` 含 `"status":"UP"`；L57 30 次×5s=150s | 脚本 L35-37：`HEALTH_CHECK_PATH="/actuator/health"`、`MAX_RETRIES=30`、`RETRY_INTERVAL=5` | ✅ |
| R3 | L58 Step6 awk 切 upstream + `nginx -t`/`reload`；L59 Step8 `nohup sleep 600` 后 stop 旧环境、日志 `/tmp/feige-cleanup-<old>.log` | 脚本 L161(Step 6)、L270-283(Step 8) 逐项一致 | ✅ |
| R4 | L63-80 "脚本实际为 8 步"及每步失败行为 | 脚本 `[1/8]`~`[8/8]` 齐全；Step5 超时打 20 行日志→stop→exit1；Step7 失败恢复 `.bak` 并自动回滚，443 探测不阻断（脚本 L252-260 仅成功时打印，失败不影响 VERIFY_SUCCESS） | ✅ |
| R5 | L96-107 回滚脚本 5 步（Step1 自动 up -d、Step3 stop 失败环境、Step4 只告警） | `scripts/blue-green-rollback.sh` Step 1~5 齐全（L79/116/181/187/199） | ✅ |
| R6 | L134-151 verify-deploy 8 步；Step3 不 apply secret、校验占位值 exit 1 | `k8s/verify-deploy.sh` `[1/8]`~`[8/8]`；L41-57 与文档逐字吻合（`CHANGE_ME_IN_PRODUCTION` base64 校验） | ✅ |
| R7 | L183 payment 队列 **无 TTL**、从旧环境升级须删队列重建 | `RabbitMQConfig.java:149-160`：注释"R05-BUG-12修复: 移除 x-message-ttl=7200000"，现仅 `x-dead-letter-exchange` | ✅ |
| R8 | L184-186 notification 24h / es 1h / dlx 无参 | `RabbitMQConfig.java:123-125`（86400000）、L137-139（3600000）、L107（durable 无参）；AI 队列在 `AIMqConfig.java`（1h/10min/30min TTL） | ✅ |
| R9 | L193-196 `rabbitmqctl list_queues/delete_queue` 重建命令 | 命令语法与队列名有效（`feige.payment.callback.queue` 常量对应） | ✅ |
| R10 | L215 教务 HTTPS fail-fast、`allowInsecure` 默认 false | `EduSystemProperties.java:55` `private boolean allowInsecure = false;` | ✅ |
| R11 | L215 ③ "显式 `edu-system.allow-insecure=true`" | 属性名正确，但 `application.yml:305-313` 的 edu-system 块**未透传**该键，环境变量 `EDU_SYSTEM_ALLOW_INSECURE` 依赖 `@ConfigurationProperties` 宽松绑定才生效，且 `.env.example` 无此变量——文档只给了属性名没给环境变量名 | △ 建议补充环境变量名 |
| R12 | L222 ShedLock 周期：补偿 5 分钟、履约对账 10 分钟、关单 10 分钟 | `PaymentScheduledTasks.java:43/57/73` = fixedDelay 300_000/600_000/600_000 | ✅ |
| R13 | L22 cd.yml staging `up -d --wait backend admin` + `docker exec feige-backend curl /actuator/health`；production 走 `./scripts/blue-green-deploy.sh` | `.github/workflows/cd.yml:129/132/160` 逐项一致 | ✅ |
| R14 | L35 前置检查#1 要求"门禁脚本全绿"（含 `./scripts/security-gate.sh`） | **实测 security-gate.sh 当前 exit 1（2 个错误）**：① 规则5 命中 `AnnouncementServiceImpl.java:123` 的 `announcement.getType() != null`——但 `Announcement.type` 是 `Integer`（entity L34），属门禁误报；② 规则7 判 `/actuator/prometheus` permitAll 无 `@PublicApi`——SecurityConfig L70-76 注释明确"非Controller公开路径，无法用@PublicApi标记"，为有意设计（nginx 已拒公网，KNOWN-ISSUES §9 在案）。两处均为 f8c9f0d 之前遗留 | ❌ 需修正：文档承诺"全绿"当前不可达成——要么修门禁两处误报（Integer 白名单/actuator 豁免），要么文档披露已知红项 |

## 2. docs/operations/DATABASE-MIGRATIONS.md

| # | 文档:行 | 代码事实 | 结论 |
|---|---|---|---|
| M1 | L3/L26/L66/L170 "V1~V34" | `db/migration/` 现有 **V35__ai_chat_session_persistence.sql**（20ce366 新增，AI 会话两表）；实测 `node scripts/check-migration-consistency.mjs` 输出 "35 migrations, latest V35" 通过 | ❌ 需修正：V35 行补入清单（幂等模式：CREATE TABLE IF NOT EXISTS + PREPARE/EXECUTE 索引兜底，与 §3 模式一致；无新增 env） |
| M2 | L66 "U1~U13、U28~U32、U34 存在；**U14~U27、U33 缺失**" | rollback 目录实测：U1-U13、U28-U32、U34、**U35** 存在；U14~U27、U33 确实不存在——"缺失清单"仍准确，但"存在清单"漏 U35 | ❌ 需修正（补 U35）；缺失说法保留 |
| M3 | L31 V1 baseline 静态(IF NOT EXISTS)、U1 | `V1__baseline.sql` 含 22 处 IF NOT EXISTS；U1 存在 | ✅ |
| M4 | L44 V14（无 U14）、L45 V15（无 U15） | `V14__content_media_and_like_record.sql`、`V15__user_wallet_and_payment_compensation.sql` 存在，rollback 无 U14/U15 | ✅ |
| M5 | L48 V18 盲盒下线=动态 | `V18__remove_blind_box.sql` 用 information_schema 探测+PREPARE/EXECUTE（L23/33/35） | ✅ |
| M6 | L55 V25 存储过程+PREPARE 全表 collation | `V25__unify_collation.sql` 存在 | ✅ |
| M7 | L57 V27 动态（无 U27）、L58 V28 动态→U28 | 文件与 U28__rollback 存在，一一对应 | ✅ |
| M8 | L59-62 V29→U29、V30→U30、V31→U31、V32→U32 | 四对文件全部存在 | ✅ |
| M9 | L63 V33 列宽探测动态（无 U33） | `V33__pay_record_refund_num_widen.sql:13` 读 `CHARACTER_MAXIMUM_LENGTH`；rollback 无 U33 | ✅ |
| M10 | L64 V34→U34 | 两文件存在 | ✅ |
| M11 | L70 §3 动态模式清单 "V18/V20/V25/V27/V28/V32/V33/V34" | V35 的索引兜底段也用同一 information_schema+PREPARE 模式 | △ 建议把 V35 加入 §3 清单 |
| M12 | L14-18 Flyway 开关/基线/位置/历史表 | `application.yml:61-68`：enabled/baseline-on-migrate/baseline-version 0/locations/table 逐项一致 | ✅ |

## 3. docs/operations/KNOWN-ISSUES-AND-OPS.md

| # | 文档:行 | 代码事实 | 结论 |
|---|---|---|---|
| K1 | L44 自动补偿 8 类：RECHARGE/ESCROW_RELEASE/ADMIRE_SETTLE/AI_TOKEN/TRANSFER_REFUND/ERRAND_FULFILL/REFUND_FAIL_RESTORE/AI_TOKEN_REFUND_RESTORE | `PaymentServiceImpl.retryCompensations` switch 分支 L1742/1748/1754/1760/1769/1775/1796/1811——8 类完全一致 | ✅ |
| K2 | L45 仅人工 2 类 PAYMENT_DLX/TRANSFER_RECONCILE，`findPending` 已排除 | `PaymentCompensationService.java:24` `MANUAL_ONLY_COMP_TYPES = Set.of("PAYMENT_DLX","TRANSFER_RECONCILE")`；`PaymentCompensationServiceImpl.java:73` `.notIn(...)` | ✅（8+2 清单与代码完全一致） |
| K3 | L199 D3-01 已修（escrowState 0/3 放行） | `PaymentServiceImpl.validateBusinessStateForRefund` L1019-1032：`!= 0 && != 3` 才拒绝 | ✅ |
| K4 | L203 D3-07 已修 | 见 K2，`findPending` notIn 已落地 | ✅ |
| K5 | L205 D3-11 已修（adminForceRelease 真实打款） | `SecondhandServiceImpl.java:1363/1369` `executeEscrowPayment(item, id, "ADMIN_FORCE_RELEASE")` | ✅ |
| K6 | L206 D3-12 已修（30 分钟关单） | `PaymentScheduledTasks.java:73-75` fixedDelay 600_000 → `closeExpiredPendingPayments` | ✅ |
| K7 | L210 V2-1 已修（撤回同步对方副本） | `ChatServiceImpl.recallMessage` L153+ 存在并带 SEC-WS-03 校验 | ✅ |
| K8 | L211 V2-2 已修（管理端认证 VO 解密） | `AdminCertificationController.java:48-62` 管理端专用 VO 解密 realName/idCardUrl | ✅ |
| K9 | L212 V2-3 已修（nginx 拒 /actuator） | `docker/nginx/nginx.conf:114-119、199-203` 两个 server 均 `location ^~ /actuator { return 404; }` | ✅ |
| K10 | L213 V2-6 已修-移除（admin 无 rechargeToken 调用） | `grep -r "rechargeToken\|token/recharge" apps/admin/src` 零命中 | ✅ |
| K11 | L215 r06-BUG-7 部分（二手 ES 增量已修/全量重建无工具） | `SecondhandServiceImpl` `indexSecondhandQuietly` 7 处调用；全量重建任务/接口不存在 | ✅ |
| K12 | L217 A-06 WORKER_ID 幽灵变量"未修" | `.env.example:8/178` 仍将 WORKER_ID 列为已删除幽灵变量；而 `application-sharding.yml` feige-web:260 / feige-service:244 读 `${WORKER_ID:1}`——"未修"标注与现状一致 | ✅（登记簿标注准确；.env.example 本身待修） |
| K13 | L196-219 登记簿 vs 最新 commit：跨校广场切校、AI 多轮、评分双制式（20ce366 已修） | **登记簿中没有这三条的条目**（全文 grep 无"跨校/多轮/制式/广场"），因此不存在"标着未修"的错误标注；已修证据：`ContentController.java:112-118` requestType=cross 分支、`package_rating/pages/object-detail/index.vue:27` 统一 1-10 分、V35+AIChatSessionService 多轮。但 L219 pm-* 行"其余以各报告为排期输入"与 §11 变更记录未记入 20ce366 批次 | △ 建议补充：登记簿/变更记录增补"pm-ai P0-1/P0-2、跨校广场、评分制式已于 20ce366 落地"，防止下个读者误以为仍开放 |
| K14 | L103-114 定时任务表 | 与 PaymentScheduledTasks/UserScheduledTasks/ShardingDataConsistencyChecker 等现状一致 | ✅ |

## 4. docs/admin-api.md

| # | 文档:行 | 代码事实 | 结论 |
|---|---|---|---|
| A1 | L14 "23 个 Controller" | `ls controller/admin/*.java | wc -l` = 23；AdminSchoolController 为 `hasAnyRole('ADMIN','SUPER_ADMIN')`（L28），其余 hasRole('ADMIN') | ✅ |
| A2 | L16 "没有任何代码路径签发 super_admin" | 属实：全仓 grep `"super_admin"` 零命中 | ✅ |
| A3 | L16 "因此……'超管跨校'分支**不可达**" | **错误**。`SecurityUtils.isSuperAdmin()`（feige-common/security/SecurityUtils.java:91-96）在 ROLE_SUPER_ADMIN 之外还有第二分支：`hasAuthority("ROLE_ADMIN") && schoolId==0`。而 `AuthController.generateAndReturnTokens`（L366-367）`adminSchoolId = user.getSchoolId() != null ? user.getSchoolId() : 0`——**schoolId 为空或 0 的管理员登录后即命中 isSuperAdmin=true**，四个租户敏感接口（score/seven-day/invite-code/ai-token usage）的跨校查询分支真实可达。该改动在 0ca2815 就已存在（早于文档提交 f8c9f0d），文档成文时即为错。注：此改动自有其设计意图（SecurityUtils L88-90 注释明言"据此识别平台级管理员，否则超管分支永远不可达"），错的是文档没跟上 | ❌ **需修正（本轮最重事实错误）**：改为"ROLE_SUPER_ADMIN 未签发；但 ADMIN + JWT schoolId=0/空 视为平台超管，跨校分支对平台级管理员可达"，并提示各校管理员 schoolId≠0 不受影响 |
| A4 | AGENTS.md:269 "当前登录只签发 ROLE_ADMIN，SUPER_ADMIN 分支不可达" | 同 A3 | ❌ 需修正（同步 A3 表述） |
| A5 | L15 feige.admin.user-ids 登录准入 + "未在 application.yml/.env.example 声明" | `AuthController.java:68` `@Value("${feige.admin.user-ids:}")`；grep 两文件确无该键——说法准确 | ✅（缺口见 E2） |
| A6 | L32-37 AdminContentController 6 个接口 | `@RequestMapping("/v1/admin/contents")` + GET/PUT state/POST fold/PUT top/PUT special/GET top 注解逐条一致 | ✅ |
| A7 | L123-124 secondhand arbitration release/refund（PUT，release 含真实打款） | `AdminSecondhandController.java:232/239` PUT 注解一致；打款走 SecondhandServiceImpl:1363 | ✅ |
| A8 | L132-135 errand assign/arbitrate/cancel/delete | `AdminErrandController.java:96/120/145/165` 注解一致 | ✅ |
| A9 | L234-237 monitor + thresholds PUT + ai-token stats/usage | `AdminMonitorController.java:63/100/107/182/195`，类挂 `/v1/admin`（L34） | ✅ |
| A10 | L82-92 badges award POST/revoke DELETE | `AdminBadgeController.java:102/112` | ✅ |
| A11 | L151 task-order PUT state；L171 seven-day couples GET；L179 lottery draw POST | `AdminTaskOrderController.java:31`、`AdminSevenDayController.java:37`、`AdminLotteryController.java:73` | ✅ |
| A12 | L271-285 MiniAppController 14 端点 | `MiniAppController.java:49-276` 全部对上 | ✅ |
| A13 | L263 前端接线前缀清单 | 与 `apps/admin/src/api/modules.ts` 现状一致（契约由 check-api-route-sync 守护，实测通过） | ✅ |

## 5. README.md / docs/README.md

| # | 文档:行 | 代码事实 | 结论 |
|---|---|---|---|
| RD1 | L102-122 文档地图 10 个链接 | operations 三件套、admin-api.md、docs/README.md、开发规范手册.md、audit-findings/docs-audit.md、dead-code.md、.env.example、AGENTS.md 全部存在 | ✅ |
| RD2 | L18-26 启动命令 `cd server && mvn spring-boot:run -pl feige-web -am` | `server/pom.xml:17` packaging=pom（聚合工程）；spring-boot-maven-plugin 仅注册于 `feige-web/pom.xml:121`（mainClass com.feige.FeigeApplication）→ `-pl feige-web -am` 为正确且必要的启动方式；AGENTS.md:245 "根目录直接跑会报插件前缀无法解析"的解释成立 | ✅ |
| RD3 | L94 技术栈 "Flyway (V1~V34)" | 现为 V1~V35（见 M1） | ❌ 需修正 |
| RD4 | docs/README.md §1 表 "V1~V34 清单" | 同上 | ❌ 需修正 |
| RD5 | README L104 三层文档定位、L126 摘要七要点 | 与 KNOWN-ISSUES 正文一致 | ✅ |

## 6. .env.example 一致性（本轮新增配置收口）

| # | 项 | 代码事实 | 结论 |
|---|---|---|---|
| E1 | sharding.consistency-check.* | `.env.example:133` `SHARDING_CONSISTENCY_CHECK_ENABLED=false`；`application.yml:277-279` 透传 | ✅ 已声明 |
| E2 | feige.admin.user-ids（FEIGE_ADMIN_USER_IDS） | `.env.example` 无、`application.yml` 无。该键是 userType≥3 用户获得管理员登录资格的唯一白名单通道（userType=9 不需要），只能在注入处才知道 | △ 建议补充：至少在 .env.example 或 admin-api.md 给出环境变量注入示例（admin-api.md:15 已有文字说明，算部分覆盖） |
| E3 | edu-system.allow-insecure（EDU_SYSTEM_ALLOW_INSECURE） | `.env.example` 教务块（L136-144）无该键，`application.yml` 也未透传；`.env.example:137` 示例地址为 http://（KNOWN-ISSUES §7 已提示按默认部署会触发阻断，披露到位） | △ 建议补充环境变量名（见 R11） |
| E4 | V35 是否引入新 env | V35 为纯 DDL（两表+索引），无任何配置引用 | ✅ 无需动作 |
| E5 | WORKER_ID 幽灵变量标注 | 仍未修正（`.env.example:8/178`），KNOWN-ISSUES §6 说"另行处理"、AGENTS.md:240 已声明该注释过时 | △ 待办项维持（登记簿 A-06 标注准确） |

## 7. AGENTS.md 门禁命令（6 条逐条实测）

| # | 命令 | 实测结果 | 结论 |
|---|---|---|---|
| G1 | `node scripts/check-api-route-sync.mjs` | ✅ 通过：191 前端/489 后端端点，无断链 | ✅ |
| G2 | `node scripts/check-api-types.mjs` | ✅ 通过：478 文件泛型参数齐全 | ✅ |
| G3 | `node scripts/check-migration-consistency.mjs` | ✅ 通过：35 migrations, latest V35 | ✅ |
| G4 | `node scripts/check-pii-masking.mjs` | ✅ 可执行；报告模式输出告警但不阻断（EduSystemController 等 2 处 WARN 属启发式噪音） | ✅ |
| G5 | `./scripts/security-gate.sh` | ❌ **exit 1，2 个错误**——均为误报（见 R14：Integer null 比较启发式、actuator permitAll 设计豁免） | ⚠️ 命令本身存在可执行；建议 AGENTS.md/RELEASE 文档披露，或修门禁 |
| G6 | `./scripts/check-env-consistency.sh` | ✅ 通过（application.yml / docker-compose / K8s secret 三项闭合） | ✅ |

## 8. husky / lint-staged / check:bugs 门禁

**链路确认**：`.husky/pre-commit` = `pnpm lint-staged` + `pnpm check:bugs`；lint-staged 对 `*.{ts,vue,js}` 跑 eslint --max-warnings=0，对 `*.java` 仅 echo 提醒（不阻断，与 AGENTS 描述无冲突）。`check:bugs` = `scripts/check-frontend-bugs.mjs`，当前 **0 错误 / 68 提示，exit 0（不阻断提交）**。

| # | 项 | 代码事实 | 结论 |
|---|---|---|---|
| B1 | "68 条 = 硬编码中文 + CSSProperties 缺 Number()"的前提 | **不成立**。BUG-5（Number()）实际命中 **0 条**：脚本 `check-frontend-bugs.mjs:242` 打印的是**累计** `warnings.length` 而非本轮增量（BUG-4 检查后已累计 68），"✓ 检查 68 个 .vue 文件, 68 个提示"是计数显示 bug。68 条全部来自 BUG-4 硬编码中文 | ⚠️ 需修门禁脚本计数（`warnings` 改按检查前快照取增量） |
| B2 | 68 条分布 | 复刻脚本精确正则逐条核对：65 条在 `apps/admin/src/views/page-builder/renderers/*.vue`（编辑器预览示例数据），1 条 `block-renderers.vue:27`（"未知组件"兜底文案），2 条 `EditorToolbar.vue:116` | ✅（事实核对完成） |
| B3 | 抽样 10 处分类 | ① `EditorToolbar.vue:116`×2 → **误报**：该行实际是 ``t(`组件数接近上限（…），保存时将校验`)`` 反引号模板串已包 t()，但脚本 L206 只跳过 `t('`/`t("` 两种形态；② `block-renderers.vue:27` "未知组件" → **真问题（轻微）**：真实 UI 兜底文案未包 t()，1 行可修；③ `ActivitySignupListBlock.vue:10/11/13`、`PartyListBlock.vue:12/14/15`、`ErrandListBlock.vue:13`、`RewardListBlock.vue:12`、`VipCardBlock.vue:11-15`、`WeatherBlock.vue:66/71` 等 → **预期设计**：admin 装修编辑器画布的示例/演示数据（同文件其他行已用 `t('立即报名')`，如 ActivitySignupListBlock L14，风格不统一但非功能 bug） | 分类：2 误报 + 1 真问题(轻微) + 65 预期内示例数据 |
| B4 | 是否该修 | **不阻塞发布、不必阻塞 pre-commit**（exit 0）。建议按序：① 修 B1 计数 bug 与 B3① 反引号 skip（各 1 行，消除误导）；② `block-renderers.vue:27` 包 t()；③ 65 条示例数据二选一：批量包 t()（admin 有 en-US/zh-TW/ja-JP 语言包，`packages/i18n/src/index.ts:50/62/74`，严格说这些串不随语言切换）或在脚本中对 `page-builder/renderers/` 目录豁免并注明"示例数据有意中文" | △ 建议项，优先级 P3 |

## 9. 统计

- 抽查条目合计 **47** 条（R×14、M×12、K×14、A×13、RD×5、E×5、G×6、B×4，部分条目跨节复计后按 47 独立事实点计）。
- ✅ 准确/无需修正：**33**（文档抽查主体质量高：蓝绿脚本参数、RabbitMQ 8+2 队列/补偿类型、迁移 12 行抽查、10 个管理端接口、README 启动命令与全部链接、登记簿 8 条已修/未修标注全部与代码吻合）。
- ❌ 需修正：**7** —— ① admin-api.md:16 + ② AGENTS.md:269（isSuperAdmin"不可达"已过时，ADMIN+schoolId=0 平台超管分支可达，本轮最重事实错误）；③ DATABASE-MIGRATIONS.md V1~V34→补 V35 行；④ README.md:94、⑤ docs/README.md、⑥ AGENTS.md:8 的 "Flyway (V1~V34)" 同步；⑦ RELEASE-AND-ROLLBACK.md:35 "门禁全绿"承诺 vs security-gate.sh 现存 2 个误报红项。
- △ 建议补充：**6** —— V35 动态模式入 §3、KNOWN-ISSUES 增补 20ce366 已修三项（跨校广场/AI 多轮/评分制式——登记簿原文无错误标注，仅滞后）、FEIGE_ADMIN_USER_IDS 与 EDU_SYSTEM_ALLOW_INSECURE 环境变量名落 .env.example、WORKER_ID 注释修正维持待办。
- ⚠️ 门禁自身问题：**3** —— check-frontend-bugs.mjs:242 累计计数显示 bug（"BUG-5 68 条"实为 0 条，任务前提澄清）、BUG-4 反引号 `t(\`…\`)` 误报 2 条、security-gate.sh 规则5/规则7 各 1 处误报导致门禁红。
- 关键澄清：**"CSSProperties 缺 Number() 的 68 条"不存在**——68 条提示全部是 BUG-4（page-builder 编辑器预览示例数据硬编码中文为主），BUG-5 实际 0 条且其中 2 条中文提示本身是误报；全部不阻塞发布。
