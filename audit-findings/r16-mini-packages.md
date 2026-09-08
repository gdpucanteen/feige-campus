# R16 小程序分包审查报告 (package_ai / package_misc / package_cross / package_rating / package_schedule)

审查范围：`apps/mini-program/src` 下 5 个分包全部 .vue/.ts 文件（50 个，含 3-4 行的 index.config.ts 页面配置）。所有结论均对照 `services/api/*` 定义与 `server/feige-web` 后端 Controller/DTO/Entity 源码逐条核实，已剔除猜测项。

---

### BUG-1 [P0] RECHARGE 充值：付款后资源点永不入账，回调按"钱包余额"履约，客户端补账接口为 ADMIN 专属
- 文件/行号：`apps/mini-program/src/package_misc/pages/recharge/index.vue:135-172`（核心 148-159）
- 现有代码：
  ```ts
  const payResult = await paymentApi.create({ appId:'', bizType:'RECHARGE', amount: item.payNum, ... })
  // ...Taro.requestPayment 成功后：
  await aiApi.rechargeToken(item.coinNum, payResult.payNumber)
  ```
- 问题：三重错配。(1) 后端 `PaymentServiceImpl.fulfillBusinessOrder` 对 `case "RECHARGE"` 的履约是 `walletService.addBalanceInternal(...)` —— 按支付金额（元）给**钱包余额**入账，与页面承诺的"资源点"(coinNum) 完全无关，用户付 1 元得 1 元余额而非 100 点。(2) 支付成功后前端调 `aiApi.rechargeToken`，但后端 `AIController.rechargeToken`（AIController.java:88-104）明确 `ROLE_ADMIN` 校验，非管理员抛 FORBIDDEN"AI积分充值请通过支付流程完成"→ 该调用对普通用户 100% 失败，资源点无任何入账路径。(3) 页面余额展示用 `scoreApi.balance()`（`/v1/score/balance`，积分），既不是资源点也不是钱包余额，充值后页面数字永远不变。
- 触发条件：任意用户点击"立即购买"并完成微信支付。
- 后果：真实扣款，承诺商品不入账（或入错账），支付后必弹错误提示。资金履约错配。
- 修复：资源点充值应走后端在支付回调中完成资源点入账（AI token），前端删除 `aiApi.rechargeToken` 调用；或为 RECHARGE 增加服务端按 coinNum 入账资源点的回调分支。余额展示改用 `aiApi.getToken()`（`{ balance }` 即资源点余额）。

### BUG-2 [P0] 活动报名：付费活动（deposit>0）全程无支付环节即可报名成功
- 文件/行号：`apps/mini-program/src/package_misc/pages/sign-up/index.vue:71-78, 123-146`
- 现有代码：按钮文案 `activity.deposit ? t('支付并报名') : t('立即报名')`，但 `handleSubmit` 只调 `activityApi.signUp(...)`。
- 问题：后端 `ActivityController.signUp`（:177-187）→ `SignUpServiceImpl.signUp`（:68-106）只校验状态/截止/名额，**从不校验或创建 deposit 支付订单**（后端另有 `inferOrderType` 支持 `signup_` 订单，但该流程未被使用）。前端对付费活动也没有创建支付的代码。
- 触发条件：报名任何 `deposit>0` 的活动。
- 后果：主办方的收费活动可被完全免费报名，占名额且计数自增，资金收入全部流失。
- 修复：`handleSubmit` 在 `activity.deposit > 0` 时先 `paymentApi.create({ bizType:'SIGNUP'|相应类型, bizId: activityId, amount: deposit })` 完成支付，支付成功后再调 signUp；同时后端 signUp 应校验该用户存在已支付报名订单。

### BUG-3 [P1] AI 聊天页误用 `/v1/ai/search`（帖子搜索）当聊天接口，回复永远是兜底文案且每次白扣 1 积分
- 文件/行号：`apps/mini-program/src/package_ai/pages/ai-chat/index.vue:43-45`
- 现有代码：
  ```ts
  const res = await aiApi.search({ text, schoolId: auth.schoolId }) as string | { answer?: string; content?: string; message?: string }
  const reply = typeof res === 'string' ? res : (res?.answer || res?.content || res?.message || t('收到，请稍等...'))
  ```
- 问题：后端 `AIController.aiSearch`（:107-176）是**帖子语义搜索**，返回 `{contents, total, searchWay, searchMode, aiGenerated, aiLabel}`；`answer/content/message` 均不存在 → 每条消息机器人固定回复"收到，请稍等..."。且该端点每次 `consumeToken(userId, 1)` 扣 1 积分。真正的聊天接口 `/v1/ai/chat/stream`（SSE，扣 2 积分，`aiApi.chatStreamUrl` 已在 services/api/ai.ts:11 定义）从未被使用。附带：页面渲染无打字机/流式能力，SSE 断连重连自然无从谈起。
- 后果：聊天功能完全不可用，用户每问一句被扣 1 积分。
- 修复：改用 `aiApi.chatStreamUrl(text)` 建立 SSE（`Taro.request` enableChunked 或 wx.connectStack 方案），按事件分块拼接渲染，处理 `ai-label` 事件与 error/complete 回调；fallback 才考虑非流式接口。

