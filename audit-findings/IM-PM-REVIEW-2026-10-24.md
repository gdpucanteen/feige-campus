# IM/私信功能 PM 深度审查报告（2026-10-24）

> 审查范围：`server-v2`（feige-social/web/infrastructure/bootstrap）、`apps/mini-program/src/v2`、`apps/admin/src/v2`、`packages/api-contract`、Flyway V1/V13/V41/V48/V65。
> 性质：时点审查（同目录既有审计惯例）。所有结论以当轮读码为准，行号为当日工作树状态。
> 本报告随同一次落地修复交付：见 §5「本轮已落地」。
> **验证层级（2026-10-25 收口）**：单元/门禁层全绿之外，Docker-backed 集成层已补测——`V2ChatRealtimeE2EIT`（WS 实时通道：子协议握手 → REST 发消息 → WS 推送对端）与 `V2MigrationRehearsalIT` 4/4（V105 双侧索引与 U105 回滚在真实 MySQL 完整演练）通过；`SocialFeaturesIT`/`ProfilePrivacyReadPathsIT`/`SocialCommentRollbackIT` 通过。同轮残余集成失败（`commentThreadRoundTrip` 评论 429、`V2ConcurrencyGuardIT` 充值 503、`AdminPermissionCoverageTest` agreements 权限注册、契约 ROUTE_TABLE 9 条）全部归属并行会话在途批次（评论防注水限流 / agreements），与 IM 改动无关。

---

## 0. 一句话结论

这套 IM 的**底座设计是行业先进水平**（Threads 式消息请求模型、AES-GCM 正文加密、作用域幂等、乐观锁+单调位点、游标分页、事件 outbox、90 天保留期销毁、"查看即审计"的治理范式），但在**并发正确性、跨传输幂等、实时通道多副本可用性、管理端可见性闭环**四面上存在真实缺口；产品口径（"发一条不能再发"）与实现（"对方接受前最多 3 条"）也需要对齐表述。本轮修复了其中 P0/P1 级的七项。

---

## 1. 现状还原：这套"一套通讯"到底是什么

三个业务确实**复用同一套 DM 域**，但共用方式与直觉不同：

| 业务 | 入口 | 会话模型 | 发送门槛 | 备注 |
|---|---|---|---|---|
| 论坛私信 | 帖子详情「私信」(`content-detail`)、个人主页 (`user-profile`)、搜索 (`dm-new`) | **按用户对全局唯一**（`(participant_a, participant_b)` 规范化唯一键，V1） | Threads 式：对方未关注我 → `pendingRequest=true`，**发起方最多 3 条**（`Conversation.REQUEST_MESSAGE_LIMIT`），对方回复即自动接受 | `source` 字段收下但不下传领域——入口只是开同一对用户的同一个会话 |
| 二手闲置 | 商品详情「聊一聊」(`secondhand-order`)，必须带 `listingId` | 同上，唯一会话；商品通过 `conversation.listing_id`（V41）+ append-only `conversation_listing_link`（V48）**多对多挂靠**：同一对用户从不同商品进入复用同一会话、追加绑定 | 同上（3 条）；另有二手专属准入：**双方均须本校认证学生 + 商品本校可见 + 对方须为该商品交易方**（REST 与 WS 双入口同闸） | 管理端二手档案（`SecondhandUserProfile.conversations`）按 listing 绑定反查会话 |
| 跑腿 | **不走 IM**：`GET /errand/orders/{id}/contact` 展示真实手机号 + 复制/拨打留痕（`contact-events`） | 无会话 | — | 与"三业务共用 IM"的口径不一致（见 §3-P3-1） |

**请求态状态机**（V65 三列）：发起方未被对方关注 → `pending_request=true, opener_id=发起方`，落接收方 `scope=REQUESTS`；接收方回复或显式接受 → `pending=false`，此后无条数限制；接收方可隐藏（`request_hidden`，仅 REQUESTS/HIDDEN 视角）；被限制方（V68 restrict）的消息**静默落库进请求视角、不通知**，且跳过 3 条闸以防名额限制被探测。

**消息事实**：正文 AES-GCM 加密落 `body_ciphertext`（LONGBLOB，AAD 绑定消息 ID）；撤回只置 `recalled_at`（事实保留）；90 天保留期到点 `destroyed_at` 物理化 + `secondhand_im_destroy_audit` 审计；已读真源在 `direct_message.read_at`（`markConversationRead` 单条 UPDATE 整会话置读）。

