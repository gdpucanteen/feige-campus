# V2-D5 小程序修复diff交叉复审报告

- 审查对象: `git diff a770ade..HEAD -- apps/mini-program`（r11-r17 修复提交中小程序侧全部改动，约 120 文件 / +4064 -1341 行）
- 审查方式: 只读。每条结论均对照后端 Controller/实体源码与前端调用方交叉验证后才收录，宁缺毋滥。
- 审查日期: 2026-09-09

---

### V2-1 [P1] recharge 页改走 AI_TOKEN（虚拟支付通道）后仍调用 `Taro.requestPayment`，缺虚拟支付分支，真实设备上充值必然失败 — 本次修复自身引入的回归

- 文件: `apps/mini-program/src/package_misc/pages/recharge/index.vue` L167-185
- 对照:
  - 后端 `PaymentController.createPayment`（L64-70）: `isVirtual("ai_token") === true` → 走 `createVirtualPayment`，返回 `VirtualPaymentResult`（含 `channel="virtual"`）。
  - `VirtualPaymentComplianceService.VIRTUAL_BIZ_TYPES = Set.of("vip", "ai_token", "admire")`。
  - `VirtualPaymentResult`（PaymentService.java L168-170）组件为 `nonceStr/paySign/timeStamp/signType/pkg/payNumber/channel/virtualAmount/bizType` — 即**同时具备** `timeStamp/nonceStr/paySign/pkg`。
- 问题:
  - recharge 页只做 `if (!(payResult?.timeStamp && ...))` 守卫后直接 `Taro.requestPayment(...)`。虚拟通道返回的参数同样能通过该守卫，但虚拟支付的 prepay_id 来自 `/v3/ee/pay` 通道、paySign 是对 `appId\nts\nnonceStr\nprepayId` 的 HMAC-SHA256，**只能用 `wx.requestVirtualPayment` 发起**（同批修复的 admire 页 L119-135 已用 `isVirtualPayResult` 分支正确处理，recharge 页遗漏）。
  - 本次 diff 将 bizType 由 RECHARGE（普通通道，requestPayment 当时正确）改为 AI_TOKEN（虚拟通道），却未同步改发起方式 → 真机 `requestPayment` 签名/包校验失败，充值 100% 报错；旧代码至少普通通道可用，属修复引入的回归。
  - 附带: H5 端 `getWechatAppId()` 返回 ''，后端 `@NotBlank appId` 直接 400 — H5 支付此前同样不可用（appId 恒 ''），非本次回归，仅提示。
- 建议: recharge 页复用 admire 页的 `isVirtualPayResult(payResult)` 分支，虚拟结果走 `(Taro as any).requestVirtualPayment({ mode: 'short_series', currency: 'CNY', ... })`。
- **修复记录 (2026-09-09)**: ✅ 已修复。recharge/index.vue 引入 `isVirtualPayResult`，`channel==="virtual"` 时走 `requestVirtualPayment`（mode='short_series', currency='CNY'，与 admire 页一致），否则保留参数守卫 + `requestPayment` 防御分支。附带核实: sign-up 页 bizType=SIGNUP，经后端 `PaymentServiceImpl` L388 `bizType.toLowerCase()` 归一化后为 `signup`，不在 `VIRTUAL_BIZ_TYPES`（vip/ai_token/admire）内，走普通通道，无 V2-1 同病；仍为 sign-up 增加了同款 `isVirtualPayResult` 防御分支（后端未来将 SIGNUP 归入虚拟通道时自动兼容）。

### V2-2 [P2] core.ts 401 排队等待的 15s 兜底与其注释前提不符：刷新请求并未传 `timeout`，慢刷新（15s~60s）会把排队者误判为"登录已过期"

- 文件: `apps/mini-program/src/services/api/core.ts` L134-135、L234-239、L264-267
- 验证:
  - 注释称"略大于刷新请求本身的 timeout，双保险防永久挂起"；但刷新请求 `Taro.request({ url: ${BASE_URL}/v1/auth/refresh, ... })` **没有传 `timeout`**（DEFAULT_TIMEOUT=10000 只作用于业务请求），微信 `wx.request` 默认超时 60s，且 `config/index.ts`/`app.config.ts` 均未配置 `networkTimeout`。
  - 三段式结构本身（落盘→finally 放行→发起者重试、`statusCode>=400` 先判、无死循环）复查无误；等待者超时路径也不会重复 logout。
