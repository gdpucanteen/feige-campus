# R14 — 小程序主包审查报告 (pages/ + components/ + app.*)

审查范围：`apps/mini-program/src` 下 `pages/` 与 `components/` 全部 .vue/.ts 文件（含 spec），以及 `app.ts`、`app.config.ts`、`app.vue`。所有字段不一致类结论均已对照 `services/api/*` 与后端 `server/feige-web`/`feige-service` 对应 Controller/DTO/Entity 核实。

统计：**P0 = 0，P1 = 16，P2 = 14，共 30 条。**

---

## P1（明确功能错误）

### BUG-1 [P1] 置顶帖跳转详情参数名写错，详情页永久卡在骨架屏
- 文件：`apps/mini-program/src/pages/index/index.vue:277`；对照 `pages/content-detail/index.vue:441`
- 现有代码：
  ```ts
  const goDetail = (contentId: string) => Taro.navigateTo({ url: `/pages/content-detail/index?contentId=${contentId}` })
  ```
  而 content-detail 读取的是 `contentId.value = options?.id || ''`。
- 问题：参数名为 `contentId`，详情页取 `id`。点击首页"置顶"横栏任意帖子后，详情页 `contentId` 为空串，`loadData()` 首行 `if (!contentId.value) return` 直接返回，`loading` 初始为 `true` 且永远不会被置回 `false`，页面停留在骨架屏（PostCard 内部跳转用的 `?id=` 是对的，仅首页置顶区错）。
- 修复：
  ```ts
  const goDetail = (contentId: string) => Taro.navigateTo({ url: `/pages/content-detail/index?id=${contentId}` })
  ```

### BUG-2 [P1] 聊天历史消息加载参数 `chaterId` 与后端 `chatterId` 不一致，历史消息必然 400
- 文件：`apps/mini-program/src/pages/chat/index.vue:333-337`；对照 `services/api/chat.ts:7-8`、后端 `ChatController.java`（`GET /v1/chat/messages` 声明 `@RequestParam String chatterId`）
- 现有代码：
  ```ts
  const params = { chaterId: chaterInfo.value.userId, page: pageNum.value, pageSize: pageSize.value }
  const res = await chatApi.messages(params)
  ```
- 问题：后端必填参数名为 `chatterId`（双 t），前端传 `chaterId`，Spring 抛 MissingServletRequestParameter → 400。进入聊天页 `loadMessages()` 首载必然失败，catch 里 toast "加载失败"，历史消息永远无法展示（仅 WebSocket 实时消息可见）。
- 修复：`chat.ts` 与 `chat/index.vue` 统一改为 `chatterId`（或在 chatApi.messages 内做映射）。

### BUG-3 [P1] 标记已读接口参数同样错位，服务端未读永远不清零
- 文件：`services/api/chat.ts:9-10`（被 `pages/chat/index.vue:298,307` 调用）；后端 `ChatController.java` `POST /v1/chat/read` 要求 `@RequestParam String chatterId`
- 现有代码：
  ```ts
  markRead: (chaterId: string) => request<void>({ url: '/v1/chat/read', method: 'POST', params: { chaterId } }),
  ```
- 问题：与 BUG-2 同根因。页面用 `.catch(() => {})` 吞掉 400，用户看似无异常，但服务端已读状态永远不更新，所有会话的未读状态永久残留。
- 修复：参数名改为 `chatterId`。

### BUG-4 [P1] 评论回复发送 `parentId`，后端 DTO 只认 `replyCommentId`，回复静默变成主评论
- 文件：`pages/content-detail/index.vue:631-633`；对照后端 `CommentPublishDTO.java`（字段：`replyCommentId/isReply/replyNickName/replyUserId/isMain`）与 `CommentController.publishComment`
- 现有代码：
  ```ts
  if (replyTo.value) { data.parentId = replyTo.value.commentId }
  await commentApi.publish(data)
  ```
- 问题：`parentId` 是 DTO 上不存在的字段，被 Jackson 忽略；后端 `isMain` 默认 1、`replyCommentId` 为 null。回复被当成一级主评论入库：`/v1/comment/child/{commentId}` 永远查不到它，`replyNickName`（"↩ xxx"）也无法展示，评论回复功能整体失效。
- 修复：
  ```ts
  if (replyTo.value) {
    data.replyCommentId = replyTo.value.commentId
    data.isReply = 1
    data.isMain = 0
    data.replyNickName = replyTo.value.nickName
    data.replyUserId = replyTo.value.userId
  }
  ```

