# V9 并行会话在途改动提交前复审（v9-parallel）

> 复审对象：`git status --short` / `git diff HEAD`（116 个已跟踪修改 + 26 个未跟踪新文件，含迁移 V43~V46）。
> 说明：任务提示中 4 个 v8 残留文件（editor.vue / editor-views.spec.ts / payment.ts / party-detail/index.vue）**已不在当前工作树 diff 中**（HEAD `d7f1136` 已提交且工作树干净），无需剥离。
> 门禁实测：`check-api-route-sync.mjs` ✅（199 前端端点 / 513 后端端点，无断链）；`check-migration-consistency.mjs` ✅（46 个迁移，最新 V46）。
> 日期：2026-09-16。只读复审，未修改任何源码文件。

---

## 专项一：V43~V46 迁移

### V9-1 [P2] DATABASE-MIGRATIONS.md V45/V46 行事实错误：列名写错 + 幂等模式标错
- 文件：`docs/operations/DATABASE-MIGRATIONS.md:75-76`
- 现文：V45 行写"为 `bbs_secondhand_chat` 增加 `offer_state`…**静态**（ALTER TABLE 幂等）"；V46 行写"**静态**（ALTER TABLE 幂等）"。
- 问题（三处）：
  1. 表名错：实际表是 `bbs_second_hand_chat`（V45 SQL 第 5 行），不是 `bbs_secondhand_chat`——这正是 C-8-TENANT 登记簿里批评过的同款表名笔误；
  2. 列名错：物理列是 camelCase `offerState`（V45 SQL 第 8 行 `ADD COLUMN \`offerState\``，实体 `@TableField("offerState")`），不是 snake_case `offer_state`。运维按文档查 `offer_state` 列会得出"迁移没生效"的错误结论；
  3. 幂等模式标错：V45/V46 都是 `information_schema` 探测 + `PREPARE/EXECUTE`，按本文自己的分类属于**动态**，不是静态。
- 建议：V45 行改为"为 `bbs_second_hand_chat` 增加 `offerState`（camelCase，对齐实体注解）… **动态**（探测列存在 + PREPARE/EXECUTE）"；V46 行幂等模式同样改为**动态**。§8 补充节的表述（"为 bbs_second_hand_chat 增加 offerState…information_schema + PREPARE/EXECUTE 守卫"）是对的，把 §2 表行与其对齐即可。

### V9-2 [P3] V43 未做唯一键兜底（与 V34 同表族风格不完全对齐）
- 文件：`server/feige-web/src/main/resources/db/migration/V43__secondhand_want_relation.sql:9`
- V34 为 `bbs_secondhand_favorite` 建表后额外幂等补建了"存量表缺唯一键"的兜底分支（V34 SQL 31~43 行）；V43 只在新建时带 `uk_secondhand_want_user_item`。全新库没问题；但若某环境曾用旧代码手工建过同表名无唯一键的表，`CREATE TABLE IF NOT EXISTS` 会静默跳过，唯一约束缺失 → `wantItem` 的 DuplicateKeyException 幂等兜底失效（并发下可能重复计数）。
- 建议（可选，非阻断）：比照 V34 加 `information_schema.STATISTICS` 探测 + 有重复数据时退化为普通索引的守卫段；或接受并在 KNOWN-ISSUES 登记一行。
- 其余各项正确项（一行带过）：V43/V44 `CREATE TABLE IF NOT EXISTS` 为 MySQL 8.4 合规静态写法，无 MariaDB `IF NOT EXISTS` 列语法；V45/V46 的 `information_schema.COLUMNS` 守卫 + `IF()/PREPARE/EXECUTE/DEALLOCATE` 写法正确且可重复执行，U43~U46 与 V 一一对应且幂等（U43/U44 `DROP TABLE IF EXISTS`，U45/U46 反向守卫）；版本链 V42→V43→V44→V45→V46 连续；V43 列类型（VARCHAR(32)/DATETIME）与 `SecondhandWant` 注解一致；V44 列与 `Feedback` 注解一致（`created_at/updated_at` 显式 @TableField）；V45 `AFTER readState`、V46 `AFTER homepageView` 的锚点列在 V42 基线/V1 中均存在；V45/TINYINT 对实体 `int offerState` 无冲突；`V42EntityTableBaselineTest` 已为 `offerState` 加跳过分支并新增 V45 断言，`locale` 不受影响（bbs_user 不在 26 表基线清单内）。

