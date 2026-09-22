# 全库穷尽审查 2026-09-21（W-AUDIT 轮）

基线 commit：`b1e07a82fb0661c4a0e1a1dc2a3995951bdad309`（本轮开工时现取，非会话开头读数）
取证环境：`git worktree add --detach` 出的 **pristine 树** `C:/Users/Admin/Desktop/feige-audit-wt`
（并行会话的工作树当时有 21 个未提交文件，不在其上做判定）

## 0. 基线读数（先给"今天到底哪里是红的"）

| 命令 | 结果 |
|---|---|
| `mvn -o test`（server-v2 全 reactor，12 模块） | **BUILD SUCCESS**，0 失败 0 错 |
| `mvn -o -Pintegration test`（server-v2，真库 Testcontainers） | **BUILD SUCCESS / IT_EXIT=0** |
| `mvn -o test`（server，V1 全 reactor，2749 例） | **BUILD FAILURE：1 失败 + 1 错**（见 D-01） |
| `pnpm type-check`（9 包） | 9/9 成功 |
| 18 个 `scripts/check-*.mjs` 门禁 | 全 0（`check-contract-sync` 需 node_modules，在主树跑通：A/B/D/E 段全过） |

⇒ 单测与真库 IT 都是绿的，所以下面条目里没有一条是"测试已经报出来的"。
每条要么有动态证据，要么写明"仅静态证据、缺什么才算证死"。

---

## 1. 本轮已修（Red→Green 证据齐全）

### D-01【P1｜CI 阻断】V1 测试夹具被 .gitignore 吃掉，干净检出必红
- `server/feige-service/src/test/resources/test-wechat-key.pem` 被 `.gitignore:50 *.pem` 命中，
  `git ls-files` 里根本没有它 ⇒ 只在"本机手工放过一个 pem"的人那里能跑。
- 现象（pristine 树实测）：
  `ServiceGapBatch1Test.dynamicPay_resolvePrivateKeyPath_allSources` → `FileNotFoundException:
  class path resource [test-wechat-key.pem]`；
  `DynamicPayConfigManagerCoverageTest.refresh_sdkSuccessWithMockedBuilders` → `assertSame` 拿到 null
  （同一根因：私钥解析不到 → SDK 初始化失败 → refs 为空）。
- `.github/workflows/ci.yml:37 mvn test -B -Pci` 每次都在干净检出上跑 ⇒ **V1 CI 恒红**。
- 证据链：放一个同内容桩文件 → 17/17 绿；删桩文件、改指向被跟踪的 `test-wechat-key.txt` → 17/17 绿
  （`audit-repro1.log` / 后续 `mvn -o test -Dtest=...` 输出）。
- 修复：新增被跟踪的 `test-wechat-key.txt`（内容 `not-a-real-private-key`，不含 PEM 头，
  不触发密钥扫描器），两处 `classpath:` 引用改指它；本机那份 pem 已改名
  `test-resources-local-only-test-wechat-key.pem.bak` 挪出 classpath。
- **未完成的一步**：新文件还需要 `git add`（共享工作树的索引由并行会话在用，本轮没有代其暂存）。
- 同类已排查干净：`scan-classpath.cjs` 扫全仓 1849 个 java 文件的全部 `classpath:` /
  `ClassPathResource` / `getResource` 文件引用，除本条外**无第二例**
  （脚本自检有效：它把本轮尚未 `git add` 的新夹具正确报成 UNTRACKED）。

### D-02【P0｜V1 生产】18 张表的每一条 SQL 都必然 ERROR 1054
根因：`MybatisPlusConfig` 的 `ignoreTable()` 只是 `IGNORE_TABLES.contains(tableName)`，
**没有任何"该表是否真有租户列"的判断**（`SchoolTenantLineInterceptor` 只负责按表挑列名
`school_id`/`schoolId`）。不在清单里、DDL 又没这一列的表，SELECT/UPDATE/DELETE 被注入
`school_id = ?`、INSERT 被追加该列。

逐张比对 127 个 `@TableName` ↔ Flyway 建表/ALTER 列，命中 18 张：

```
bbs_user_wallet  bbs_user_wallet_record  bbs_payment_compensation  pay_config
task_order_applicant  bbs_ai_token  bbs_vip  bbs_user_level  bbs_user_address
bbs_badge  bbs_user_badge  bbs_focus  bbs_like_record  bbs_comment_like
bbs_voteresult  bbs_topic  bbs_topic_subscribe  bbs_sensitive_word
```
（V16~V60 里没有任何一条 `ADD COLUMN school_id` 落在这些表上——已按全部 ALTER 语句核对，
只有 bbs_page_template / bbs_lottery_participant / bbs_comment / bbs_popupnoremind / bbs_bbsconfig 有）

**动态证据**（把仓库自己的 `V15__user_wallet_and_payment_compensation.sql` 打进一次性 mysql:8.4 容器）：
```
列清单：balance create_time frozen_balance id total_income update_time user_id   ← 没有 school_id
SELECT id FROM bbs_user_wallet WHERE user_id='u1' AND school_id = 0;
  ERROR 1054 (42S22): Unknown column 'school_id' in 'where clause'
INSERT INTO bbs_user_wallet (...,school_id) VALUES (...,0);
  ERROR 1054 (42S22): Unknown column 'school_id' in 'field list'
```
为什么长期没人看见（三条都核到代码）：
1. 拦截器注册在 **feige-web**，而钱包相关单测全在 **feige-service**（不加载这个配置）；
   `test-schema.sql:217` 建的同名表也没有 school_id —— 测试夹具与真库在这一条上口径一致地都缺列。
2. `pay_config` 读失败被 `DynamicPayConfigManager.refresh()` 吞掉并降级到静态 yml
   （既有测试 `refresh_dbReadFailsFallsBackStaticUnconfigured` 恰好把这条降级路径钉成了契约）。
3. V1 带真库的集成测试同时挂 `@Tag("integration")` 与 `@EnabledIfEnvironmentVariable`，默认不跑。

另外两条清单本身的问题：`bbs_pay_config`、`bbs_task_order_applicant` 是**幽灵条目**
（真实表名是 `pay_config` / `task_order_applicant`，两个 bbs_ 前缀的名字从未被建表也从未被映射）——
与本文件里已经修过的 `bbs_secondhand_chat`、`bbs_loginrecord` 完全同型。

修复：18 个真实表名进 `IGNORE_TABLES`（附根因与"为什么看不见"的注释）。

> ⚠️ **上线口径（必须人定）**：这条修复会把"必然报错"变成"能用但无按校隔离"。
> 对 `pay_config` 尤其要注意——修好之后 **DB 里的商户配置会真的开始生效**（此前一直被吞掉、
> 走 yml）。若 `pay_config` 里存在历史遗留的 `enabled=1` 行，切上去的是那一套商户号/回调地址。
> 上线前先 `select config_type, mch_id, enabled from pay_config` 复核，再决定是否放行。
> `bbs_topic` / `bbs_sensitive_word` / `bbs_vip` 若要真正的跨校隔离，需要加列 + 回填，属另一条工单。