### BUG-4 [P1] 手动添加课程发送 `teacher` 字段，后端 DTO 为 `teacherName`，教师名静默丢失
- 文件/行号：`apps/mini-program/src/package_schedule/pages/add/index.vue:163-174`
- 现有代码：`courseAdd({ courseName, teacher: form.teacherName, location: form.classroom, ... })`
- 问题：后端 `CourseTableCreateDTO` 字段为 `teacherName`/`location`（无 `teacher`）；Jackson 默认忽略未知属性 → `teacher` 被丢弃，教师名永远不入库。课表页 `course.teacherName` 恒为空。`location` 字段名恰巧一致不受影响。
- 修复：改为 `teacherName: form.teacherName`。

### BUG-5 [P1] 教务系统导入发送明文密码，后端要求 RSA 密文并解密 → 登录导入 100% 失败
- 文件/行号：`apps/mini-program/src/package_schedule/pages/edu-system/index.vue:109-114`
- 现有代码：`eduSystemApi.loginImport({ username, password: loginForm.password, ... })`
- 问题：后端 `EduSystemController.loginImport`（:46-78）注释"P2-1修复: 前端 RSA 加密密码后传输"，并 `rsaUtils.decrypt(req.getPassword())`，解密失败返回"密码解密失败，请刷新页面重试"。明文密码 RSA 解密必失败 → 导入功能完全不可用；同时明文凭据上线传输也违背了该接口的安全设计（对比 `pages/login/index.vue:201` 已有 `rsaEncrypt` 实现）。
- 修复：提交前用与登录页相同的 RSA 公钥加密 `loginForm.password` 再发送。

### BUG-6 [P1] 时间表设置保存：ADMIN 专属接口 + Content-Type 错误 + 编辑的各节课时间根本没保存
- 文件/行号：`apps/mini-program/src/package_schedule/pages/settings/index.vue:200-221`
- 现有代码：
  ```ts
  await Taro.request({ url: `.../v1/common/admin/config/time_schedule`, method:'PUT',
    header: { Authorization: ..., 'Content-Type': 'application/x-www-form-urlencoded' },
    data: { configValue: JSON.stringify(form), description: ... } })
  ```
- 问题：(1) 后端 `CommonApiController.adminSaveConfig`（:211-221）为 `@PreAuthorize("hasRole('ADMIN')")`，普通用户保存必 403；(2) 后端 `@RequestBody ConfigSaveRequest` 要求 JSON body，前端却声明 form-urlencoded；(3) 最关键：用户在页面上编辑的 `periodsMap`（每节课起止时间，页面核心数据）完全不在保存内容里，只保存了 `{name, lessonDuration, breakDuration}`；(4) 页面也无加载逻辑，进入永远显示默认值。
- 修复：改用用户级存储（如用户配置接口或本地存储）持久化完整 `{...form, periods: periodsMap}`；若确需管理员配置，则 JSON body + 管理员身份，并在 onMounted 回读。

### BUG-7 [P1] 课程评价列表：字段全部对不上旧接口名（name/teacher/commentNum vs objectName/ratingCount），且"加载更多"重复追加同一全量列表
- 文件/行号：`apps/mini-program/src/package_schedule/pages/reviews/index.vue:82-93, 106`（模板 25-28 行）
- 现有代码：`course.name` / `course.teacher` / `course.commentNum`；`loadData` 请求从不带 `page/pageSize`；`loadMore` 里 `page.value++` 后仍不带页码。
- 问题：后端 `RatingController.getObjectList` 返回 `RatingObject` 实体列表（`objectName`、`ratingCount`、`averageScore`，**没有** `name/teacher/commentNum` 字段，实体根本无 teacher 列）→ 卡片课程名/老师全空白、"N条评价"永远不显示。分页上：不带 `page/pageSize` 时后端走"全量列表"分支，每次 scrolltolower 追加整个列表一遍；`hasMore = items.length >= 20` 使其可无限重复追加。另外 `searchType: 'teacher'` 参数后端不存在（`getObjectList` 仅 `like(objectName, keyword)`），按老师搜索无效。
- 修复：改用 `objectName/ratingCount/averageScore`；传 `page/pageSize`（后端 `getObjectListPage` 已支持）；教师搜索改用 `/v1/rating/search`（`searchByCourseOrTeacher`，含 description 匹配）或后端扩展 teacher 列。