---

## 专项二：V45 出价幂等 × 既有议价链路

### V9-3 [P2] offerState CAS 只改卖家副本，买家副本永远 pending（前端永久依赖通知扫描兜底）
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondHandChatServiceImpl.java:221-236`；`apps/mini-program/src/pages/chat/offer.utils.ts:98-100`
- 问题：二手聊天是双副本架构（`sendMessage` 分别落 `userId=sender` 与 `userId=receiver` 两行，见 SecondHandChatServiceImpl.java:296-332）。`acceptOfferAndUpdatePrice` 的 CAS `eq(id, chatId)` 只命中卖家持有的那一行副本，**买家副本的 `offerState` 永远是 0**。前端 `isOfferAccepted` 的 `if (offer.offerState === 1) return true` 只对卖家侧生效；买家侧每这一次都要靠"卖家已接受出价 ¥x.xx"系统通知文本扫描推断——注释说"notice scan remains for pre-V45 rows"，实际上它对**所有买家副本永久生效**。当前功能正确（通知消息必落库），但 V45 的"持久化已接受态"对买家的核心场景（换设备、通知被刷出 200 条窗口）没有生效，正是它要解决的场景。
- 建议（可直接执行）：在 claim 成功后追加一条对称 UPDATE，把同一逻辑出价的另一副本也置 1。出价消息的双副本共享 `senderId=买家, receiverId=卖家, messageType=2, messageContent`（内容含 itemId+price），且副本行 id 不同但内容一致，可用：
  ```java
  baseMapper.update(null, new LambdaUpdateWrapper<SecondHandChat>()
          .eq(SecondHandChat::getSenderId, offerMsg.getSenderId())
          .eq(SecondHandChat::getReceiverId, offerMsg.getReceiverId())
          .eq(SecondHandChat::getMessageType, OfferMessageCodec.MESSAGE_TYPE_OFFER)
          .eq(SecondHandChat::getMessageContent, offerMsg.getMessageContent())
          .eq(SecondHandChat::getOfferState, OFFER_STATE_PENDING)
          .set(SecondHandChat::getOfferState, OFFER_STATE_ACCEPTED)
          .set(SecondHandChat::getUpdateTime, LocalDateTime.now()));
  ```
  （在主 claim 之后、通知发送之前执行即可，同事务内。）若评估后不做，请在 V45 补充节如实写明"幂等态仅落卖家副本，买家侧仍依赖通知扫描"，并撤回 offer.utils.ts 中"pre-V45 rows"的误导性注释。
- 正确项（一行带过）：幂等键粒度 = 单条出价消息行，不是 (buyer,item)——同一买家对同一商品多次出价各生成新消息行（新 id，offerState=0），**合法再次出价不受影响**，粒度正确；claim 放在金额/身份/消息类型/载荷四重核验之后、`updatePrice` CAS 之前，后续任一步抛错由 `@Transactional(rollbackFor=Exception.class)` 整体回滚还原 pending，不会出现"claim 成功但没改价"的卡死；并发双 accept 在 InnoDB 行锁下收敛为"一方成功、另一方读到已提交的 accepted 幂等返回或 409 重试"，无双重改价/双通知；已接受后的重复 accept 静幂等返回 200，语义与 `SecondHandChatController.acceptOffer` 兼容；`ErrorCode.CONCURRENT_UPDATE_FAILED`(40901) 为既有常量；mini 端 `chat/index.vue:582` 直接 cast API 行，`offerState` 字段自然透传到 `isOfferAccepted`；`SecondHandChatCoverageTest.acceptOfferIsIdempotentAfterTheOfferWasAccepted`（mock thenAnswer 置位+thenReturn(0)）真实断言了 updatePrice/sendMessage/sendNotification 各只一次，断言真实。

---

## 专项三：V43 想要关系 × 既有收藏/浏览

- 正确项（一行带过）：`bbs_secondhand_want` 与 `bbs_secondhand_favorite`/`bbs_secondhand_view_history` 三表结构同形是**有意的语义分表**（实体注释与 V43 头注均写明"购买意向与收藏是两种独立行为"），mini 端 detail/index 的"我想要"按钮同时调 `secondhandApi.want` + 跳聊天，收藏按钮独立存在，无重复建设；`wantItem` 查-插-捕 DuplicateKeyException 幂等（MyBatis 下捕获不标记 rollback-only），`orderState==0` 在售校验与 `updatePrice` 同一口径，本人商品拒绝与前端 `不能联系自己哦` 守卫互补；路由 `POST /v1/secondhand/{id}/want` 与 mini `secondhand.ts:258` 对齐（路由门禁实测通过）；`@RateLimit(20/60s)`；`bbs_secondhand_want` 无 school_id 列，加入 IGNORE_TABLES 正确（见专项六）。唯一小瑕疵见 V9-2。

---

## 专项四：V44 反馈工作流

### V9-4 [P2] FeedbackServiceImpl.reply 对 null status 抛 NPE（500 而非 400）
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/FeedbackServiceImpl.java:96`
- 代码：`if (!StringUtils.hasText(id) || !STATUSES.contains(status))`
- 问题：`STATUSES = Set.of("pending",...)` 是不可变集合，`contains(null)` 抛 `NullPointerException`。`ReplyDTO.status` 无校验注解，`PUT /v1/feedback/admin/{id}` 传 `{"reply":"x"}`（缺 status）时返回 500 而非 400。
- 建议：改为 `if (!StringUtils.hasText(id) || status == null || !STATUSES.contains(status))`，并在 `ReplyDTO` 上加 `@NotBlank`（项目 DTO 校验惯例）。

