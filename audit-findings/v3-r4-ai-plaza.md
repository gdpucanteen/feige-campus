# V3-R4 复审报告 — AI 会话持久化/多轮上下文 + 跨校广场 + 通知 bizId + 评分统一

审查对象：`git diff 0ca2815..HEAD -- server apps/mini-program`（主体提交 20ce366，含 V35 迁移；二手/跑腿等无关 commit 不在本次专项范围）。逐 hunk 读完整方法，并交叉验证：MybatisPlusConfig（IGNORE_TABLES/TenantLine 注入语义）、SecurityUtils（RequestContextHolder 线程语义）、JwtAuthenticationFilter（schoolId attribute）、V1/V3/V35 迁移 DDL、NotificationConsumer（remindType 1-8 写入侧）、RatingServiceImpl.rate()、AIChatSessionServiceImpl/CozeServiceImpl 调用链与线程模型、ai-chat/index.vue、remind-route.ts 及两处通知页。

结论先行：**本轮四个专项中两个存在"上线即坏"级别缺陷** —— V35 的 `bbs_ai_chat_message` 未按 MybatisPlusConfig 自述规则加入 IGNORE_TABLES（P0-01），AI 会话流式链路在无请求上下文线程中触发租户条件注入 school_id=0 导致会话校验必然失败（P0-02）；跨校广场前后端参数名不匹配导致"切换学校"实际永远看本校（P1-03）。所有新增单测均为 Mockito 层，无法暴露上述 SQL/线程问题。

---

### V3-R4-01 [P0] bbs_ai_chat_message 无 school_id 列且未加入 IGNORE_TABLES → 多租户拦截器对该表所有 SQL 注入不存在的列，消息落库/历史上下文/消息列表/截断全部必然 SQL 报错

- 文件：`server/feige-web/src/main/resources/db/migration/V35__ai_chat_session_persistence.sql` 行 43-53（表 DDL 无 school_id）；`server/feige-web/src/main/java/com/feige/web/config/MybatisPlusConfig.java` 行 39-80（本轮 diff 未改动，IGNORE_TABLES 未追加任何新表）；`server/feige-service/src/main/java/com/feige/service/domain/ai/entity/AIChatMessage.java`（无 schoolId 字段）；`server/feige-service/src/main/java/com/feige/service/domain/ai/mapper/AIChatMessageMapper.java`（裸 BaseMapper，无 `@InterceptorIgnore`）
- 证据链：
  ```java
  // MybatisPlusConfig.java:30-38 自述规则（SEC-MP-02注释）
  // "新增表时如果无 school_id 列但未加入此列表，多租户拦截器会注入 `WHERE school_id = ?` 导致 SQL 错误"
  // IGNORE_TABLES 实际内容：无 bbs_ai_chat_session / bbs_ai_chat_message
  ```
  TenantLineInnerInterceptor 无条件注册于 `mybatisPlusInterceptor()`（行 82-106），`ignoreTable()` 精确匹配不命中 → 对 `bbs_ai_chat_message` 的 INSERT 追加 `school_id` 列、SELECT/DELETE 追加 `AND school_id = ?`。该表按 V35 DDL 只有 id/session_id/user_id/role/content/tokens/create_time → MySQL 1054 Unknown column。
- 影响（全部必然触发）：
  1. `AIChatSessionServiceImpl.insertMessage`（行 206-214）→ 聊天后异步落库每条消息 INSERT 失败（被吞成 warn），**会话持久化整体 dead-on-arrival**；
  2. `getRecentMessages`/`listMessages`（行 125-146）→ 历史上下文读取与消息列表 SQL 直接异常；
  3. `truncateOldest`（行 234-252）selectCount/selectList/deleteByIds 同样失败，200 条上限永不生效。