**双通道收发**：WS（`/api/v2/ws/chat`，JWT 走 `Sec-WebSocket-Protocol` 子协议，帧 `chat.send/ack/error/message`，`clientMessageId` 即幂等键）+ REST 15s 轮询兜底；推送不直接渲染，只触发 REST 对账（REST 是唯一事实源）。

**管理端可见性**（本轮补全后）：用户抽屉「私信治理」tab（按用户查全部会话含被隐藏请求 → 按会话读正文）+ 订单页「沟通记录」（买卖家对）+ 二手档案页（按商品绑定）三条路径，全部**查看即审计**（`DM_CONVERSATIONS_VIEW` / `DM_CHAT_VIEW` / `SECONDHAND_ORDER_CHAT_VIEW` / `SECONDHAND_PROFILE_VIEW`，reason 必填落 `operation_audit`）；权限键 `users.dm-view` 单列（能看名单 ≠ 能看聊天）。

---

## 2. 产品口径校正（PM 需拍板/知悉）

| # | 口径偏差 | 现状 | 建议 |
|---|---|---|---|
| C-1 | "对方回复之前不能再发送" | 实现是"对方**接受**前最多 **3** 条"（回复即接受，与 Threads/Instagram 同型） | **保留 3 条模型**——1 条会严重伤害正常转化（首条没说清就锁死），3 条是行业反骚扰与可达性的平衡点；产品文案统一为"对方接受前可再发送 N 条" |
| C-2 | "跑腿按订单点对点沟通" | 跑腿走**手机号直连**（展示窗口受控 + COPY/CALL 留痕），无 IM 会话 | 短期保留（履约时效优先，电话效率高于打字）；中期若客诉集中在"骚扰电话/号码泄露"，再评估 IM 化（路线图 R-4） |
| C-3 | "论坛跟二手聊天记录共用" | 共用的是**同一对用户只有一个会话**：论坛里聊过的人，从商品入口再聊是**同一条会话**（商品只是挂靠标签） | 这是正确设计（避免同一对用户碎片化多会话）；需要产品在 UI 上把"为什么这个会话出现在商品咨询里"讲清楚（本轮已加商品上下文条） |
| C-4 | 管理端"聊天记录看得清清楚楚" | 本轮补全前只有二手档案/订单两条窄路径；现在用户抽屉可按人看全部会话 | 已闭环；注意治理边界：正文解密端口对**已销毁消息只回元数据**，这是隐私承诺，不要为了"看得更清"放宽 |

---

## 3. 缺口清单（按严重度）

### P0（正确性，本轮已修）

1. **3 条门槛竞态**：门槛判定是 `countActiveBySender` COUNT 后 INSERT，中间无锁无唯一键兜底——同一会话两个并发发送在 count=2 时都通过，落成第 4 条。已修：开聊链路改 `findBetweenForUpdate`（`SELECT ... FOR UPDATE`）行锁串行化。`DirectMessageApplicationService.java:176`（锁读）、`JooqConversationRepository.findBetweenForUpdate`（`forUpdate()`，测试断言 SQL）。
2. **并发首开 409**：两个请求同时给同一对用户新开会话，后到者撞 `uk_conversation_pair` 直接吃 409（而非复用）。已修：insert 撞 CONFLICT 按 get-or-create 取回既有会话（`DirectMessageApplicationService.openInTx`）。
3. **REST 与 WS 跨传输幂等断裂**：服务端 WS 路径用 `clientMessageId` 作幂等键，REST 路径只认 `Idempotency-Key` 头；而聊天页 REST 发送**没有把 clientMessageId 作为头传下去**——"WS 已落库但 ack 丢失 → 回退 REST"与"超时手动重试"都会产生**重复消息**。已修：`chat/index.vue` 发送显式 `idempotencyKey: clientMessageId`（两通道作用域键完全一致），spec 断言锁定。
4. **已读回执 N+1**：进入会话对每条未读逐条 PUT（可扇出几十个请求），而服务端语义是"位点式整读"。已修：一次 PUT 最新未读，整批回填（`markPeerMessagesRead`）。

### P1（安全/一致性）