### D-03【P0｜V1 生产，未修】无请求上下文的线程把租户当 0，资金侧扫描恒空
`MybatisPlusConfig.getTenantId()` 在无 `RequestContextHolder` 时返回 `LongValue(0)`，
而所有业务行的 `school_id ≥ 1` ⇒ 回调线程 / MQ 监听 / `@Scheduled` 里的扫描语句
`... AND school_id = 0` **恒空集且不报错**。
- 已核到机制本身（`getTenantId()` 的 0 兜底 + `ignoreTable` 的清单式判定），
  以及同类先例已被承认过：`bbs_ai_chat_session/message` 正是因为这个原因被加进忽略清单。
- **本轮只证到"机制成立 + 影响面推断"，没有跑通一条端到端复现**。
  要证死需要：起 V1 应用上下文（带本拦截器），在 `@Scheduled` 线程里跑一次
  `closeExpiredPendingPayments`，断言它能看见 `school_id=1` 的行。
- 建议修法：给 MQ/定时入口一个显式系统租户作用域（绕过标志由 `getTenantId()` 读取，
  或注入合成请求属性），并补一条"扫描能命中 school_id=1 行"的真库回归。
- 交给 V1 owner 定：这条比 D-02 更"语义"，改的是"谁在替谁决定租户"。

### D-04【P0｜V2 资金，未修——本轮只登记】同一账户的 AVAILABLE+FROZEN 分录取决必冲突
`ledger_account` 一行同时承载 `balance_minor` 与 `frozen_minor`，但**只有一个 `version` 列**
（`V2__v2_money_and_audit.sql:14-27`）。而：
- `JooqLedgerRepository.balanceOf():250-266` 给两个槽位返回**同一个行版本**；
- `LedgerApplicationService.postOnce()` 把它原样塞进 `Map<AccountSlot,Long> expectedVersions`；
- `LedgerAccountCas.advanceCheckpoints():61-83` 按 `endingBalances()` 的**每个槽位**各发一条
  `UPDATE ... SET version=V+1 WHERE id=账户 AND version=V`。
  第一条把 V 推到 V+1，第二条 `WHERE version=V` 命中 0 行 → `OPTIMISTIC_LOCK_CONFLICT`；
  `post()` 换新事务重试 5 次，每次同样撞，最后抛出。
- 触发面（都是"同账户双槽位"的分录）：`WalletApplicationService.freezeLegs():362-369` /
  `unfreezeLegs():371-378` ⇒ **提现申请、风控冻结/解冻永久 409**，不是瞬时冲突。
- 为什么全绿：内存替身 `InMemoryPorts.append():167-203` 的 `Checkpoint` 以 `slotKey` 为键，
  AVAILABLE 与 FROZEN 各有**独立 version**——替身与真库恰好在这一条上语义不同；
  `LedgerInvariantTest:214/227` 因此常绿。全仓真库 IT 没有任何一条往 FROZEN 槽位过分录
  （`MoneyLedgerVerticalSliceIT` 只跨两个不同账户）。
- 建议修法（最小）：`advanceCheckpoints` 先按 `accountId` 归并再发 UPDATE——
  一行一条语句、同时写被触及的两列、版本只 +1；这与 `expectedVersions` 的
  "一次分录 ⇒ 每行 +1 版"假设一致。改完必须补一条真库 IT（提现 freeze 全链路），
  并让替身也按"行版本"建模，否则下次还是替身说了算。
- **本轮没有落这个补丁**：W2 正在 `feige-money`/`RefundApplicationService` 上连续提交
  （HEAD b1e07a82 本身就是他们的币种对齐修复），同模块并改会把两边的证据搅浑。

### D-05【P1｜V2 社交】收藏别人的内容必然 400 并整笔回滚 —— 已修
`ReactionApplicationService.notifyOwner()` 先算 `actionOf(kind)` 再判"要不要通知"，
而 `actionOf` 对 FAVORITE 是 `default -> throw VALIDATION_FAILED("FAVORITE 不产生通知")`
（其 javadoc 自己写着"收藏与转发是私人动作，不通知作者"）。
⇒ 收藏**自己**的内容能成（`ownerId==actor` 早退），收藏**别人**的内容必失败并回滚收藏事实。
- RED（pristine 树，未打补丁）：`CommentAccessTest.favoriteOfForeignContentSucceeds`
  报 `V2 FAVORITE 不产生通知`，同类其余 10 例全绿。
- 既有测试为什么看不见：`favoriteFolderVisibility` 用的是内容作者自己的身份；
  `V2ContentSocialE2EIT` 的 `@DisplayName` 里写着"…→收藏→…"，**正文里没有任何收藏步骤**
  （全文件除标题外 `收藏` 出现 0 次）——标题承诺了正文没做的事。
- 修复：`notifyOwner` 开头 `if (kind == FAVORITE) return;`；新增用非作者身份收藏的回归例。

### D-06【P1｜V2 越权】契约要求 SCHOOL_ADMIN/PLATFORM_ADMIN，代码按四角色并集放行 —— 部分已修
- 事实源：`openapi.yaml` 里 **23 条** `/api/v2/admin/**` 操作的 `x-roles` 恰为
  `[SCHOOL_ADMIN, PLATFORM_ADMIN]`；而 admin 控制器只有两档门禁
  （`V2AdminRequests.administrator` = `ActorRole.administrative()` 四角色，`moneyOperator` = 三角色）。
  服务端没有任何 `hasRole`/路径级授权可兜底（`feige-web`/`feige-bootstrap` 的 config 里为 0 处）。
  ⇒ 内容版主、财务运营都能打到这 23 条中的绝大多数。
- 已修的三处具体越权：
  1. `StudentVerificationApplicationService.revoke()`：原先只过 `requireSecondFactor`（内含
     `isAdmin()`＝四角色），补 `schoolAdministrator()` 门禁，与 `review()` 同档同位。
  2. `changePolicy()`：同上，且把角色判定放在参数校验之前（不让越权者用报文字段的对错探规则）。
  3. `RatingApplicationService.hideRating()/restoreRating()`：两个入口**收得到 `ActiveTenant`
     却从不使用**，按 id 直读 ⇒ A 校管理员可隐藏 B 校评价并连带重算 B 校课程聚合；
     补 `tenant.requireSameTenant(current.tenantId())`（同文件 `handleReport` 早就有这一行）。
     控制器侧改用新的 `V2AdminRequests.schoolAdministrator(request)`。
- 新增可复用谓词：`ActorRole.schoolAdministrator()`（`canReviewVerification()` 改为委托它），
  避免 21 条路由各抄一遍枚举——**这正是当初漏抄的原因**。
