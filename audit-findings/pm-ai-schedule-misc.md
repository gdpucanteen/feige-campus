# PM 产品审查报告：AI 助手 / 课程表 / 评分 / 跨校广场 / 消息通知 / 个人中心

- 审查基线：当前 HEAD（r16/r17/v2-d5 两轮修复之后，所有"已知 BUG-x"均以修复后状态为前提）
- 对标：主流 AI 助手 App（对话体验）、WakeUp/超级课程表、RateMyProfessors 式评分社区、一流 App"我的"页
- 结论预告：**两轮修复解决了大量"字段错配/必失败"级缺陷，功能骨架已通，但产品完成度仍停在 MVP**——六个模块共同的最大短板是：① AI 无多轮/无会话持久化；② 跨校广场后端无 cross 分支（切校无效）；③ 课表无今日高亮/无提醒/无冲突检测；④ 评分双入口双制式且无"我的评价"；⑤ 通知无执行者头像与摘要、点击映射两页互相矛盾；⑥ "我的"页 22 项菜单平铺无资产聚合。全模块无一处 onShareAppMessage 分享卡片。

---

## 1. 现状地图（逐项 + 文件:行）

### 1.1 AI 聊天（apps/mini-program/src/package_ai/pages/ai-chat/index.vue + AIController/CozeService）

| 对标项 | 状态 | 现状 |
|---|---|---|
| 流式输出 | 已具备 | SSE 双端实现：微信 `enableChunked+onChunkReceived`、H5 `fetch+ReadableStream`，UTF-8 增量解码含跨 chunk 多字节修复（index.vue:49-219）；后端 Coze v3 delta 转发（CozeServiceImpl.java:138-175） |
| 打字机观感 | 部分 | delta 直接拼接即有流式效果，但无光标动画；"思考中..."是独立气泡而非回复气泡内态（index.vue:8,114） |
| 可中断 | 部分 | 仅页面卸载 abort（index.vue:87-90）；**发送中无停止按钮**，用户只能等待或退出页面 |
| 重发/重新生成 | 缺失 | 失败仅把错误文案写进气泡（index.vue:227-248），无重试按钮 |
| 多轮上下文 | 缺失 | 前端只发当前输入（index.vue:178,197-203）；后端 GET 只收 `message` 单参（AIController.java:190-229）；Coze `additional_messages` 只放当前一条（CozeServiceImpl.java:104-115）。`auto_save_history=true` 但未回传/复用 conversation_id，**多轮上下文实际不存在** |
| 历史会话列表/恢复 | 缺失 | `messages` 仅内存态，退出即丢；后端无 conversation 表、无任何 list API（全仓 grep 证实仅 CozeServiceImpl 提及 conversation） |
| 积分余额/消耗提示 | 缺失 | `aiApi.getToken()` 已定义（services/api/ai.ts:5）但聊天页不展示余额、发送前无"本次消耗 2 积分"提示；用户只在被扣后收到 70001 充值引导（index.vue:92-94,239-246） |
| 预置 prompt/角色/开场建议 | 缺失 | 仅一句固定欢迎语（index.vue:29） |
| 错误与降级 | 已具备（较好） | 未提供服务的分支全额退积分（CozeServiceImpl.java:74-99,177-208）；限流 30s/次（:84-92）+ @RateLimit 10/min（AIController.java:192）；70001/401/JSON 错误体透出（index.vue:92-103,224-252） |
| AI 生成标识 | 已具备 | `ai-label` SSE 事件 + 页面底标（AIController.java:214-222；index.vue:141-147,10） |
| Markdown/代码块渲染 | 缺失 | 消息体纯 `<text>` 渲染（index.vue:6） |
| 深链分享 | 缺失 | 无 onShareAppMessage/useShareAppMessage |
| 输入体验 | 部分 | 单行 `input`（index.vue:12），后端限 2000 字符（AIController.java:205）但前端无字数计数、不支持换行 |

### 1.2 课程表（apps/mini-program/src/package_schedule）

