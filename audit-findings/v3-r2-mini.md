# V3-R2 小程序复审报告（二手/骑手/组局/通知/评分/config/死代码）

- 审查对象: `git diff d012df4..HEAD -- apps/mini-program`（0ca2815/2a66712/d48aefb/f8c9f0d/20ce366 五提交，84 文件 / +4217 -2537 行）
- 审查方式: 只读。每条结论均与后端 Controller/ServiceImpl/实体源码交叉验证后才收录。
- 验证手段: 逐文件对照 diff、后端契约核对、`vue-tsc --noEmit` 全量通过、`vitest run` 97 文件 959 用例全绿。
- 审查日期: 2026-09-09

---

### V3-R2-1 [P1] 二手"议价"端到端断点：后端把出价消息的 messageType=2 硬编码覆盖为 1，且小程序侧 sendOffer/acceptOffer 无任何调用点 — 出价链路实际不可用

- 文件:
  - `apps/mini-program/src/pages/chat/index.vue` L83-84/L119（messageType=2 渲染分支）、`apps/mini-program/src/services/api/secondhand.ts` L283-287（sendOffer/acceptOffer 封装）
  - 后端 `server/feige-service/.../trade/service/impl/SecondHandChatServiceImpl.java` L74/L89（`senderCopy.setMessageType(1)` / `receiverCopy.setMessageType(1)`）
- 对照/验证:
  - `SecondHandChatController.sendOffer`（L74-85）设置 `chat.setMessageType(2)` 后调用 `secondHandChatService.sendMessage(chat, userId)`；但 `sendMessage` 落库时对两份副本**无条件硬编码 `setMessageType(1)`**，从不读取 `chat.getMessageType()` → 出价消息入库即普通文本。
  - 全 mini 源码 grep `sendOffer|acceptOffer`：仅 API 层定义，**零页面调用点**。聊天输入框只走 `/v1/secondhand-chat/send`（messageType 恒 1），详情页/列表页"我想要"走 item-card（type=10）。
- 问题:
  1. 出价消息落库为 type=1，前端 chat 的 `messageType === 2` "💰 出价" 渲染分支是**永不触发的死代码**；
  2. 卖家接受出价（acceptOfferAndUpdatePrice，含改价+通知）后端已完整实现，但两端（发价/接价 UI）均未接线 — 报告声称的"聊天议价"仅到 API 封装层，端到端未打通。
- 建议: ① 后端 `sendMessage` 改为 `if (chat.getMessageType() > 0) copy.setMessageType(chat.getMessageType())`（或 offer 专用落库方法）；② chat 页补"出价"入口与卖家"接受出价"操作（type=2 消息 + isOwner 判断）。
- 备注: messageType=10 商品卡片链路核对**无误**——`sendItemCard` 自行组装两份副本（type=10、content=itemId），前端 `itemCache` 按 itemId 拉详情渲染 `orderTitle/firstOrderImg(orderImg)/formatPrice(orderCost)`，与 `SecondhandOrderResult` 字段一致。

### V3-R2-2 [P2] 评分制式统一到 1-10 后，历史 1-5 分数据按 "x / 10" 展示且无任何迁移/标注 — 老评分被系统性误读，混合均值失真

- 文件: `apps/mini-program/src/package_rating/pages/object-detail/index.vue`（`{{ item.score }} / 10`、averageScore.toFixed(1)+' / 10'）、`package_schedule/pages/review-detail/index.vue`（`{{ comment.score }} / 10`）
- 对照: 后端 `RatingServiceImpl.rate`（L154-155）仅校验 0-10；`RatingServiceImpl` 全文无 1-5→1-10 的存量迁移（grep `score*2/迁移` 无果）；前端两页均无"历史数据"标注。
- 问题: 存量 score=4（用户本意 4/5≈8/10）现在展示为 "4 / 10"；`averageScore=AVG(score)` 新旧混合后均值语义断裂。本轮只改了展示量纲，未做数据迁移或 UI 标注。
- 建议: 短期在两处 "/10" 旁对低分历史数据加"旧5分制"角标（需后端记录提交时间分界）；或后端一次性 `UPDATE ... SET score = score*2 WHERE create_time < 上线时间 AND score <= 5`（10 分制下 score=5 歧义，需按时间而不是值域）。

### V3-R2-3 [P2] object-detail 重复评分无出口：页面不拉取"我的已有评分"，已评用户再提交被后端拒绝后只见通用"评分失败"