- 问题: 刷新请求若在 15s~60s 之间返回（弱网常见），`Promise.race` 中 `sleep(15s)` 先胜出，排队者拿到 `null` 抛 `ApiError(401,'登录已过期，请重新登录')`，而刷新随后可能成功 — 用户看到假登录过期错误，且该错误不触发 logout（与其它 401 分支行为不一致，进一步暗示这是误判路径）。
- 建议: `REFRESH_WAIT_TIMEOUT` 改为刷新请求显式 `timeout`（如 12s）+ 1~3s 余量；或至少修正注释。
- **修复记录 (2026-09-09)**: ✅ 已修复（采用建议前者）。core.ts 新增 `REFRESH_REQUEST_TIMEOUT = 12000` 并在刷新请求上显式传 `timeout`；`REFRESH_WAIT_TIMEOUT = REFRESH_REQUEST_TIMEOUT + 3000`，排队者兜底语义成立（刷新最迟 12s 落盘结果放行队列，兜底 15s 永不早于刷新超时误判）。

### V2-3 [P2] sign-up"先支付后报名"缺失败补偿：支付成功后 signUp 失败 = 已扣款无报名，重试会创建新订单造成重复扣款；且服务端并不校验已支付订单（修复说明中的"防伪造报名"仅前端生效）

- 文件: `apps/mini-program/src/package_misc/pages/sign-up/index.vue` L134-190（payDeposit/waitPaid/handleSubmit）
- 对照:
  - `SignUpServiceImpl.signUp`（L68-108）只校验活动状态/截止/重复/名额，**不校验任何 SIGNUP 支付订单**；`PaymentServiceImpl.fulfillBusinessOrder` 的 `case "SIGNUP"` 仅打一行日志。
  - `paymentApi.create` 每次生成新 orderNum（`IdUtils.generateOrderedId`），无按 bizType+bizId+userId 的在途订单幂等。
- 问题:
  1. `waitPaid` 为 true 后调 `activityApi.signUp`，若此时网络失败/名额恰好满/重复报名，用户已被扣款但无报名记录，页面只 toast"报名失败"，无重试/退款引导；用户再点提交会再次 `paymentApi.create` → **第二次扣款**。
  2. `waitPaid` 15s 超时（回调慢）时 toast"支付未完成"并 return — 用户重试同样产生新订单。同场景 recharge 页措辞是"支付处理中"（更安全），sign-up 页措辞会直接诱导重试。
  3. 修复注释宣称"不再允许无支付环节伪造报名成功"——绕过前端直接调 `POST /v1/activity/{id}/signUp` 仍可成功，服务端无强制（跨端项，建议后端 signUp 校验存在 PAID 的 SIGNUP 订单，或改由回调履约报名）。
- 建议: 支付成功后对 signUp 失败做本地重试 + 明确提示"费用已支付，请联系客服/勿重复支付"；长线由后端在回调或 signUp 内做幂等履约。
- **修复记录 (2026-09-09)**: ✅ 已修复（前端补偿）。sign-up/index.vue 将 payDeposit 重构为 `ensurePaid`: ① 微信侧支付成功后立即把支付单号按 `userId+activityId` 维度落盘本地（`feige_signup_paid_{uid}_{activityId}`）；② 重试时若存在本地凭证则轮询复用（覆盖"支付成功但 signUp 失败"与"回调晚到轮询超时"），凭证订单 PAID 即跳过支付直接报名，绝不发起新订单；仅订单 REFUNDING/REFUNDED 时清凭证允许重新支付；③ waitPaid 超时文案由"支付未完成"改为"支付处理中（已支付费用不会重复扣除）"，不再诱导重复支付；④ signUp 失败且已扣款时明确提示"报名费已支付，请勿重复支付，稍后重试将自动跳过支付"；⑤ 取消报名成功后清理凭证，防止复用旧凭证跳过新一轮报名费。后端 signUp 幂等校验（跨端项）另行跟进。

