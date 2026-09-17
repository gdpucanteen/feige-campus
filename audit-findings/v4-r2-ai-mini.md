# V4-R2 复审报告（AI 两表 IGNORE_TABLES / square targetSchoolId / 议价 UI / my-orders 服务端过滤 / my-rating / 评分标注 / shipped-flags 隔离 / config 双页注册 / remind-route 旧数据）

- 审查对象: `git diff 20ce366..HEAD`（v3 修复波三提交: 9167c56 / 6cfd481 / 0da9d39，103 文件 / +3101 -377 行；remind-route.ts 与 AI 会话持久化本体落在 20ce366，本报告按任务要求对其兜底行为做只读复核）
- 审查方式: 只读。每条结论均与后端 Controller/ServiceImpl/实体/DDL 源码交叉验证后才收录。
- 验证手段: 逐文件对照 diff；后端契约核对（ContentController / SecondHandChatController+ServiceImpl+OfferMessageCodec / SecondhandController+ServiceImpl / RatingController+ServiceImpl / MybatisPlusConfig）；实跑 vitest（square.spec + offer.utils.spec + order-console.utils.spec + config-build-manifest.spec + rating.spec，5 文件 56 用例全绿）；config-build-manifest.spec 解析逻辑用 node 只读重放（7 root 对齐、33 个静态跳转目标 0 issue）。
- 审查日期: 2026-09-10

---

## 专项核查一：AI 两表进 IGNORE_TABLES 后的安全面 — 通过

- 文件: `server/feige-web/src/main/java/com/feige/web/config/MybatisPlusConfig.java`（L79-85 新增 `bbs_ai_chat_session` / `bbs_ai_chat_message`）
- 验证:
  1. **全部查询路径核实**（AIChatSessionServiceImpl 逐方法）: `pageSessions` 按 `eq(userId)`；`listMessages` / `getRecentMessages` / `deleteSession` 均先过 `getOwnedSession`（getById 命中全局逻辑删除 + `userId` 归属比对，非本人 403，不存在 404）；`truncateOldest` / `touchSession` 按 sessionId；消息表查询全部带 `eq(sessionId)` 且入口已做归属校验。**全仓无任何按 schoolId 聚合/列表的消费方**——该 Service 仅被 `AIController`（当前用户会话 CRUD）与 `CozeServiceImpl.getRecentMessages`（多轮上下文）引用，23 个 admin Controller 无一引用这两张表，"管理端按校看会话量"场景当前不存在、未被破坏。
  2. **消息表必须忽略**: `bbs_ai_chat_message` 无 `school_id` 列（V35 DDL 核实），不加入 IGNORE_TABLES 会被租户拦截器注入不存在列直接 SQL 报错——加入是必要的，不只是防御。
  3. **异步线程论据成立**: SSE 流式校验与 `ai-chat-persist` 落库线程无 RequestContextHolder，`SecurityUtils.getCurrentSchoolId()` 为 null → 租户 ID 恒 0，若会话表参与过滤则 school_id≠0 用户必然 404（注释所述一致）。
  4. **未来按校统计可行性**: 会话表 `school_id` 列保留且 `createSession(userId, schoolId, title)` 创建时从 JWT 写入（审计口径），IGNORE_TABLES 只是免掉自动注入，未来管理端聚合手动 `eq(schoolId)` 仍可行——数据不丢、能力不灭。
  5. **DDL 无两处漂移**: 全仓 grep `bbs_ai_chat_session|bbs_ai_chat_message` 仅命中 V35/U35（含 target/classes 构建产物）与 MybatisPlusConfig/实体/单测；`docker/mysql/init/`（02/03/05）不建 AI 表，新环境靠 Flyway V35 建表，无双源 DDL。
  6. **单测锚定**: `MybatisPlusConfigCoverageTest` L82-83 断言两表 `ignoreTable=true`，防回归。

## 专项核查二：square.spec.ts 3 个用例真断言 targetSchoolId — 通过（防"看起来有测试"逐条核实）

- 文件: `apps/mini-program/src/package_cross/pages/square/square.spec.ts`（新增 130 行，3 用例实跑通过）
- 逐用例断言核实:
  1. 用例 1: `expect(params.requestType).toBe('cross')` + **`expect(params.targetSchoolId).toBe(1)`** + **`expect(params).not.toHaveProperty('schoolId')`** — 直接断言修复点（旧代码传 schoolId 是静默失效根因），非冒烟断言。
  2. 用例 2: 触发 `cross:schoolChanged` 事件后取 `mockGetHome.mock.calls.at(-1)` 断言 **`targetSchoolId` 变为 2 且无 `schoolId`**，并断言 `eventCenter.off('cross:schoolChanged', handler)` 卸载时移除监听。
  3. 用例 3（BUG-31 回归）: 旧校在途响应迟到后被 `requestSeq` 丢弃，断言列表不含"旧校帖子"。