| 对标项 | 状态 | 现状 |
|---|---|---|
| 周视图交互 | 部分 | 7列×12节静态网格（schedule/index.vue:20-41）；周次仅 `‹›` 按钮（:6-12），**无左右滑动手势**；表头只有"一二三..."**无日期数字、无今日列高亮** |
| 课程色块 | 已具备 | 本地色板+后端 courseColor 双保险（schedule/index.vue:85-99） |
| 课程详情 | 部分 | 点击弹 `Taro.showModal` 系统弹窗（:172-199）；**"删除"藏在 cancel 按钮**（cancelText=删除，:179-180），交互反直觉；无编辑入口（后端本就无 course/update，r16 BUG-27 时把前端编辑分支删了） |
| 教务导入 | 已具备 | 验证码会话+RSA 加密密码（edu-system/index.vue:79-133）；Excel 备用通道（:135-168）。**院校副标题硬编码"广东药科大学·正方教务"**（:9），与"切换学校"产品能力冲突 |
| 手动添加 | 已具备 | 多时间段/颜色/起止周（add/index.vue） |
| 冲突提示 | 缺失 | 前端循环 `courseAdd` 无重叠校验（add/index.vue:114-135）；后端 `addCourse` 直存不查重（CourseTableServiceImpl.java:68-85） |
| 设置（节次时间/周起始） | 部分 | 节次时间编辑/增删/学期起始周一生效于"回到本周"换算（settings/index.vue:124-164,213-233；schedule/index.vue:126-170）；但**仅本地存储**（:215-223 注释自认），换设备即失；**课表网格不消费节次时间**（网格只显示节次序号 schedule/index.vue:28-30），且网格硬编码 12 节 vs 设置默认 8 节，两处不一致 |
| 课程提醒 | 缺失 | package_schedule 全目录 grep 无 remind 引用；后端 Remind type 枚举（1-8）无课程类型 |
| 时间表管理页 | 半成品 | time-schedule/index.vue:62-64 列表硬编码仅"默认时间表"一条 mock，"使用"按钮只做本地布尔翻转（:70-74），无真实多时间表能力 |
| 小组件级信息密度 | 缺失 | 无"今日课程"聚合卡、无导出图片、首页无课表捷径 |
| 课程评价（schedule 内） | 已具备（基本流） | 搜索双通道（course 名走 objectList 分页 / teacher 走 /v1/rating/search，reviews/index.vue:85-117）；五维文字评价拼进 comment（review-add/index.vue:88-91） |

### 1.3 评分（package_rating + package_schedule/reviews，后端 RatingService/Controller）

| 对标项 | 状态 | 现状 |
|---|---|---|
| 对象列表检索 | 部分 | 分类→对象→详情三级导航完整（category-list/object-list/object-detail）；搜索仅 objectName LIKE + search(description)（RatingServiceImpl.java:91,334-337）；**无排序选项**（后端固定 orderByDesc(ratingCount)，:92,110）；object-list 页 loadMore 为空操作（object-list/index.vue:90） |
| 评分维度 | 部分（制式打架） | review-add 用 **1-10 picker**（review-add/index.vue:59），object-detail 用 **5 星 UI**（object-detail/index.vue:23-26），后端限 0-10（RatingServiceImpl.java:154）→ 5 星提交的 1-5 分会**系统性拉低均值**，与 1-10 制评价混在同一 averageScore 里 |
| 标签化评价 | 缺失 | 无 tag 云；维度仅以"【课程难度】xxx"文本行存于 comment（review-add/index.vue:88-91） |
| 点赞/点踩 | 已具备（后端强）/部分（前端态） | 后端 CAS 赞踩互斥完备（RatingServiceImpl.java:215-314）；但 scoreList **不返回当前用户是否已赞**，前端 `liked:false` 起步本地模拟（review-detail/index.vue:84-88），与 v2-d5 已记录的 V2-11 评论同类问题；object-detail 点赞无状态且整页刷新（object-detail/index.vue:130-136） |
| 我的评价管理 | 缺失 | 无 GET /v1/rating/my、无评分修改/删除（rate 对重复评分直接拒绝，RatingServiceImpl.java:167-182）；mine 页无入口 |
| 防刷分 | 部分 | 唯一约束兜底 + @RateLimit(10/60s)（RatingController.java:124）；无评价内容机审（内容域有 moderation，评分域未见接入）；无同 IP/设备聚类 |
| 教师实体 | 缺失 | 教师名塞在 `description="任课老师：xxx"` 字符串里（review-add/index.vue:104-108 注释自认），无法做教师维度聚合页（RMP 核心对象模型） |
| 分享海报 | 已具备 | 668 行 canvas 导出，r16 BUG-38 修复后用真实评价列表统计分布（share-poster/index.vue:101-104,184-188） |