### V9-5 [P3] 反馈状态机无迁移约束（任意状态可互转）
- 文件：`FeedbackServiceImpl.java:93-117`；`apps/admin/src/views/settings/feedback.vue:70-75`
- 问题：`reply()` 接受四状态任意跳转（closed→pending、resolved→pending 均可）。管理工具场景可接受，但"闭环"语义下 closed 后被改回 pending 会再次触发用户通知。
- 建议：至少禁止从 `closed` 迁出（`if ("closed".equals(existing.getStatus()) && !"closed".equals(status)) throw ...`），或在 docs 中明示"状态可任意回转属预期"。

### V9-6 [P3] mini 反馈页注释已过时（声称后端无 /v1/feedback 路由）
- 文件：`apps/mini-program/src/package_misc/pages/feedback/index.vue:129,152`
- 问题：BUG-20 注释"后端暂无 /v1/feedback 路由，历史记录不可用（提交同样会失败）"——本批 FeedbackController 已落地，注释与事实相反，误导后续维护。
- 建议：删除/改写两处注释为"已由 FeedbackController 支持"。

- 正确项（一行带过）：此前的 `/v1/feedback` 确不存在（历史审计登记 BUG-20），本批为**新建**而非重建，无旧 feedback 表/端点冲突；SecurityConfig 无 @PublicApi → `/v1/feedback/**` 全部走 `publicApiAuthorizationManager`（authenticated），submit/listMine 均从请求属性取 userId 且 service 层再校验空值，无越权；`listMine` select 显式排除 contact/contact 之外字段（联系方式仅管理员可见，与实体注释一致），admin 列表返回 contact 供回访符合设计；admin 接口 `@PreAuthorize("hasRole('ADMIN')")` + `adminSchoolScope`：超管（schoolId=0/null，isSuperAdmin 命中同源 JWT）null 跨校、学校管理员按 JWT schoolId 过滤，无缺口（schoolId 属性与 isSuperAdmin 判定同源，不存在"非超管但属性为 null"的组合）；submit 限流 5/300s、content≤500/contact 截 50 与 DDL VARCHAR 对齐；reply 的审计（targetKind=90 + operator + requestId）与 afterCommit 通知（事务提交后、异常吞掉不影响主流程）实现正确；`bbs_feedback` 审计与通知均有 `FeedbackServiceImplTest`/`FeedbackControllerTest` 真实断言覆盖。

---

## 专项五：V46 语言偏好