### BUG-8 [P1] 评价详情页：评论体字段全不匹配（commentText/commentArr/upNum/downNum/isLike vs comment/likeCount），"点踩"实际调用点赞接口
- 文件/行号：`apps/mini-program/src/package_schedule/pages/review-detail/index.vue:18-38, 103-127`
- 问题：后端 `/v1/rating/score/list` 返回 `UserRating` 实体：`comment`、`likeCount`、`createTime`——无 `commentText/commentArr/upNum/downNum/isLike/nickName/replaceName`。→ 所有评价正文不渲染、点赞数恒 0、用户名全显示"匿名用户"。`toggleLike(comment, 0)`（点踩）调用的仍是 `ratingApi.scoreLike`（`/score/{id}/like`），services 层根本没有 dislike 方法，而后端存在 `/score/{ratingId}/dislike`（RatingController:148-154）→ 用户每点一次踩，服务端 `likeCount` +1，本地却给 `downNum` +1，数据与 UI 双向错误。
- 修复：字段改对齐（`comment`/`likeCount`）；services/api/rating.ts 增加 `scoreDislike` 并在 type===0 时调用；昵称需后端返回用户信息或统一匿名展示。

### BUG-9 [P1] 写评价提交缺少 `score` 字段 → 后端校验"对象ID和分数不能为空"，提交必失败
- 文件/行号：`apps/mini-program/src/package_schedule/pages/review-add/index.vue:80-101`
- 现有代码：`ratingApi.score({ objectId: parseInt(objectId.value), scores, comment })`
- 问题：后端 `UserRating` 实体无 `scores` 字段（被 Jackson 丢弃），`RatingServiceImpl.rate`（:147-148）校验 `rating.getScore() == null` 即抛 VALIDATION_ERROR。页面只发 `scores` 数组不发 `score` → 写评价功能 100% 提交失败。附带：`objectCreate` 传入的 `teacher` 字段在 `RatingObject` 实体中不存在，也被丢弃。
- 修复：将综合维度折算或让用户选一个总分放入 `score`（0-10，Double）；`scores` 明细如需保留需后端扩展实体/明细表。

### BUG-10 [P1] 评分分类列表读取 `cat.categoryId`，后端实体字段是 `id` → 跳转分类对象列表时 categoryId=undefined，分类过滤失效
- 文件/行号：`apps/mini-program/src/package_rating/pages/category-list/index.vue:5-6, 56-58`
- 问题：后端 `RatingCategory` 字段为 `id/categoryName/categoryIcon/sortOrder`（无 `categoryId/color/emoji/description`）。`:key="cat.categoryId"` 恒 undefined；`goObjectList(cat.categoryId)` 拼出 `categoryId=undefined`，object-list 页 `Number(undefined)||undefined` → 不带分类过滤，点击任何分类都显示全部对象。`color/emoji/description` 也全部取不到（图标恒为默认 📊）。
- 修复：改用 `cat.id`；图标/描述如需展示需后端补充字段或去掉。

### BUG-11 [P1] 评分对象列表读取 `objectId/avgScore/scoreCount/avatar`（实际为 `id/averageScore/ratingCount/objectImage`）→ 点击任意对象进详情必然失败
- 文件/行号：`apps/mini-program/src/package_rating/pages/object-list/index.vue:11, 20-21, 88-90`
- 问题：`goDetail(obj.objectId)` → `objectId=undefined` → 详情页 `/v1/rating/object/undefined` → 后端 Long 解析异常/404 → toast"加载失败"，列表点击全部不可用。`avgScore/scoreCount` 恒 undefined → 分数恒显示"暂无"、"0 人评分"。
- 对比：同目录 `object-detail/index.vue` 已按后端字段（`id/objectImage/averageScore/ratingCount`）修正过，说明本页遗漏。
- 修复：字段统一为 `id/objectImage/averageScore/ratingCount`。

### BUG-12 [P1] 跨校广场：卡片字段不匹配（nickname/schoolName/likeCount/commentCount/content）且"切换学校"完全无效
- 文件/行号：`apps/mini-program/src/package_cross/pages/square/index.vue:14-22, 68-73, 83`
- 问题：(1) 后端 `/v1/content/home` 返回 `Content` 实体（`contentText/upNum/commentNum/...`），无 `nickname/schoolName/likeCount/commentCount/content` → 作者恒"匿名"、学校恒"未知学校"、点赞/评论数恒 0、正文摘要恒空。(2) 切换学校：`loadData` 传 `schoolId: currentSchoolId.value`，但后端 `getHomeContents`（ContentController:106-108）"schoolId 从 JWT 获取，移除客户端参数"，service 层 `wrapper.eq(Content::getSchoolId, jwtSchoolId)`；`requestType:'cross'` 也无任何特殊分支 → 无论选哪所学校，列表永远是 JWT 学校的内容，整个"跨校广场"功能不成立。
- 修复：字段对齐 Content 实体（并要求后端补 nickname/schoolName 聚合或前端二次查询）；跨校浏览需要后端提供显式支持（如跨校聚合接口或 requestType='cross' 的服务端实现），仅传参无法实现。