- 后端契约复核: `ContentController.getHomeContents` L112-115 仅 `requestType=cross` 时绑定 `targetSchoolId`（≤0 回落 JWT 本校），其余场景维持 JWT 锁定——spec 注释与后端行为一致。`contentApi.getHome` 为 `Record<string, ...>` 透传，无类型断裂。

## 专项核查三：聊天出价 UI — 主链路通过，3 个 P3 残留（见问题清单）

- **parseOfferContent 健壮性**（`apps/mini-program/src/pages/chat/offer.utils.ts`）:
  - `JSON.parse` 包 try/catch；非对象/数组/null 拒绝；`type!=='offer'` 拒绝；price 走 `Number()` + `Number.isFinite` + `>0`；itemId 必须非空字符串。
  - **原型污染不可能**: 代码只按字面量读取 `obj.type/obj.price/obj.itemId` 三个 key，无任何 merge/assign；且 `JSON.parse` 以 DefineOwnProperty 语义创建 `__proto__` 为自有属性，不触达 Object.prototype。
  - 超长/深嵌套: V8 对深嵌套抛异常被 catch 回退 null；超长串无显式长度上限，但**写入侧内容受控**——`/offer` 的 content 由 `OfferMessageCodec.build`（Jackson，BigDecimal+itemId≤32）服务端构造，`/send` 从不透传 DTO 的 messageType（实体 primitive int 默认 0 → `sendMessage` 归一化为 1），**用户无法夹带自定义 type=2 消息**，故展示侧解析的输入恒为有界的服务端 JSON。`offer.utils.spec.ts` 12 用例覆盖脏数据矩阵，实跑通过。
- **出价弹窗金额合法性**（chat/index.vue `confirmSendOffer`）:
  - 空串/空白、`Number.isFinite`、`<=0`（负数）客户端全挡；`type="digit"` + `maxlength=10`；粘贴的 `0x10`/`1e3` 等 Number() 能解析的输入会被后端 BigDecimal 绑定或 `OfferMessageCodec.parse`（scale≤2、>0）二次拦截，错误经 `apiErrorMessage` 透出。
  - 残留①: 客户端无小数位校验（`1.999` 提交后被后端拒绝并 toast 明确原因，可用但多一跳）；残留②: **出价时点无上限**——`/offer` 仅校验 >0（scale 由 codec 兜），`MAX_ACCEPT_PRICE=10000` 只在 accept 时校验 → 10 位数字（如 9999999999）的出价可发送可展示、但**永远无法被接受**，误导买家（V4-R2-2）。
- **卖家 acceptOffer 后本地刷新**（chat/index.vue `acceptOfferMsg`）:
  - 成功后 `loadSecondhandMessages(true)` 全量重拉（服务端 200 条一次返回 + temp 乐观消息合并逻辑正确）；接收方按钮只渲染在左侧（对方）气泡且 `canAcceptOffer` 双重校验 senderId——**位置正确**。
  - 残留③: 后端接受出价**不回写任何"已接受"标记**（offer 消息行原样保留，仅另发一条文本通知给买家），重拉后旧出价卡片的"接受改价"按钮**仍然可点**；重复点击在后端全部校验（type=2/itemId 一致/金额一致/卖家/`updatePrice` 的 `eq(orderState,0)` CAS）通过时会**重复改写同价 + 重复向买家发通知**，直到商品售出才被 CAS 拒绝。无资金风险（updatePrice 只改价，担保打款按下单时点取值），属状态机/UX 缺口（V4-R2-1）。
- 后端防护面核实（V3-R1-2 三件套）: 金额三重校验（>0/scale≤2/≤10000）、`chatId` 必须是该商品的 type=2 出价消息且金额与请求一致（防伪造文本消息改价）、改价委托 `updatePrice`（CAS 在售 + ES 索引重建 + 发布者校验）。`updatePrice` **无"新价必须低于现价"限制**（L324-349 只查 >0/scale/本人/在售 CAS），出价高于现价的接受路径不受影响 ✓。

## 专项核查四：my-orders 服务端过滤 — 通过