5. **敏感词命中回显命中的词**（`DM_SENSITIVE_WORD_REJECTED` 的 message 拼了 `hit`）：给探测词表的人逐字回显能力。建议：错误只回"包含敏感词"，不回词本身。（未修，一行改动，待拍板文案）
6. **消息长度双口径**：契约/REST/WS 校验 4000 chars，领域限 2000 codepoints（`DirectMessage.requireBody`）——2500 汉字过交付层、领域 400。建议统一为 2000 codepoints 并同步契约 maxLength。（未修，涉及契约 breaking 评估）
7. **`delivered_at` 从不持久化 / `flushUndelivered` 无生产入口**：声称"离线真源 `delivered_at IS NULL`"，实际所有消息恒未投递；重连补发端点缺位，离线消息只能靠轮询对账兜底。建议：接线 `markDelivered`（本地投递成功时落库）并把 `flushUndelivered` 挂到 WS 重连（路线图 R-2）。

### P2（性能/扩展）

8. **WS 多副本不可用**：`InMemoryRealtimeDelivery` 进程内投递，跨实例一律 `OFFLINE_QUEUED`；`SendReceipt.outcome` 恒报 `ROUTED_REMOTE`（失真）。单副本 staging 下无感，生产多副本实时推送失效（退化为轮询）。建议：复用通知中心已有的 Redis pub/sub 通道（`feige.v2.ws.notify.*`）做跨实例扇出（路线图 R-1）。
9. **会话列表 N+1 与索引不匹配**：每会话 4 查询（unread/latestFor/blocked/handle，已登记"有界 N"）+ `ORDER BY id DESC` 与 `(tenant_id, last_message_at)` 索引不匹配，且排序语义是"创建序"而非"活跃序"。建议：`(participant_a, id)`/`(participant_b, id)` 双索引 + UNION 改写，排序切 `last_message_at`（行为变更需评审）。
10. **WS 每用户 3 连接上限是实例级**：多副本下 3×N。随 R-1 一并收敛到 Redis 计数。
11. **tabBar 消息槽无未读红点**：`custom-tab-bar` 的 `notifDot` 是死数据；无跨会话未读总数端点。建议：`GET /api/v2/dm/unread-summary` + tab 轮询（路线图 R-3）。
12. **dm-list 搜索只过滤已加载页**（>50 条会话时结果不完整，无提示）。

### P3（产品/体验）

13. **匿名内容无 DM 通路**：匿名帖作者、匿名商品卖家只有 toast 引导，无触达方案（产品取舍：匿名优先，可接受）。
14. **i18n 双命名空间**：dm-list 混用低代码机翻 `mini.tpl.*` 与 `mini.chat.*`，文案审校分裂。
15. **消息形态只有文本 + CONTENT 卡**：IMAGE/AUDIO/ORDER 卡显式 `CAPABILITY_NOT_CONFIGURED`（诚实拒绝，好）；商品卡片在会话内无呈现（本轮已加商品上下文条）。
16. **会话列表排序按创建序**：老会话被新消息激活不会浮到顶部（用户心智是"最近聊过的在最上面"）——与 P2-9 同根。
17. **页面栈可叠多个 chat 实例**，各持一条 WS + 轮询定时器（weapp 10 层栈深时连接偏多）。

---

## 4. 治理与合规面（管理端可见性）

本轮补齐后，管理端按人/按单/按商品三条路径全部**查看即审计**：

| 路径 | 端点 | 审计动作 | 权限键 |
|---|---|---|---|
| 用户抽屉「私信治理」 | `GET /admin/users/{id}/dm-conversations`（治理视角=全部会话，含被隐藏请求）+ `dm-messages`（三重绑定：租户/会话/参与者） | `DM_CONVERSATIONS_VIEW` / `DM_CHAT_VIEW` | `users.dm-view`（单列，拦截器规则排在 `/users/**` 之前） |
| 订单页「沟通记录」 | `GET /admin/orders/{id}/conversation`（买卖家对，≤200 条正序） | `SECONDHAND_ORDER_CHAT_VIEW` | moneyOperator + 管理角色闸 |
| 二手档案页 | `GET /admin/secondhand/users/{id}/profile`（按 listing 绑定反查 + 双轨访问审计） | `SECONDHAND_PROFILE_VIEW` | `secondhand.profile` |

隐私红线（保持）：已销毁消息正文永不解密（端口契约 `DirectMessageAdminReadPort`）；跨租户 404 与"不存在"不可区分；理由必填且落库。