### V2-4 [P2] 新增 plate-detail 页下拉刷新未重置页码 — 与同批 topic-detail 修复的 BUG-39 完全同型，漏改

- 文件: `apps/mini-program/src/package_misc/pages/plate-detail/index.vue`（usePullDownRefresh 与 loadPosts）
- 对照: `plate-detail/index.config.ts` 已 `enablePullDownRefresh: true`；同 diff 中 topic-detail 的 `usePullDownRefresh` 明确做了 `page.value = 1`（注释即 BUG-39 修复），plate-detail 漏掉。
- 问题: 翻到第 N 页后下拉刷新，`loadPosts` 以 `page=N` 请求且走 `page.value === 1 ? list : [...posts, ...list]` 追加分支 → 列表尾部**重复追加第 N 页数据**，且永远回不到第 1 页刷新内容。
- 建议: 下拉回调里 `page.value = 1`（并视需要 `hasMore.value = true`）后再 `Promise.all([...])`。
- **修复记录 (2026-09-09)**: ✅ 已修复。plate-detail/index.vue 的 `usePullDownRefresh` 在 `Promise.all` 前重置 `page.value = 1` 并复位 `hasMore.value = true`（与 topic-detail BUG-39 修法对齐）。

### V2-5 [P2] AI 聊天流式：扣积分失败/后端错误信息被整体丢弃，余额不足只见"请求失败(4xx)"泛化文案

- 文件: `apps/mini-program/src/package_ai/pages/ai-chat/index.vue`（catch/finally 错误分支）；对照 `AIController.aiChatStream` L191-224
- 验证:
  - 后端 `aiTokenService.consumeToken(userId, 2)` 在 SseEmitter 创建**之前**执行，余额不足直接抛 BusinessException（JSON 错误体，非 SSE）。
  - 前端 `onChunkReceived` 只解析 `data:`/`event:` 行，JSON 错误体不含 `data:` 前缀 → `got` 保持空串；catch 分支只取 `statusCode`，`detail = '请求失败(400)'`。
  - SSE 事件格式（默认 `message` 事件 + `SseEmitter.event().data(delta)` 纯文本分片、ai-label 事件）与前端解析逐项核对一致；跨 chunk 边界/UTF-8 截断的手动解码器逻辑核对无误；abort 清理（onUnmounted + errMsg 含 abort 转"已中断"）正确。
- 问题: 积分不足（以及"消息超过2000字符"等校验失败）时用户看到的是"AI 服务暂时不可用: 请求失败(4xx)"或"AI 未返回内容"，无法得知真实原因是积分不足。后端已在失败时退费（refundChatFee），但前端提示不能引导充值。
- 建议: `statusCode>=400` 时尝试把已接收的非 SSE 文本（buffer/原始 chunk 里的 JSON）解析出 `message` 字段透出；或跳转前用 `aiApi.getToken()` 预检余额。
- **修复记录 (2026-09-09)**: ✅ 已修复（与 V2-8 一并处理，见下条修复记录）。ai-chat/index.vue 新增 `rawText` 原始响应文本累积与 `safeParseErrorBody`（解析后端 `{code, message}` JSON 错误体）: statusCode>=400 时透出真实 `message`（401 仍提示重新登录）；命中后端 `AI_TOKEN_INSUFFICIENT(70001)` 或文本含"积分不足"时提示"AI 资源点不足，请在'我的-增值服务'中充值后再试"，不再泛化为"服务不可用"。

### V2-6 [P3] PAY_STATE 常量导出后无任何页面使用，调用方仍散落魔法数字（数值本身已核对正确）