### BUG-5 [P1] 版主删帖确认弹窗未检查 `confirm`，点"取消"仍会删帖
- 文件：`pages/content-detail/index.vue:376-384`
- 现有代码：
  ```ts
  const handleModerateDelete = async () => {
    showActionSheet.value = false
    try {
      await Taro.showModal({ title: t('版主删帖'), content: t('确定删除该帖子吗？') })
      await contentApi.moderateDelete(contentId.value)   // 不论 confirm/cancel 都执行
      ...
  ```
- 问题：`Taro.showModal` 的 Promise 在用户点"取消"时正常 resolve（`{ confirm: false, cancel: true }`），不会 reject。当前代码 await 后无条件删除，确认框形同虚设，点取消也会删帖（数据破坏性操作绕过确认）。
- 修复：
  ```ts
  const res = await Taro.showModal({ title: t('版主删帖'), content: t('确定删除该帖子吗？') })
  if (!res.confirm) return
  await contentApi.moderateDelete(contentId.value)
  ```

### BUG-6 [P1] 搜索结果分页完全失效：后端不返回 `hasMore`，永远只有第一页
- 文件：`pages/search/index.vue:409-414`；对照后端 `SearchController.searchContent` → `SearchServiceImpl.searchContent` 返回 `Map{list,total,page,pageSize,source}`（无 `hasMore` 键）
- 现有代码：
  ```ts
  const res = await searchApi.content(params) as unknown as { list: SearchResultItem[]; hasMore: boolean }
  hasMore.value = res.hasMore   // 恒为 undefined
  ```
- 问题：`hasMore` 恒为 falsy → 首次搜索后立即显示"没有更多了"，`loadMore()` 永远不触发，长尾结果无法查看。注意：`/v1/content/home`、`/v1/remind/page` 等返回 `PageResult`（有 hasMore），唯独 `/v1/search/content` 是裸 Map。
- 修复：前端按 `list.length === pageSize` 判断，或后端补齐 `PageResult` 结构：
  ```ts
  hasMore.value = list.length >= 10
  ```

### BUG-7 [P1] PostCard 读取 `isLiked/isCollected`，后端 Content 实体字段是 `liked/collected` —— 已赞帖显示未赞，点击反而"取消赞"
- 文件：`components/PostCard.vue:199-208,365-396`；对照后端 `Content.java:149,155`（`private Boolean liked; private Boolean collected;`，`ContentServiceImpl` 里 `content.setLiked(...)`）
- 现有代码：
  ```ts
  const isLiked = ref(props.content.isLiked)      // 后端从不返回 isLiked → 恒 undefined
  const isCollected = ref(props.content.isCollected || false)
  ...
  await contentApi.like(props.content.contentId)  // 后端是 Lua 脚本 TOGGLE（切换）
  isLiked.value = !isLiked.value
  upNum.value = (upNum.value || 0) + (isLiked.value ? 1 : -1)
  ```
- 问题：首页/搜索/他人主页/我的帖子等所有信息流里，用户已赞/已收藏的帖子一律显示为未赞未藏；此时点击"点赞"实际触发的是服务端**取消赞**（toggle 语义），而 UI 却显示 +1 变红——界面状态与服务端持久化状态方向相反，属于交互数据错误。
- 修复：PostCardContent/映射处改读 `liked`/`collected`（`isLiked: Boolean(raw.liked)`，my-posts 的 `mapContent` 同理），或后端统一别名。

### BUG-8 [P1] 信息流/详情页作者信息字段后端根本不存在：`nickName/headimgUrl/plateName` 全部为空
- 文件：`components/PostCard.vue:96-122`、`pages/content-detail/index.vue:17-24`、`pages/content-detail/index.vue:229-230`（DetailContent 接口）；对照后端 `Content.java`（实体只有 `userId`，无 nickName/headimgUrl/plateName 字段；`/v1/content/home`、`/v1/content/{id}`、`/v1/content/user/{userId}` 均直接返回裸实体，无任何富化）
- 问题：`content.nickName`、`content.headimgUrl`、`content.plateName` 在响应中不存在（`default-property-inclusion: non_null` 直接省略）。PostCard 作者一律显示"匿名用户"+占位头像，详情页作者栏昵称/头像/板块名全部空白。搜索结果（Map 富化）是唯一有昵称的入口。
- 修复：后端在列表/详情返回前按 userId 批量富化昵称/头像/板块名（或建立 ContentVO）；前端至少应做 `content.userId` 兜底跳转（目前 goUserHome 仍可用）。