### 1.4 跨校广场（package_cross，后端 ContentController.getHomeContents）

| 对标项 | 状态 | 现状 |
|---|---|---|
| 跨校浏览（核心卖点） | **缺失（后端）** | `getHomeContents` 的 requestType 仅实现 follow/hot/recommend/essence（ContentServiceImpl.java:291,337,345,356），**无 cross 分支**且 schoolId 锁死 JWT（ContentController.java:106-108）；square 页发 `requestType:'cross'`（square/index.vue:89）实际落回本校内容，页面被迫挂常驻黄色提示条"跨校浏览需后端支持"（square/index.vue:10）；切校事件链路（school-list → eventCenter → square 刷列表，:73-83）是**空转** |
| 信息流密度 | 部分 | 单列文本卡，无首图缩略、无置顶/加精/热标（square/index.vue:12-30）；帖子 title/contentText 截 80 字 |
| 话题/板块组织 | 缺失 | square 无板块/话题筛选入口（发帖支持 plateId 但列表不筛）；后端 /hot-topics、/topic、/plates 均已存在未接入 |
| 互动 | 部分 | 点赞/评论可用（detail/index.vue:53-67）；**转发按钮只调 showShareMenu**（:179-181），未调 /v1/content/{id}/forward 计数、无 onShareAppMessage |
| 跨校身份展示 | 部分 | 卡片统一"匿名"+本校徽章（square/index.vue:17-18）；详情页作者资料/关注按钮是亮点（detail/index.vue:135-146） |
| 发布体验 | 部分 | 文本+9图（publish/index.vue:64-103）；**无标题字段**（ContentPublishDTO 有 title）、无话题选择、无匿名开关（主站发布 DTO 已支持 isAnonymous/topicTags，ContentController.java:66-79）；上传中断/失败无草稿暂存 |
| 评论 | 已具备 | 主楼/回复/子回复、点赞切换语义已修（comments/index.vue:129-181）；评论者恒匿名（实体无昵称，r16 BUG-15 注释） |

### 1.5 消息/通知（pages/message、pages/notification，后端 RemindService/Controller）

| 对标项 | 状态 | 现状 |
|---|---|---|
| 通知分类 | 已具备 | message 页 私信/通知双 tab（message/index.vue:6-21）；notification 页 全部/点赞/评论/关注/@我（notification/index.vue:84-90），服务端过滤走 /v1/remind/type（RemindController.java:55-66） |
| 已读管理 | 已具备 | 单条 CAS 已读、read-all、批量删除（RemindServiceImpl.java:48-124；message W1 选择模式 message/index.vue:127-160） |
| 点击直达来源 | 部分（**两页映射互相矛盾**） | message 页：type2→user-home、type3→chat-list、其余→content-detail（message/index.vue:280-288）；notification 页：type1→chat-list、type4→user-home、其余→content-detail（notification/index.vue:178-187）。同为"赞了我的内容"，message 页跳用户主页、notification 页跳帖子详情；type3（评论）在 message 页落到聊天列表属于明显错误；订单/支付类（5/6）不跳转 |
| 通知内容丰富度 | 缺失 | Remind 表只有 id/userId/type/state/fromUserId/relateId/时间（Remind.java:20-44），**无执行者昵称/头像/内容摘要**，前端只能显示"赞了你的内容"这类泛型文案+emoji（message/index.vue:244-258），信息密度远低于一流产品 |
| 免打扰 | 缺失 | 设置页仅全局消息通知 switch（订阅消息，settings/index.vue:78-82），无按类型开关/夜间免打扰 |
| 实时性 | 部分 | 30s 轮询未读数且页面隐藏即停（message/index.vue:198-206，做得对）；后端有 RemindWebSocketHandler 但通知页未接 |
| 骨架屏 | 部分 | notification 有 Skeleton（notification/index.vue:22-24），message 无 |