- **剩余 20 条未改**：需要一次成建制的收口（含 `adminListUsers`/`adminActOnUser`/
  `adminPublishAnnouncement`/`adminReleasePage`/`adminImportCourses`/`adminListAuditLogs` 等），
  每条要确认前端 capability 与实际登录角色不会因此 403。建议接 W1 的 §45 那条线一起做。
- 另：`POST /api/v2/payments/{id}/refund` 的 x-roles 含 STUDENT，服务端只校租户不校付款人
  （`RefundApplicationService` 未比 `order.userId()` 与 `command.requestedBy()`）；
  本轮**未独立复现**，按 HIGH 登记给 W2 定夺（修法：非本人且非 `canOperateMoney()` 即 ACCESS_DENIED）。

### D-07【P1｜小程序客户端】§29.12 的两条 P1 只修了管理端，小程序侧原样保留 —— 已修
- `apps/admin/src/v2/api/client.ts:772` 有"4xx（429 除外）是服务端裁决 ⇒ 不重发"的 `verdict` 闸门，
  `apps/mini-program/src/v2/services/api/client.ts:723` **没有** ⇒ 骑手接单撞
  `409 OPTIMISTIC_LOCK_CONFLICT`（envelope 里 `retryable=true`）会被自动重放到第 3 次，
  把服务端已经拒绝的状态迁移偷偷做成；带一次性 `otpCode` 的高危写更不能重放。
- 同文件 401 处理：admin 有 `classifyUnauthorized`（`:92`，只把 `AUTH_TOKEN_EXPIRED` 当过期），
  小程序**完全没有**这一层 ⇒ `AUTH_MFA_INVALID`/`ACCOUNT_DISABLED` 也会走刷新→轮转→重放→
  再 401→清会话，用户只因码填错就丢整条登录态。
- 修复：把两处口径原样移植进小程序客户端（附"两处必须一起改"的指路注释）。
- 证据：新增 3 例（1 条 409 不重发 + 2 条 401 分类）先跑成 **3 failed / 22 passed** 的变异检验
  （把 `verdict` 改成 false、把分类器改成恒 `refresh` 时恰好这 3 例翻红），恢复实现后 25/25 绿。
- 遗留（同一根因的不同表现）：两个客户端各有一份实现，这已经是**第二次**只改一边。
  真正的收口是把这段并进 `packages/api-core`（AGENTS.md 里它就是"两端共享请求层"），
  或由 `packages/api-contract` 导出唯一一份 `classifyUnauthorized`；本轮未做（会同时改两端装配）。

---

## 2. 已核到代码、但未落补丁（给 owner 的决定点）

| 编号 | 位置 | 一句话 | 为什么本轮没直接改 |
|---|---|---|---|
| N-1 | `feige-infrastructure/.../JooqReservationRepository.java`（`insertInto` 只有 RESERVATIONS） | `secondhand_listing_stock` **在生产代码里没有任何写入方**，`decrementStock` 恒 0 行 ⇒ 二手下单一律 `QUOTA_EXCEEDED "库存已被抢完"`；而 `CommercePlaceOrderAtomicityIT.failedPlaceOrderLeavesZeroRows` 不种库存却断言 QUOTA_EXCEEDED，把"行不存在"判成了"没货"，反向把这颗 bug 钉成契约 | 要定"二手一件货的库存语义"（`SecondhandListing` 没有数量字段），属产品口径 |
| N-2 | `NotificationApplicationService` + `SocialNotificationEventHandler` + `JooqNotificationFactGateway` | 社交侧与平台侧用**两种不同 dedupe_key 形状**写同一张 `notification` 表 ⇒ 同一条通知落两行，且事实侧那行的 `target_type` 为空，读路径 `requireColumn` 直接 500 | 只有 `events.transport=rabbit` 才暴露；改法要动消费者形态（改成只发渠道、或换表），与 W3/§34 正在做的事重叠 |
| N-3 | `SearchIndexMirrorHandler.onIndexUpsert`（缺 `portReachable()` 前置，`convergeUpsert` 有） | ES 关时 upsert 走"可重试"分支，微秒级烧完 `x-delivery-limit:3` 后永久进 DLQ，每次发布都填 `feige_v2_dlq_open_count` | 与 §33 的收口同文件族，留给 W5 |
| N-4 | `DeadLetterReplayService.java:85 vs :96-99` | 先重投再重置 inbox 行 ⇒ 消息可能在重置前就再次死信，回执 `REQUEUED` 而条目永久 `REPLAYING`；代码注释与语句顺序相反 | 同上；改法是两行换序 + 一条真 broker 用例 |
| N-5 | `InboxConsumerTemplate.java:106,112` | `inbox.update()` 的 CAS 结果被丢弃 ⇒ 抢输的一方仍 ACK，重投时处理器再跑一次；`StatsCounterEventHandler` 的 `+= delta` 非幂等 | 需要真并发用例才立得住，交 W5 |
| N-6 | `TradeApplicationService`（`confirmRefund` 等） | 全额退款回执落在 COMPLETED 单上：`canMoveTo(CANCELLED)` 抛错，而 `idempotency.tryClaim` 已自动提交 ⇒ 之后每次投递都"静默成功"，僵尸单+担保池不记账；多处 CAS/审计/outbox 是各自独立提交 | W2/W3 交界，且需真库 IT 定夺 |
| N-7 | `apps/admin/src/v2/views/shared/useCursorList.ts:96-99` | `restorePhaseAfterLoad` 用**本地筛选后**的 `rows` 判 `empty` 相位，清空筛选词后相位不自愈：正文停在 `el-empty`、说明却写"命中 20 行" | 已核到机制；改法（按 `loaded` 判相位 + 另出 `visiblePhase`）与并行会话正在改的 audit-logs 同族，避免撞车 |
| N-8 | `apps/admin/src/v2/views/shared/errors.ts:137-139` | 冲突分支固定说"（列表已刷新，请基于最新状态重新操作）"，而 3 个调用方失败分支**都不 reload** ⇒ 管理员照提示再点一次，打的还是同一行陈旧数据 | 同文件 110-114 的注释已经写清了这个区别（`describeFailure`），动作路径没用它；两行文案 vs 三处 reload，要一次定口径 |
| N-9 | `verification-review/index.vue:250-278` | `loadMore()` 与筛选切换之间没有代际令牌，慢响应会把"待审核第 2 页"追加进"已撤销"列表并改回旧游标（mini 的 `v2/pages/feed` 用 `loadGeneration` 正是为此） | 审核队列页面，改动要配一条竞态用例 |
| N-10 | `apps/mini-program/src/pages/edit-profile/index.vue:299-303` | 注销失败 `catch {}` 吞掉业务拒绝且一律踢登录：有在跑的单时用户只看到"注销失败"，理由全丢，数据其实完好 | 三行改动，建议并入小程序 UI 那一轮 |
| N-11 | `packages/api-core` 与两端 V2 客户端 | `packages/api-contract` 导出的 `UNAUTHORIZED_ERROR_CODES`/`RETRYABLE_ERROR_CODES` **零引用**，两端各自硬编码更窄的副本（连"禁止出现的租户字段"清单三处都不同） | D-07 的根因；这是装配级决定 |