### BUG-9 [P1] 评论列表依赖的后端不存在字段：作者/头像/楼中楼/点赞状态全空
- 文件：`pages/content-detail/index.vue:246-260`（DetailComment 接口）、68-105（模板）；对照后端 `Comment.java`（实体无 `nickName/headimgUrl/scores/childCount/children/replyToName/isLiked`，只有 `userId/replyNickName/childrenNum`）且 `GET /v1/comment/main/{id}` 返回裸实体分页
- 问题：
  - `comment.nickName/headimgUrl` 不存在 → 评论人昵称空白、头像空；
  - `comment.children/childCount` 不存在 → "楼中楼/展开/查看全部回复"整块 UI 永不渲染（后端注释也写明"当前前端仅展示两级"未实现数据组装）；
  - `comment.isLiked` 不存在 → 已赞评论不显示红心，重复点一下是取消；
  - `comment.scores` 不存在 → 等级徽章永不显示。
- 修复：后端组装 CommentVO（昵称/头像/等级/子评论前2条+childrenNum）；或前端配合 `/v1/user/profile/{userId}` 批量拉取（成本高，建议后端做）。

### BUG-10 [P1] 私信会话列表字段缺失：昵称/头像全空、未读角标永不显示
- 文件：`pages/chat-list/index.vue:23-35,61-72`、`pages/message/index.vue:25-34,95-105`；对照后端 `Chat.java`（实体无 `nickName/headimgUrl/unReadNum/userState/orderId/isOpen`；`GET /v1/chat/list` 返回裸实体分页）以及 `chatApi.list()` 未传任何参数
- 问题：会话列表 `item.nickName` 空显示"校园用户"占位、`item.headimgUrl` 空显示"U"占位、`item.unReadNum > 0` 恒 false（未读红点永不出现）、`item.orderId/isOpen` 恒 undefined（跑腿订单会话无法跳订单、通道开关判断失效）。消息 Tab 页同样受影响。
- 修复：后端会话列表需 JOIN 用户表返回对方昵称/头像/未读数聚合（目前 `selectChatListPage` 自定义 SQL 至多填充实体已有列）。

### BUG-11 [P1] 板块相关 UI 使用 `plateName/plateDesc`，后端 Plate 实体字段是 `name/introduction` —— 选板块页整页空白
- 文件：`pages/choose-plate/index.vue:22-23,47-53`（`plate.plateName/plateDesc/icon/postCount`）、`pages/user-home/index.vue:182`（圈子 tab `plate.plateName`）、`pages/publish/index.vue:8`（`selectedPlate.plateName`）；对照后端 `Plate.java`（`name/introduction/portraitUrl/contentNum/userNum`，无 plateName/plateDesc/icon/postCount）
- 问题：发帖流程"选择板块"页所有条目名称显示为空（只剩 📋 图标），用户无法辨认板块；选中回传后 publish 页 `selectedPlate.plateName` 也为空，仍显示"选择板块"。用户主页"圈子"tab 圈子名同样空白。搜索页 `p.name` 用法是对的，说明是这几处字段写错。
- 修复：统一改用 `plate.name` / `plate.introduction`（choose-plate、user-home），publish 的 choosePlateCallback/草稿改为存 `name`。

### BUG-12 [P1] 发起投票不填"补充内容"必然发布失败（后端 `@NotBlank contentText`）
- 文件：`pages/vote/index.vue:104-113`；对照后端 `ContentPublishDTO.java:18-20`（`@NotBlank(message = "内容不能为空") contentText`）
- 现有代码：
  ```ts
  const publishData = { title, contentText: contentText.value /* 允许为空 */, contentType: 1, plateId, schoolId: auth.schoolId }
  ```
- 问题：投票配置页允许补充内容留空（textarea 仅占位符"投票补充内容..."），提交时后端 Bean Validation 直接拒绝（400"内容不能为空"），且帖子已建/选项未建的两步流程中第一步就失败。普通用户以"只填标题+选项"方式创建投票 100% 失败。
- 修复：`handleSubmit` 校验 `contentText` 必填并提示；或后端对投票帖放宽 NotBlank；或前端置默认文案。