- **tab 切换重置分页**（my-orders.vue `switchTab` L180-186）: `activeTab` 赋值后 `list=[]` + `firstLoading=true` + `loadData(1)`，page/hasMore 随响应重置；过期响应由 `requestTab !== activeTab.value` 丢弃——三 tab 与"全部"切换均完整重置 ✓。
- **escrowState="2,3,4" 与后端语义核对**: 实体注释 0=待确认(待收货)/1=已确认(已打款)/2=已退款；**3/4 为真实状态**——`PaymentServiceImpl` L1039-1042: `requestRefund` CAS 0→3（退款申请中）、`requestArbitration` CAS 3→4（仲裁中）、退款成功 in(0,3)→2。前端映射 receiving='0' / done='1' / refund='2,3,4' **与写入侧状态机完全一致、无遗漏无多余** ✓。
- **后端解析**（SecondhandController.`parseEscrowStates`）: 逗号拆分 + trim + `Integer::valueOf`（非数字抛 400"escrowState 参数非法"），`wrapper.in(escrow_state, list)` 参数化——无注入面；非白名单值域（如 99）只是匹配为空，可接受。`pagePurchasedSecondhand` `in` 前有空集合守卫 ✓。
- **参数传递链**: `SecondhandMyParams.escrowState?: string` → `buildParams` 跳过 null/undefined（api-core 有专项单测）→ unpaid tab 的 `escrowState: undefined` 不会序列化为查询串 ✓；待支付订单 escrowState 为 null 天然不被 IN 命中，且 unpaid tab 不过滤担保状态，语义正确。

## 专项核查五：object-detail myRating 的 null/0 区分 — 通过

- 前端判据（object-detail/index.vue `loadDetail`）: `if (mine && typeof mine.score === 'number')` — **score=0 时 `typeof 0 === 'number'` 成立** → `alreadyRated=true`，进入只读态（"我的评分：0 / 10" + textarea/提交按钮禁用）。**0 分不会被误判为"未评"**，不存在可重复提交窗口 ✓。
- 后端: `rate()` L154 校验 `score<0 || score>10` 拒绝，**0 是服务端合法分值**（UI picker 为 1-10，API 直提 0 也会被 `getMyRating` 如实回显并锁定）；`getMyRating` 未评返回 null → `CommonResult.ok(null)` → 前端 `mine=null` 保持可编辑，两态语义对齐 ✓。
- 兜底完整性: myRating 查询失败静默保持可编辑，重复提交仍被 `rate()` 幂等拒绝且 `ApiError.message`（"已评分过，不能重复评分"）现在透出——三层防御闭合 ✓。

## 专项核查六：评分标注 i18n key — 按项目惯例无需补 key（记录为结构性备注）

- 事实: `SCALE_HINT = t('2026-09 前的部分历史评分为 5 分制，其余为 10 分制')` 在 `packages/i18n/src/locales/{zh-CN,en-US,zh-TW,ja-JP}/*.json` **零命中**；同批新增的出价 UI 文案（出价/接受改价/向卖家出价/已评分等）同样未登记。
- 惯例核实: 小程序全部页面均为 `t('中文原文')` 风格，而 locale JSON 是 camelCase 结构键（common.confirm/trade.publish），**历史上从未登记过任何中文原文键**（评分失败/发送失败/暂无课程评价等全为 0 命中）；`createI18n({ legacy:false, fallbackLocale:'zh-CN' })` 缺 key 时 vue-i18n 回退返回键本身（即中文原文），代码注释"i18n 缺失 key 时回退中文原文"即明示此约定；仓库无 i18n 键位 parity 门禁脚本。
- 结论: **四语言文件不需要为本 wave 补 key**——与全量小程序文案口径一致，非本轮引入的回归。但需记录: en-US/ja-JP/zh-TW 用户看到的标注与出价 UI 均为中文（小程序 i18n 接线的结构性缺口，影响全部页面而非仅本轮改动）。

## 专项核查七：shipped flags userId 隔离的全部调用点 — 通过