- 文件: `apps/mini-program/src/package_rating/pages/object-detail/index.vue` L92-131（loadDetail/submitScore）
- 对照: 后端 `rate()` L167-169 对已有评分抛 `"已评分过，不能重复评分"`；`RatingController` 无"我的评分"查询端点，前端 `ratingApi` 亦无封装；`submitScore` 的 catch 统一 toast `t('评分失败')`（不透出 ApiError.message，与同批 publish.vue/my-orders.vue 透出后端原因的做法不一致）。
- 问题: 已评用户每次进详情页都看到可用的 1-10 picker，提交必然失败且原因被吞——功能死路 + 错误信息降级。该问题先于本轮存在，但本轮重做 picker 时未一并处理。
- 建议: 后端补 `GET /object/{id}/mine`；前端有已评分时 picker 置为只读展示"我的评分 x/10"；catch 改为透出 `ApiError.message`。

### V3-R2-4 [P2] my-orders 待收货/已完成/退款三个 tab 的客户端二次过滤与分页冲突 — 首页 10 条全不符时展示"暂无订单"空态且无法继续加载

- 文件: `apps/mini-program/src/package_trade/pages/secondhand/my-orders.vue` L202-238（fetchTab/loadData）
- 验证: 后端 `purchased` 仅支持 orderState 过滤；三个 tab 都传 `status=2` 拉回 10 条/页后，前端按 `escrowState` 过滤（receiving=0 / done=1 / refund=2|3|4）。
- 问题: 若第 1 页 10 条全是 escrowState=1 而当前在"退款/售后"tab，过滤后 `list.length===0` → EmptyState "暂无退款/售后订单"；但服务端 `hasMore=true`（后面页可能有匹配项）。此时列表区内容不足一屏，`@scrolltolower` 不会触发，下拉刷新又永远拉 page=1 → 匹配订单**不可达**。`hasMore` 语义（服务端全量）与过滤后列表长度也错位（"没有更多了"角标逻辑失真）。
- 建议: 过滤后 result 为空且 `hasMore` 为 true 时自动续拉下一页（循环直到凑满或 hasMore=false）；或后端补 escrowState 查询参数。

### V3-R2-5 [P2] remind 通知旧编码存量与新 1-8 枚举同号不同义 — resolveRemindRoute 对旧数据会误跳（条件性：取决于生产库是否残留旧编码行）

- 文件: `apps/mini-program/src/utils/remind-route.ts`；对照 `server/.../operation/entity/Remind.java` L11、`server/.../mq/NotificationConsumer.java` L158-210
- 验证（写入侧，全部核实）:
  - 新写入侧仅 `NotificationConsumer.persistAndPush`（type 1私信/2点赞/3评论/4关注/5订单/6支付/7系统+@提及/8跑腿）与 `PaymentCallbackConsumer.sendNotification`（type=6 支付）两条路径，均 `relateId=bizId`。
  - relateId 语义核对: type=2 帖子赞 `bizId=contentId`（ContentServiceImpl L886）、**评论赞已改 `bizId=comment.getContentId()`**（CommentServiceImpl L298，注释明确"评论ID无详情页可跳"）、type=3 `bizId=contentId`（CommentServiceImpl L156/L180）、type=7(MENTION) `bizId=contentId`（ContentServiceImpl L447）、type=4 用 fromUserId、type=8 订单/骑手混用（前端回落"我的订单"列表，处理正确）。
  - 旧存量兜底: type=2 旧数据 relateId=commentId → 跳 content-detail → 已核实该页有"帖子不存在或已被删除"空态（content-detail/index.vue L10），**不裂、可接受**。
- 问题: `Remind` 实体注释记载旧系统枚举（0赞帖子/1赞评论/2关注/3私信/4回复帖子/5回复评论/6码住/7悬赏/8跑腿/9跨校赞/10跨校评论）。若历史表数据按旧编码迁移/残留，同号不同义会**主动误跳**: 旧1(赞评论)→聊天页、旧2(关注)→content-detail?id=旧relateId、旧3(私信)→帖子详情、旧4(回复)→对方主页。旧 0/9/10 落 default→null 安全。前端无从区分新旧编码（无版本字段）。
- 建议: 数据侧确认 bbs_remind 存量是否有旧编码行；有则按 createTime 分界做一次性 type 映射迁移，或前端对 createTime 早于切换点的记录只标已读不跳转。

### V3-R2-6 [P3] "标记已发货"本地 flag key 未按 userId 隔离