## 3. 排除清单（核过、不是 bug；别再报一遍）

- `AiApplicationService.AiUsagePage` 加 `List.copyOf` 不会 NPE：唯一的构造点
  （`:572`）传的已经是 `List.copyOf(...)`；两处测试构造点传 `List.of(...)`。
- `Money` 用 `equals` 比较：`Money` 是 `record(long minor, String currency)`，无 BigDecimal，
  同币种下 equals 与 compareTo 等价。
- §31.4.4 的 `EventBacklogGauges` 探针列名错：HEAD 已修（`JooqEventBacklogProbe:45-46` 用
  `status`/`created_at`，与 `V5__outbox_inbox_jobs.sql:23,29` 对得上）。
- 内容删除/私信开场的跨校读写：`ContentAccessPolicy.moderationDecision` 与
  `DirectMessageApplicationService.openInTx` 两个方向都校了。
- 缓存命中越权：`ContentOutletService.detail` 先重算决策再取缓存，键里带 `policyVersion+viewerClass`。
- Token 吊销不生效：`TenantApplicationService:113-117` 每请求重读 `DeviceSession.isActive`。
- V1 金额 `equals` 比较、回调重复充值、Redis 故障丢消息、XFF 绕过限流：均已在
  `PaymentServiceImpl:1717/1736`、`PaymentCallbackConsumer:99-109`、`ClientIpUtils:91-107` 核过。
- 管理端 V1 跨账号缓存串读：登录与退出都调 `clearRequestCache()`。
- V2 管理端登出不 `clearCache()`：缓存键前缀是 `fingerprint(token):tenantScope(token)`，换会话即换作用域。

## 4. 本轮为"防复发"留下的可复用工具（已收进本目录，尚未接 CI）

- `tools/scan-classpath.cjs`：扫全部 java 源码里的 `classpath:` / `ClassPathResource` / `getResource`
  文件引用，报告 **MISSING / UNTRACKED**（D-01 那一类）。自检：会把未 `git add` 的新夹具点出来。
- `tools/scan-tenant-tables.cjs`：`@TableName` ↔ Flyway DDL 列 ↔ `IGNORE_TABLES` 三方对账，
  输出 A(必崩 1054)/B(有列但实体不带 schoolId ⇒ INSERT 落默认值)/C(解析不到建表)/D(幽灵条目) 四类。
  这正是 `MybatisPlusConfig` 注释里自己写了多年、但一直没人建的那条检查。
- `tools/scan-roles.cjs`：`openapi.yaml` 的 `x-roles` ↔ 控制器实际门禁档位对账（D-06 那一类）。

三者都要**在仓库根目录**跑（前两个按 `server/`、`server-v2/` 相对路径取文件，
`scan-classpath.cjs` 可另传仓库根作第一个参数，`scan-roles.cjs` 还读
`packages/api-contract/openapi.yaml`），例如 `node audit-evidence/full-sweep-2026-09-21/tools/scan-tenant-tables.cjs`。
要收成 `scripts/` 里的常驻门禁（含 `--self-test` 变异自检）请单独点头——
本轮不改 `scripts/` 与 `.github/workflows/`（CI 接线归 W8）。

## 5. 收口状态

补丁落地后在 scratch 树重跑：V1 全 reactor `mvn -o test` **2749 例 0 失败 0 错 / BUILD SUCCESS**
（原先 1 失败 1 错），V2 全 reactor `mvn -o test` **BUILD SUCCESS**。
V2 真库 IT 本轮未重跑（补丁改的都是单测层能覆盖的门禁/领域判定，未触碰仓储 SQL）——
下一次 `-Pintegration` 请连这条一起验。

---

# 第二拍：机械面全覆盖 + 逐行清单化（用户追问"每一行都看过吗"之后）

## 6. 先把分母钉住（可核的数，不是感觉）

`git ls-files` 全量按行统计，剔掉 `.m2/`、`.swc/`、`node_modules`、`pnpm-lock.yaml`、
`packages/*/generated/`、`docs|audit-*`、`*.md|*.log` 之后的**真源码分母**：

| 区域 | 文件 | 行 |
|---|---:|---:|
| server-v2 java | 852 | 138,498 |
| server-v2 其它(sql/yml) | 72 | 4,154 |
| server V1 java | 998 | 162,486 |
| server V1 mapper xml | 5 | 1,069 |
| server V1 其它 | 125 | 8,525 |
| apps/admin | 313 | 61,251 |
| apps/mini-program | 524 | 66,808 |
| packages | 152 | 29,423 |
| docker/k8s/scripts/root | 273 | 36,940 |
| **合计** | **3,314** | **509,154** |

第一拍（7 个分域代理）实际覆盖的是 money/commerce/identity/content/social/platform 主代码 +
两端 V2 客户端 + api-core + 部分 admin/mini 页面 + V1 支付/MQ/安全过滤器，
**远不是每一行**。因此补了两件事：机械面全量分析（下面 §7）与**逐文件判定清单**（§8）。

## 7. 机械面：每一行都被机器看过的下限证据

| 分析 | 命令 | 读数 |
|---|---|---|
| V1 编译+测试 | `cd server && mvn -o test` | 2749 例 0 失败 0 错（修 D-01 前 1 失败 1 错） |
| V1 静态分析 | `cd server && mvn -o -Pci verify -DskipTests` | **BUILD SUCCESS**，3 个模块各 `BugInstance size is 0` |
| V2 编译+测试 | `cd server-v2 && mvn -o test` | BUILD SUCCESS（12/12 模块） |
| V2 静态分析 | `cd server-v2 && mvn -o -Pci verify -DskipTests` | **BUILD SUCCESS**，`BugInstance size is 0` ×11 模块 |
| V2 真库 IT | `mvn -o -Pintegration test` | BUILD SUCCESS / IT_EXIT=0 |
| 前端类型 | `pnpm type-check` | 9/9 tasks |
| 前端静态 | `pnpm exec eslint apps/admin/src apps/mini-program/src packages`（只报告，**不带 `--fix`**） | `ESLINT_EXIT=0`，零 problem |
| 契约/一致性 | 18 个 `scripts/check-*.mjs` | 全 exit=0 |

### 但 V2 那个 0 有分母（新发现，登记为 D-09）

`server-v2/v2-spotbugs-excludes.xml`（76 行 / 16 个 Match）排掉了
`com.feige.v2.web.(security|rest).*`、`com.feige.v2.kernel.*`、各上下文 `*Configuration`、`.*$Builder`，
且 pom 写死 `<threshold>Medium</threshold>`（Low 优先级永不出头）。把排除文件换成空过滤器单跑：