- 文件: `apps/mini-program/src/services/api/payment.ts` L55-66（定义）；`package_misc/pages/recharge/index.vue` L150-151、`package_misc/pages/sign-up/index.vue` L136-137（裸写 `payState === 1/3/4`）；`package_trade/pages/secondhand/payment.vue` L70（本地 `const PAY_STATE_PAID = 1`）
- 验证: 后端 `PayState`（feige-common/enums）确为 0/1/3/4/5、无 code=2，页面裸数字语义正确。
- 问题: 纯一致性/可维护性 — 常量定义与使用脱节，后续枚举变更（如新增 code=2）时仍需全库搜索魔法数字。
- 建议: 三处调用点改为 `PAY_STATE.PAID / PAY_STATE.REFUNDING / PAY_STATE.REFUNDED`，删除 payment.vue 本地常量。
- **修复记录 (2026-09-09)**: ✅ 已修复。recharge/index.vue 与 sign-up/index.vue 的 waitPaid 裸数字改为 `PAY_STATE.PAID/REFUNDING/REFUNDED`；secondhand/payment.vue 删除本地 `PAY_STATE_PAID` 常量改用统一常量；`PAY_STATE` 补入 services/api/index.ts barrel 导出。全库已无 `payState ===` 裸数字。

### V2-7 [P3] `secondhandChatApi.list` 仍向后端传 `chaterId`，与本次 chat.ts 收尾A修复同型问题未修（当前无调用方，属潜伏缺陷）

- 文件: `apps/mini-program/src/services/api/secondhand.ts` L220-221；对照 `SecondhandChatController.getChatList` L47-52（`@RequestParam(required=false) String chatterId`）
- 验证: 前端传 `chaterId` 时后端因参数名不符读不到值（required=false 不报 400），过滤条件被静默忽略 → 若启用将返回未按对方过滤的会话列表。当前全库 grep 无 `secondhandChatApi.list` 调用方（仅 index.ts re-export），故无实际影响。
- 建议: 改名参数为 `chatterId` 或直接删除该未使用方法。

### V2-8 [P3] ai-chat SSE 依赖 `task.onChunkReceived`（仅微信小程序支持），H5 端构建下所有 AI 聊天报错 — 相对旧实现的 H5 回归

- 文件: `apps/mini-program/src/package_ai/pages/ai-chat/index.vue`（Taro.request enableChunked + onChunkReceived）
- 验证: Taro H5 的 request 实现无 `onChunkReceived` 方法，同步调用即 TypeError，被外层 catch 捕获 → 每次发送都回复"AI 服务暂时不可用: ... is not a function"。旧实现（aiApi.search）在 H5 可用。小程序端无影响（`enableChunked`/`onChunkReceived` 为 mp-weixin 能力）。
- 建议: `process.env.TARO_ENV === 'h5'` 时降级为普通 `aiApi.chat`/search 一次性回复，或读 ReadableStream。
- **修复记录 (2026-09-09)**: ✅ 已修复（采用 ReadableStream 方案，保留流式体验）。ai-chat/index.vue 以 `process.env.TARO_ENV === 'h5'` 分流: H5 端改用 `fetch` + `ReadableStream.getReader()` 读取 SSE（`AbortController` 支持中断，与 onUnmounted 清理打通，`AbortError` 归一为"已中断"），SSE 行解析/UTF-8 跨 chunk 解码逻辑抽为微信/H5 两平台共用；微信端保持 `enableChunked` + `onChunkReceived` 不变。同批完成 V2-5 的错误体透出与积分不足文案。

### V2-9 [P3] content-detail 作者身份退化为恒"匿名用户"：同一契约（Content 实体无 nickName/headimgUrl）cross-detail 补了作者资料查询，content-detail 没补