- 文件: `apps/mini-program/src/package_trade/pages/secondhand/order-console.utils.ts` L254（`SHIPPED_FLAGS_KEY = 'feige:secondhand:shipped-flags'`）、my-center.vue L212/L409
- 说明: 因 orderId 全局唯一，实际**显示不会串号**（B 账号不可能包含 A 账号订单的 id）；但标记集合跨账号共享累积、无清理机制，且换设备/重装即丢（本地过渡方案的固有缺陷，注释已声明 P2-1 前过渡）。建议 key 追加 `:${userId}` 并在数量超限（如 200）时裁剪。

### V3-R2-7 [P3] 死代码删除不彻底: components.spec.ts 仍保留已删模块的 vi.mock 工厂与头注释

- 文件: `apps/mini-program/src/components/components.spec.ts` L3、L33-40、L51-58
- 验证: `FormValidator.vue/PullRefresh/Transition/useAnimation/useFormValidation/token-map` 在 src 源码（非 spec）中 **0 引用**，删除干净；被删的 ~56 个 api 方法逐一 grep（applyOwner/createActivity/rechargeToken/agentInfo/globalSearch/getMyVip 等），残留命中全部为注释、局部变量或同名无关属性（如 user-home 的 `userInfo.isBlocked`、review-detail 直调 request 的 dislike），**无一处真实 import 断裂**。
- 问题: components.spec.ts 对已删除的 `@/composables/useAnimation`、`@/composables/useFormValidation` 仍保留 vi.mock 工厂（Vitest 工厂 mock 不要求模块存在，故 959 用例全绿），头注释仍列 Transition/PullRefresh——纯死残留，误导后续维护。
- 建议: 删除这两段 mock 与头注释中已删组件名。

### V3-R2-8 [P3] secondhandOpsApi.updatePrice 的"后端端点未落地"注释已过期

- 文件: `apps/mini-program/src/services/api/secondhand.ts` L319-324
- 对照: `SecondhandController` L124 已有 `@PutMapping("/{id}/price")` → `secondhandService.updatePrice`。前端 404 兜底提示（my-center doLowerPrice "降价失败，功能可能暂未开放"）现在几乎不会触发，注释会让后续维护者误判契约状态。建议更新注释（兜底逻辑可保留作防御）。

### V3-R2-9 [P3] rider-apply 无审核状态刷新通道

- 文件: `apps/mini-program/src/package_errand/pages/rider-apply/index.vue` L113-129；`index.config.ts`（`enablePullDownRefresh: false`）
- 验证: 表单字段与 `ErrandRiderController.RiderApplyDTO`（realName @NotBlank + idCard/studentId/qualificationImg）**一一对应**；重复申请后端抛 "您已提交过骑手申请" 且前端 `catch` 透出 e.message ✓；上传失败 toast + hideLoading ✓；auditState 0/1/2 渲染与 `ErrandRider` 序列化字段（idCard/studentId/qualificationImg/balance 均 @JsonIgnore，rating/totalOrders/totalIncome 回传）核对一致 ✓。
- 问题: 状态仅在 onLoad 拉取一次，无下拉刷新、无 useDidShow 重拉——"审核中"用户必须退出重进才能看到结果。建议 `useDidShow` 重拉或开启下拉刷新。

### V3-R2-10 [P3] 聊天发送失败统一 toast"发送失败"，吞掉后端敏感词/诈骗拦截的具体原因

- 文件: `apps/mini-program/src/pages/chat/index.vue` L591-597/L613-621
- 对照: 后端 `sendMessage` 的 `detectSensitiveContent` 拦截时抛含具体 warning 的 BusinessException；同批 my-orders/publish/rider-apply 均用 `e.message` 透出，唯独聊天两处 catch 只显示 `t('发送失败')`。用户不知道为何发不出去（引流话术拦截是高频场景）。建议改用 `ApiError.message` 透出。

### V3-R2-11 [P3] errand-detail 骑手认证引导依赖错误文案关键字 `msg.includes('骑手')` 匹配

- 文件: `apps/mini-program/src/package_errand/pages/errand-detail/index.vue` handleAccept
- 说明: 后端文案一旦调整（如"认证"措辞变化）该引导静默退化为普通 toast。属脆弱契约，建议后端为"未认证骑手"定义专用 ErrorCode，前端按 code 分支。当前实现本身可用，仅提示脆弱性。

---

### 专项核查结论（验证通过项，含证据）