### BUG-13 [P1] 学校列表搜索把 schoolId 当 appId 传给后端 → 搜索结果恒为空
- 文件/行号：`apps/mini-program/src/package_cross/pages/school-list/index.vue:70`
- 现有代码：`contentApi.searchSchool(auth.schoolId.toString(), keyword.value)`
- 问题：后端 `searchSchool(appId, keyword)`（SchoolServiceImpl:45-58）中 `appId` 是**微信 AppID 字符串**并 `wrapper.eq(School::getAppId, appId)`；传学校数字 ID 永远匹配不到 → 搜索必为空。（对比 `change-school/index.vue:110` 正确传 `''`。）
- 修复：改为 `contentApi.searchSchool('', keyword.value)`，或 services 层把 appId 参数改为可选并在页面省略。

### BUG-14 [P1] 帖子详情页字段大面积不匹配：点赞态/点赞数/图片/作者信息全部失效
- 文件/行号：`apps/mini-program/src/package_cross/pages/detail/index.vue:10-16, 24, 52-54, 132-139`
- 问题：后端返回 `Content` 实体：`liked(Boolean)`/`upNum`/`mediaUrls(String)`/`commentNum`，无 `isLike/likeNum/imageUrls/nickName/headimgUrl/userState/schoolName/isFollow/plateName`。后果：已点赞帖子仍显示 🤍、点赞数恒 0、图片永不显示（`imageUrls` 不存在；即便改名 `mediaUrls` 也是字符串需解析）、作者昵称/头像/认证标/学校恒空、关注按钮对谁都显示。`toggleLike` 本地翻转 `detail.isLike`（初始 undefined）与 `liked` 完全脱节。
- 修复：使用 `liked/upNum`，`onMounted` 时后端已带 `liked` 态无需再拉；`mediaUrls` 解析为 JSON 数组后渲染；作者信息需后端在列表/详情聚合或另行查询。

### BUG-15 [P1] 评论页：`parentId` 字段后端不存在（应为 `replyCommentId`）→ "回复"实际发成独立主评论；点赞数恒 0；子回复从不加载
- 文件/行号：`apps/mini-program/src/package_cross/pages/comments/index.vue:124-127, 16-32, 137-143`
- 问题：(1) 后端 `CommentPublishDTO` 字段为 `contentId/commentText/commentUrl/replyCommentId/isReply/replyNickName/replyUserId/isMain`，页面发 `parentId` 被丢弃 → 回复被存为 `isMain=1` 的顶级评论。(2) 后端 `/v1/comment/main/{contentId}` 返回 `Comment` 实体（`upNum/commentText/...`），无 `likeNum/nickName/headimgUrl/schoolName/replies` → 点赞数恒 0、用户恒匿名、`comment.replies` 永不存在（子评论接口 `/v1/comment/child/{commentId}` 从未被调用）。(3) `likeComment` 固定 `params:{isLike:true}`，第二次点击 UI 取消点赞但服务端不取消，状态永久漂移。
- 修复：回复改传 `replyCommentId + isReply:1`（如已知被回复人再传 replyNickName/replyUserId）；字段对齐 `upNum`；进入详情后按 `childrenNum>0` 拉取子评论；取消赞需 isLike 可传 false。

### BUG-16 [P1] 跨校发帖：图片以 `imageUrls` 提交，后端 `ContentPublishDTO` 只有 `mediaUrls` → 已上传图片全部静默丢弃
- 文件/行号：`apps/mini-program/src/package_cross/pages/publish/index.vue:89-95`
- 问题：`ContentPublishDTO`（feige-web/dto/content/ContentPublishDTO.java）字段：`title/contentText/contentUrl/place/plateId/contentType/visibleRange/noComment/alumniOnly/haveReward/voteId/mediaUrls/mediaType/topicTags/isAnonymous`。页面发的 `imageUrls`（数组）与 `isCrossSchool` 均不存在 → 图片上传到 OSS 后成为孤儿文件，帖子无图。`schoolId` 也会被服务端按 JWT 覆盖（无害但冗余）。
- 修复：`mediaUrls: imgUrls.join(',')`（或按后端约定的 JSON 串），`mediaType: 1`（图片）。

### BUG-17 [P1] 广告详情/多选表单页按旧字段读取广告数据（advId/advImg/advDesc/advContent/contactInfo/formJson），后端 Advertisement 实体为（id/imageUrls/title/content）→ adv-detail 永远显示"广告内容不存在"
- 文件/行号：`apps/mini-program/src/package_misc/pages/adv-detail/index.vue:7, 92-93`；`apps/mini-program/src/package_misc/pages/multi-adv/index.vue:87-103`
- 问题：`/v1/operation/adv/list` 与 `/adv/{advId}` 均返回 `Advertisement` 实体（OperationController:210-235，无 VO 转换）。adv-detail 模板以 `v-else-if="advInfo.advId"` 作为内容开关，`advId` 恒 undefined → 页面永远渲染空态"广告内容不存在或已下架"，即使找到了广告。图片字段应为 `imageUrls`（且是字符串需解析）；富文本应为 `content`；`formJson` 不存在 → multi-adv 的业务选择/表单配置永远为空。两页还各自拉全量列表前端 find，放着现成的 `/adv/{advId}` 详情接口不用。
- 修复：字段对齐实体；`imageUrls` JSON.parse 后取首图；表单配置若为运营需求需后端在 Advertisement 增加 formJson 字段。