### BUG-13 [P1] "注销账号"实际调用的是登出接口，账号并未删除
- 文件：`pages/edit-profile/index.vue:298-323`；对照后端 `UserController`：`POST /v1/user/logout`（登出）与 `DELETE /v1/user/account`（"注销账号(真实清理+冷静期)"）是两个端点
- 现有代码：
  ```ts
  content: t('注销将永久删除所有数据且不可恢复，确定继续吗？'),
  ...
  await userApi.logout()   // 只是会话登出
  ```
- 问题：弹窗文案承诺"永久删除所有数据"，实际只调 `userApi.logout()`（`services/api/user.ts:47-48`），后端专用注销端点 `DELETE /v1/user/account` 从未被调用。用户以为账号已注销，实际数据仍在、仍可登录——严重的功能与合规偏差。
- 修复：`user.ts` 增加 `deleteAccount: () => request<void>({ url: '/v1/user/account', method: 'DELETE' })`，edit-profile 改调它。

### BUG-14 [P1] 长按保存图片只 downloadFile 未写入相册，却提示"已保存"
- 文件：`pages/content-detail/index.vue:535-543`
- 现有代码：
  ```ts
  await Taro.downloadFile({ url })
  Taro.showToast({ title: t('已保存'), icon: 'success' })
  ```
- 问题：`Taro.downloadFile` 只把文件下载到临时目录，未调用 `Taro.saveImageToPhotosAlbum(res.tempFilePath)`，图片从未进入相册；也未处理 `scope.writePhotosAlbum` 授权拒绝。用户看到"已保存"但相册无图。
- 修复：
  ```ts
  const res = await Taro.downloadFile({ url })
  await Taro.saveImageToPhotosAlbum({ filePath: res.tempFilePath })
  Taro.showToast({ title: t('已保存'), icon: 'success' })
  ```

### BUG-15 [P1] 查看他人主页时"圈子"tab 展示的是自己的圈子
- 文件：`pages/user-home/index.vue:343-351`；对照 `services/api/user.ts:49-50`（`getMyPlates` → `/v1/plate/my-plates`，无 userId 参数）
- 现有代码：
  ```ts
  const loadPlates = async () => {
    const res = await userApi.getMyPlates()   // 与被查看用户无关
    plateList.value = ...
  }
  ```
- 问题：`user-home` 同时用于查看任意用户（`options.userId`），但圈子 tab 永远调"我的板块"接口——浏览他人主页显示的是当前登录者自己加入的圈子（错误数据 + 隐私泄露：自己的圈子被展示在别人的设备/页面上）。
- 修复：后端提供 `/v1/plate/user/{userId}`（公开加入的板块）；前端在该接口就绪前，他人主页不渲染圈子 tab。

### BUG-16 [P1] 动态页 post-list 块的帖子点击无反应（`item.id` 不存在）
- 文件：`pages/dynamic/renderers/PostListBlock.vue:3,17-22`；对照数据源 `pages/dynamic/index.vue:119`（`contentApi.getHome(...).then(result => result.list)` → 后端 Content 主键字段是 `contentId`）
- 现有代码：
  ```ts
  @tap="goContentDetail(item.id)"     // Content 无 id 字段
  interface PostItem { id: string; ... summary?: string }
  ```
- 问题：列表项渲染 title 正常，但 `item.id` 为 undefined，`goContentDetail` 内正则校验直接 return —— 动态搭建页（pageBuilder）所有帖子列表均不可点击进入详情；`item.summary` 字段后端也不存在，摘要恒不显示。
- 修复：`PostItem` 改为 `contentId`，`goContentDetail(item.contentId)`。

---

## P2（边缘场景 / 次级功能错误）

### BUG-17 [P2] 评论"最新/最热"排序切换没有对应后端参数，只是重复请求同一数据
- 文件：`pages/content-detail/index.vue:279-288,486`；后端 `GET /v1/comment/main/{contentId}` 仅接受 `page/pageSize`
- 问题：`switchCommentSort('hot')` 清空列表后原样重拉，后端无 sort 参数，"最热"永远显示与"最新"相同顺序，属假功能。
- 修复：后端支持 `sort=hot|new`（按 upNum 排序），前端传参；未实现前移除该切换 UI。