1. **parseOrderImgs**（shared.ts L10-35）: 单URL/JSON数组/双重编码字符串标量/空值/非字符串/非法JSON兜底/数组内非字符串过滤 全部覆盖；17 个单测含脏数据兜底。唯一弱点: 以 `[`/`"` 开头但非法 JSON 的脏串兜底为 `[raw]` 整串作 src（裂图一次，可接受）。**全量 grep `orderImg` 渲染点**: detail(gallery/分享图/相似推荐)、index(itemImg)、my-orders(my-center)(thumbOf)、seller(itemImg)、chat(itemInfo/itemCache) **全部经 parseOrderImgs/firstOrderImg，无遗漏**；publish 端存储格式不变（单图URL/多图JSON串）。remind-route 之外的裂图残留: 无。
2. **聊天议价链路**: 5s 轮询 `useDidHide`+`onUnmounted`+composable 内部 `onUnmounted(disconnect)` 三重清理 ✓（WS 卸载泄漏由 composable 兜底）；乐观发送 temp_ 前缀 + 失败移除并恢复输入 ✓；轮询合并时保留未落库 temp 消息、去重 by id ✓；`secondhand-chat/list` 请求 skipCache ✓；sessionStorage/事件总线在 chat/message/notification 无残留 ✓。断点见 V3-R2-1/10。
3. **卖家操作台**: 所有"乐观更新"实为**成功后本地变更**（await 成功才赋值/移除），失败仅 toast，无 UI-后端漂移 ✓；approve/reject 前置仅 escrowState=3（sellerItemActions）与后端 CAS（3→2 / 3→0，SecondhandServiceImpl L914/L970）一致 ✓；arbitrate 3→4 与后端一致，仲裁中(4)买卖双方 `buyerOrderActions/sellerItemActions` 均返回 [] **只读无任何按钮** ✓；ship flag 见 V3-R2-6。
4. **骑手申请**: 见 V3-R2-9（字段/幂等/上传均通过）。
5. **组局状态机**: joined 接口失败降级为"未加入"（fail-safe 方向正确：不会把未加入者误判已加入；已加入者误判时点击加入被后端拒绝兜底）✓；后端 `/{id}/joined`、`/{id}/leave` 端点存在 ✓；退出按钮仅在 `joined && isActive` 分支渲染 ✓；满员判断 `num>0 && numJoin>=num` 与后端 joinParty 容量校验（L116-118）一致，num=0 语义为不限 ✓。
6. **通知跳转**: 新写入侧 8 类 type 与 relateId 语义全部核实一致（见 V3-R2-5 验证段）；未覆盖类型 default→null→仅标已读不跳转，message/notification 两页均 `if (target)` 判断 ✓；旧存量两个维度（旧枚举同号异义 / 评论赞旧 bizId）分别见 V3-R2-5 与"已核实可接受"。
7. **评分统一**: object-detail 与 review-add picker 同为 `scoreOptions=1..10` 同口径 ✓；后端校验 0-10 ✓；reviews 列表 `averageScore != null` 守卫后 toFixed(1)，**无 null 调用风险** ✓；review-detail 标注 "/10" ✓。历史数据问题见 V3-R2-2/3。
8. **config/index.ts**: rider-apply 与 seller 两个页面在 config/index.ts subPackages 与 app.config.ts 中**逐字一致**（含顺序）✓；`rider-apply/index.config.ts`（custom nav，标题由 CustomNavBar 传"成为骑手"）与 `seller.config.ts`（navigationBarTitleText: 卖家在售）均存在 ✓；无新增依赖，增量集中在 trade 分包（约 +2200 行源码）与主包 chat(+310 行)，无体积异常。
9. **死代码**: src 源码 0 残留 import/字符串引用（含 token-map/useAnimation/useFormValidation/PullRefresh/FormValidator/Transition 及全部被删 api 方法名）；仅 spec 死 mock，见 V3-R2-7。
10. **越权/合规**: detail 页 sellerProfile（回退 userApi.getProfile）/getSellerCredit/similar 三级静默降级均为**设计声明过的降级**（契约注释明确"未就绪时"），但无任何埋点，后端 500 会永久被掩盖为"功能未就绪"（建议补 console.warn/上报，暂不计问题）；我想要/收藏/举报/确认收货等写接口无显式登录前置，依赖 core.ts 401 分支（写请求不重试、直接 reLaunch 登录页）功能闭环 ✓；价格展示统一走 formatPrice（非法输入 0.00）✓；`--price/--danger-bg` 等新引用 token 均已在 app.scss 亮暗两套定义 ✓。

---

统计: 共 11 项 — P1 × 1（V3-R2-1 议价端到端断点）、P2 × 4（V3-R2-2 评分历史误读、V3-R2-3 重复评分死路、V3-R2-4 订单tab过滤分页冲突、V3-R2-5 通知旧编码条件性误跳）、P3 × 6（V3-R2-6 ~ V3-R2-11）；另含 10 组验证通过项及 2 条不计数的合规备注。`vue-tsc` 零错误、vitest 97 文件 959 用例全部通过。