```
feige-kernel  BugInstance size is   0     ← 整块排除，实际不排也是 0，无害
feige-web     BugInstance size is 116     ← EI_EXPOSE_REP2 63 / EI_EXPOSE_REP 51 / SE_BAD_FIELD 2
```

判定：114 条属 `MALICIOUS_CODE` 的 EI_EXPOSE_REP/REP2（DTO/Handler 持有可变引用），
这一族对 Spring 交付层是业界常见的主动容忍项，**因此我不把它算成 116 个 bug**；
但"V2 静态分析零缺陷"这句话的完整说法是"排除交付层与 kernel、且只看 Medium 以上之后 0 条"。
要看的两件事：① `SE_BAD_FIELD`×2（可序列化类持有不可序列化字段）建议单独判一次；
② 排除清单把整个交付层划掉，等于放弃了"交付层直连仓储"这类本仓已经定过口径的违规的机器把关
（现在那条只由 `scripts/v2/assert-v2-only.mjs` 守着，它确实存在且 exit=0，可以，但要写明）。

## 8. D-08：4,104 个"声称忽略、实际入库"的文件（P2，仓库卫生 + 一条潜在泄密路径）

```
git ls-files -i -c --exclude-standard | wc -l   →  4104      (~6.0 MB)
   4049  .m2/repository/**      ← 含 odc.mv.db：单个文件 2,026,308 行（OWASP dependency-check 漏洞库）
     48  .turbo/cache/**        ← turbo 构建缓存（含 .tar.zst 产物）
      2  .swc 编译插件二进制（在 apps/mini-program/.swc/…，单个 >10k "行"）
      1  .env.development    1 .env.production    1 apps/admin/.env.production
      1  .mvn-settings-local.xml   1 controller-map.txt   1 i18n-check.cjs   1 .superpowers/sdd/task-1-brief.md
```

- `.gitignore:106` 明明写着 `.m2/`，规则对**已跟踪文件无效** ⇒ 双方长期不一致而无人察觉。
- 后果（实测/可核）：每个 clone 与每次 CI 拉取多带 ~6MB；`.m2/repository` 会把内部
  artifact 坐标清单外带（remote 是 `github.com/gdpucanteen/feige-campus`，**是否公开仓库需你确认**）。
- 三个 `.env*` 我逐键查过：只有 `VITE_API_BASE` / `TARO_APP_API` / `VITE_WX_APP_ID` /
  `TARO_APP_WX_APPID`（AppID 与域名本就是前端公开值）与一个空的 `VITE_SENTRY_DSN`，
  **没有任何 SECRET/PASSWORD/PRIVATE 类键被提交**（按键名扫过，命中 0）。
- 真正的风险是往后：`.env.production` 已被跟踪 ⇒ 谁在里面填了 `JWT_ACCESS_SECRET` 之类，
  `gitignore` 拦不住，`git add .` 直接进历史。**这一条是本轮里最便宜的高价值修复**：
  `git rm -r --cached .m2 .turbo apps/mini-program/.swc .env.development .env.production apps/admin/.env.production …`
  （`--cached` 不动磁盘文件，本机离线构建不受影响）+ 把 `check-env-consistency.sh` 扩成
  "跟踪状态与 .gitignore 冲突即判红"。**本轮未执行**：这是一次 4,104 文件的索引级改动，
  且并行会话此刻正在往索引里放东西（见 §9），要动就由你定点点头。

## 9. 一次差点误报（记下来防自己再犯）

第二拍刚开始时，我把并行会话**未提交**的 `V2EventBackedE2EIT.java` 拷进扫描树，
spotbugs 报 `未结束的字符串字面值 ×11`（那条 `@Disabled` 的长说明写到一半），
我差点据此提报"提交即崩"级 P0。复验时 md5 已变：对方几秒内给每行续上了引号，
`mvn -o -pl feige-bootstrap -am test-compile` 干净通过 ⇒ **不是缺陷**。
教训：静态扫描树只放 HEAD；要纳脏树，报任何"别人名下"的结论前先重取指纹、复跑那一条命令。

---

# 第三拍：真 MySQL 上的迁移链重放 + 租户注入对账（2026-09-21 下午）

工具与代理这一轮的产出全部按"先复现再登记"处理：`w2h-sql-retry` 报的 5 条 CRITICAL 里
**3 条我复核为真并升级成有实证的 P0**，`w2j-infra` 报的 8 条 CRITICAL 里 **1 条被我否掉**
（DLX 说成 fanout，实际 `docker-v2/rabbitmq/definitions.json:20` 是 `"type": "direct"`）。

**环境事实**：`feige-v2-dev-mysql` = MySQL **8.4.11**，宿主端口 3307。本轮所有 V1 结论都在
两个**一次性空库**上跑出来：`audit_v1_fresh`（未修状态）、`audit_v1_fresh2`（已修状态），
跑完即 `DROP DATABASE`，不碰任何 V2 库、不碰 `feige_campus_v2*`。

## 10. D-10 / D-11：V1 全新安装根本装不起来（P0，已修）

把 V1__baseline…V61 按版本序**逐条**灌进空库（`mysql` 默认首错即停，与 Flyway 同语义）：

| 状态 | 结果 |
| --- | --- |
| HEAD 原样 | `ok V1 … ok V23`，**STOP at V24** `ERROR 1072 (42000): Key column 'postCount' doesn't exist in table` |
| 只改 V24 | 继续跑，**STOP at V58** `ERROR 1054: Unknown column 'order_buyer_review_time' in 'bbs_second_hand_order'` |
| 改 V24 + V58（本轮补丁） | **ALL 61 APPLIED CLEAN**，落库 97 张表 |

- **D-10【P0】`V24__p2p3_performance_indexes.sql:69`** 建索引写 `(`state`, `postCount`)`，
  而 `postCount` 是**实体属性名**，物理列是 `post_count`（`V23:18`、`Topic.java:29 @TableField("post_count")`）。
  守卫只探测**索引名**是否存在（`information_schema.STATISTICS … INDEX_NAME='idx_topic_state_postCount'`），
  空表上恒为 0 ⇒ 必然走到 ALTER ⇒ 1072。头注释第 8 行还"核对过列存在性"并写着 `bbs_topic(state,postCount)` —— 
  这正是把错处复述成依据。
- **D-11【P0】`V58__secondhand_review_tags.sql:11,22`** 用 `AFTER \`order_buyer_review_time\`` /
  `AFTER \`order_seller_review_time\`` 定位新列，而这两列**全仓任何 .sql 都没建过**（`grep -rl order_buyer_review --include=*.sql`
  只命中 V58 与它的 U58）。守卫同样只看"新列在不在"，不看锚点在不在 ⇒ 1054。
- **为什么一直没人发现**：V1 的"集成测试"跑的是 H2 + `feige-service/src/test/resources/test-schema.sql`，
  那份 schema 连 `bbs_content` 都不建；真库测试还要 `INTEGRATION_TEST=true` 才启用。
  于是"迁移链能不能从头走完"这件事在整仓**没有任何一条自动检查**。