- 为何测试没拦住：AIChatSessionServiceImplTest/AIChatSessionControllerTest/CozeServiceImplTest 全部为 `@ExtendWith(MockitoExtension.class)`，mapper 全 mock，SQL 永不执行。
- 建议：
  1. 将 `"bbs_ai_chat_message"`（连同 `"bbs_ai_chat_session"`，见 V3-R4-02）加入 IGNORE_TABLES，归属完全以 user_id 应用层校验（与 bbs_chat/bbs_remind 等既有"userId 关联表"口径一致）；或给两个 Mapper 加 `@InterceptorIgnore(tenantLine = "true")`（更内聚，不依赖静态清单）。
  2. 落实该清单注释里多年未做的 CI 检查：扫描全部 `@TableName` 实体，断言"非 IGNORE_TABLES 实体必有 school_id 列映射"，防止 V35 这类遗漏再次发生。
  3. 验证方式：真库跑一轮带 sessionId 的聊天，观察 `bbs_ai_chat_message` 行数与 `ai-chat-persist` 线程 warn 日志。

### V3-R4-02 [P0] bbs_ai_chat_session 带 school_id 参与租户过滤，但流式二次校验与异步落库运行在无请求上下文线程 → school_id 恒按 0 过滤 → 会话模式聊天必现"会话不存在或无权访问"+退费，标题生成/活跃时间永不更新

- 文件：`server/feige-web/src/main/java/com/feige/web/controller/AIController.java`（`aiChatStream` 中 `executor.execute(() -> cozeService.chatStream(...))`，SSE 有界线程池）；`server/feige-common/src/main/java/com/feige/common/security/SecurityUtils.java` 行 58-75（`getCurrentSchoolId()` 读 `RequestContextHolder`，无请求上下文返回 null）；`server/feige-web/src/main/java/com/feige/web/config/MybatisPlusConfig.java` 行 87-95（null → `new LongValue(0)`）；`server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/CozeServiceImpl.java`（chatStream 内 `aiChatSessionService.getRecentMessages(...)`）；`server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/AIChatSessionServiceImpl.java` 行 49-58（ai-chat-persist 线程池）、行 112（getById）、行 216-232（touchSession）
- 机制：`bbs_ai_chat_session` 有 school_id 列（V35 行 23）且不在 IGNORE_TABLES → 所有会话 SQL 被追加 `AND school_id = <tenantId>`。控制器线程内 CRUD（create/page/getOwnedSession/delete）tenantId=JWT schoolId，正常；但：
  1. **流式链路二次校验**（CozeServiceImpl.chatStream，运行在 AIController.executor 线程，无 RequestContextHolder）→ `getOwnedSession → getById` 变为 `WHERE id=? AND deleted=0 AND school_id=0` → school_id≠0 的用户必然查不到 → `BusinessException(NOT_FOUND)` 落入 chatStream 的 `catch (BusinessException)` 分支 → **refundChatFee + 兜底文案"会话不存在或无权访问"，会话多轮对话功能 100% 失败**（且是先扣 2 积分再退的用户可感抖动）；
  2. **异步落库线程**（ai-chat-persist）中 `touchSession` 的 `getById` 同样命中不了（school_id=0）→ 静默 return → 首条消息自动标题（前 20 字）与 update_time 刷新**永远不执行**；步骤 1/3/4 的"单步失败不影响其余"设计掩盖了这一永久性失效。
- 交织影响：即便会话校验侥幸通过（school_id=0 用户），下一步 `messageMapper.selectList` 又命中 V3-R4-01 的 Unknown column，落入 `catch (Exception)` 降级为无历史 —— 两条 P0 叠加后，P0-1/P0-2 两个需求点在真库上均不可用。
- 建议：
  1. 两张新表加入 IGNORE_TABLES（归属校验已由 user_id 双保险覆盖，school_id 冗余列仅作审计，不参与行级过滤）；或统一用 `RequestContextFilter` 的 threadContextInheritable/TaskDecorator 向 executor 与 persist 线程透传请求属性（不推荐：线程池复用易漏清理）。
  2. 若坚持保留 school_id 过滤，必须为异步路径显式传参（如 getOwnedSession 重载接受 schoolId 并用 @InterceptorIgnore 绕过拦截器），并在单测中用真 SQL（H2/Testcontainers）覆盖线程切换场景。
  3. V35 迁移注释"`0=未知`"应同步修订：当前实现下 0 是"异步线程视角的租户 ID"，不是可用的中性值。

### V3-R4-03 [P1] 跨校广场前后端参数名不匹配：后端只读 `targetSchoolId`，前端传的是 `schoolId` → targetSchoolId 恒为 null，"切换学校"永远回落 JWT 本校，跨校打通主目标失效