### 1.6 个人中心（pages/mine、pages/settings、package_misc 相关页）

| 对标项 | 状态 | 现状 |
|---|---|---|
| 信息密度与层级 | 部分 | 头部（头像/昵称/等级徽章/积分/升级进度）+成就徽章横滑+签到卡+内容三 tab（发布/收藏/点赞，带竞态防护）都已完成（mine/index.vue:5-303）；但 **22 项菜单无分组单列平铺**（menuItems，mine/index.vue:305-328），功能入口/资产/社区/服务混排，找"设置"要滚到底 |
| 资料编辑 | 已具备 | pages/edit-profile 存在，经 设置→编辑资料 可达；mine 头部本体不可点 |
| 钱包/积分/订单聚合 | 部分 | 积分在头部、AI 资源点余额只在 recharge 页、钱包在交易中心——**无"我的资产"聚合卡**；无统一订单列表入口（散落 exchange-records/clock-in-records 等） |
| 设置完整性 | 已具备（较好） | 暗色三态（theme store）、字号、通知开关、清缓存、版本号（settings/index.vue:59-104）；缺：语言切换入口（i18n 体系已在）、隐私设置、账号注销 |
| 客服反馈闭环 | 已具备 | 联系客服 + 意见反馈（类型/内容/联系方式/历史+官方回复展示，feedback/index.vue） |
| 新手引导 | 缺失 | 无任何引导层/首访浮层 |
| 相邻已知问题 | — | 资源点充值链路 V2-1（虚拟支付分支缺失）未闭环，属"我的-增值服务"页残留 P1（v2-d5-mini.md 已记录） |

### 1.7 通用基建

- **分享卡片：全缺失**。目标 6 模块及 package_misc grep `onShareAppMessage|useShareAppMessage` = 0 处；唯一分享动作是 detail 页 showShareMenu。
- **空态**：各页自绘 emoji+文案（评分、广场、兑换等），无统一 EmptyState 组件（仅 pages/content-detail 有 empty-state 样式未被分包复用）。
- **骨架屏**：Skeleton 组件存在，仅 schedule/mine/notification 接入；ai-chat/cross/rating/message 无。
- **错误态**：清一色 toast，无内联重试（除全局 pages/error）。
- **暗色模式**：mine/message/notification/settings 有暗色样式或 theme store；ai-chat/schedule/cross/rating 全部硬编码浅色（如 ai-chat index.vue:258 `.ai-page background #f5f5f5`），暗色下割裂。

---

## 2. 差距清单（P0/P1/P2，含改法与工作量）

> 工作量：S=<1 人天，M=1-3 人天，L=>3 人天。"改前端/后端"指主要改动面。

### P0（核心链路断链或对用户说谎）