- 文件: `apps/mini-program/src/pages/content-detail/index.vue` L15-25、loadData；对照 `package_cross/pages/detail/index.vue` loadAuthorInfo（`userApi.getProfile(userId)` + `userApi.checkFollow`）
- 验证: `ContentController @GetMapping("/{contentId}")` 返回 Content 实体，实体确无 nickName/headimgUrl（cross 页修复注释与实体源码一致）。content-detail 仅做了"兜底占位"（匿名用户+首字占位头像），未按 `content.userId` 二次查询作者资料，帖子作者永远显示匿名；cross-detail 同批已示范正确做法。点赞/收藏态用 `checkLike/checkCollect` 服务端查询，无误。
- 建议: 复用 cross-detail 的 loadAuthorInfo 模式，恢复作者昵称/头像展示。
- **修复记录 (2026-09-09)**: ✅ 已修复。content-detail/index.vue 参照 cross-detail 引入作者资料富化: ① 详情加载后按 `content.userId` 二次查询 `userApi.getProfile` 回填作者栏（带 `content.value.userId !== userId` 竞态守卫，快速切换帖子丢弃过期回填）；② 评论列表/子评论按 `userId` 批量富化，profileCache 按 userId 去重、并发限制 4（一页最多 20 条评论防瞬时打满请求队列），经响应式代理回写触发视图更新；③ 全链路失败静默，保持原"匿名用户/占位头像"兜底，不阻塞主渲染。字段兼容规范名 `nickName/avatarUrl` 与旧名 `nickname/headimgUrl`（对齐 PKG-TYPES-01）。

### V2-10 [P3] 抽奖奖品字段名读错：后端 `LotteryPrize.prizeImage`，前端读 `prizeImg`，图标恒回退 🎁

- 文件: `apps/mini-program/src/package_misc/pages/lottery/index.vue`（loadLottery 中 `item?.prizeImg`）；对照 `server/.../social/entity/LotteryPrize.java` L42 `private String prizeImage`
- 验证: `/v1/lottery/prizes` 返回 LotteryPrize 列表（prizeName 命中正确，名称展示正常）；仅 `prizeImg` 恒 undefined → `icon` 恒为 '🎁'（奖品图永远不会展示）。 Cosmetic，但与"字段对齐"修复目标相悖。
- 建议: 改读 `prizeImage`。
- **修复记录 (2026-09-09)**: ✅ 已修复。lottery/index.vue 改读 `prizeImage` 存入 `PrizeItem.image`，模板改为有图渲染 `<image>`、无图才回退 🎁 占位（原实现即便字段读对，空串 icon 经 `prize.icon || '🎁'` 仍恒显示 🎁，奖品图依旧无法展示，故一并修正渲染逻辑），补 `__prize-img` 样式。

### V2-11 [P3] 评论区点赞：后端评论列表不返回当前用户已赞态，前端 `liked` 恒 false 起步 — 对已赞过的评论首次点击会"重复+1"造成计数漂移

- 文件: `apps/mini-program/src/package_cross/pages/comments/index.vue`（toggleCommentLike、`liked?: boolean` 注释已自认）；对照 `CommentServiceImpl.likeComment`（Lua SADD/SREM 幂等）与 Comment 实体（无 liked 瞬态字段）
- 验证: 已赞评论再次发 `isLike=true` 时后端 SADD no-op（计数不变），本地却 `upNum+1` → 与服务端不一致直到刷新。相比旧代码（恒 `isLike:true` 且 UI 永久漂移）已是改善，但初始态缺失使"取消赞"在刷新后第一次点击仍是加赞。
- 建议: 后端评论列表补 `liked` 瞬态字段（同 Content.liked 模式），或前端首次点击前先探测。

---

## 已复核无误的修复（抽样要点，均对照后端验证通过）