- 文件：`server/feige-web/src/main/java/com/feige/web/controller/ContentController.java`（home 接口新增 `@RequestParam(required = false) Integer targetSchoolId`，仅 requestType=cross 分支读取）；`apps/mini-program/src/package_cross/pages/square/index.vue` loadData：
  ```ts
  const res = await contentApi.getHome({
    page: pageNum, pageSize: 10, requestType: 'cross',
    schoolId: Number(currentSchoolId.value) || undefined,   // ← 参数名是 schoolId
  })
  ```
- 问题：query 参数 `schoolId` 不会绑定到 `targetSchoolId` → `resolvedTargetSchoolId` 恒取 JWT schoolId。用户在切换学校页选择他校后，列表仍渲染本校公开帖（且 UI 无任何提示），"跨校广场打通"这一 P0 目标静默失效。`ContentCrossSchoolTest` 只在 service 层直调 `getCrossContents`，Controller 参数绑定未被任何测试覆盖。
- 交叉备忘（存量、非本轮引入，但直接决定本接口能否跑通）：`bbs_content` 的 DDL 列全为 camelCase（V1 baseline 行 113-145：schoolId/visibleRange/createTime），而 `bbs_content` 同样不在 IGNORE_TABLES。按拦截器机械行为，content 域所有查询都会被注入 snake_case `school_id` 而报 1054 —— 与"首页信息流正常在用"的现实矛盾，说明运行库 schema/拦截器生效性存在未证实假设。**建议上线前实测确认**（首页/跨校各请求一次并查慢日志），并补启动期断言；该存量矛盾若为真，V3-R4-01/02 之外 content 全域都是坏的；若为假（拦截器某处未生效），V3-R4-01/02 的结论依然由配置原文独立成立。
- 可见性/匿名/contentState 专项核对（本项其余结论均通过）：
  - `getCrossContents` 过滤链：`contentState=NORMAL(0)` + `schoolId=target` + `visibleRange=0`（本 schema 中 visibleRange 语义为 0=公开/非0=仅作者可见，见 `applyVisibilityFilter` 行 455-466，不存在"仅本校"取值）→ visibleRange≠0 与旧数据 NULL（SQL 中 `=0` 不命中 NULL）均不可泄漏，口径保守正确；
  - `targetSchoolId` 探测面：即使修复参数名，他校也只能看到其 visibleRange=0 且状态正常的公开帖，无"仅本校可见"中间档可探测；
  - 树洞匿名化：contentType==2 → `setUserId("anonymous")`（行 410-414），与 home 流（行 363）、详情（行 933-936）、点赞通知跳过（行 875）口径一致，跨校不暴露作者；
  - 详情回跳：`getContentDetail`（行 921-936）不校验 school，仅 visibleRange/contentState 门禁 → 跨校列表 → 详情链路可端到端打开。

### V3-R4-04 [P2] AI 前端流式进行中切换/删除/新建会话无中断与状态守卫：旧会话回复写进新会话气泡，或索引越界抛未处理 TypeError

- 文件：`apps/mini-program/src/package_ai/pages/ai-chat/index.vue`
- 机制：`send()` 以闭包索引写入 —— 行 291 `const replyIndex = messages.value.length`、行 309/415/421 `messages.value[replyIndex].content = ...`。而 `onSelectSession`→`loadSession`、`onDeleteSession`、`onNewSession` 均**不调用 `streamTask.abort()` 也不检查 `thinking`**（onUnmounted 行 256-259 仅覆盖页面卸载）。流式进行中切换会话后：loadSession 整体替换 `messages.value`，进行中的 SSE 继续按旧 replyIndex 写入 → ① 新会话数组长度足够时，旧会话的半截回复污染新会话气泡；② 长度不足时 `messages.value[replyIndex].content = ...` 抛 TypeError，H5 fetch 循环中断、finally 内再次越界抛出形成 unhandled rejection，`thinking` 状态可能永久卡 true（发送按钮 disabled，行 22）。删除当前会话（后端软删成功）后流仍在写已被前端清空的数组，同理。
- 建议：`onSelectSession/onDeleteSession/onNewSession` 入口先 `if (thinking.value) { streamTask?.abort() }`（或直接 toast "回复进行中"拒绝切换）；给 flush/finally 的写入加 `replyIndex < messages.value.length` 守卫。会话抽屉删除确认（showModal）、历史气泡 `{{ msg.content }}` 纯文本插值（无 v-html，XSS 安全）、懒创建失败降级无会话聊天均正确，仅此并发窗口未覆盖。