- **修法（已落地，最小面）**：V24 只把列名改对、**索引名保持不变**（不改守卫键，已建过该索引的库仍走
  `already exists` 分支 ⇒ 无操作）；V58 只删掉两个 `AFTER` 子句（列追加到表尾，语义不变）。
  两个文件各加一段头注释说明改了什么、为什么。
- **发布注意（必须走窗口）**：原地改历史迁移会改 checksum ⇒ 已有环境需 `mvn flyway:repair`，
  这与 V24 头部本来就写着"V38 曾原地改写、已有环境需 repair"是同一套既有做法。
  若某套线上库的 `bbs_topic` 真有一列叫 `postCount`（即当年是手工建的），索引会改成覆盖 `post_count`：
  上线前先跑 `SHOW INDEX FROM bbs_topic WHERE Key_name='idx_topic_state_postCount';` 与
  `SHOW COLUMNS FROM bbs_topic LIKE 'post%';` 对一次账。

## 11. D-12：内容/板块整条链路在真库上恒 1054（P0，已修，真进程复验）

`bbs_content`、`bbs_plate` 的物理租户列是 **camelCase `schoolId`**（`audit_v1_fresh2` 实测：
`bbs_content -> schoolId int`、`bbs_plate -> schoolId int`，两表都**没有** `school_id`），
实体也确实按 camel 映射（`Content.java:40 @TableField("schoolId")`、`Plate.java:26`）。
但 `MybatisPlusConfig.CAMEL_CASE_TENANT_TABLES` 只有 3 项（`bbs_inform`/`bbs_activityowner`/`bbs_userschool`），
两表又不在 `IGNORE_TABLES` ⇒ `ignoreTable()` 判假 ⇒ 拦截器注入默认列名 `school_id`。

**这不是推理，是跑出来的。** 新增真库门
`server/feige-web/src/test/java/com/feige/web/config/TenantColumnInjectionRealDbTest.java`
（`@Tag("integration")` + 缺 `FEIGE_REALDB_URL` 时 assume 跳过；用真 MyBatis-Plus + 真 MySQL 建 SqlSessionFactory）：

```
修前：Tests run: 2, Failures: 1, Errors: 1
  ### SQL: SELECT contentId, userId, plateId, schoolId, … FROM bbs_content
  ###      WHERE deleted = 0 AND school_id = 0
  Cause: java.sql.SQLSyntaxErrorException: Unknown column 'school_id' in 'where clause'
修后：Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 + BUILD SUCCESS
```

修的是名单归属：两表进 `CAMEL_CASE_TENANT_TABLES`（该机制的存在理由就写在文件注释里：
"仅注入的列名不同（schoolId 而非 school_id）… 否则注入不存在的 school_id 列必然运行期 Unknown column"）。
选它而不是塞进 `IGNORE_TABLES`：这两张表**本来就需要**按校隔离，忽略=换一个问题。

**量具自证**：`manifests/scan-tenant-injection.cjs` 第一版把 `IGNORE_TABLES` 读成 3 项
（`indexOf("IGNORE_TABLES")` 先命中 javadoc 引用，于是抓到上一个 `Set.of` 的成员），
A 段虚报到 80 条。现已改为锚定 `Set<String> IGNORE_TABLES = Set.of(` 声明，
并加 selftest（IGNORE>50、`bbs_school`/`bbs_user` 在册、CAMEL≥3、两表无交集）；
另用行级负对照证明判别力：把两行改回未修状态 ⇒ `== B 名单缺项(1054): 2 ==` 点名 bbs_content/bbs_plate，
当前状态 ⇒ `B: 0`。修后对 `audit_v1_fresh2` 全量重扫：分母 **127 实体表 / 97 schema 表 / IGNORE 62 / CAMEL 5**。

## 12. D-13：V54 删掉了拦截器仍在注入的列（P0，未修——要一句口径）

`V54__drop_comment_school_id_dead_column.sql:41` 守卫删除 `bbs_comment.school_id`，
理由写在头注释里："`Comment.java` 实体本就无 school_id 字段…删列不影响任何 Java 代码路径"。
**这句话漏了拦截器**：租户过滤发生在 SQL 层，与实体有没有该字段无关。
`"bbs_comment"` 不在 `IGNORE_TABLES`（精确 grep 零命中，只有 `bbs_comment_like`）、不在 camel 名单，
而 V61 后真库里 `bbs_comment` 一个 school 列都没有（实测 `INSERT … (school_id) VALUES (1)` →
`ERROR 1054: Unknown column 'school_id' in 'field list'`）⇒ **评论的读写与计数在 V54+ 的库上全灭**。

两条路，取向不同，我不替 owner 决定：
1. `V62` 守卫式重建 `school_id INT NOT NULL DEFAULT 0` + 按 V3 的 `UPDATE … JOIN bbs_content` 回填，
   保住行级隔离（代价：一次维护窗口 + 回填扫表）；
2. 把 `"bbs_comment"` 加入 `IGNORE_TABLES`（代价：评论不再按校过滤，可见性只靠"帖子查不到就点不到"，
   而 `commentNum` 一类聚合计数会跨校累加）。
我倾向 1（与本文件里 `bbs_announcement` 当年"camel 列名 + 全局行"被迫走 IGNORE 的处境不同，
`bbs_comment` 没有"全局评论"语义）。**需要一句口径即可动手。**

## 13. D-14：实体映射了 9 个 DDL 从未创建的列（P1，未修）

`Secondhand.java`（`@TableName("bbs_second_hand_order"`）声明 41 列，V61 后的真库只有 36 列，
差 **9 列**（脚本用实体自己的 `@TableField` 注解生成列名，不是我手抄）：
`condition_level, order_buyer_rating, order_buyer_review, order_buyer_review_time, order_buyer_review_tags,
order_seller_rating, order_seller_review, order_seller_review_time, order_seller_review_tags`。
把实体列拼成 MP 形状的 SELECT 打到真库即
`ERROR 1054: Unknown column 'condition_level' in 'field list'`；`SecondhandMapper extends BaseMapper<Secondhand>`
且 `SecondhandServiceImpl` 在用 ⇒ 二手交易在迁移建出的库上查不动。
V58 本可补齐其中 2 列（D-11 修完已能落地），剩 7 列**没有任何迁移建过**。
修法是一条守卫式 `V62/V63` 追加 NULL 列（可 U* 回滚，不触资金/认证/审计事实）；
需要 owner 先确认"线上库里这些列是否存在"——若存在，则线上库不是这条链建出来的，那是另一个更大的问题。

## 14. D-15：`security-gate.sh` 规则 11 结构上不可能失败（P1，已修）

`scripts/security-gate.sh:222` 原样 `if ! cd "$SERVER_DIR" && mvn compile … ; then`。
bash 文法里 `!` 只取反**紧挨它的那一条 pipeline**（`and_or` 的 `&&` 后续不带 `!`）⇒
`cd` 成功 ⇒ `! cd` 为假 ⇒ `&&` 短路 ⇒ **Maven 根本不跑** ⇒ 恒打印 PASS、`ERRORS` 永不 +1。