- 全仓 grep `loadShippedFlags|markShipped`: 源码消费方**仅 my-center.vue 一处页面**（useLoad 初始化 L216、doShip L414、标记后重载 L415），**三处全部传 `currentUserId.value`**；`currentUserId = computed(() => auth.user?.id || '')`，auth store 的 user 在 state() 中**同步**从 Taro Storage 恢复（L56-71），useLoad 时必可用，不存在异步竞态导致的 'anonymous' 键误写。
- utils 侧: `shippedFlagsKey(userId)` 生成 `feige:secondhand:shipped-flags:${userId||'anonymous'}`；`markShipped` 幂等 + `slice(-MAX_SHIPPED_FLAGS)` FIFO 裁剪（200 上限，落地了 V3-R2-6 建议的"数量超限裁剪"）；旧全局 key 不迁移已在注释声明（本地过渡方案，可接受）。
- spec: order-console.utils.spec.ts 覆盖键隔离（user-a/user-b 互不可见）/脏数据回退/幂等/FIFO 裁剪边界，30 用例实跑通过 ✓。

## 专项核查八：config/index.ts 双页注册 × config-build-manifest.spec 逻辑推演 — 通过

- 推演方式: 以 node 只读重放 spec 的两个解析函数与静态目标扫描（与 spec 逐字符同源的正则）。
- 结果: runtime roots = build roots = 7 个分包；**runtime→build 缺失 0、build 多余 0**（逐页双向一致，含顺序）；`package_errand`（6 页，含 rider-apply）与 `package_trade`（15 页，含 seller/my-orders/finance-detail）在 app.config.ts 与 config/index.ts **逐字一致**；33 个源码静态跳转目标 `/package_*/pages/*` 全部满足"磁盘存在 .vue + runtime 注册 + build 注册"三条件，issues=0。
- 实跑: `vitest run src/config-build-manifest.spec.ts` 3/3 通过（另注: spec 的静态目标正则不匹配反引号模板串 URL，属既有盲区，本 wave 未新增模板串分包跳转，不构成漏洞）。

## 专项核查九：remind-route 旧编码兜底与空态死胡同 — 通过（无死胡同）

- 路径核实: type=2/3 旧存量 `relateId=commentId` → `resolveRemindRoute` 返回 `/pages/content-detail/index?id=<commentId>`（主包页，app.config.ts 已注册）→ 后端按内容 ID 查无此帖 → `content &&` 为假 → 空态文案"帖子不存在或已被删除"（L10）。
- 死胡同判定: **不是死胡同**——`CustomNavBar`（L3，`show-back`）渲染在 v-if 链**之外**，空态下依然可见可点；`handleBack = Taro.navigateBack({delta:1})`；通知入口恒为 message/notification 页 `navigateTo` 压栈进入，页面栈非空，返回必然可达通知列表 ✓。
- 备注（不计问题）: 空态正文本身无可点击的返回/回首页 CTA，且 navbar 为 transparent 样式，返回箭头在空态下的视觉存在感偏弱；属可选打磨项，与 V3-R2-5 的结论（旧数据不裂、可接受）一致。

---

## 新发现问题

### V4-R2-1 [P3] 出价被接受后无任何"已接受"态标记，旧出价卡片可无限重复"接受改价"，每次重复都重发买家通知

- 文件: `apps/mini-program/src/pages/chat/index.vue`（`acceptOfferMsg` 成功后仅 `loadSecondhandMessages(true)` 重拉）、`server/.../trade/service/impl/SecondHandChatServiceImpl.java`（`acceptOfferAndUpdatePrice` 不回写出价消息行状态，仅另发一条 type=1 通知）
- 验证: 出价消息落库后 content/messageType 恒不变；前端 `canAcceptOffer` 只看 senderId/type=2/可解析 → 接受后按钮依旧渲染；重复点击时后端五重校验（卖家/发布者/type=2/itemId 一致/金额一致）全部依旧通过，`updatePrice` 在商品仍在售（orderState=0）期间 CAS 通过 → 同价重写 + `sendMessage` 再落两条通知副本 + 再次 WebSocket 推送，直到商品售出/下架才报"商品已售出或已下架，无法改价"。
- 影响: 通知刷屏/买家困惑（"卖家多次接受出价"）；无资金风险（改价不改钱，担保按下单时点价格）。**修复建议**: 接受成功后在消息行落标记（如 content JSON 追加 `accepted:true` 或 state 字段），前端 `canAcceptOffer` 增加该标记判断并渲染"已接受"只读态；或前端接受成功后本地把该 msg.id 记入已接受集合。
- 备注: 本轮修复把 V3-R2-1 的端到端断点打通且后端防伪造/防超付校验完备，此为打通后的伴生体验缺口。

### V4-R2-2 [P3] 出价时点无金额上限：超过 10000 元的出价可发送可展示，但永远不可能被接受

