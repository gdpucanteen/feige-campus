# 死代码/冗余清查报告（dead-code.md）

- 日期：2026-09-09
- 范围：全仓（server/ Java 三模块 + apps/admin + apps/mini-program + packages/* + 根目录本地产物）
- 方法：文件级 = 反查 import/路由/配置注册；导出级 = Grep 全仓符号引用计数（`\bname\b` 与 `.name(` 双模式）；每项均做动态引用排查（字符串拼接类名 / 路由 / 事件名 / DI 名称 / MyBatis XML / i18n key / unplugin 自动注册 / easycom）
- 重要前提：**本次为只读清查，未删除任何文件**。所有"删除"均为建议。

## 结论速览

| 表 | 内容 | 数量 |
|----|------|------|
| A | 可安全删除（文件级，全仓 0 引用） | 4 个代码文件（68 行）+ 本地产物 3 组（约 69MB） |
| B | 可安全删除（方法/导出级，0 生产引用） | 209 项（56 小程序 API + 110 管理端 API + 35 ErrorCode + 7 常量 + 2 前端函数） |
| C | 应合并去重的重复实现 | 5 组 |
| D | 暂不删但有疑点（有测试引用无生产引用 / 防御性保留） | 14 组（约 1,860 行 + 测试文件） |

既有审计线索的现状核对见文末第 5 节。

---

## A 表：可安全删除（文件级）

判定标准：全仓（含测试、XML、配置）0 引用；无动态引用路径。

| # | 文件/目录 | 行数 | 证据链 | 动态引用排查 |
|---|-----------|------|--------|--------------|
| A-1 | `server/feige-service/src/main/java/com/feige/service/domain/course/entity/CourseSchedule.java` | 17 | grep `\bCourseSchedule\b` 全仓 *.java（含 src/test）：仅自身。无 Mapper/Service/Controller 引用 | 无 MyBatis XML resultMap 引用（`--include=*.xml` 全仓 0 命中）；类名无字符串拼接出现 |
| A-2 | `server/feige-service/src/main/java/com/feige/service/domain/course/entity/UserCourseConfig.java` | 17 | 同上，0 引用 | 同上 |
| A-3 | `server/feige-service/src/main/java/com/feige/service/domain/course/entity/UserCourseRemind.java` | 17 | 同上，0 引用 | 同上 |
| A-4 | `server/feige-service/src/main/java/com/feige/service/domain/rating/entity/RatingStatistics.java` | 17 | 同上，0 引用（连测试引用都没有） | 同上 |
| A-5 | `tmp-parsecheck/`（T.java、T.class） | 12KB | javac 语法验证的一次性残留；无任何构建/脚本引用 | 无 |
| A-6 | 根目录 184 个 `*.log`（b1-b29、backend-full-run-1~8、mvn-*-final*、mini-cov-run*、s-full-batch*、admin-build-*、user2-10、rating2-7 等） | 约 68MB | 全部被 .gitignore 忽略、从未入库；为 2026-09-05~09-08 覆盖率冲刺与构建调试的本地日志 | 无 |
| A-7 | 根目录一次性调试产物：`controller-map.txt`、`service-miss-full.txt`、`service-miss-batch10/11.txt`、`service-miss-final.txt`、`payconfig-javap.txt` | 约 130KB | controller-map.txt 为 09-03 控制器清单快照（已 ignore）；service-miss-*.txt 为 09-07~08 JaCoCo 未覆盖清单；payconfig-javap.txt 为 09-07 反编译记录。均被 ignore，无脚本引用 | 无 |
| A-8 | 根目录 `fix-b9.ps1` ~ `fix-b9p.ps1`（16 个） | 约 30KB | 09-07 晚间对 `ServiceGapBatch9Test.java` 做批量文本替换的一次性 PowerShell 脚本（fix-b9.ps1 头部可见其替换对 `AIModerationClient→com.feige.service.ai.ModerationResult` 等）；目标改动已完成并提交；全部未入库 | 无 |
| A-9 | `scripts/` 下未入库调试脚本 26 个：`jacoco-*.cjs`（15 个）、`debug-xml*.cjs`（2）、`dbg.cjs`、`src-miss.cjs`、`lines-miss.cjs`、`line-check.cjs`、`methods2-local.cjs`、`cov-gap.cjs`、`cov-summary.cjs`、`fix_batch4.py`、`fix_batch4b.py` | 约 40KB | 来源推断：09-07~09-08 覆盖率提升冲刺（对应根目录 s-full-batch*.log / backend-full-run-*.log / 覆盖率提升报告.md）期间编写的 JaCoCo XML 解析器与批量修补脚本。全部 untracked；与已入库的 scripts/ 正式门禁脚本（p0-gate.mjs、regression-guard.mjs、check-*.mjs 等 21 个，均 tracked）无依赖关系 | 无（grep 无任何 tracked 文件引用这些文件名） |
| A-10 | 根目录 `i18n-check.cjs` | 9KB | 已被 .gitignore 忽略的一次性 i18n key 校验脚本（09-04），功能已被 `scripts/check-api-route-sync.mjs` 等 tracked 门禁覆盖 | 无 |

> 说明：`test-results/` 目录已存在且为空，属测试运行残留目录，可留可删（受 ignore 保护，不算死代码）。

---

## B 表：可安全删除（方法/导出级）

判定标准：符号在全仓生产代码（排除自身定义文件与 *.spec.ts / src/test）中 0 引用；已排查解构导入、`obj[动态键]`、静态导入、字符串拼接。

### B-1 前端单点函数

| # | 位置 | 符号 | 证据链 |
|---|------|------|--------|
| B-1.1 | `apps/admin/src/stores/auth.ts` L139、L205 导出 | `refreshAccessToken()` | grep 全 apps/admin/src（排除 spec）：仅定义处与 store 返回对象导出行；无组件/页面调用。注意 `apps/admin/src/api/core.ts` L109 有**另一个同名内部函数**（被 L149 使用），删 store 版不影响 core.ts 版。audit r13 已标注 |
| B-1.2 | `apps/mini-program/src/utils/rsa.ts` L168 | `clearPublicKeyCache()` | grep 全 apps/mini-program/src：仅定义处。`rsaEncrypt`（活代码）不调用它；登出流程也从未接线。同文件 `getPublicKey` 被 `rsaEncrypt` L219 内部调用，**不是**死代码 |

### B-2 CommonConstants 未使用常量（`server/feige-common/.../constant/CommonConstants.java`）

7 个，grep `CommonConstants.X` 与裸名 `\bX\b` 双模式全仓 0 命中（含测试）：
`CONTENT_HOT_KEY`、`USER_ONLINE_KEY`、`COMMENT_RATE_LIMIT`、`COMMENT_RATE_WINDOW`、`MAX_VIDEO_SIZE`、`MAX_IMAGE_COUNT`、`MAX_COMMENT_LENGTH`

### B-3 ErrorCode 未使用枚举项（`server/feige-common/.../result/ErrorCode.java`，共 126 行中 35 项）

grep `ErrorCode.X`（排除测试与定义文件）0 命中；无 `ErrorCode.valueOf`/静态导入；`GlobalExceptionHandler` 按**数字 code** 建 HttpStatus 映射（L98 注释 TOKEN_EXPIRED 即例），删枚举项不影响该映射，但删除时保留数字映射注释即可：

`USER_ALREADY_EXISTS, PASSWORD_INCORRECT, USER_MUTED, USER_NOT_VERIFIED, TOKEN_EXPIRED, LOGIN_FAILED, PHONE_ALREADY_BOUND, SCHOOL_NOT_SELECTED, CONTENT_SENSITIVE, CONTENT_FOLD_REQUIRED, PLATE_NOT_FOUND, PLATE_CLOSED, COMMENT_NOT_FOUND, COMMENT_TOO_LONG, COMMENT_SENSITIVE, ORDER_ALREADY_CANCELLED, ORDER_EXPIRED, REFUND_FAILED, WITHDRAW_PENDING, AI_SERVICE_UNAVAILABLE, AI_QUERY_TOO_LONG, RATE_LIMIT_PUBLISH, RATE_LIMIT_LIKE, RATE_LIMIT_COMMENT, RATE_LIMIT_CHAT, RATE_LIMIT_SEARCH, RATE_LIMIT_PAYMENT, RATE_LIMIT_UPLOAD, RATE_LIMIT_API, WS_AUTH_FAILED, WS_CONNECTION_NOT_FOUND, WS_SESSION_EXPIRED, WS_RATE_LIMIT, WS_MESSAGE_TOO_LARGE, WS_MESSAGE_INVALID`

### B-4 小程序 services/api 零调用方法（56 个）

方法名 grep `\.name(` 于 apps/mini-program/src 全部生产代码（排除 services/api 自身与 spec）0 命中。抽查 10/56（含 `moderateFold`、`rechargeToken`、`getSolvedContents`、`sevenDayJudgeLike`、`myActivities`）人工复核为 0 引用；`package_misc/pages/recharge/index.vue:166` 的注释直接证实 `aiApi.rechargeToken` 是"已删除的入口"（补账接口对普通用户必 403）。

```
activity.ts :: applyOwner, createActivity, getMyOwnerInfo, getOwnerList, getParticipants, myActivities
admire.ts   :: check, dislike
ai.ts       :: agentInfo, cleanupDataset, datasets, rechargeToken, schoolConfig, uploadDocument, uploadKnowledge
auth.ts     :: refresh
auxiliary.ts:: checkContent, isBlocked
common.ts   :: globalSearch, likeComment, unreadStats
content.ts  :: getHistory, getMySubscribedTopics, getOfficialTopics, getSolvedContents, getTopicDetail, likeComment, moderateFold
inform.ts   :: handle
operation.ts:: advList, infocardList, recordList, signupCreate, signupDetail, signupList, subscriptionCount
party.ts    :: leave
payment.ts  :: refund
rating.ts   :: categoryCreate, categoryDelete
search.ts   :: history, userContent
social.ts   :: sevenDayJudgeLike
taskOrder.ts:: apply
user.ts     :: activateVip, checkVerified, checkVip, getAchievements, getFollowCount, getMyLevel, getMyVip, getStats
userLevel.ts:: getAllBadges, getLevelConfigs, getUserBadges, getUserLevelInfo
```

### B-5 管理后台 apps/admin/src/api/modules.ts 零调用方法（110 个）

方法名 grep `\.name(` 于 apps/admin/src 全部生产代码（排除 src/api 与 spec）0 命中；已确认无 `Api[动态键]`、无 `import * as api` 用法。modules.ts 是按后端端点**整表转写**的声明层，管理端 UI 实际只消费其中约一半：

```
accept, adjust, advList, agentInfo, appeal, apply, applyOwner, balance, cancelSignUp, categories,
categoryCreate, categoryDelete, chatStream, chatStreamUrl, check, checkContent, checkIn,
checkParticipated, claim, cleanupDataset, content, courseAdd, courseList, createItem, createVote,
datasets, deleteItem, detailByContent, dislike, draw, finish, getAlertThresholds, getByContent,
getChild, getDetail, getHistory, getItemList, getMain, getMyActivities, getMyOwnerInfo, getOwnerList,
getPlateInfo, getPlates, getPublished, getQuestions, getRecords, getToken, getUserContents, getVotes,
globalSearch, hasSignedUp, history, hotContents, hotKeywords, importJson, infocardList, inviteCodeDraw,
inviteCodeEnter, isBlocked, leave, like, markRead, messages, myOrders, objectCreate, objectDetail,
participate, paySuccessNotify, paymentByMiniApp, paymentForSecondHand, phoneLogin, queryStatus,
rechargeToken, recordList, refund, refundSuccessNotify, schoolConfig, score, scoreLike, search,
searchSchool, send, sendSmsCode, sevenDayInfo, sevenDayJudgeLike, sevenDayLike, sevenDayMyLikes,
sevenDayQuit, sevenDaySignup, sevenDayWhoLikesMe, signUp, signupDetail, submit, subscriptionCount,
suggest, toggle, toggleBlock, toggleJoinPlate, transferSuccessNotify, unreadStats, updateItem,
updateState, uploadDocument, uploadKnowledge, uploadVideo, userContent, version, vote, withdraw, wxLogin
```

> 注意（动态引用风险已排查但需知晓）：删除这些方法只是删除"前端→后端"的绑定声明，不影响后端端点存活。若团队策略是"api 层与后端契约 1:1 全量对齐"（modules.ts 头注释的口吻），可降级为"标注 @deprecated"而非删除——见 scripts/check-api-route-sync.mjs 门禁的存在意图。

### 其他核查结果（无发现，供放心）

- 两端 `console.log` 残留：0（非 spec 代码）
- `@ts-ignore/@ts-expect-error`：仅 `apps/admin/src/auto-imports.d.ts` 1 处，为 unplugin 生成物，正常
- 小程序页面：app.config.ts 主包 19 页 + 7 个分包 51 页全部有对应 `index.vue`，无未注册页面文件
- admin views：全部被 router 或显式 import 引用，无孤岛视图
- 后端注释掉的方法/代码块：仅存在于 `templates/` 三件套（见 D-13，属教学模板的"反面示例"，非遗留注释）
- feige-common 各工具类（JwtUtils/RsaUtils/SecurityUtils/ClientIpUtils/MessageUtils/PasswordUtils/TotpUtils/IdUtils/SnowflakeIdGenerator）public 方法：0 死方法
- 9 个通用枚举的枚举项：0 死项；DTO/VO 类：0 个零引用类；抽查 DTO 字段启发式扫描：未发现整字段零引用

---

## C 表：应合并去重的重复实现

| # | 重复内容 | 位置（全部为各页面私有副本） | 建议保留方与迁移点 |
|---|----------|------------------------------|--------------------|
| C-1 | `formatTime` 本地实现 ×15 | `pages/chat/index.vue`、`pages/chat-list/index.vue`、`pages/message/index.vue`、`pages/notification/index.vue`、`pages/user-home/index.vue`、`package_errand/pages/my-orders/index.vue`、`package_misc/pages/exchange-records/index.vue`、`package_trade/pages/party/manage|my-joins|my-posts|publish|search/index.vue`、`package_trade/pages/party-detail/index.vue`、`package_trade/pages/secondhand/finance-detail.vue|my-orders.vue`（grep `const formatTime\|function formatTime` 共 15 处定义，行为大同小异：`replace('T',' ').substring(0,16)` 或 Date 拼装） | **新建** `apps/mini-program/src/utils/format.ts` 统一导出（utils/ 目前只有 rsa/sanitize/validate，无格式化工具）；15 处逐页替换。party 系 5 页是逐字相同的实现，可最先合并 |
| C-2 | `formatDate` 本地实现 ×3 | `package_misc/pages/activity-list/index.vue` L160、`package_misc/pages/clock-in-records/index.vue` L68、（`formatTime` 同页 L74 成对出现） | 同 C-1，并入 `utils/format.ts` |
| C-3 | `formatPrice`（分转元+千分位）×5 副本 + 1 个已提炼正本 | 正本：`package_trade/pages/secondhand/finance-detail.utils.ts` L25 `formatPrice`（另有 `formatCents`/`toCents`）；副本：`secondhand/detail.vue` L185、`secondhand/my-center.vue` L164、`secondhand/my-orders.vue` L180、`secondhand/index.vue` L232、`secondhand/payment.vue` L100 | 5 个副本页改为 `import { formatPrice } from './finance-detail.utils'`；中期把 finance-detail.utils.ts 上移为 `src/utils/money.ts` 供 errand 等分包复用 |
| C-4 | 手机号掩码 ×3（后端） | `feige-service/.../user/service/impl/AliyunSmsServiceImpl.java` L119 `maskPhone`（3+****+7）；`UserServiceImpl.java` L222 内联同逻辑；`PiiEncryptionService.java` L175 `maskPhone`（138****8000） | 保留 `PiiEncryptionService.maskPhone`（PII 语义归属正确、有文档），AliyunSmsServiceImpl 与 UserServiceImpl 改为调用之 |
| C-5 | `refreshAccessToken` 双实现（管理端） | `apps/admin/src/api/core.ts` L109（内部使用，活）vs `apps/admin/src/stores/auth.ts` L139（死） | 保留 api/core.ts 版本；即 B-1.1 的删除项，此处以"重复实现"视角再次确认保留方 |

---

## D 表：暂不删但有疑点

判定：有测试引用但无生产引用（按任务要求单独标注）；或属防御性/契约性代码，建议保留但需知晓。

| # | 对象 | 规模 | 生产引用 | 测试引用 | 说明与建议 |
|---|------|------|----------|----------|------------|
| D-1 | `server/feige-service/.../saga/` 全包：`ErrandOrderSaga.java`(199, 类级 @Deprecated)、`SagaOrchestrator.java`(199)、`SagaResult.java`(39)、`SagaStep.java`(27) | 464 行 | 0（包内互相引用） | SagaTest、ErrandOrderSagaDeepCoverageTest、ErrandOrderSagaCoverage2Test、SagaOrchestratorCoverageTest、ServiceGapBatch9/10Test | audit r05 已声明"无生产调用方"。跑腿支付已改走 PaymentServiceImpl 直连路径。**删除时须连同 5 个测试文件一起删**；若团队仍计划做 Saga 补偿可保留，但其内部 `setPayState(3)` 歧义 bug（r05）不应再修 |
| D-2 | `server/.../content/util/SpamDetectionUtil.java` | 117 行 | 0 | ServiceGapBatch9Test、UncoveredServiceTest | audit r02 BUG-19"启用或删除"。现状：发布链路已接入 ContentSecurityServiceImpl（敏感词 DFA），本地启发式反垃圾仍是孤岛。倾向删除（连同 2 测试引用点） |
| D-3 | `server/.../content/util/XssProtectionUtil.java` | 116 行 | 0 | 同 D-2 | 同上。注意后端已用 global sanitize（check-html-sanitizer.mjs 门禁），此工具确属冗余 |
| D-4 | `server/.../content/util/ImageProcessingUtil.java` | 82 行 | 0 | UncoveredServiceTest | 图片处理工具从未接线（上传走 OSS 直传）。删除或接线，二选一 |
| D-5 | `server/feige-web/.../ws/NotificationEventService.java` | 85 行 | 0（无任何类注入） | InfrastructureCoverageTest L18-205 | 全仓无 `RedisMessageListenerContainer`/MessageListener 订阅 `feige:notifications` 频道（audit r10 指认的"死代码发布"至今未修）。删除类+测试，或按 r10 修复建议补订阅者 |
| D-6 | `server/.../operation/service/NotificationTemplateService.java` | 85 行 | 0 | NotificationTemplateServiceTest | 通知模板渲染从未被 NotificationService 使用（通知走 NotificationRecord 直发）。audit r07 已标注 |
| D-7 | `server/feige-common/.../api/result/ApiResult.java` | 40 行 | 0 | ApiResultTest | 被 `CommonResult` 完全取代的旧统一返回类。删除类+测试 |
| D-8 | `server/feige-common/.../utils/PageUtil.java` | 27 行 | 0 | UtilsTest（PageUtilTest 嵌套类） | 分页钳制工具从未被生产使用（各 Service 自行 clamp）。删除或接线 |
| D-9 | 4 个从未发布/消费的领域事件：`ClockInPaymentEvent`(35)、`ScoreRedeemEvent`(37)、`UserRegisteredEvent`(28)、`ErrandOrderCreatedEvent`(32) | 132 行 | 0 发布点、0 @EventListener 消费 | DomainEventTest 构造断言 | 事件系统半活：`ContentPublishedEvent`/`PaymentCompletedEvent` 有发布有消费（GrowthScoreEventListener、ClockInServiceImpl:455、DomainEventMetricsListener），这 4 个只有壳。ScoreRecordServiceImpl:264 注释证实 handleScoreRedeemEvent 已被同步调用取代。删除 4 类+DomainEventTest 对应用例；或补发布点 |
| D-10 | `packages/ui/src/Skeleton.vue`(62)、`LoadingButton.vue`(78)、`EmptyState.vue`(58)、`types.ts`(36) | 234 行 | 0（`@feige/ui` 全仓实际消费仅 `ErrorBoundary`（App.vue）与 `LanguageSwitcher`（layout）） | packages/ui/src/index.spec.ts | 组件库包属"对外 API 面"，可能是有意预留。建议：要么在 admin/mini 落地使用，要么从 barrel 与 spec 中一并移除，避免"永远 0 消费的库代码" |
| D-11 | 小程序死组件链：`components/FormValidator.vue`(28)+`composables/useFormValidation.ts`(148)、`components/Transition.vue`(72)+`composables/useAnimation.ts`(89)、`components/PullRefresh/index.vue`(69) | 406 行 | 0（模板无 `<FormValidator>`/`<Transition>`/`<PullRefresh>` 标签，无 usingComponents/easycom 注册） | components.spec.ts + 各自 .spec.ts | app.config.ts 未启用 easycom，无动态注册路径。三组均为"一次性造好从未使用"的组件（N1 阶段产物）。删除时连同 spec 一并删；`Transition.vue` 还与 Vue 内置 `<Transition>` 同名易混淆。规模可观，是最接近 A 表的 D 项 |
| D-12 | `apps/mini-program/src/composables/token-map.ts` | 183 行 | 0 | token-map.spec.ts | 文件头自述"供 P5/P6 存量替换时参考"的一次性迁移对照表（T7.4 任务产物），任务已完成（全仓硬编码色已 token 化）。属文档性质代码：转 docs/ 或删除（连 spec） |
| D-13 | `server/feige-service/.../templates/`：ControllerTemplate、ServiceTemplate、CasTemplate（含大量注释掉的反面示例代码）+ Template/TemplateMapper/TemplateService | 约 600 行 | Template 有 Service/Mapper 链路；三件套被 TemplatesTest 引用 | TemplatesTest | **不是死代码**（会编译进产物、有测试），但属教学脚手架长期驻留 main source。其注释掉的代码是刻意的反面示例，不算遗留注释。建议移至 docs/ 或 test-fixtures，避免污染生产 jar 与覆盖率统计 |
| D-14 | `server/feige-web/.../internal/PaymentInternalController.java` 的 X-Internal-Token 校验（L27, L101） | — | SecurityConfig 对 `/api/internal/**` denyAll()，HTTP 层永不可达 | PaymentInternalControllerTest | audit r09 结论"死代码但无害"。**建议保留**：若未来微服务化放开 internal 路由，这是唯一防线；删除反而降低纵深防御 |

---

## 5. 既有扫描线索的现状核对（本次验证结论）

| 线索（来源） | 上次结论 | 本次现状 |
|---|---|---|
| `apps/mini-program/src/utils/rsa.ts` 是孤岛 | 曾是孤岛 | **已复活**：`rsaEncrypt` 被 `pages/login/index.vue` L155 与 `package_schedule/pages/edu-system/index.vue` L113 使用；仅 `clearPublicKeyCache` 死（B-1.2） |
| `SensitiveWordServiceImpl.getEnabledWords` 无消费（r02 BUG-19） | 死代码 | **已修复**：`ContentSecurityServiceImpl:65` 现已消费 |
| `EsSearchServiceImpl.indexSecondhand` 零调用（r06） | 死代码 | **已修复**：`SecondhandServiceImpl` 3 处经 `indexSecondhandQuietly` 调用 |
| `PaymentCompensationService.markCompensated/incrementRetryCount`（r05 BUG-7） | 死代码 | **已修复**：PaymentServiceImpl L1745-1792 + PaymentScheduledTasks 定时重放 |
| admin `stores/auth.ts refreshAccessToken()`（r13） | 死代码 | **仍为死代码**（B-1.1） |
| `SpamDetectionUtil`/`XssProtectionUtil`（r02） | 死代码 | **仍为死代码**（D-2/D-3） |
| saga 包（r05） | 死代码 | **仍为死代码**（D-1） |
| `NotificationEventService` 发布无订阅（r10） | 死代码 | **仍为死代码**（D-5） |
| `CourseSchedule` 等 4 实体（r07 死代码备注） | 遗留占位 | **仍为死代码且连测试引用都没有** → 升级为 A 表可删（A-1~A-4） |
| scripts/ 历史调试脚本 | 未入库 | 已归类：26 个 JaCoCo/调试脚本 untracked（A-9），tracked 的 21 个门禁/部署脚本均正常 |

## 6. 最大 10 个删除项（按行数/体量）

1. saga 包 4 类 464 行 + 5 个测试文件（D-1）
2. 小程序死组件链 406 行（D-11：FormValidator 链 176 + Transition 链 161 + PullRefresh 69）
3. packages/ui 未消费组件 234 行（D-10）
4. token-map.ts 183 行（D-12）
5. SpamDetectionUtil 117 行（D-2）
6. XssProtectionUtil 116 行（D-3）
7. NotificationEventService 85 行（D-5）
8. NotificationTemplateService 85 行（D-6）
9. 管理端 api 死方法 110 个（B-5，约 250 行声明）
10. 根目录日志/调试产物约 69MB（A-6~A-9）