仍缺：管理端**跨视图导流**（用户抽屉 ↔ 二手档案页 ↔ 订单页互链）尚浅（用户抽屉二手 tab 无下钻）；聊天记录无"按关键词检索"（合规调取场景可能需要，建议走 DBA 审计通道而非产品端点）。

---

## 5. 本轮已落地（2026-10-24）

后端（`server-v2`）：
- `ConversationRepository.findBetweenForUpdate` 端口 + jOOQ `FOR UPDATE` 实现 + 内存 fake；`DirectMessageApplicationService.openInTx` 锁读 + 并发首开 get-or-create（P0-1/P0-2）。
- 治理服务 limit 收口（会话页 ≤100）。
- 新增测试：`DirectMessageOpenRaceTest`（3 用例：撞键取回 / 非冲突上抛 / 3 条闸+回复即接受）、`DirectMessageGovernanceServiceTest`（5 用例：隐藏请求可见 / 查无此人 404 / limit 收口 / 非参与者拒绝 / 跨租户 404+limit）、`V2AdminDirectMessageControllerTest`（5 用例：双端点审计行 / 理由闸 / 学生 403 / 非法 ID 400）、jOOQ 锁读 SQL 断言。
- 修复在途批次遗留的编译断点：`SocialFixtures` 缺 `adminPageOfParticipant`/`findBetweenForUpdate`/`adminPageOfContent`/`countAuthoredSince`，feige-content 两处测试缺 `renameActive`。

契约（`packages/api-contract`）：
- ROUTE_TABLE 补登 4 条在途路径（话题 PATCH/DELETE、评论治理列表、DM 会话/正文）与 5 项计数；`AdminDmConversationsResponse.nextCursor` 修正为 `CursorOrNull`（原误引 `UuidV7`）；`AdminDmMessagesResponse` 补 maxItems 200 + 有界清单 description 并登记 `BOUNDED_ITEM_LIST_SCHEMAS`；话题 PATCH/DELETE 补 `IdempotencyKey` 参数声明；错误码目录/枚举补登 `COMMENT_REJECTED(65008)`。`pnpm api:generate` 已重跑，contract 35/35、`check-contract-sync` 通过。

小程序（`apps/mini-program`）：
- REST 发送显式带 `idempotencyKey=clientMessageId`（跨传输幂等，P0-3）；已读改单请求位点式整读（P0-4）。
- 聊天页支持 `?targetUserId` 深链开聊（修掉低代码 `trade:secondhand:contact-dm` 断链：此前落空会话、发送静默 no-op）。
- 会话内商品上下文条（入口带 `listingId/listingTitle` 或列表反查 `DmConversation.listingId`，点击回商品页）；dm-list 行内「商品咨询」标记；i18n 四语言 `mini.chat.listingTag`。
- `chat/index.spec.ts` 20/20、`dm-list` 9/9。

管理后台（`apps/admin`）：
- 订单页「沟通记录」查看器：理由闸 → 单次拉取 → 买家/卖家标注 + 已读/已销毁标记，跑腿行无入口；25/25 测试。
- admin client 测试补登 3 例（`listOrderConversation` reason、`listUserDmConversations`/`listUserDmMessages` reason+skipCache）。
- 用户抽屉「私信治理」tab 与 i18n 由同日并行会话落地，本报告只做读码确认。

### 5.1 第二轮（同日续）：P1/P2/R 项落地