- **core.ts 三段式 401 刷新**: finally 必然放行队列、isRefreshing 复位时序无窗口、发起者/排队者重试均有 `statusCode>=400` 先判、无死循环；`/payment/`、`clock-in/check-today`、`lottery/checkParticipated`、`score/balance`、`ai/token`、`block/check`、`secondhand/{id}/favorite|reviewed` 等 isUserScopedEndpoint 新增项逐一对照前端真实 URL 全部命中；payment 轮询另有 `skipCache:true` 双保险（缓存与去重同时绕过）。
- **rsa.ts**: `/v1/auth/public-key` 在 SecurityConfig permitAll（登录前可取）、返回 Base64(SPKI)；后端 `RsaUtils.decrypt` OAEP-SHA256 优先 + PKCS1 回退，jsencrypt(PKCS1 v1.5) 密文可解；MP 真实加密路径被 edu-system 使用；login/index.vue 本地 rsaEncrypt 仅 H5 UI 可达（小程序只露微信一键登录），无明文残留路径。
- **chat.ts chatterId shim**: 与 `ChatController` @RequestParam 逐一核对（messages/read/delete 均为 chatterId），归一化覆盖旧调用方。
- **errand**: 状态机 0/1/2/5/7/10 与 `ErrandOrderState` 及 canCancel(0/1/2/7)/canAppeal(2/5) 完全对齐；acceptErrand 要求 PAID 且禁止发布者接单 ↔ 前端按钮 `state===1 && !isPublisher`；confirmFinish 仅发布者、ACCEPTED→FINISHED ↔ 前端 `state===2 && isPublisher`；`id/applicantId/publisherId` 字段、`role` int 参数（0/1）核对无误；errand-list 补 `usePullDownRefresh + stopPullDownRefresh` 正确。
- **party**: `title/detail/address/numJoin/num/time` 与 Party 实体一致；ISO `T` 时间格式与 Jackson 默认 LocalDateTime 解析匹配（无 @JsonFormat 冲突）；manage 页"删除→关闭"文案与 `updateStatus(id,0)` 语义相符。
- **my-center**: `RiderBalanceRecord.changeType` 语义 1=接单收入/2=提现/4=管理员调整/6=提现失败退回 与 `WalletServiceImpl` 写入点逐一对应；`/v1/wallet/income-total` 端点存在；骑手排行脱敏合理。
- **my-orders**: tab 代际守卫（`requestTab !== activeTab.value` 丢弃过期响应）+ 页码在 loadData 内推进，正确；退款/评价/确认收货端点与 `SecondHandController` 契约一致；自定义输入弹窗替代 showModal editable 可行。
- **clock-in**: `/v1/clock-in/pay` 返回 `{needPay,payInfo,dayIndex,orderNum}`、`PaymentResult.pkg` 命名核对无误，payInfo 解包正确；免费打卡走独立分支不受影响；`check-today` 已入用户态端点清单不被缓存。
- **notification**: 通知 type 1-8 与 `NotificationConsumer.persistAndPush` 注入值一一对应；`remindApi.pageByType` ↔ `GET /v1/remind/type` 存在；请求序号守卫实现正确。
- **verify**: `GET /v1/user/verification` → `UserSchool(state/rejectReason)` 字段核对无误。
- **rating/plate**: RatingCategory(id/categoryName/categoryIcon/sortOrder)、RatingObject(id/objectName/objectImage/averageScore/ratingCount) 与实体一致；后端 r02 已回填 `Plate.joined` 瞬态字段，前端 `res.joined === true` 生效（仅注释滞后，非缺陷）。
- **cross/detail+comments**: `mediaUrls(JSON字符串)/liked/upNum`、`CommentPublishDTO(contentId/commentText/replyCommentId/isReply/isMain)`、`GET /v1/comment/child/{id}`、`POST /{commentId}/like?isLike=` 全部对齐。
- **VotePanel/PostCard**: `Vote` 实体与 `/v1/auxiliary/vote/*` 端点一致，乐观更新带回滚与恢复；PostCard `liked/collected` 字段修正、OSS 域名精确匹配 + `&` 追加防覆盖签名参数正确；collect 计数字段后端确无，移除展示合理。
- **composables**: useChatWebSocket 连接代际（gen/close 幽灵连接/onClose 过滤）、useNetworkStatus disposed 标志、usePagination 共享 requestId、useRequest requestSeq + doLoad 抽取 — 四处竞态守卫逻辑逐一推演无漏洞。
- **useShareCenter**: 离屏画布 `createOffscreenCanvas({type:'2d'})` + `canvasToTempFilePath({canvas})` 用法正确，低版本/H5 有回退，任一环节失败回退原图。
- **admire**: 移除支付前 `admireApi.like` 与后端 ADMIRE 回调结算（relatedId=作者钱包）匹配；onUnmounted 提到 setup 顶层后 backTimer 清理真正生效。

---

统计: 共 11 项 — P1 1 项 / P2 4 项 / P3 6 项