### BUG-18 [P2] 搜索页"热门/最新/图文"筛选参数后端不识别（且 contentType=1 实为投票帖语义）
- 文件：`pages/search/index.vue:404-407`；后端 `SearchController.searchContent` 只接受 `keyword/page/pageSize/searchDuration/userId`
- 问题：`requestType=hot/new`、`contentType=1` 被服务端忽略，筛选是摆设；且本项目 `contentType=1` 是投票帖（content-detail/PostCard 均按此渲染投票面板），把 1 当"图文"使用语义也是错的。
- 修复：移除筛选或后端补齐参数并修正"图文"的正确字段（如 mediaType=1）。

### BUG-19 [P2] message/mine 页开启下拉刷新但无 `usePullDownRefresh` 处理，刷新动画永不停止
- 文件：`pages/message/index.config.ts`（`enablePullDownRefresh: true`）、`app.config.ts:137`（全局 `enablePullDownRefresh: true`）+ `pages/mine/index.vue`（未覆写 false、未实现 handler）
- 问题：在这两个页面下拉会触发原生刷新圈，页面从不调用 `Taro.stopPullDownRefresh()`，转圈直到离开页面。
- 修复：为两页补充 handler（或关闭 enablePullDownRefresh）。

### BUG-20 [P2] 编辑资料页四处失配：学号不生效、兴趣标签不落库、自增自己浏览量、保存后全局昵称/积分不更新
- 文件：`pages/edit-profile/index.vue:180-191,239-249,281-288`；对照后端 `UpdateProfileRequest`（无 stuNum 字段）、`GET /v1/user/profile/{id}`（每次调用 `incrementHomepageView` 且清空 `stuNum`）
- 问题：
  1. `stuNum` 发送后被后端忽略，且公开资料接口永远返回 `stuNum=null` —— 学号输入框是纯摆设（校验入口是 `/v1/user/verification`）；
  2. `selectedTags` 只在本地 state，从未包含进 `updateProfile`，选了也白选；
  3. 编辑自己的资料走公开资料接口（`getProfile(auth.user.id)`），每次进入编辑页都给自己主页浏览量 +1，应改用 `userApi.getMyProfile()`（`/v1/user/user`... 即 `/v1/user/me`）；
  4. 保存成功后不更新 auth store（auth.ts 无刷新动作，user 数据仅登录时写入），返回"我的"页仍显示旧昵称/头像/积分 0。
- 修复：删掉或改接 verification 的学号展示；保存后同步 `auth.user`（或 mine 页 useDidShow 拉取 `/v1/user/me`）；自身资料改用 getMyProfile。

### BUG-21 [P2] "禁止其他人关注我"开关初始状态不加载，恒显示为关
- 文件：`pages/my-fans/index.vue:72,104-116`；`services/api/user.ts` 只有 `setBanFollow`（PUT），无读取接口被调用
- 问题：`banFollow = ref(false)` 写死，若用户此前已开启，进入页面开关仍显示关闭，用户会误以为未开启而重复操作（或以为关闭而实际仍禁止被关注）。
- 修复：进入页面读取状态（后端补 GET，或从 profile 返回值取 banFollow）。

### BUG-22 [P2] 签到周视图 `weekChecked` 后端不返回，本周签到格永远全灰
- 文件：`pages/mine/index.vue:279-290`；对照后端 `UserController.checkinStatus` 仅返回 `{checkedToday, streak, monthCount}`
- 问题：`res.weekChecked` 恒 undefined，`initCheckinWeek` 全 false 的格子除"今日手动签到"外永不点亮。
- 修复：后端补 `weekChecked`（近7天记录），或前端改用月度记录接口渲染。

### BUG-23 [P2] 多个列表页触底加载无在途锁、失败不回退页码 —— 快速触底会重复/跳页
- 文件：`pages/my-posts/index.vue:59-64,86-113`、`pages/my-fans/index.vue:78-102`、`pages/my-follow/index.vue:93-117`、`pages/user-home/index.vue:273-341`
- 问题：`useReachBottom` 守卫 `!loading.value`，但 `loading` 只在首页加载时置 true，`loadData(true)`（加载更多）不置位 → 上一次分页请求在途时再次触底会并发发出 page+2 请求（页码被连跳）；请求失败时 page 不回退（对照 content-detail 有回退逻辑），此后永远缺那一页数据。
- 修复：增加 `loadMoreLoading` 在途标记，catch 中 `page.value--`。