- **P1-5 敏感词不回显**：错误文案不再拼接命中的词（防逐字探测词表）；`DirectMessageSensitiveWordTest` 加 `hasMessageNotContaining` 断言。
- **P1-6 长度口径统一 2000**：领域 2000 码点为真源；REST `@Size(max=2000)`、WS 帧 2000 码点（`MAX_BODY_CODEPOINTS`）、契约 `DmMessage.body`/`DmMessageSendRequest.body` maxLength 2000、聊天页输入框 `maxlength="2000"` 五处同口径。新测试：领域边界（2000 码点 emoji=4000 字符必须放行）+ WS 帧层拒绝。
- **P2-9 会话列表性能（V105）**：`conversation` 双侧复合索引 `(participant_a, tenant_id, id)` / `(participant_b, tenant_id, id)`（U105 回滚），`JooqConversationRepository` 列表改双侧分支查询（各走各的索引、内存按 id 倒序归并）——消掉 participant_b 侧的全表扫；治理视角同享。谓词语义与单查询版逐字一致，无行为变更。
- **R-2 投递事实闭环**：`markConversationDelivered` 端口/jOOQ/fake 三侧落地（与 `markConversationRead` 同型）；`deliverToRecipient` 本地送达（DELIVERED_LOCAL）即在新事务置 `delivered_at`（补发真源不再恒空）；新增 `flushAllUndelivered(ctx)` 跨会话补发（逐条重判权限 + 租户闸 + 有界批），WS 连接建立后异步触发——离线消息从"等 15s 轮询对账"变为"重连即推"。新测试 `DirectMessageDeliveryLoopTest` 3 例（在线落库/跨会话补发幂等/租户闸）。
- **R-3 未读总览**：`GET /api/v2/dm/unread-summary`（`DmUnreadSummary{totalUnread, pendingRequests}`）端到端——仓储谓词（排除我隐藏的请求与我限制的对端）、服务、控制器、契约（+1 操作，327）、生成类型、mini client、dm-list「请求」页签角标、weapp tabBar 消息槽红点。红点架构：tabBar 是 Taro **原样拷贝**的原生文件（无 webpack define/无 baseUrl/不接 TS 链，实测 import 即编译失败），因此采用"tabBar 纯展示读 storage（`feige_dm_badge_v1`）+ 页面侧写入（dm-list 装载、chat 进入会话）"——回到消息页/进入聊天即刷新，其余时间为最近已知值；全局实时红点待 R-1 后由 WS 推送驱动。新测试：服务 3 例（常规/隐藏静默/限制静默）+ 控制器 1 例 + client 1 例 + 仓储 SQL 谓词断言。

同轮协作说明：并行会话同日完成了服务端 `clientMessageId` 作为跨传输幂等键（REST 以 body 的 clientMessageId 构造 scope，取代仅认 Idempotency-Key 头的旧口径），并接管了 V105 仓储改写的 jOOQ 编译收尾（双侧分支查询的内存归并实现）——与本报告第一轮的前端传键修复互补叠加，跨传输重复消息面至此前后端双保险。

### 5.2 第三轮（同日续）：路线图 R-1/R-5/R-6 收口

- **R-1 跨副本实时扇出**（`feige.v2.realtime.fanout=true` 开关，默认关=单副本原行为）：
  - `RedisChatFanoutPublisher`（发布装饰器）：收件人路由令牌属于其它活跃副本 → Redis pub/sub 广播 `feige.v2.ws.chat` 并如实回 `ROUTED_REMOTE`；Redis 不可达 → 降级 `OFFLINE_QUEUED`（扇出是优化不是正确性依赖，绝不阻塞发送链）；本地会话/无路由直接委托本地半区。
  - `RedisChatFanoutSubscriber`（订阅侧）：每副本订阅同频道，收件人落在自己连接表才本地写；本地写成功即**补记投递事实**（`markDeliveredFromFanout`——发送方一侧拿到的是 ROUTED_REMOTE 不落事实，`delivered_at` 真源必须在连接所在副本落库，否则重连补发重复推）。`replacement` 报文走撤回占位替换、不落事实。
  - `RedisChatConnectionLimiter`：Redis 计数器把"3 连接/用户"还原为跨副本事实（`ChatConnectionLimiter` 端口入 feige-social/port；实现 fail-open，Redis 故障时只受实例级约束，计数器带 24h TTL 自愈幽灵计数）；`ChatWebSocketHandler` 实例级之上再过一道、关闭配对释放。
  - **outcome 如实化**：`RealtimeDeliveryPort.planFor(recipient)` 新端口方法（三实现+fake），`sendInTx` 的 outbox 事件与 `SendReceipt` 按发送时刻路由事实返回 DELIVERED_LOCAL/ROUTED_REMOTE/OFFLINE_QUEUED，不再恒写 ROUTED_REMOTE。通知扇出订阅器改注入具体类型（防通知负载被当聊天帧二次广播）。
  - 测试 `RedisChatFanoutTest` 8 例：本地直投/远程广播（发布-订阅报文形状契约）/无路由/Redis 故障降级/三态计划/订阅侧补事实/替换路径/全局限流四段。