### BUG-18 [P1] 付费打卡：支付参数取自响应顶层，实际嵌套在 `payInfo` 里 → 付费打卡永远提示"支付参数异常"
- 文件/行号：`apps/mini-program/src/package_misc/pages/clock-in/index.vue:124-139`
- 现有代码：`const payRes = await clockInApi.pay(activity.id) as PayParams; if (payRes?.paySign) {...} else { '支付参数异常' }`
- 问题：后端 `/v1/clock-in/pay` 返回 `{ needPay:true, payInfo:PaymentResult{timeStamp,nonceStr,pkg,signType,paySign,payNumber}, dayIndex, orderNum }`（ClockInServiceImpl:196-199）。顶层无 `paySign` → 永远走 else 分支，付费打卡完全不可用（免费打卡不受影响）。且取 `package` 字段名，后端 record 组件名是 `pkg`（见 payment.ts:20-21 注释）。
- 修复：`const info = (payRes as any).payInfo; if (info?.paySign) { ...package: info.pkg... }`。

### BUG-19 [P1] 举报页字段全部对不上后端 DTO → 提交 100% 失败
- 文件/行号：`apps/mini-program/src/package_misc/pages/report/index.vue:103-109`
- 现有代码：`informApi.submit({ targetId, type, description, images, schoolId })`
- 问题：后端 `InformSubmitDTO`（InformController:137-143）字段：`contentId/targetId(@NotBlank)/targetText/informInfo(@NotBlank)/informUrl/isContent`。页面发的 `description`、`type`、`images`、`schoolId` 全部被丢弃，`informInfo` 缺失触发 @Valid 失败（400）→ 举报功能完全不可用，用户只看到"提交失败"。举报类型与截图证据均无法送达。
- 修复：`{ targetId, informInfo: description, informUrl: images.join(','), isContent: 1, contentId? }`；举报类型需后端扩展枚举字段。

### BUG-20 [P1] 意见反馈页调用不存在的 `/v1/feedback/*` 端点 → 提交必失败、历史恒空
- 文件/行号：`apps/mini-program/src/package_misc/pages/feedback/index.vue:126, 137-139`
- 问题：全后端检索无任何 `/v1/feedback` 路由（controller 目录与全局 grep 均无）。`loadHistory` 静默失败（列表永远空），`handleSubmit` 永远 toast"提交失败，请稍后重试"。
- 修复：后端补 FeedbackController，或前端改用现有 inform/工单通道；至少提交失败时错误信息应透出真实原因。

### BUG-21 [P1] 三个配置页（资料干货/规则说明/社群二维码）按 `res.configJson` 读配置，后端 `/v1/common/config` 返回的是"全部配置 Map" → 列表永远为空
- 文件/行号：`apps/mini-program/src/package_misc/pages/welfare/index.vue:108-111`；`rules/index.vue:46-58`；`group-code/index.vue:43-46`
- 问题：`commonApi.getConfig(schoolId, 'welfareList')` 请求 `GET /v1/common/config?configType=welfareList`，匹配后端无 path 变量的 `@GetMapping("/config")`（CommonApiController:109-114），返回 `Map<configKey, configValue>` 全量配置；响应顶层不存在 `configJson` 字段 → 三个页面永远渲染"暂无"空态。正确做法是请求 `/v1/common/config/{configKey}` 并对返回的 configValue 字符串做 JSON.parse。
- 修复：services 层改调 `/v1/common/config/${configKey}`，页面 `JSON.parse(res as string).data`。

### BUG-22 [P1] 校友认证页从 `profile.userSchoolVO` 读认证状态，后端 profile 响应无该字段 → 状态永不展示，已提交用户可反复提交报错
- 文件/行号：`apps/mini-program/src/package_misc/pages/verify/index.vue:106-111`
- 问题：`userApi.getProfile` → `GET /v1/user/profile/{userId}` 返回公开 `User` 实体（UserController:80-95，且敏感字段已清空），无 `userSchoolVO` 也无 `schoolName` → `verifyStatus` 永远为 null，页面不显示"审核中/已认证"，按钮不复用禁用。已提交用户再次点击提交会收到后端"已有待审核的认证申请"的报错 toast。后端已有现成的 `GET /v1/user/verification`（`userApi.getVerification`）未被使用。状态映射本身（0=审核中/1=已认证/2=失败）与 `UserSchoolServiceImpl` 语义一致，无问题。
- 修复：改用 `userApi.getVerification()`；当前学校名改从 school 列表 fallback（已有）或 auth store。