| # | 差距 | 改动面 | 具体改法 | 工作量 |
|---|---|---|---|---|
| P0-1 | **AI 无多轮上下文**：每问独立，AI 助手名不副实 | 后端+前端 | ① 后端 `/v1/ai/chat/stream` 增加可选 `conversationId`（GET 参数或改 POST+JSON body）；CozeServiceImpl 请求体透传 `conversation_id`（Coze v3 支持续话），首次响应把 Coze 返回的 conversation_id 以 SSE `meta` 事件下发；② 前端保存 conversationId 随后续消息回传，发送时携带最近 N 轮兜底（服务端不可用时拼接历史文本）。契约：`SSE event:meta {conversationId}` + 现有 message/ai-label 事件 | M |
| P0-2 | **AI 会话不持久化**：退出页面即全部丢失，无历史列表 | 后端（为主）+前端 | 新表 `bbs_ai_conversation`（id/user_id/title/content/created_at）+ `bbs_ai_conversation_msg`；接口：`GET /v1/ai/conversations`（分页）、`GET /v1/ai/conversations/{id}/messages`、`DELETE /v1/ai/conversations/{id}`；CozeServiceImpl 流结束后落库；前端聊天页加历史抽屉（列表/恢复/删除），进入时默认恢复最近会话 | L |
| P0-3 | **跨校广场切校无效**：后端无 cross 分支，页面挂常驻"需后端支持"提示条，核心卖点不可用 | 后端+前端 | ContentController.getHomeContents 增加 `requestType=cross` 分支：从 JWT 鉴权但接受 `targetSchoolId` 参数（登录用户可浏览任何校的公开内容，仅本校可互动时再校验）；ContentService 新增 `getCrossContents(page,size,targetSchoolId)`；前端 square 页移除提示条、切校后按 targetSchoolId 拉流、详情页限制非本校互动（点赞/评论置灰） | M |
| P0-4 | **通知点击跳转错乱**（两页映射矛盾，type3 在 message 页跳聊天列表） | 前端 | 抽公共映射 `remindRoute(type, relateId, fromUserId)`（建议：1→chat、2/3→content-detail（relateId 为内容 ID 时）、4→user-home、5/6/8→对应订单页）；message/index.vue:272-288 与 notification/index.vue:170-188 共用；若 Remind.relateId 语义不一致（评论通知存的是 contentId 则无需后端改） | S |
| P0-5 | **评分双制式打架**：5 星页与 1-10 页写同一 averageScore，数据已互相污染 | 前端 | 统一 10 分制：object-detail 星级改 1-10 分（或 5 星×2 换算并注明"折合 10 分制"）；列表/详情均值展示保留 toFixed(1)；对已入库数据出一次换算说明公告（数据修复脚本可选） | S |

### P1（显著体验/能力缺失）