- **R-5 会话列表活跃排序**：C 端 `pageOf` 排序从创建序（id）改为**活跃序**（`last_message_at` 降序、无位点垫底、同刻 id 序），游标升级为 `<epochMicros>:<uuid>` 复合 keyset（**完整微秒**编码——DATETIME(6) 精度，毫秒截断会丢同毫秒翻页行）；治理视角保持 id 序不受影响。非法游标 400。jOOQ 测试更新（排序键/复合谓词/微秒绑定/非法游标）。
- **R-6a 发送失败气泡态**：网络类发送失败以占位气泡入列（红叹号 + 点击重试），复用原 clientMessageId 幂等重发（跨传输去重兜住"首次实际已到达"）；ACCESS_DENIED 不入列（重试无意义，草稿保留）；撤回长按对失败占位不生效。`retryFailed` 用例锁定。
- **R-6b dm-list 搜人开聊**：搜索框在本地过滤已加载会话之外，防抖调 `GET /users?query=` 全局搜人（代际守卫防竞态），点击直接 `createDmConversation(source=SEARCH)` 进聊天——修掉"会话多于已加载页时搜索漏结果"的缺口。
- **R-6c i18n 迁移**：dm-list 的 21 个 `mini.tpl.*` 引用全部迁至 `mini.dmList.*`（tpl 源保留——低代码页面共享）；顺带修复并发批次在 settings 页新增"法律与账号"卡片的 10 行硬编码中文（R-12 门禁红）：四语言 `settings.legal*` 20 键、类型字面量改 `'agreement'|'privacy'`；账号注销的审计 reason 字面量按"服务端存储值"登记为第 6 条脚本例外（本地化会让审计数据随界面语言漂移）。
- 修复被 R-1 暴露的两处旧断言/竞态：`CommentAccessTest` 的回执断言（注释本就写明"收件人无路由令牌"，旧断言是对恒量实现的将错就错 → OFFLINE_QUEUED）；WS 重连补发加**代次守卫**（生产网关从 1 起签发；0=注册未真正发生，不启动后台任务——消除补发与帧处理的 Mockito 并发竞态）。

## 6. 路线图（余项）

- ~~R-1~~ / ~~R-2~~ / ~~R-3~~ / ~~R-5 排序~~ / ~~R-6~~：均已落地（§5.1/§5.2）。
- ~~fanout 开启前置~~：**staging 双副本实测已通过**（`audit-evidence/20261025-fanout-staging/`）——双副本 + `fanout=true` 下跨副本 WS 推送、订阅侧 delivered_at 补记、请求态 3 条硬闸全部实证；实测暴露并修复了"路由表本地内存导致扇出永不触发"的设计缺陷（改为本地未命中即广播语义）。生产多副本开启仍需以 prod profile 门禁复验。
- **E1 服务端会话搜索**（2026-10-25 落地）：`GET /dm/conversations?query=`（对方昵称包含匹配、LIKE 转义）端到端——仓储双分支 JOIN account、服务/控制器透传、契约参数、mini 搜索框防抖下传 + 本地过滤叠加。与并行会话在途的 `{id}/search` 端点方案并行不冲突（本方案为渐进增强，未破坏任何既有契约）。
- **E2 WS 路由续期**（2026-10-25 落地，零协议变更）：客户端 ping（30s 一跳）即连接活性证明——`RealtimeDeliveryPort.renewRoute`（同代次/本副本/仍活跃才续，幂等空操作）+ `ChatSessionGateway.renewSession` + 桥接实现 + handler ping 分支接线（续期异常不拖 pong）。长连接不再因 24h 令牌先过期掉进离线补发。单测：续期三态（同代次顺延/异代次空操作/过期令牌不复活）。**E3 红点实时化（2026-10-25 最小版落地）**：利用 tab 页常驻特性——dm-list 访问过后以 60s 间隔轮询未读总览写 storage（登录态守卫、错误静默、仅页面卸载清理），用户停在任意 tab 时红点存储保持新鲜，任意 tab 切换即见较新红点；无需全局常驻 WS。真正的推送驱动实时化（新消息秒级亮红点）仍待全局 WS 取舍。
- **R-4 跑腿 IM 化评估**：以 contact-events 客诉率为判据。
- **R-5 余项**：unread 冗余列（写放大换读性能；当前实时 COUNT 在 V105 索引下可观测后再决定）。