- 文件: `server/.../trade/service/impl/SecondHandChatController.java`（`/offer` 仅校验 `offerPrice > 0`）、`OfferMessageCodec.parse`（仅 >0 + scale≤2）、对照 `SecondHandChatServiceImpl.validateOfferPrice`（`MAX_ACCEPT_PRICE=10000` 仅在 accept 时校验）；前端弹窗 `maxlength=10` 同样无上限
- 问题: 买家出价 ¥99999999 → 落库成功、双方可见"💰 出价 ¥99999999.00"，卖家点"接受改价"必然收到"价格不能超过10000元"——发送侧与接受侧金额域不一致，形成"看起来有效但永久死路"的出价。也放大 V4-R2-1 的重复通知面。
- 建议: `/offer` 路径复用 `validateOfferPrice`（或 codec.parse 增加上限参数），前端弹窗同步 10000 上限与两位小数的即时校验（对齐 `parseLowerPrice` 的本地前置风格）。
- 备注: 出价与商品现价无比较（可出高于现价的价格）属议价自由，不计问题。

### V4-R2-3 [P3] SecondHandChatSendDTO.messageType 是死字段：/send 从不读取，易误导调用方以为可自定义消息类型

- 文件: `server/feige-web/src/main/java/com/feige/web/dto/SecondHandChatSendDTO.java`（L40 `private Integer messageType`）；对照 `SecondHandChatController.sendMessage`（构造实体时不拷贝该字段）与实体 `SecondHandChat.messageType`（primitive int，默认 0 → sendMessage 归一化为 1）
- 说明: 该字段被静默忽略是**安全的**（正是它阻断了用户伪造 type=2/10 消息的通路），但 DTO 上保留可写字段会让后续维护者误以为 `/send` 支持类型声明。建议删除字段或加注释"仅 /offer 内部使用，/send 忽略此字段"。

### 备注观察（不计问题）

1. **i18n 结构性缺口**（专项六）: SCALE_HINT 与全部出价 UI 文案未登记 locale，en/ja/zh-TW 回退中文——与全量小程序口径一致，属既有接线形态，建议作为独立 i18n 专项另行处理。
2. **/offer 不校验 receiverId 与商品发布者一致**: 买家可对任意用户发送"指向某商品"的出价消息（商品状态/议价开关有校验，接收人无校验）；接受侧 `receiverId==publisher` 强校验兜底，无越权面，仅产生无效会话消息。
3. **空态返回可发现性**（专项九）: content-detail 空态正文无返回 CTA，依赖 transparent navbar 的返回箭头。

---

## 验证通过项汇总（证据见各专项）

1. AI 两表查询面 100% user_id 归属，无 schoolId 聚合场景被破坏；消息表无 school_id 列本就必须忽略；DDL 仅 V35/U35 一源，docker init 无漂移；单测锚定忽略行为。
2. square.spec 3 用例为真断言（targetSchoolId 值断言 + schoolId 负向断言 + 切校重载 + 过期响应丢弃），后端仅 cross 分支绑定 targetSchoolId 契约一致。
3. parseOfferContent 对脏 JSON/原型污染/深嵌套安全；出价消息 content 仅服务端可构造（/send 无法夹带 type=2）；乐观消息 temp_id 替换/回滚正确；接受按钮仅对方气泡渲染。
4. my-orders 三 tab + 全部 tab 切换完整重置分页；escrowState 2,3,4 与后端 CAS 状态机（0→3→4→2）逐值对齐；参数化 IN 无注入；undefined 参数不序列化。
5. myRating 的 0 分与未评 null 正确区分（typeof 守卫），已评用户 UI 三重锁定（只读展示/禁用提交/后端幂等 + 错误透出）。
6. shipped flags 全部 3 个调用点传 userId，auth 同步恢复无竞态，FIFO 裁剪落地。
7. config 双 manifest 7 分包逐页双向一致，33 静态跳转目标 0 issue，spec 实跑通过。
8. remind-route 旧编码（2/3 relateId=commentId）跳详情页空态非死胡同，navbar 返回恒可达。
9. 实跑 vitest: square.spec(3) + offer.utils.spec(12) + order-console.utils.spec(30) + config-build-manifest.spec(3) + rating.spec(8) = 5 文件 56 用例全绿。

---

统计: 共 3 项 — P3 × 3（V4-R2-1 出价无已接受态可重复接受、V4-R2-2 出价金额上限发送/接受两侧不一致、V4-R2-3 DTO 死字段）；另含 9 组专项核查通过结论及 3 条不计数的备注观察。5 个关键 spec 实跑 56 用例全绿；config-build-manifest 逻辑 node 重放 0 issue。