### BUG-23 [P1] 幸运抽奖页把"创建者一次性开奖"接口当作用户即时抽奖用 → 普通用户必报"无权开奖"，返回体也无 prizeId/prizeName
- 文件/行号：`apps/mini-program/src/package_misc/pages/lottery/index.vue:92-116`
- 问题：后端 `LotteryServiceImpl.drawLottery`（:163-203）：仅活动创建者可调用（否则 FORBIDDEN"无权开奖"），CAS 一次性 state 0→1，返回 `{winners, totalWinners, activity, prizes}`——没有 `prizeId/prizeName/won`。页面按 `{prizeId, prizeName}` 解析并实现"剩余 3 次"的即时抽奖转盘。普通用户点抽奖 → toast"抽奖失败"；创建者调用 → 转盘永远停在"谢谢参与"（却真的执行了开奖）。
- 修复：需要后端提供按用户抽奖接口；或页面改为"参与抽奖 + 查看开奖结果"的展示型交互。

### BUG-24 [P1] 悬赏大厅把 `requestType:'reward'` 的普通首页流当悬赏列表，且读取 `rewardId/bounty/state/nickname` 等不存在的字段
- 文件/行号：`apps/mini-program/src/package_misc/pages/reward/index.vue:62-76`
- 问题：后端 `getHomeContents` 仅识别 `follow`/`hot`（ContentController 与 ContentServiceImpl 中无 'reward' 分支），返回的是普通帖子列表；`Content` 实体无 `bounty/state/rewardId/description/nickname` → 悬赏金额空、状态恒"未知"、描述恒空，页面展示的是普通帖冒充的悬赏列表。
- 修复：需后端提供悬赏筛选（如 `haveReward=1` 过滤 + 金额字段），或前端按 `haveReward` 过滤并在详情页展示赏金。

### BUG-25 [P1] 热榜"本校热榜"传 `sort:'hot'`，后端 home 接口无 sort 参数 → 实际返回最新帖列表
- 文件/行号：`apps/mini-program/src/package_misc/pages/hot-posts/index.vue:119-124`
- 问题：后端 `getHomeContents` 参数只有 `page/pageSize/plateId/requestType/contentType/userId`，`sort` 被丢弃 → "热榜"按默认（时间倒序）返回普通帖。应传 `requestType:'hot'`（后端有对应缓存与排序分支）。
- 修复：`contentApi.getHome({ page, pageSize, requestType: 'hot' })`。另"今日榜/全站热榜"两个 tab 调的是同一个 `commonApi.hotContents(schoolId)`，数据完全相同，"今日"维度并不存在。

### BUG-26 [P2] 课程表"回到本周"周次换算粗糙且初始不定位本周
- 文件/行号：`apps/mini-program/src/package_schedule/pages/schedule/index.vue:83, 126-134`
- 问题：`currentWeek` 初始恒为 1，打开页面不定位到当前周（配合 startWeek/endWeek 过滤，学期中看到的可能是错误周的课程）。“回到本周”以 9 月 1 日为基准 `floor(diffDays/7)+1`：(1) 周界锚定在 9/1 的星期几而非周一，周次会偏移；(2) 春季学期（2-7 月）用上一年 9/1 推算，6 月份算出 39+ 周被钳到 20。整学期大部分时间"回到本周"结果错误。
- 修复：在设置中保存学期起始周一日期，`week = floor((周一(now) - 学期起始周一)/7) + 1`，`useDidShow` 时初始化 currentWeek。

### BUG-27 [P2] 添加课程页的"编辑模式"复用 courseAdd 会造成重复课程，且当前无任何入口传 id（死代码隐患）
- 文件/行号：`apps/mini-program/src/package_schedule/pages/add/index.vue:122-149, 155-183`
- 问题：`useLoad` 支持 `options.id` 进入编辑态（按钮变"保存"），但 `handleSubmit` 仍循环调用 `courseAdd`（后端无 update 端点）→ 会新建同名课程而非更新。当前仓库无任何页面带 id 跳转到该页，属潜伏缺陷：一旦接入"编辑"入口立即产生脏数据。
- 修复：接入编辑前先由后端提供 course/update（或前端"先删后加"），并在无 update 能力时移除编辑分支。

### BUG-28 [P2] AI 聊天 scrollTop 固定赋值 99999，第二次起不再触发滚动
- 文件/行号：`apps/mini-program/src/package_ai/pages/ai-chat/index.vue:39, 51`
- 问题：`scrollTop.value = 99999` 两次赋同一原始值，Vue 不触发更新，scroll-view 的 scroll-top 属性无变化 → 仅第一条消息会滚动到底部，之后新消息不滚动。
- 修复：在 0 与 99999 间交替置一个中间值（如先 `scrollTop.value = scrollTop.value === 0 ? 1 : 0`，nextTick 后再设 99999），或使用 `Taro.createSelectorQuery` + `scrollToBottom` 思路（bucket 递增）。