### V9-7 [P2] locale 列"只写不读"——跨设备恢复从未实现，mini 无语言切换入口，当前是半死功能
- 文件：`server/feige-web/src/main/java/com/feige/web/controller/UserController.java:82-97`（写路径）；`packages/i18n/src/index.ts:179-232`（syncLocaleToBackend，既有代码）；全库无任何读取 `bbs_user.locale` / `User.getLocale()` 下发的代码
- 现状：写链路已通——`changeLocale`/app 启动时 `syncLocaleToBackend` 用 Storage 里的 token POST `/v1/user/locale`（admin `main.ts:57`、mini `app.ts:25` 都在调）；但 mini 端**没有任何语言切换 UI**（无 changeLocale 调用方），启动时同步的永远是本地默认 `zh-CN`；读链路完全缺失——登录响应/UserVO/getProfile 均不返回 locale，没有任何代码在换设备/重登后按服务端 locale 恢复界面语言。V46 迁移补充节宣称"支持换设备和重新登录后恢复"，当前代码不支持，属文档超前。
- 建议（提交前二选一，别带着"文档已宣称、代码未实现"的状态入库）：
  1. 补读链路：登录/`getProfile` 响应带上 `locale`，i18n 包启动时 `storedLocale 缺省 → 以服务端 locale 覆盖本地默认`（约 20 行 + 1 个测试）；
  2. 或把 DATABASE-MIGRATIONS.md §9 的"支持换设备和重新登录后恢复"改为"仅持久化写入，读取恢复待后续批次"，并在 KNOWN-ISSUES 登记"mini 无语言切换入口，locale 列暂只写不读"。
- 正确项（一行带过）：`POST /v1/user/locale` 白名单四语言、专用 DTO 无 Mass Assignment、`updateById` 只更新非空字段（locale+updateTime）、限流 10/60s、未登录返回 UNAUTHORIZED；V46 列 `VARCHAR(10) DEFAULT 'zh-CN' AFTER homepageView` 与实体 `@TableField("locale")` 一致，守卫式迁移正确；`UserControllerTest` 四个用例（成功/未登录/非法语言/用户不存在）断言真实。

---

## 专项六：MybatisPlusConfig 增量

- 正确项（一行带过）：`bbs_secondhand_want` 无 school_id 列（V43 DDL 核实），user_id+item_id 归属 + `wantItem` 服务端商品校验，与 favorite/view_history 同型，加入忽略清单正确；`bbs_feedback` **有** school_id 列但加入忽略清单是合理选择（非错误）：若不忽略，租户拦截器会给 INSERT 强插 `school_id=<当前管理员>`、给 super-admin 跨校 SELECT 强拼 `school_id=0`，破坏 `listAdmin(null)` 跨校语义——与 `bbs_announcement`/`bbs_adv` "全局+校级手动过滤"先例同型；归属由 service 层保证（submit 从 JWT 写 schoolId、listAdmin/reply 显式 eq schoolId）。`MybatisPlusConfigCoverageTest` +4 行对两个新表的 ignoreTable 断言真实。忽略清单注释里"用户反馈按 user_id/school_id 在服务层隔离"与实现一致。

---

## 专项七：admin 编辑器 / 路由 / 日志页

### V9-8 [P2] 新路由 i18nKey `admin.menu.feedback` 在四个语言包中均不存在——侧边栏渲染原始 key
- 文件：`apps/admin/src/router/index.ts:348`；`packages/i18n/src/locales/{zh-CN,en-US,zh-TW,ja-JP}/admin.json`（均无 `menu.feedback`）
- 问题：layout 侧边栏渲染 `t(child.meta.i18nKey)`（layout/index.vue:62），缺 key 时 vue-i18n 直接显示 `'admin.menu.feedback'` 字符串。本批往 admin.json 只加了 `reportHandle*` 三个 key，漏了菜单 key——全部管理员都能看到这个裸 key。
- 建议：四个 `admin.json` 的 `menu` 段补 `"feedback": "用户反馈"`（en/zh-TW/ja 给对应译文）；同时检查 `packages/i18n/dist/locales/*/admin.json` 需同步（仓库 dist 是跟踪产物，src 与 dist 本批已保持同步惯例）。