两向实测（都在隔离扫描树 `feige-audit-wt`）：
- 种一个真编译错（`GateCanaryBroken.java`：`return "…"` 于 `int` 方法），
  先证明它进了构建：`mvn -o compile` → `BUILD FAILURE`，
  `ERROR … GateCanaryBroken.java:[5,16] 不兼容的类型: java.lang.String无法转换为int`；
- **未修的门禁**：`🔨 [11/11] Maven 编译门禁... ✅ PASS`（同棵树同一份源码）；
- **修后门禁**：`[11/11] … [ERROR] COMPILATION ERROR : … GateCanaryBroken.java` 且脚本 `gate-exit=1`。

修法：`if ! (cd "$SERVER_DIR" && mvn compile …); then` —— 恢复对整个 `cd && mvn` 取反，
顺带不再泄漏 cwd。跑完删掉探针文件并确认它不在目录里。

## 15. 顺手钉掉的几条（登记，不修）

- **D-16【P2】幽灵实体表 31 张**：A 段里 35 条"表在库里不存在"，其中 31 张
  （`bbs_advsignup / bbs_aiagentrecord / bbs_aisearchrecord / bbs_aitokenchangerecord / bbs_commentkeyword /
  bbs_contentkeyword / bbs_cozedataset / bbs_cozedocument / bbs_crossschoolcontent / bbs_focusban /
  bbs_focussearchrecord / bbs_group_member / bbs_loginstatistics / bbs_mark / bbs_partychatlog /
  bbs_ragschoolconfig / bbs_raguploadlog / bbs_schoolcampus / bbs_schoolinfo / bbs_searchrecord /
  bbs_secondhandrider / bbs_shorturl / bbs_taskchat / bbs_token / bbs_useradv / bbs_usercontent /
  bbs_userinfocard / bbs_userorder / bbs_userphone / bbs_userrecord / bbs_usersecondhand / bbs_usertag /
  secondhand_item`）在**全仓任何 .sql 里没有定义**（`bbs_cate`/`bbs_token`/`secondhand_item` 三张在
  V42 里被提到但 V61 后的库里仍没有）。任何一次调用都是 1146。要判的是"这些实体是否已死"，
  不是补 DDL —— 需要 owner 逐个点名。（分母：127 张实体表；A 段 35 = 31 无定义 + 3 V42 提及未落 + bbs_comment）
- **D-17【P2】有租户列却被 IGNORE：14 张**。逐条回看代码注释后，**13 张已写明理由**
  （全局行语义 / 靠 userId 关联 / 服务层过滤），只有 `bbs_page_template_release_outbox`
  的条目是裸的（`MybatisPlusConfig.java:89`，无注释无理由）。按"漏隔离"处理这一张即可，别把 14 张一起报。
- **V59 的 `||`**：确认属实且更精确了 —— `V59:21-25` 用 `||` 拼 SQL，MySQL 8.4 默认 sql_mode 下 `||` 是逻辑或，
  空表/无重复时走 `IF(...,'SELECT 1')` 分支所以"跑得过去"（本轮全链重放里 V59 就是 clean），
  **真有重复行时才进那条拼接分支** ⇒ 迁移恰好在它要发挥作用的场合崩。修法：改 `CONCAT(...)`。
- **`check-migration-consistency.mjs` 的盲区**：本轮 3 条 P0（V24/V58/D-14）全都能被
  "空库上按序重放 V1..V6x"这一条抓住，而现有门只查版本连续 + 最新版本有 U*。
  建议把本轮用的一次性重放做成门（脚本形态我可以补）。

## 16. 排除清单（第三拍新增，别再报一遍）

- **`docker-v2/rabbitmq/definitions.json` 的 DLX 不是 fanout**：`"name": "feige.v2.dlx"` 紧接
  `"type": "direct"`（:18,:20），全文件没有 `"type": "fanout"`。代理那条"一条死信复制到 8 个域"不成立。
- 代理顺带给的"V16 generated 列会因 NULL 失效""V17/V24 的 AFTER 锚点不存在""media_object 键长超 3072"
  三条，复核理由（NOT NULL 前置、锚点确实存在、键长在 DYNAMIC 限内）与本轮全链重放 V16/V17/V24 全 clean 一致。

## 17. D-18：V1 在 HEAD 上根本起不来 —— 三处 Bean 循环（P0，未修，要口径）

同一条链路上跑出三条独立证据（都用已提交的 HEAD 代码；涉及的 `UserServiceImpl`/`ScoreRecordServiceImpl`
`git status` 干净、三方 md5 一致）：

1. **真进程**：`java -jar feige-campus.jar`（一次性空库、Flyway 自己报 `Successfully applied 61 migrations`）
   → `APPLICATION FAILED TO START`，
   `userServiceImpl → scoreRecordServiceImpl → userServiceImpl: Requested bean is currently in creation`。
2. **仓库自己的上下文测试**：`mvn -o test -pl feige-web -Dtest=ApiIntegrationTest -Dsurefire.excludedGroups=`
   → `Tests run: 6, Failures: 0, Errors: 6`，六条同一根因（链路更长：
   `adminCommentController → commentServiceImpl → contentServiceImpl → admireServiceImpl
   → scoreRecordServiceImpl → userServiceImpl → scoreRecordServiceImpl`）。
3. **放开开关也救不回来**：加 `--spring.main.allow-circular-references=true` 再启 →
   `secondhandServiceImpl has been injected into other beans [secondHandChatServiceImpl] in its raw version
   as part of a circular reference, but has eventually been wrapped` ⇒ 环 + `@Transactional` 代理是硬失败。
   我在前两处挂 `@Lazy` 之后（boot9），第三处 `paymentServiceImpl ⇄ clockInServiceImpl` 又顶上来。

**为什么 CI 照不出来（结构性盲区）**：全仓 4 个 `@SpringBootTest` 都在 feige-web，
且**全部**带 `@Tag("integration")`；而 `server/pom.xml:56` 写死
`<surefire.excludedGroups>integration</surefire.excludedGroups>` ⇒ 默认 `mvn test` 一条上下文测试都不跑。
`-Dtest=ApiIntegrationTest` 不加覆盖时更是打印 `Tests run: 0 / BUILD SUCCESS`（本轮我自己差点把它读成"通过"）。
⇒ **"2749 例全绿"从未启动过一次 Spring 上下文**；我之前把 V1 的 `-Pci verify` 记作"绿"，
至少没有覆盖到这条链，**该结论收回**（见 EVIDENCE 第 7 节）。