### BUG-29 [P2] 四个页面在异步回调内注册 `onUnmounted`（无效注册），导航定时器未清理 → 用户手动返回后定时器再触发多退一页/重复 reLaunch
- 文件/行号：`apps/mini-program/src/package_misc/pages/admire/index.vue:138-139`；`multi-adv/index.vue:155-156`；`adv-detail/index.vue:149-150`；`change-school/index.vue:133-136`
- 问题：Vue3 生命周期钩子必须在 setup 同步执行期间注册；在 `await` 之后的回调里调用 `onUnmounted` 只会产生 warning，钩子永不生效。若用户在 1.5 秒内手动返回，`setTimeout(() => Taro.navigateBack())` 仍会触发，把上一个页面也退出栈（admire/multi-adv/adv-detail）；change-school 则重复 reLaunch。
- 修复：把定时器句柄提到 setup 顶层，`onUnmounted` 在 setup 顶部注册清理；或提交成功后直接用 `Taro.showToast` 的 duration 配合立即导航。

### BUG-30 [P2] 赞赏页在支付前先调用 `/v1/admire/like`（isContent=1），且 targetId 可能是用户 ID
- 文件/行号：`apps/mini-program/src/package_misc/pages/admire/index.vue:74, 99`
- 问题：`targetId = params.targetId || params.contentId`——两处入口语义不同（用户 ID 或内容 ID），却统一以 `isContent=1`（内容点赞）调用 `admireService.toggleLike`。当 targetId 是 userId 时会创建一条"内容点赞"脏记录；用户随后取消支付，点赞也已生效/或对同一目标二次赞赏时被 toggle 成取消。
- 修复：赞赏前不应调 like；如需"已赞赏"标记，在支付成功回调后用专用接口。

### BUG-31 [P2] 跨校广场切校与触底加载存在 stale 响应竞态
- 文件/行号：`apps/mini-program/src/package_cross/pages/square/index.vue:68-89`
- 问题：`onSchoolChanged` → `loadData(1)` 时，若此前一次 `loadData(page+1)`（旧学校）仍在途：两请求无序列号守卫，旧学校第 2 页响应可能后到并被追加/覆盖，导致串校数据或 loading 状态错乱。
- 修复：仿照 `plate-detail`/`topic-detail` 引入 `requestSeq`，响应到达时 `seq !== requestSeq` 则丢弃。

### BUG-32 [P2] 板块广场"加载更多"把后端全量列表重复追加
- 文件/行号：`apps/mini-program/src/package_misc/pages/plate-list/index.vue:111-118, 150-155`
- 问题：`getPlates` 无分页参数（后端一次返回全部板块），前端却 `hasMore = res.length >= 10` 并在 scrolltolower 时把同一份全量列表再次 concat → 列表成倍重复。与 BUG-7 同型（本页数据量小，降为 P2）。
- 修复：一次加载后置 `hasMore=false`，或后端提供分页。

### BUG-33 [P2] 板块详情"已加入"状态永远为 false——后端计算了 joined 却没放进返回值
- 文件/行号：`apps/mini-program/src/package_misc/pages/plate-detail/index.vue:119-123`
- 问题：后端 `getPlateInfo`（ContentController:428-438）计算 `boolean joined` 后注释"可以在VO中设置joined状态"却直接返回原 `plate` 实体 → 前端 `res.joined` 恒 undefined，已加入用户仍显示"+ 加入"（点击后再切回才正确）。
- 修复：后端把 joined 写入返回 VO；前端不应依赖不存在字段做初值。

### BUG-34 [P2] 活动中心"全部"tab 实际只显示"报名中"
- 文件/行号：`apps/mini-program/src/package_misc/pages/activity-list/index.vue:98-107`
- 问题："全部"tab 不传 `state`，后端 `getActivityList`（ActivityController:140-141）`if (state < 0) state = 0` 强制只查报名中 → 已结束/已取消活动在"全部"下永远看不到。
- 修复：需要后端支持 state=-1 表示不过滤；或前端"全部"tab 并行请求 state=0/1/2 合并。

### BUG-35 [P2] 写评价页用中文字面量 `'综合评价'` 匹配 `t()` 之后的文案，非中文语言下校验必失败；成功后 `navigateBack({delta:2})` 在 FAB 直入口径下多退一页
- 文件/行号：`apps/mini-program/src/package_schedule/pages/review-add/index.vue:66-67, 104`
- 问题：`commentArr.find(c => c.name === '综合评价')`——`name` 来自 `t('综合评价')`，en 语言环境下名字被翻译，find 结果为 undefined → 永远提示"请填写综合评价"，无法提交。`delta: 2` 假设一定从 review-detail 进入；从 reviews 页 FAB 进入时栈深只有 1 层，delta 2 会退到更上一级页面。
- 修复：用 `key === 'overall'` 匹配；按 `Taro.getCurrentPages().length` 决定 delta。

### BUG-36 [P2] 评价详情点赞/点踩图标三元表达式两个分支相同，状态无视觉反馈
- 文件/行号：`apps/mini-program/src/package_schedule/pages/review-detail/index.vue:33, 37`
- 现有代码：`{{ comment.isLike === 1 ? '👍' : '👍' }}`（isUnlike 同理）
- 修复：改为区分选中态（如高亮色/不同 emoji）。