### V9-9 [P2] usePageTemplates 跨标签合并后内存态未用 merged，保存后本 tab 视图可能落后于 storage
- 文件：`apps/admin/src/views/page-builder/composables/usePageTemplates.ts:131-148`（saveAsTemplate）
- 代码：`const persisted = mergeAndPersistTemplates(userTemplates.value); if (!persisted.ok) {...}` —— `persisted.merged` 被丢弃。
- 问题：若另一 tab 在本 tab 上次 storage 事件之后写入了模板，本 tab 保存时 storage 被正确合并（落盘不丢），但 `userTemplates.value` 仍是 `[新, ...本tab旧快照]`，不含对方条目；直到下一次跨 tab storage 事件或刷新。窗口窄、可自愈（下次删除/保存会重新 merge），但与"跨标签一致性"的修复目标不完全一致。
- 建议：merge 成功时回写内存：`if (persisted.ok) userTemplates.value = persisted.merged`（注意保持新模板在首位：merged 的构造顺序 desired 在前，语义不变）。`removeTemplate` 同理。
- 正确项（一行带过）：storage 事件监听 + 卸载清理、写前重读合并、删除传 removedIds 防他 tab 复活、失败回滚内存——主体修复正确，`usePageTemplates.spec.ts` 跨 tab 两用例真实（storage 事件 + 合并保存后 storage 内容断言）。

### V9-10 [P2] CI 门禁大幅收紧（Trivy exit 0→1、jacoco/dependency-check/kube-linter 摘掉 continue-on-error）——首次真跑可能直接红
- 文件：`.github/workflows/ci.yml`（多处）；`docs/operations/RELEASE-AND-ROLLBACK.md`（新增"CI 外部质量门禁"节）
- 问题：方向正确（消除静默降级），但本批未附基线清单：若当前镜像/依赖已有 CRITICAL/HIGH 未修项，合并后 CI 立即阻断所有发布且无豁免路径；`mvn jacoco:check@check` 依赖 pom 中 execution id=`check` 存在且规则阈值当前可达（pom.xml 同批加了 jsqlparser exclude，说明作者已知 instrument 失败问题，但阈值本身未在本批验证）。
- 建议：提交前在 CI 上空跑一次（或本地 `mvn jacoco:check@check -Pci` + `trivy fs --severity CRITICAL,HIGH --ignore-unfixed`）确认全绿，或在 KNOWN-ISSUES 登记"CI 收紧后首个 red 的豁免/基线处理预案"。

### V9-11 [P3] useEditorHistory undo/redo 对缺失 settings 快照强转 `{}`，可能清空页面设置
- 文件：`apps/admin/src/views/page-builder/composables/usePageEditor.../useEditorHistory.ts:85-86,98-99`（undo/redo 内 `pageSettings.value = cloneSettings(settingsHistory[historyIndex.value]) || {}`）
- 问题：settingsHistory 条目在正常流（initHistory/pushHistory）下不会是 undefined，但持久化恢复路径不存在（P0 修复后不再从 sessionStorage 恢复），而 `settingsHistory` 仍被写进 persistHistory 的 sessionStorage JSON（`persistHistory` 加了 `settingsHistory`）——该字段从未被读回，属死数据；且若未来恢复该字段，旧版本快照缺失时 `|| {}` 会把用户页面设置清成空对象。
- 建议：`persistHistory` 移除 settingsHistory 字段（写了不读）；undo/redo 用 `?? pageSettings.value` 语义或仅在快照存在时赋值。
- 正确项（一行带过）：settings 撤销/重做的栈同步（push 去重含 settings、MAX_HISTORY 双栈 shift、initHistory 重置）实现正确，rollback 流程补 `isRestoring` 包裹防误标 dirty（usePageEditor.ts:713-724）修复真实，`useEditorHistory.spec` 新用例与 `usePageEditorDeep/V2.spec` 断言均为可复现行为断言；picker `change` 事件补链（icon/link/rich-text → PropsPanel `@change` → editor `pushHistory`，PropsPanel 监听侧 HEAD 已在）方向正确，`picker-events.spec`/`rich-text-editor-coverage.spec` 断言真实；`vue-i18n` 模块加载失败回退 zh-CN 的递归有终止条件（locale==='zh-CN' 不再递归）；logs.vue 服务端筛选与后端新参数（userId=operator 精确、action=changeInfo/note LIKE）契约一致，`OperationController` 三参旧签名重载无 @GetMapping 不暴露端点，无 Spring 映射冲突；AdminAdvertisementController showPosition 服务端过滤 + ad-manage.vue 去掉客户端过滤后 total 正确，前后端参数名一致。

---

## 专项八：其余后端增量（非指派专项，已全量过目）