| # | 差距 | 改动面 | 具体改法 | 工作量 |
|---|---|---|---|---|
| P1-1 | AI 无停止/重发/复制 | 前端 | 流式进行中把"发送"按钮切为"停止"（调 streamTask.abort，index.vue:86 已有 abort 通道）；bot 气泡长按 ActionSheet：复制/重新生成（重新生成=用上一条 user 消息重发并替换该气泡）；失败气泡内联"重试"按钮替代纯错误文本 | S |
| P1-2 | AI 无余额展示/消耗提示 | 前端（可选后端） | 聊天页导航栏下方细条展示 `aiApi.getToken().balance`；首次发送前 toast/气泡提示"每次对话消耗 2 资源点"；余额<2 时输入区置灰+引导充值按钮。进阶：SSE 结束事件附 `{balance}` 免二次查询 | S |
| P1-3 | AI 输入单行、无字数、无 Markdown | 前端 | input→textarea（auto-height，上限 3 行展开）；右下角 `n/2000` 计数（对应 AIController.java:205 上限）；bot 消息接入 Markdown 渲染（仓库已有 sanitizeHtml，可配轻量 md 渲染器；代码块横向滚动） | M |
| P1-4 | 课表无今日高亮/日期表头/滑动切周 | 前端 | 表头改为"日期+周几"双行（由 semesterStartMonday 推算当周日期），今日列主题色高亮；网格外套横向 swipe（touchstart/move 判定阈值）翻周；非本周课程降透明度 40%（数据已在 getCourse 过滤，改为着色不过滤） | M |
| P1-5 | 课表无课程提醒 | 后端+前端 | Remind 增 type=9（课程提醒）；后端定时任务（每晨）扫描当日有课用户生成提醒，复用现有通知推送/轮询链路；schedule 设置页增"上课提醒"开关与提前分钟数（本地存 or 用户配置表）；course cell 显示时段（接 settings 的 periods） | L |
| P1-6 | 添加课程无冲突检测 | 前端+后端 | 前端提交前对 schedules 做周次×星期×节次重叠检测并高亮冲突项；后端 `addCourse` 返回体增 `conflict: List<CourseTable>` 字段（查询同 user 同 weekday 节段重叠），前端弹"存在时间冲突，仍要添加？" | S |
| P1-7 | 课程不可编辑 | 后端+前端 | 后端补 `PUT /v1/course/{id}`（归属校验同 deleteCourse，CourseTableServiceImpl.java:88-98 可复用）；schedule 课程详情弹层改半屏卡：编辑/删除/去评价三个显式按钮，替代 showModal-cancel-删除（schedule/index.vue:172-199） | M |
| P1-8 | 评分无"我的评价"管理 | 后端+前端 | 后端：`GET /v1/rating/my`（我的评分对象+我的评价列表）、`PUT /v1/rating/score`（存在则更新 score/comment 并重算 averageScore，复用 rate() 的聚合 SQL，RatingServiceImpl.java:187-192）；前端：mine 页加"我的评价"入口 + 评价可编辑页 | M |
| P1-9 | 评分/评论点赞态服务端不回传 | 后端+前端 | `/v1/rating/score/list` 增 `viewerLiked/viewerDisliked`（登录时 JOIN bbs_rating_like）；Comment 列表同增 `viewerLiked`；前端删除本地 liked:false 模拟（review-detail/index.vue:84-88、comments toggle），顺带闭环 V2-11 | M |
| P1-10 | 通知无执行者头像/摘要 | 后端+前端 | Remind 表增 `from_nickname/from_avatar/excerpt` 三列（创建时冗余写入，NotificationConsumer 持久化处补）；前端通知行渲染头像+「{昵称} 赞了你的帖子」+摘要引文；旧数据回退现泛型文案 | M |
| P1-11 | 广场转发无闭环 | 前端 | detail 页补 `useShareAppMessage`（标题=帖文截断，path=`/pages/content-detail/index?id=`，imageUrl=首图）；成功回调调 `POST /v1/content/{id}/forward`（端点已存在 ContentController.java:597-606）；转发按钮计数读 forwardNum | S |
| P1-12 | 发布页缺标题/话题/匿名 | 前端 | publish 页加标题输入（≤50）、话题选择器（接 /v1/content/hot-topics）、匿名 switch（DTO 已支持 title/topicTags/isAnonymous，ContentController.java:60-79）；发布失败本地暂存草稿（storage），再次进入恢复 | S |
| P1-13 | 评分入口/页面双轨 | 前端 | package_schedule/reviews（课程评价）与 package_rating（通用评分）二选一为主入口：建议保留 package_rating 为壳、reviews 的"按老师名搜索/写评价"能力并入 object-list/detail；mine 页菜单只留一个"评分系统" | M |
| P1-14 | 评价标签化 | 后端+前端 | UserRating 增 `tags`（JSON 数组，预置校园词表：给分好/作业多/点名…）；提交页 tag 多选+自定义；详情页聚合 tag 云（`SELECT tag, count` 聚合端点或前端本地聚合） | M |
| P1-15 | 骨架屏/空态/错误态不统一 | 前端 | 抽 `EmptyState.vue`（icon/title/action 插槽）与 `ErrorRetry.vue`；ai-chat/cross/rating/message 接入 Skeleton；失败态提供重试而非 toast | S |
| P1-16 | mine 22 项菜单平铺 | 前端 | 分四组：「我的资产」（钱包/积分兑换/增值服务/兑换记录）、「内容创作」（我的发布/关注/粉丝/收藏）、「校园服务」（跑腿/二手/组局/课表/AI/评分/广场/悬赏/热帖/板块/打卡/活动）、「设置与帮助」（认证/切校/设置/关于/反馈）；顶部加资产聚合条（积分+资源点+钱包三格） | S |