### V3-R4-05 [P2] 评分 10 分制统一未处理存量 1-5 数据：旧分被直接标注为 "X / 10" 展示，均值混合两代口径，分享海报折算把旧分压成 1-3 星

- 文件：`apps/mini-program/src/package_rating/pages/object-detail/index.vue`（评分列表行 `{{ item.score }} / 10`、均分 `toFixed(1) + ' / 10'`）；`apps/mini-program/src/package_schedule/pages/review-detail/index.vue`（`{{ comment.score }} / 10`）；`apps/mini-program/src/package_rating/pages/share-poster/index.vue` 行 106-125（buildDistribution 按 >=9/7/5/3 折 5-1 星）；`server/feige-service/src/main/java/com/feige/service/domain/rating/service/impl/RatingServiceImpl.java` 行 150-190（`score 0-10` 校验 + `AVG(score)` 全量均值）
- 问题：双提交入口已核对齐全 —— 全仓仅 `review-add` 与 `object-detail` 两处调用 `POST /v1/rating/score`，均为 1-10 picker（`Array.from({length:10},(_,i)=>i+1)`），admin 端只读 ✔。但存量 `bbs_user_rating` 的 1-5 分数据：① 展示层直接拼 "/ 10"，用户给的"5 星顶格"被读成"5/10 中下"，无任何量纲标注；② 新旧评分混入同一 `AVG`，均值系统性下移；③ 海报五星分布把旧 5 分折成 3 星、旧 3 分折成 2 星。本轮无任何 rating 迁移（V35 仅 AI 两表）。
- 建议（三选一或组合）：迁移脚本按 `createTime < 上线时间` 将旧分 ×2 折算并打标；或展示层对旧数据加"历史评分（5 分制）"角标（需后端在 scoreList 返回量纲字段）；或最低限度在详情/海报页统一注明"满分 10 分（含历史 5 分制数据）"。

### V3-R4-06 [P2] 评论赞通知 bizId 改为 contentId 正确，但存量 relateId=commentId 的旧通知无迁移/无区分，点击落入"帖子不存在"空态

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/CommentServiceImpl.java` 行 293-299（`.bizId(comment.getContentId())`，与帖子赞口径统一，改动本身正确且仅此一处写 bizId）；`apps/mini-program/src/utils/remind-route.ts`；`apps/mini-program/src/pages/message/index.vue` / `pages/notification/index.vue`（统一改走 resolveRemindRoute）
- 核对结论：
  - type 枚举全集 ✔：后端 `NotificationConsumer` 九个枚举 → remindType 实际取值 {1 私信, 2 赞, 3 评论, 4 关注, 5 订单, 6 支付, 7 系统+@提及(MENTION 也写 7), 8 跑腿}，remind-route.ts 1-8 全部有分支 + default null，无遗漏；
  - 两页旧映射矛盾已修复（message 页 type2 赞跳用户主页/type3 跳聊天列表的错映射移除）✔；type 5/6/无效值仅标记已读不跳转，符合"只直达已验证目标"原则 ✔；
  - 兜底可达性：存量 type=2/3 且 relateId=commentId 的行（改码前写入，无失效时间戳可区分）点击后进 `content-detail?id=<commentId>` → 后端 404 → 页面渲染"帖子不存在或已被删除"空态（content-detail 行 10），**可达、不崩溃，但用户体验为死胡同**且随存量通知量长期存在。
- 建议：一次性迁移 `UPDATE bbs_remind r JOIN bbs_comment c ON r.relate_id = c.comment_id SET r.relate_id = c.content_id WHERE r.type IN (2,3) AND ...`（需处理评论已删的场景：置无效或保留兜底）；或前端对 type 2/3 增加 fromUserId 的二级回落（跳评论者主页）。

### V3-R4-07 [P3] getOwnedSession 的 403 分支向外泄露"会话存在"信号（契约有意为之，风险低）

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/AIChatSessionServiceImpl.java` 行 107-122
- 核对：不存在/已软删 → 404（getById 命中全局逻辑删除，`deleted` 字段 + application.yml `logic-delete-field: deleted` 配置核实存在，软删查询自动过滤 ✔）；存在但非本人 → 403 并记越权日志。403/404 语义清晰、注释与实现一致，会话 ID 为雪花不可枚举，泄露面可接受；如需进一步收紧可统一 404（与接口文档注释冲突，二选一即可）。DELETE 软删后消息行残留不可达（listMessages/getRecentMessages 均前置 getOwnedSession）✔，与 V35 头注释声明一致。200 条截断为每轮交换后异步执行，并发同会话可能多删/少删 1-2 条最旧（(create_time,id) 双键排序防同秒漂移已考虑），无害。