**需要口径的地方**：断三处环 = 决定"谁不该依赖谁"，这是分层设计判断不是补丁：
`UserServiceImpl→ScoreRecordService`（邀请奖励）、`SecondhandServiceImpl↔SecondhandSettlementService`（结算回调）、
`PaymentServiceImpl↔ClockInService`（打卡奖励）。我已挂的两处 `@Lazy` 只保证"这两条边不再成环"，
**不足以让 V1 启动**，请勿据此以为问题已解决。建议要么一次把三处按同一原则断开，
要么显式写进配置并连带处理 raw/wrapped 那一处（后者是次优解，会长期掩盖分层问题）。

## 18. D-19：管理端骑手余额恒显示 ¥0.00（P0 读数错误，已核到三点，未修）

- 实体：`ErrandRider.java` 的 `balance`（连同 `idCard`/`studentId`/`qualificationImg`）带 `@JsonIgnore`；
- 出口：`ErrandRiderController:93` `GET /list`（管理端，`requireAdmin`）**直接返回裸实体**
  `CommonResult<PageResult<ErrandRider>>` ⇒ JSON 里根本没有 `balance` 键；
- 页面：`apps/admin/src/views/business/rider.vue:83` `¥{{ (row.balance || 0).toFixed(2) }}` ⇒ 恒 `¥0.00`。

同文件里 `ranking()` 已经是正确写法（构造 `LinkedHashMap` 白名单投影），
所以修法是给管理端 `list` 也做一次显式投影（把 `balance`/`studentId` 放回来、继续不暴露 `idCard`），
而不是把 `@JsonIgnore` 摘掉（那会让骑手自己的 `/info` 与所有返回该实体的口都放宽）。
`rider-coverage.spec.ts` 从未给这些字段种值 ⇒ 现有用例结构上不可能发现它。

## 19. 第二波 admin 桶里我已亲验的两条（其余待逐条复验）

slice-02（51/51 覆盖）报了 5 条 High，我先抽了两条能机械判的：

- `page-builder/renderers/NoticeBlock.vue:8`：把"滚动速度"直接当成 CSS 动画**时长（秒）**用
  （`animation: notice-scroll ${data.speed || 60}s linear infinite`）⇒ 速度调大 = 滚动变慢，方向相反；
- `page-builder/renderers/CarouselBlock.vue:55-59`：`setInterval(…, 3000)` 硬编码，
  从不读 `autoplay`/`interval`。这条比代理给的措辞更硬，因为
  `packages/page-renderer-schema/src/defaults.ts:42` 就声明了 `interval: 3000`
  且 `index.spec.ts:107-108` 把它钉成契约 —— 是"契约里有、渲染器不读"，不是"随手写死"。

slice-00（76/76）另有 3 条 High 待我复验（`party.vue` 筛选不下推、
`invite-lottery.vue` 管理员每次打开页面被自动报名进抽奖、`business-views.spec.ts` 22 个"冒烟挂载"只断
`childNodes.length>0` 且 mock 的方法名 `getList` 与真实 API 的 `list` 对不上）；
slice-01/03 还在跑。**代理报的一律不算已确认**，只登记为"待复验"。

## 20. D-20：管理端"数据分析"三张卡恒 0（P1，已修，负对照证明防线有效）

四张卡里只有一张接对了线。后端 `AdminDashboardServiceImpl` 往 map 里 put 的键是
`totalUsers` / `totalPosts`（:81,:83），而 `apps/admin/src/views/data/analysis.vue:130-133` 读的是
`totalUsers` / **`totalContents`** / **`totalComments`** / **`todayNewUsers`** —— 后三个键后端从来没有产出过
（`grep` 整个 stats map 只有 `dau, todayPosts, todayComments, todayRevenue, totalUsers, totalPosts,
pendingReviewContents, pendingInforms, manualReviewQueueDepth`）。⇒ 三张卡 `|| 0` 静默显示 0。

**而且既有测试把这个 bug 钉成了契约**：`data-views.spec.ts:63` 自己 mock 了
`{totalContents: 500, …}`，`:84` 再断 `stats.totalContents === 500` —— 断的是"袋子内容"而不是"页面渲染"，
所以组件读什么键它都看不见。我做负对照时把组件改回 `totalContents`，**vitest 6 例照样全绿**，
这条实测把"该测试无判别力"钉死了。

修法（三处，都已做）：
1. 后端补两个真键：`totalComments = commentService.count()`、
   `todayNewUsers = userService.count(createTime ∈ [今日0点, 明日0点))`（与同文件 `today*` 一族同口径）；
   `mvn -o test -Dtest="*Dashboard*"` → **13 例绿**（8+5），且全量 V1 `mvn -o test` 回到
   **267 + 2751 + 1576 = 4594 例，0 失败 0 错**。
2. 前端 `stats.totalContents` → `stats.totalPosts`；spec 的 mock/断言同步换成真键名。
3. **防线换成能被证伪的那种**：`const stats = reactive<Record<string, number>>({})` 改为具名
   `Partial<DashboardStats>`（11 个键与后端 put 一一对应）。负对照：把组件改回读 `totalContents`，
   `npx vue-tsc --noEmit -p tsconfig.json` 立刻
   `error TS2551: Property 'totalContents' does not exist … Did you mean 'totalComments'?` ⇒ 键名打错
   从"静默显示 0"变成"编译失败"。

**剩余缺口（诚实登记）**：新加的两个后端键只被"能编译 + 既有 13 例不受影响"覆盖，
没有一个断言说"map 里必须有 totalComments/todayNewUsers"。要把这条钉死，得在
`AdminDashboardServiceImplTest` 里补两行断言（或做一份前后端共用的 stats 键清单）；我没做，别当成已做。

## 21. 排除清单（第四拍：代理报的 security 类 Critical 复核为假）

- **`users/verification-review.vue:57` "任意 ROLE_ADMIN 能看到他校明文姓名 + 证件照"——不成立。**
  该页走 `GET /admin/certification/list` → `UserSchoolServiceImpl:141 pageVerificationsForAdmin`，
  服务层只在 `schoolId != null && > 0` 时加条件、**没有** `@InterceptorIgnore`；
  而 `UserSchool.java:16 @TableName("bbs_userschool")` + `:25 @TableField("schoolId")`
  正好命中 `MybatisPlusConfig:68` 的 camel 名单 ⇒ 租户拦截器自动注入 `schoolId = <当前学校>`。
  行级隔离在 SQL 层是有的，代理只看了服务层就下了结论。
  顺带一个**功能性**副作用（不是泄露）：平台级管理员的 `schoolId` 是 0/空，注入后变成
  `WHERE schoolId = 0` ⇒ 他在这一页**什么都看不到**。要不要给平台管理员开"跨校查看"是产品口径。
- `analysis.vue` 之外，slice-01 报的"金额是分"假设被它自己用 DDL 证伪（`DECIMAL(x,2)` 元），
  与我本轮 V1 侧的复核一致 —— V1 全线是元，V2 全线是 `*_minor` 分，**跨 V1/V2 的界面才是危险区**（见 D-03/D-14）。