### P2（增强项）

| # | 差距 | 改动面 | 具体改法 | 工作量 |
|---|---|---|---|---|
| P2-1 | AI 预置角色/快捷 prompt | 前端 | 欢迎语下方横滑 chips（"写个请假条"/"高数题求解"/"四六级攻略"），点击填充输入框；后端 agentInfo 已有配置口（AIController.java:231-251）可扩展 roles 列表下发 | S |
| P2-2 | AI 回答深链分享 | 前端 | onShareAppMessage 分享单条问答卡片（path 带 messageId，后端 P0-2 落库后可只读回放页） | M |
| P2-3 | 首页"今日课程"卡 | 前端 | 首页顶部插卡片：读 operationApi.courseList 过滤今日+当前节次，无课隐藏；点击进课表（对标 WakeUp 小组件信息密度） | S |
| P2-4 | 评分对象排序选项 | 后端+前端 | `/v1/rating/object/list` 增 `sort=ratingCount|averageScore|createTime`；前端列表头加排序 tabs | S |
| P2-5 | 教师维度聚合 | 后端+前端 | 新表 `bbs_teacher`（school_id/name），评分对象关联 teacher_id；教师主页聚合其所有课程均分（RMP 核心模型）；存量数据从 description 正则回填 | L |
| P2-6 | 通知免打扰/聚合 | 后端+前端 | 用户配置表增 `remind_mute`（type→开关 JSON）；createRemind 前过滤；设置页出"消息通知偏好"分组 | M |
| P2-7 | 教务导入多校适配 | 后端+前端 | EduSystemService 按 school 路由适配器（正方/强智/URP），前端副标题改读学校配置（现为硬编码 GDPU，edu-system/index.vue:9） | L |
| P2-8 | 分享卡片全模块覆盖 + 新手引导 | 前端 | 课表（分享本周课表图）、评分海报（已有）外接 onShareAppMessage、广场/帖子/详情统一分享卡；首访三轮轻引导（storage flag 控制） | M |
| P2-9 | 暗色模式覆盖剩余模块 | 前端 | ai-chat/schedule/cross/rating/time-schedule/reviews 等页接入 theme store 的 CSS 变量（参照 mine 页 media query 方案） | M |
| P2-10 | 语言切换入口 | 前端 | settings 通用组加语言项（i18n 体系已在，仅缺入口与 locale 切换持久化） | S |
| P2-11 | 时间表管理页做实 | 后端+前端 | 或删除 time-schedule 页入口（当前 mock 单条+本地翻转，time-schedule/index.vue:62-74），或支持多套节次配置本地/云端多存 | S（删）/M（做实） |

---

## 3. UI/UX 专项建议

**AI 聊天（对标主流 AI 助手）**
1. 消息气泡长按菜单（复制/重新生成/举报）；流式时尾缀呼吸光标 `▍`。
2. 错误不再是气泡内死文本：内联"重试"chip，点击原地重发。
3. 顶部会话标题栏 + 左上历史抽屉（P0-2 后）；新会话按钮（清屏不删历史）。
4. 发送中输入框保留内容可编辑，"停止"按钮显著化（避免用户为中断而退出页面）。
5. 余额提示做成"余额条"而非 toast：`⚡ 剩余 58 点 · 每次对话 2 点`，点击直达充值。

**课程表（对标 WakeUp/超级课程表）**
1. 表头双行：`周一 9/8`；今日列整列浅色底+顶部圆点；"第 N 周·回到本周"做成胶囊。
2. 课程详情用半屏 BottomSheet（课程名/教师/教室/节次时间/周次范围 + 编辑/删除/评价），废除 showModal。
3. 色块显示三要素：课名/教室/周次标记（如 `1-16周` 角标）；当前正在上的课加高亮描边。
4. 设置页与课表联动可视化：网格左侧加时间列（08:20 等，读本地 periods），解决"12 节 vs 8 节"两套口径。
5. 空课表引导：无课程时网格中央展示"教务导入/手动添加/Excel 导入"三卡片而非裸 FAB。