### V3-R4-08 [P3] 会话归属与 school_id 冗余列耦合：用户换校/JWT 无 schoolId 场景下本人会话"消失"

- 文件：`server/feige-web/src/main/java/com/feige/web/controller/AIController.java`（createChatSession 用 `RequestAttributes.schoolIdOrZero`）、V35 行 23、`AIChatSessionServiceImpl.pageSessions`（wrapper 仅 user_id 条件，school 过滤完全交给租户拦截器）
- 问题：归属唯一依据是 user_id（实体注释亦如此声明），但 school_id 列存在即被拦截器行级过滤 —— 用户 JWT schoolId 变更（转学/管理员调整）后，旧 school_id 的会话在列表与流式校验中全部不可见（数据仍在库）；JWT 缺 schoolId 声明的用户创建的会话 school_id=0，之后同样查不到。与 V3-R4-01/02 同根，随"两表进 IGNORE_TABLES"一并消除。

### V3-R4-09 [INFO] 确认无回归的专项清单（含已文档化的取舍）

- **积分/计费**：上下文加长后仍按次扣 2 积分（`consumeToken(userId, 2)`，CozeServiceImpl `CHAT_CONSUME_AMOUNT=2` 未动，无 token 计费引入）✔；BUG-4 退费链路完整：空消息/超长/30s 限流/Coze 异常未转发内容/本轮新增的"历史读取被拒（越权/已删）"五条路径均 `refundChatFee`，`contentDelivered` 判断未改 ✔；退费失败仅记 error（存量行为）。
- **Coze 上下文**：`getRecentMessages` DESC LIMIT 10 后反转为 ASC，组装时历史在前、当前 user 消息追加最后，符合 Coze v3 additional_messages 时序语义 ✔；role 仅存 user/assistant 两值（insertMessage 硬编码），透传合法 ✔；历史读取普通异常降级为无历史继续流式（仅 BusinessException 拒绝+退费），不阻塞 ✔；token 统计取 `conversation.chat.completed` 事件 `usage.token_count` → `bbs_ai_chat_message.tokens`，缺失按 0，user 行恒 0 ✔。
- **落库线程池**：1-2 线程/500 有界队列、拒绝时 warn"AI会话落库队列已满，本次消息丢弃"（仅日志无指标）、@PreDestroy 5s 排水 —— 消息丢失为注释声明的显式取舍，可接受；建议补一个丢弃计数指标便于发现打满。
- **AI 前端其余项**：会话删除有 showModal 确认 ✔；进入页面拉最近会话恢复、失败降级无会话模式 ✔；发送懒创建会话失败返回空串走旧链路 ✔（副作用：首次发送若随后失败会留下空"新对话"会话，轻微 UX，可不改）；assistant/历史气泡均为 `<text>{{ }}</text>` 插值，无 v-html/富文本，XSS 安全 ✔；SSE 解析含 UTF-8 跨 chunk 兜底 ✔。
- **V35 迁移本体**：两条建表 `CREATE TABLE IF NOT EXISTS`；索引经 information_schema 计数 + PREPARE/EXECUTE 幂等补建；content 列选 TEXT（user≤2000 字 + assistant 完整回复，无截断风险；VARCHAR(64) 的 title 由 `TITLE_COLUMN_MAX=60` + `@Size(max=60)` 双重截断）✔；U35 回滚先子后父、幂等 ✔。迁移 DDL 本身没有问题，问题全部在拦截器协同（V3-R4-01/02/08）。

---

**总计：9 项 —— P0 × 2、P1 × 1、P2 × 3、P3 × 2、INFO × 1。**