### BUG-24 [P2] 帖子详情页：下拉刷新与"加载更多评论"在途请求的页码竞态
- 文件：`pages/content-detail/index.vue:449-453,482-496`
- 问题：`usePullDownRefresh` 先置 `commentPage=1` 再 `loadComments()`，但若此时 page2 的 loadMore 请求在途（`commentsLoading=true`），下拉的 loadComments 被 guard 直接吞掉；随后 page2 响应返回把旧数据追加进列表，且 `commentPage` 保持 1，下次 loadMore 再拉 page2 → 评论重复。loadComments 无 requestId 防护（loadData 有，评论没有）。
- 修复：给 loadComments 增加 requestId（或递增代际号），过期结果直接丢弃。

### BUG-25 [P2] 通知中心 tab 快速切换无竞态防护；"全部已读"只标记已加载条目
- 文件：`pages/notification/index.vue:156-163,185-195`
- 问题：`switchTab` 无 requestId，快速点两个 tab 时先发请求的后返回会覆盖新 tab 数据（list 数据与高亮 tab 不一致）；`markAllRead` 用 `Promise.all` 逐条标记**当前已加载**的未读项后把角标清零，未加载页的未读实际未读（message 页用的专用 `remindApi.markAllRead()` 端点反而没在这页用）。
- 修复：加 requestId；改调 `remindApi.markAllRead()`。

### BUG-26 [P2] PostCard 收藏数显示的是转发数
- 文件：`components/PostCard.vue:142,203,209`
- 现有代码：`const collectNum = ref(props.content.forwardNum || 0)`
- 问题：🔖 旁的数字渲染 `forwardNum`（后端 Content 无 collectNum 字段），收藏数实际显示转发数；点赞数旁边又有独立的 🔄 转发数，同一数字出现两处。
- 修复：后端补 collect 计数字段；没有之前不要显示数字（仅显示图标状态）。

### BUG-27 [P2] formatImageUrl 拼接 OSS 缩略参数会破坏已带 query 的 URL；`includes('oss')` 匹配过宽
- 文件：`components/PostCard.vue:276-283`
- 问题：对任何包含 `oss` 子串（如含 "cross"/"loss" 的域名）或已带 `?signature=...` 的 URL 追加 `?x-oss-process=...`，轻则参数失效，重则覆盖签名参数导致图片 403。
- 修复：解析 URL 后判断（`url.includes('?') ? '&' : '?'`），并用 `new URL(...).hostname.endsWith('aliyuncs.com')` 精确匹配。

### BUG-28 [P2] 动态页搜索框跳搜索页携带 `keyword` 参数，搜索页根本不读取
- 文件：`pages/dynamic/renderers/SearchBarBlock.vue:45`；对照 `pages/search/index.vue:365-372`（useLoad 只处理 `tab` 参数）
- 问题：用户在搭建页搜索后进入搜索页，关键词未自动执行搜索，需重新输入。
- 修复：search 页 useLoad 读取 `options.keyword` 并调用 `handleSearch`。

### BUG-29 [P2] 活动列表渲染块的报名姓名恒为"匿名"（读取不存在的 storage key）
- 文件：`pages/dynamic/renderers/ActivitySignupListBlock.vue:65`
- 现有代码：`name: (Taro.getStorageSync('userInfo') as { nickname?: string })?.nickname || '匿名'`
- 问题：auth store 持久化 key 是 `feige-auth`，`userInfo` 从不存在 → 主办方报名名单里所有人姓名都是"匿名"（`SignUpRequest.name` 是 `@NotBlank`，空串会被替换成匿名而不是报错，静默产生脏数据）。
- 修复：`useAuthStore().user?.nickname` 取值。

### BUG-30 [P2] PlateGridBlock 关注按钮：忽略后端返回值且初始 joined 未知，可能反向取关
- 文件：`pages/dynamic/renderers/PlateGridBlock.vue:58-67`；`contentApi.toggleJoinPlate` 返回 `boolean`（后端为 toggle 语义）
- 问题：`item.joined` 初始恒 undefined（Plate 实体无 joined 字段），按钮永远显示"关注"；已加入板块的用户点击后服务端执行的是"退出"，而前端 `item.joined = !item.joined` 把它显示成"已关注"——状态完全相反。
- 修复：`item.joined = await contentApi.toggleJoinPlate(id)`，并以服务端状态为准；初始态需后端提供。

---

## 复核说明（已排除的疑似项）