**评分（对标 RateMyProfessors）**
1. 对象详情头部加评分分布直方图（share-poster 已有 buildDistribution，搬回详情页复用）。
2. 评价卡片：分数徽章+tag 云+赞踩；" most relevant"排序（赞数）默认。
3. 写评价流：先选对象（带搜索联想）再打分，避免现在 FAB 直入导致"新课程"误创建（createObject 无去重，同名课程可被反复创建）。
4. 教师名独立字段化前，至少在列表卡把 description 前缀"任课老师："解析成徽章展示。

**广场**
1. 卡片带首图（mediaUrls 已解析），双列瀑布流可后置；先做"板块/话题"筛选条（后端能力已齐）。
2. 移除常驻黄条（P0-3 落地后），切校状态做顶部 school pill 常驻。
3. 评论输入框固定底栏已有，补：点击回复时自动聚焦 + 键盘 follow（adjust-position）。

**消息/通知**
1. 通知行三元素：执行者头像 + 动作词+对象摘要 + 相对时间；同类聚合计数（"等 3 人赞了你"）。
2. 未读 tab 徽章与列表联动已具备，补：进入 tab 自动滚动到首条未读。
3. 免打扰入口收进"消息通知偏好"分组，避免与系统订阅消息 switch 混淆。

**个人中心**
1. "我的"页信息架构：头部（身份+资产条）→ 签到/徽章（合并为一张娱乐卡）→ 四组菜单（P1-16）→ 内容三 tab。
2. 头部整卡可点进资料页；积分数字点击直达兑换中心，资源点点击直达充值。
3. 反馈入口在设置与"关于"双保留，但 mine 菜单组内保留一个即可，减少重复项。

---

## 4. 后端缺失能力汇总（接口契约级）

1. **AI 会话**：`POST /v1/ai/chat/stream`（改 POST+JSON：`{message, conversationId?, history?: [{role,content}]}`）+ `GET /v1/ai/conversations?page&size` + `GET /v1/ai/conversations/{id}/messages` + `DELETE /v1/ai/conversations/{id}`；SSE 增 `event:meta {conversationId, balance}` 事件。
2. **跨校流**：`getHomeContents` 支持 `requestType=cross&targetSchoolId=`（登录态鉴权、目标校公开内容）；或独立 `GET /v1/content/cross?page&size&schoolId`。
3. **课程**：`PUT /v1/course/{id}`（编辑，现仅有 add/delete）；`POST /v1/course/add` 响应增 `conflicts[]`；课程提醒生成任务 + Remind type=9。
4. **评分**：`GET /v1/rating/my`；`PUT /v1/rating/score`（更新+重算均值）；`GET /v1/rating/object/list` 增 `sort`；`GET /v1/rating/score/list` 增 `page/pageSize/viewerLiked/viewerDisliked`（当前仅前 50 条一次性返回，RatingServiceImpl.java:199-202）；UserRating 增 `tags` 列。
5. **通知**：Remind 增 `from_nickname/from_avatar/excerpt` 列（写入侧 NotificationConsumer 补齐）；`PUT /v1/remind/settings`（按 type 免打扰开关）。
6. **评论**：列表项增 `viewerLiked`、（可选）脱敏昵称，替代前端本地模拟。
7. **已具备但前端未接**（非缺口，列为接线提醒）：`POST /v1/content/{id}/forward`（转发计数）、`GET /v1/content/hot-topics`、`GET /v1/content/topic`、`/v1/content/plates`（广场板块条）、`GET /v1/ai/token`（余额条）。

---

## 附：本次未重复计入的已知残留（前序报告已登记）

- V2-1 资源点充值虚拟支付分支缺失（recharge 页）
- V2-11 评论点赞计数漂移（本次以 P1-9 服务端回传 viewerLiked 方案根治）
- r16 BUG-38 后海报分布已走真实数据，但仅用于海报（本报告 UI 建议复用回详情页）