- 正确项（一行带过）：`ContentRecommendationService`/`ContentServiceImpl` 的 `Math.abs(hashCode)` → `& Integer.MAX_VALUE` 修复 `Integer.MIN_VALUE` 边界，正确；`ContentServiceImpl` FEAT-13 reward 服务端过滤（分页前 `eq(haveReward,1)`）与 mini reward 页（去掉前端过滤、直传 requestType='reward'）契约一致，`content.spec.ts` 断言真实；`CommentController` 按 userId 回填 `liked`（Redis isMember，异常降级 false，key `feige:comment:like:` 与写路径 284 行一致），`Comment.liked` 为 `@TableField(exist=false)` 不落库；`PlateController.getPlateInfo` null→NOT_FOUND 统一并保留跨校 FORBIDDEN；`getMyPlates` 过滤 plateState=0、按加入时间排序、`PlateVO` shared-types 新类型与实体字段对齐、user.ts 类型收编；`WalletServiceImpl` 转账补偿对 rider null 守卫；`OssController.readFileHeader` 循环读满 12 字节（修短读误拒），`OssControllerTest` +38 断言真实；`AuthController`/`TotpUtils` SecureRandom 提为静态复用（线程安全）；`RemindWebSocketHandler` markRead 先落库再写 Redis（异常有外层 catch），与 REST 共享状态迁移；`CommonApiController` unread-count 聚合（remind+chat+secondhand，offlinePending 仅诊断不计入 total）与 mini `message/index.vue` 双读降级、`common.spec.ts` 断言真实；`AIController` 会话列表统一 PageResult、mini `page?.list ?? page?.records` 双读兼容（KNOWN-ISSUES V6-R3-04 闭环真实，EsIndexConsumer 的 CONTENT_NOT_FOUND ACK 已在 HEAD 中核实存在）；`UserSchoolServiceImpl` safePage/safePageSize 夹紧；`SearchController.hot-keywords` IP 限流 30/60s。

---

## 专项九：spec 真实性抽查（8 个）

| # | spec | 结论 |
|---|---|---|
| 1 | `SecondHandChatCoverageTest.acceptOfferIsIdempotentAfterTheOfferWasAccepted`（后端，+27 行） | 真实：mock CAS 第一次置位返回 1、第二次返回 0，断言 updatePrice/sendMessage/sendNotification 各 1 次 |
| 2 | `SecondhandServiceP0EnhancementTest.wantItem*`（后端，+28 行） | 真实：selectOne 两次返回序列驱动幂等，verify insert 恰 1 次；own/sold 拒绝分支覆盖 |
| 3 | `FeedbackServiceImplTest`（后端，新文件） | 真实：插入规整化、listMine 未登录、wrapper 含 status、通知内容、审计字段（targetKind=90/operator/schoolId）逐项断言 |
| 4 | `FeedbackControllerTest`（后端，新文件） | 真实：mockStatic SecurityUtils 验证超管 null 跨校 scope |
| 5 | `UserControllerTest.testUpdateLocale_*`（后端，+63 行） | 真实：成功/未登录/非法语言/用户不存在四态，verifyNoInteractions 校验到位 |
| 6 | `V42EntityTableBaselineTest` + `MybatisPlusConfigCoverageTest` 增量 | 真实：offerState 跳过分支 + V45 断言；两个新表 ignoreTable 断言 |
| 7 | `offer.utils.spec.ts` V45 用例（前端，+11 行） | 真实：offerState=1 无通知消息即判已接受 |
| 8 | `feedback-views.spec.ts` + `usePageEditorV2/Deep.spec` 增量（前端） | 真实：加载/保存/失败三态与 dirty 历史断言均针对可观察行为，非快照空转 |

（`PlateServiceUnitTest` 的断言本身真实，但 DisplayName 中文全部 mojibake，见 V9-12。）

---

## V9-12 [P1] 三处新增中文乱码（GBK 误存）：含一处用户可见错误消息