- **日期解析**：后端 `LocalDateTime` 无自定义序列化器（`spring.jackson.date-format` 只作用于 `java.util.Date`），实际输出 ISO 带 `T` 格式，微信 iOS `new Date()` 可解析 —— chat/message/PostCard 的相对时间不构成 iOS Invalid Date bug；仅 VotePanel 的 `replace(/-/g,'/')` 会把 ISO 串拼坏（BUG-31 已并入 VotePanel… 见下注）。
  - 注：VotePanel `isExpired`（`VotePanel.vue:54`）对 ISO 格式 `2026-01-01T10:00:00` 执行 `replace(/-/g,'/')` 后得到 `2026/01/01T10:00:00` → Invalid Date → `NaN < Date.now()` 恒 false →"已截止"永不出现、截止后按钮仍可点（服务端会拒绝）。鉴于其依赖序列化格式假设，归入本条备注，不计独立序号。
- **`handleModerateDelete` 之外**的 showModal 用法（unfollow/block/recall/delete 会话）均正确检查了 `res.confirm`。
- **发布图片上传**失败计数、视频互斥、草稿防抖与卸载清理、chat/search/dynamic/index 的 requestId 竞态防护均已正确实现。
- **核心层**（core.ts 401 刷新/写请求不重试、oss.ts）不属本次范围，未发现由 pages/components 放大的新问题。
- report 页同时兼容 `contentId` 与 `targetId` 参数，content-detail 的两个举报入口参数无冲突。

---

## 已覆盖文件清单

**app 层（3）**：app.ts、app.config.ts、app.vue

**components/（17）**：CustomNavBar.vue、EmptyState.vue、FormValidator.vue、OnboardingOverlay.vue、PostCard.vue、PostCard.spec.ts、PostCard.render.spec.ts、PostCard-supplement.spec.ts、PrivacyPopup.vue、PullRefresh/index.vue、ShareButton.vue、Skeleton.vue、ToastContainer/index.vue、Transition.vue、VotePanel.vue、VotePanel.spec.ts、components.spec.ts

**pages/ 根（21 页面 + 18 config）**：chat-list/、chat/、choose-plate/、content-detail/、dynamic/、edit-profile/、error/、index/、login/、message/、mine/、my-fans/、my-follow/、my-posts/、notification/、publish/、search/、settings/、user-home/、vote/ 各自的 index.vue 与 index.config.ts（全部读取）

**pages/dynamic/renderers/（57）**：LayoutRenderer.vue、rendererMap.ts、composables.ts、composables.spec.ts、UnknownBlock.vue、TextBlock、TitleBlock、ButtonBlock、RichTextBlock(+spec)、HtmlBlock(+spec)、ImageBlock、CarouselBlock、VideoBlock、ImageGroupBlock、GridBlock、DividerBlock、SpacerBlock、TabsBlock、CardBlock、FlexBlock、NoticeBlock、SearchBarBlock(+spec)、PostListBlock、ProductCardBlock、UserCardBlock、CountdownBlock、CouponBlock、RankingBlock、ActivityCardBlock、FloatButtonBlock、AdBannerBlock、StepGuideBlock、DataStatsBlock、WeatherBlock、ProgressBarBlock、ProgressRingBlock、ProgressBlocks.spec、StatCardBlock、IconListBlock、ContactCardBlock、TagCloudBlock、GradientHeaderBlock、QrcodeDisplayBlock、ErrandListBlock、LotteryWheelBlock、ClockInCalendarBlock(+spec)、RatingCardBlock(+spec)、RewardListBlock、ExchangeGridBlock、WalletCardBlock、SignCalendarBlock(+spec)、SevenDayEntryBlock、VipCardBlock、InvitePosterBlock、ScheduleTableBlock(+spec)、PlateGridBlock、ChatEntryBlock、AiChatEntryBlock、RiderRankingBlock、SecondhandListBlock、PartyListBlock(+spec)、ActivitySignupListBlock、DynamicNumericSettings.spec

**交叉核实用（非缺陷范围）**：services/api/{core,content,comment,social,user,chat,payment,oss,search,remind,auxiliary,activity,secondhand,errand,party,wallet,userLevel}.ts、stores/{auth,theme}.ts、后端 ContentController / Content / CommentPublishDTO / ContentPublishDTO / Comment / CommentController / SearchController / SearchServiceImpl / UserController(UpdateProfileRequest/checkin/deleteAccount) / ChatController / Chat / Plate / AuxiliaryController / VoteServiceImpl / ActivityController(SignUpRequest) / AdmireController / PlateController(my-plates) / WalletController / application.yml(jackson)