### BUG-37 [P2] 切换学校仅本地 `setSchoolId`，后端全部以 JWT 中 schoolId 为准 → 切换后数据源不变
- 文件/行号：`apps/mini-program/src/package_misc/pages/change-school/index.vue:129-135`
- 问题：后端 home/hot/course/adv/rating 等一律 `schoolId = JWT.schoolId`，客户端改 store 不会改变任何服务端过滤 → 用户确认"切换成功"后，首页/热帖等仍是原学校内容（auth store 的 schoolId 只影响少数后端仍接收 schoolId 的接口与缓存 key）。
- 修复：需要后端提供"切换学校"的 token 重签接口（JWT 写入新 schoolId）后局部刷新；否则应移除该功能避免误导。

### BUG-38 [P2] 分享海报渲染伪造的评分分布（60/20/10/5/5），后端从不返回 scoreDistribution/topComment
- 文件/行号：`apps/mini-program/src/package_rating/pages/share-poster/index.vue:101-107, 166-171`
- 问题：`if (res.scoreDistribution)` 永假（RatingObject 无此字段），保存到相册的海报永远带写死的分布条；`topComment` 同理永远不展示。海报作为对外分享物，展示不实数据。
- 修复：由 `scoreList`（可分页拉取）统计分布，或隐藏分布区块。

### BUG-39 [P2] 话题页下拉刷新不重置页码，刷新后列表被替换为"当前第 N 页"内容
- 文件/行号：`apps/mini-program/src/package_misc/pages/topic-detail/index.vue:85-87, 104-119`
- 问题：`usePullDownRefresh` 直接调 `loadPosts()`，使用当前 `page.value`（翻到第 3 页后下拉 → posts 被替换为第 3 页数据，丢失前两页）。
- 修复：刷新分支 `page.value = 1` 后再 `loadPosts()`。

---

## 已覆盖文件清单

package_ai (2):
- pages/ai-chat/index.vue ✔（BUG-3/28）
- pages/ai-chat/index.config.ts ✔

package_schedule (16):
- pages/schedule/index.vue ✔（BUG-26）
- pages/add/index.vue ✔（BUG-4/27）
- pages/edu-system/index.vue ✔（BUG-5）
- pages/settings/index.vue ✔（BUG-6）
- pages/time-schedule/index.vue ✔（无 P0-P2 问题；学期文案计算正确）
- pages/reviews/index.vue ✔（BUG-7）
- pages/review-add/index.vue ✔（BUG-9/35）
- pages/review-detail/index.vue ✔（BUG-8/36）
- 8 个 index.config.ts ✔

package_rating (8):
- pages/category-list/index.vue ✔（BUG-10）
- pages/object-list/index.vue ✔（BUG-11）
- pages/object-detail/index.vue ✔（字段已对齐后端，无问题）
- pages/share-poster/index.vue ✔（BUG-38）
- 4 个 index.config.ts ✔

package_cross (10):
- pages/square/index.vue ✔（BUG-12/31）
- pages/school-list/index.vue ✔（BUG-13）
- pages/detail/index.vue ✔（BUG-14）
- pages/comments/index.vue ✔（BUG-15）
- pages/publish/index.vue ✔（BUG-16）
- 5 个 index.config.ts ✔

package_misc (48):
- pages/recharge/index.vue ✔（BUG-1）
- pages/sign-up/index.vue ✔（BUG-2）
- pages/clock-in/index.vue ✔（BUG-18）
- pages/clock-in-records/index.vue ✔（无问题）
- pages/exchange-center/index.vue ✔（无问题）
- pages/exchange-records/index.vue ✔（无问题）
- pages/admire/index.vue ✔（BUG-29/30）
- pages/activity-list/index.vue ✔（BUG-34）
- pages/adv-detail/index.vue ✔（BUG-17/29）
- pages/multi-adv/index.vue ✔（BUG-17/29）
- pages/hot-posts/index.vue ✔（BUG-25）
- pages/topic-detail/index.vue ✔（BUG-39）
- pages/plate-detail/index.vue ✔（BUG-33）
- pages/plate-list/index.vue ✔（BUG-32）
- pages/reward/index.vue ✔（BUG-24）
- pages/welfare/index.vue ✔（BUG-21）
- pages/rules/index.vue ✔（BUG-21）
- pages/group-code/index.vue ✔（BUG-21）
- pages/feedback/index.vue ✔（BUG-20）
- pages/report/index.vue ✔（BUG-19）
- pages/verify/index.vue ✔（BUG-22）
- pages/answer-verify/index.vue ✔（接口存在、逻辑核验通过，无 P0-P2 问题）
- pages/change-school/index.vue ✔（BUG-29/37）
- pages/about/index.vue ✔（静态页，无问题）
- pages/lottery/index.vue ✔（BUG-23）
- pages/maintenance/index.vue ✔（静态页，无问题）
- pages/webview/index.vue ✔（白名单逻辑核验通过，无问题）
- 24 个 index.config.ts ✔

统计：**39 个问题 — P0×2，P1×23，P2×14**