作者编辑器以 GBK 保存了 UTF-8 中文，产生 mojibake。共 3 个文件：
- `server/feige-web/src/main/java/com/feige/web/controller/PlateController.java:98` —— `@Operation(summary = "鑾峰彇褰撳墠鐢ㄦ埛宸插姞鍏ョ殑鏉垮潡")`（OpenAPI 文档脏数据）；
- `server/feige-web/src/main/java/com/feige/web/controller/PlateController.java:104` —— `BusinessException(..., "璇峰厛鐧诲綍")`：这是**用户可见异常消息**（应为"请先登录"），mini 端 `user-home` 圈子 tab 调 `/v1/plate/my-plates` 未登录/token 过期时 toast 直接显示乱码；
- `server/feige-service/src/main/java/com/feige/service/domain/content/service/PlateService.java:22` —— `getMyPlates` javadoc 乱码（含截断字节 `銆?`，在注释内不影响编译）；
- `server/feige-service/src/test/java/com/feige/service/PlateServiceUnitTest.java:399-421` —— 4 处 `@DisplayName` 与夹具名乱码（`Plate active = new Plate().setPlateId("p1").setName("鏍″洯鐢熸椿")...`，409 行）。
- 问题：P1 的定级依据是 104 行的用户可见乱码消息 + 该问题说明作者工作区存在编码隐患（同一批其它中文新增是正常 UTF-8，说明是个别文件/个别保存动作出错，需作者检查编辑器编码设置）。
- 建议：提交前把上述 4 处改为正确中文（`获取当前用户已加入的板块` / `请先登录` / `获取指定用户已加入且仍启用的板块（供个人主页使用）。` / `获取当前用户已加入的板块` 等）；并确认 IDE/终端 `file.encoding` 与仓库 `.editorconfig` 一致。可在 security-gate 或 CI 加一个 `grep -P '[\x{E000}-\x{FFFD}]|鑾|璇|锛'` 类 mojibake 哨兵（P3 顺手项）。

---

## 杂项（提交清单卫生）

### V9-13 [P3] 工作树中的非本批产物，提交前逐一决定去留
- `上线完美度评估与执行报告-2026-09-12.md`（仓库根，未跟踪）：临时评估报告不应落在仓库根——移入 `audit-findings/` 或删除/加 .gitignore；
- `audit-findings/v8-r1-tenant-baseline.md`、`v8-r2-features.md`、`v8-r3-integration.md`（未跟踪）：v8 会话的产出，与本批同工作树，建议与本批一并提交（符合 audit-findings 存档惯例）但提交信息中注明归属，避免与 v9 批次混写 changelog；
- `docs/superpowers/plans/2026-09-13-page-editor-ui-fixes.md`（未跟踪）：计划文档，确认团队是否归档 docs/，否则不随功能提交；
- `apps/admin/tsconfig.tsbuildinfo`（已跟踪被修改）：构建产物，建议本批顺带 `git rm --cached` 并 ignore（非阻断）；
- `packages/i18n/dist/**` 与 src 的同步性已核对（dist/index.js 含同款 fallback），继续维持 dist 跟踪惯例即可。

---

## 统计

| 级别 | 数量 | 编号 |
|---|---|---|
| P0 | 0 | — |
| P1 | 1 | V9-12（乱码含用户可见消息） |
| P2 | 7 | V9-1（迁移文档事实错误）、V9-3（offerState 买家副本）、V9-4（reply NPE）、V9-7（locale 只写不读）、V9-8（菜单 i18n key 缺失）、V9-9（模板 merge 内存态）、V9-10（CI 收紧无基线验证） |
| P3 | 6 | V9-2、V9-5、V9-6、V9-11、V9-13（4 小项合 1） |
| 正确项确认 | 专项一~八共 20+ 项一行带过（迁移语法/守卫/rollback/版本链、幂等粒度、租户忽略、路由契约、8 个 spec 抽查全部真实） |

**总结论**：整体质量高——V43~V46 迁移本身全部合规（无 MariaDB 语法、守卫正确、rollback 齐全、版本链连续），V45 幂等与四重核验/发送侧上限无互相打架、幂等粒度正确不挡合法再出价，路由/迁移双门禁实测通过，spec 抽查 8/8 真实。提交前**必须**处理：V9-12（乱码，尤其 PlateController:104 用户可见消息）、V9-8（菜单裸 key，所有管理员可见）、V9-4（null status NPE）、V9-1（迁移文档三处事实错误）；**强烈建议**同批处理 V9-3/V9-7 的"文档宣称与代码不符"二选一收敛，避免新登记簿条目刚写"已修/已支持"就失真。
