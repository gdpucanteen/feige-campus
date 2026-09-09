# 产品审查报告：跑腿 / 组局 / 活动报名·签到·打卡 / 悬赏 / 抽奖

- 审查人：资深产品经理（PM 审查）
- 基准：当前 HEAD（两轮 bug 修复 r15 / v2-d5 之后）
- 对标：跑腿对标闪送 / UU 跑腿；组局对标闲鱼组局·同城活动；悬赏对标众包平台；抽奖对标微信抽奖助手
- 材料范围：`apps/mini-program/src/package_errand/`、`package_trade/pages/party/`、`package_misc/pages/{lottery,reward,clock-in,clock-in-records,activity-list,sign-up}`、`apps/admin/src/views/business/{activity,signup,clock-in,party,reward,lottery,invite-lottery,seven-day,errand,rider}.vue`、后端 `ErrandController` / `ErrandOrderServiceImpl` / `PartyController` / `PartyServiceImpl` / `SignUpServiceImpl` / `ClockInServiceImpl` / `RewardServiceImpl` / `LotteryServiceImpl` / `ErrandRiderController` / `RewardController` / `LotteryController` / `ActivityController` / `ClockInController` / 通知链路 `NotificationConsumer` / `RemindController`

---

## 1. 现状地图（逐项评级 + 文件:行）

评级：✅ 已具备 / 🟡 部分 / ❌ 缺失

### 1.1 跑腿（对标闪送 / UU 跑腿）

| 能力 | 评级 | 现状与出处 |
|---|---|---|
| 发单流程：标题/内容/取送地址/联系方式/费用 | 🟡 | 前端 `package_errand/pages/errand-publish/index.vue:5-14` 仅 6 个文本输入；后端 `ErrandPublishDTO.java:15-37` 支持 orderKind/orderImg/orderRemark，但前端未收集 |
| 发单流程：物品照片 | ❌ | DTO 有 `orderImg`（ErrandPublishDTO.java:31），errand-publish 表单无上传控件 |
| 发单流程：时效（截止时间） | ❌ | 详情页展示 `orderDeadline`（errand-detail/index.vue:15），但 `ErrandPublishDTO` 无该字段、发布表单无输入 → 恒为空，展示永远缺失 |
| 价格计算透明 | ❌ | 金额完全由发单者手填（errand-publish/index.vue:70-71 仅校验 >0），无里程/重量/时段计价、无小费加价、无平台费说明 |
| 接单大厅筛选（分类/距离/金额排序） | ❌ | `errand-list/index.vue:57` 仅 `page/pageSize/schoolId`；后端 `ErrandController.java:60-78` 支持 `orderKind` 参数但前端无任何筛选 UI；无排序（固定 createTime DESC，ErrandOrderServiceImpl.java:112）；订单无经纬度 → 距离排序不可行；列表卡片无"已接单"过滤外的状态冗余 |
| 订单状态可视化（时间线） | ❌ | 状态仅一个文本标签（errand-detail/index.vue:9，my-orders/index.vue:28-31）；无时间线组件。数据侧其实具备：accept 写 `startTime`、finish 写 `finishTime`、appeal 写 `appealTime`（ErrandOrderServiceImpl.java:145,213,361），纯前端可做 |
| 骑手接单 | 🟡 | 后端 CAS 接单 + 骑手资质校验完备（ErrandOrderServiceImpl.java:127-175）；但 **小程序端无骑手申请页**：`/v1/rider/apply`（ErrandRiderController.java:39）在 `apps/mini-program/src/services/` 中零引用 → 普通用户无法成为骑手，接单能力形同虚设 |
| 取件/送达凭证（照片） | ❌ | `accept` / `finish` 均无凭证上传（ErrandController.java:86-100）；表上仅有时间戳 |
| 双向评价 | ❌（后端半成品） | `rateErrand` 服务端已实现（ErrandOrderServiceImpl.java:479-558，含 Redis 幂等+评分联动），但 **无任何 Controller 暴露**（全仓 grep 仅测试类调用）；且语义单向（仅发布者评骑手）；无打赏（无 tip 端点） |
| 投诉/申诉流程 | 🟡 | 用户侧可申诉进入 APPEALING(7)（my-orders/index.vue:86-102 + ErrandController.java:123-133）；**管理端无仲裁工具**：`admin/errand.vue` 只有搜索+详情弹窗（admin errand.vue:60-97），申诉单无处理按钮；APPEALING 状态机可回退（ErrandOrderServiceImpl.java:71）但没人触发 |
| 取消/退款 | 🟡 | 发布者可取消（ErrandOrderServiceImpl.java:302-324）；已支付订单取消后 **无自动退款动作**（仅改状态）；超时 30 分钟自动取消 PENDING 单（:443-471）同样不退款 |
| 骑手端体验（保证金/资质展示/钱包） | 🟡 | 钱包+提现+收益排行完整（my-center/index.vue:104-206、ProfitRanking.vue、`/v1/wallet/*`、ErrandRiderController.java:71 排行）；但资质展示（审核状态/评分/接单量）无任何页面；保证金机制不存在；封禁仅在提现/接单时后端拦截 |
| 骑手/发布者联系 | ✅ | my-orders 提供跳转私聊（my-orders/index.vue:299-308，带 orderId 上下文） |

### 1.2 组局（对标闲鱼组局 / 同城活动）

| 能力 | 评级 | 现状与出处 |
|---|---|---|
| 组局发布：主题/详情/地点/时间/人数/性别限制 | ✅ | `party/publish/index.vue:5-93` 表单完整；后端 `PartyCreateDTO.java:14-37` + `PartyServiceImpl.createParty`（:49-61） |
| 组局发布：图片 | ✅ | OSS 上传 9 图（publish/index.vue:238-253） |
| 费用 / AA 收款 | ❌ | 前端无价格输入；`payType` 只是文本标签（'AA制'/'发起人'/'应邀人'，publish/index.vue:110-118）。后端 `Party.price` 字段存在（PartyCreateDTO.java:33-34，Controller:51-52 默认 0），但 **无报名支付链路**：`joinParty`（PartyServiceImpl.java:84-180）纯免费逻辑，`ensureSameSchool` 后直接 CAS 占位 |
| 报名（加入/退出/人数上限/性别限制） | ✅（免费部分） | 容量 CAS、性别校验、踢出后重加、唯一键兜底（PartyServiceImpl.java:86-180）；管理员视角确认/踢出（party/manage/index.vue:96-118） |
| 报名名单（参与方可见） | ❌ | `/v1/party/{id}/applicants` 仅创建者可看（PartyController.java:137-146 + checkCanViewApplicants）；**小程序详情页（party-detail/index.vue）根本没有"报名名单"入口**，连创建者也只有 manage 页可见 |
| 报名人信息展示 | ❌（已知遗留） | applicants 返回裸 `PartyJoin` 无昵称/头像，manage 页恒显示"用户+裸ID"（party/manage/index.vue:47-59 注释自证 BUG-17） |
| 签到核销 | ❌ | 组局无任何签到/核销接口与页面（对比 SignUp 模块的 checkIn 存在） |
| 结束与退款规则 | ❌ | 到期自动结束任务存在（autoEndExpiredParties，PartyServiceImpl.java:453-481），但无退款（本来没收钱）、无结束通知、无复盘 |
| 聊天群入口 | ❌ | party-detail 无群入口；`WeChatWorkServiceImpl` 有 group_join 弹窗能力但组局详情页未接入 |
| 详情页信息完整度 | 🟡 | party-detail/index.vue:5-16 不显示 images/payType/price/sexType/kindName/发布者，加入按钮不看 status/已加入态（一直显示"加入组局"） |
| 分享卡片 | ❌ | 组局列表/详情/发布均无 `useShareAppMessage`（全仓仅 content-detail 与 secondhand/detail 使用） |

### 1.3 活动报名 / 签到 / 打卡（对标活动行 / 群接龙）

| 能力 | 评级 | 现状与出处 |
|---|---|---|
| 报名表单（姓名/手机/备注） | ✅ | `package_misc/pages/sign-up/index.vue:41-78`；后端 `SignUpServiceImpl.signUp`（:69-127）含截止/重复/付费校验 |
| 付费报名（定金+防重复扣款） | ✅ | 先支付后报名、本地凭证防二次扣款（sign-up/index.vue:155-242）；后端 `hasPaidRecord` 校验（SignUpServiceImpl.java:87-97） |
| 名额进度条 | 🟡 | 只有文本 `currentCount/quota`（sign-up/index.vue:30-32、activity-list/index.vue:42），无进度条组件；满员态无提前提示 |
| 签到核销（二维码） | ❌ | 签到是用户自己点按钮调 `/check-in`（sign-up/index.vue:299-306 + SignUpServiceImpl.java:155-164）→ 无主办方核销码/扫码，**用户可提前自签**，防作弊缺失 |
| 组织者视角管理（名单/核销/审批） | ❌（用户侧） | 报名名单接口 `/v1/activity/{id}/participants` 存在（ActivityController.java:220-221）但小程序无页面；管理后台有只读名单（admin signup.vue:358-368） |
| 打卡连续性展示 | 🟡 | clock-in-records 仅平铺"第 N 天"列表（clock-in-records/index.vue:15-25）；无日历/连续天数/进度环/剩余天数 |
| 打卡资金链路 | ✅ | 分布式锁防同日多打、支付回调确认、奖励 CAS 发放+重试队列（ClockInServiceImpl.java:121-540）质量较高 |
| 打卡激励透明度 | 🟡 | 列表显示费用/奖励（clock-in/index.vue:31-38），但规则（断签怎么办、奖励何时发）无说明文案；`handleClockIn` 免费打卡直接跳发帖页（:116-118），打卡与发帖的绑定关系对用户不可见 |
| 管理端打卡视图 | 🟡 | admin clock-in.vue 仅列表+结束（:7-27）；无参与人数、无打卡明细、无创建入口（后端 `/activity/create` 标注管理员可用，ClockInController.java:38） |

### 1.4 悬赏（对标众包平台）

| 能力 | 评级 | 现状与出处 |
|---|---|---|
| 悬赏大厅 | 🟡 | `package_misc/pages/reward/index.vue:60-62`：拉首页内容流后**前端过滤** `haveReward===1`（后端无悬赏列表接口，BUG-24 注释自证），分页语义错误（每页过滤后条数不定）；卡片不显示赏金额度 |
| 赏金托管（资金流） | ❌ | `rewardNumber` 为积分/次数语义、无资金流转（adminSettleReward 注释自证，RewardServiceImpl.java:187-188）；发悬赏不扣费、结赏不打款 → 无托管 |
| 接单/交付/验收流程 | 🟡 | 有"指定回答领取→完成"两步（claim/finish，RewardController.java:51-62，CAS 实现 RewardServiceImpl.java:112-168），但接单者完全被动（由发单者指派 comment），无"报名接单"动作 |
| 超时处理 | ❌ | Reward 无 deadline 字段、无超时自动退/关闭任务 |
| 管理端 | 🟡 | admin reward.vue 有审核（不改状态）+ 结赏（reward.vue:91-113）；无取消/退赔操作 |

### 1.5 抽奖（对标微信抽奖助手）

| 能力 | 评级 | 现状与出处 |
|---|---|---|
| 参与方式 | 🟡 | 抽奖挂帖子（contentId 一帖一抽，LotteryServiceImpl.java:56-69）；抽奖页 LotteryPage 依赖路由参数 lotteryId/contentId（lottery/index.vue:67-71），但从帖子详情到抽奖页的入口链路未验证完整；无分享裂变条件（joinCondition 字段创建时存储但参与逻辑不校验，LotteryServiceImpl.java:78） |
| 开奖公平性公示 | 🟡 | SecureRandom 洗牌（:233-235）+ CAS 开奖锁（:197-207）技术公平；但无开奖算法公示、无参与名单快照哈希、开奖仅创建者手动触发（无自动到点开奖）；中奖名单仅 `/prizes` 端点返回奖项维度（LotteryController.java:89-90），admin 弹窗只看奖项计数（lottery.vue:36-43） |
| 奖品发放/核销 | ❌ | 中奖只改 `isWinner=1`（LotteryServiceImpl.java:255-264）；无领奖/核销码/发货记录/过期作废 |
| 参与名单查询 | ❌ | 用户端无"已参与 N 人"名单接口（仅 currentParticipants 计数）；lottery 页不展示参与人数与截止时间倒计时 |
| 管理端 | 🟡 | admin lottery.vue 可代开奖/取消/看奖项（:109-140）；invite-lottery.vue（邀请码抽奖）与 seven-day.vue（七日情侣）为纯只读名单页 |

### 1.6 通用体验

| 能力 | 评级 | 现状与出处 |
|---|---|---|
| 空态 | 🟡 | 各页均有手写空态（如 errand-list:16、errand-detail:23-28、my-orders:71-75）；已有统一 `components/EmptyState.vue` 但这些页面未复用 |
| 骨架屏 | 🟡 | `Skeleton.vue` 仅 party 的 my-joins/my-posts/search 使用（grep 确认）；errand-list/detail、party-detail、lottery、reward 均为纯文字"加载中..." |
| 错误态/重试 | ❌ | 所有页面 catch 后只 `showToast('加载失败')`，无错误态 UI + 重试按钮；errand-detail 失败后 detail=null 会误显示"订单不存在"空态（errand-detail/index.vue:64 catch 后未区分错误与不存在） |
| 分享卡片 | ❌ | 跑腿/组局/抽奖/活动/悬赏五条业务线全部无 `onShareAppMessage`；已有 `ShareButton.vue`、`useShareCenter.ts`、`useShareCard.ts`（Canvas 海报）基建未接入 |
| 消息通知闭环 | ❌（基建齐、未接） | 通知管道完整：`NotificationConsumer` 支持 ERRAND(8)/ORDER_STATUS(5)/SYSTEM(7) + WS 推送 + 微信订阅消息（NotificationConsumer.java:73,95-150）；`/v1/remind/*` 列表/已读齐全（RemindController.java:27-84）。**但 `NotificationType.ERRAND` 全仓无生产者**（grep 零命中）：接单/完成/取消/申诉/被踢出组局/审批通过/中奖/奖励到账，对方均收不到任何通知，只能靠轮询刷新 |

---

## 2. 差距清单（P0 上线必备 / P1 / P2）

> 工作量：S ≤1 人日 / M 2-4 人日 / L ≥1 人周。改=前端 F、后端 B。

### P0（上线必备——不修则核心业务闭环断裂或资损/舆情风险）

| # | 模块 | 差距 | 端 | 具体改法 | 量 |
|---|---|---|---|---|---|
| P0-1 | 跑腿 | 用户无法成为骑手：`/v1/rider/apply` 无小程序入口，接单校验永远拒绝（ErrandOrderServiceImpl.java:166-167） | F | 新增 `package_errand/pages/rider-apply`（实名/手机/学号 + 申请状态展示）；my-center 增"成为骑手"入口；services/api 增 `riderApi.apply/info`；同时接 `/v1/rider/info` 在 my-center 展示审核状态与评分 | M |
| P0-2 | 跑腿 | 已支付订单取消/超时取消后不退款（ErrandOrderServiceImpl.java:302-324, 443-471）——资损与客诉 | B | cancelErrand / cancelExpiredOrders 中当订单存在 PAID PayRecord 时发起原路退款（复用 PaymentService 退款能力，参考 SIGNUP 退款路径）；APPEALING 仲裁退单同理 | M |
| P0-3 | 通用 | 状态变更零通知（见 1.6）：接单/完成/取消/申诉、组局审批/踢出、抽奖中奖、打卡奖励到账对方无感知 | B+F | B：在 ErrandOrderServiceImpl 的 accept/confirmFinish/cancel/appeal、PartyServiceImpl.updateJoinState、LotteryServiceImpl.drawLottery、ClockInServiceImpl.grantClockInReward 处调 `messageProducer.sendNotification(NotificationType.ERRAND / SYSTEM / ORDER_STATUS)`（消费端已支持，只缺生产者）；F：notification 页已有，验证跳转参数即可 | M |
| P0-4 | 组局 | 详情页无状态机：status=0/2 或已满员仍显示"加入组局"，已加入者无"退出"入口（party-detail/index.vue:14,46） | F | detail 拉取后按 `status!==1` / `numJoin>=num` 禁用按钮；增加 `partyApi.hasJoined` 判断（后端可复用 applicants 权限外新增轻量端点或让 detail 返回 joined 标记）+ 退出按钮调 `/leave` | S |
| P0-5 | 组局 | AA 制是假标签：无金额、无收款，用户预期"AA"却没人收钱（publish/index.vue:110-118） | F+B | 短期：把 payType 改为仅"免费/发起人请客/到店 AA（线下）"语义，隐藏"AA制"线上收款预期；中期：发布表单增 `price` 输入（DTO 已支持），join 时走统一支付（bizType=PARTY）+ `signUp` 式支付校验 | S(短期) |
| P0-6 | 跑腿 | 申诉无仲裁闭环：APPEALING 单无人处理（admin errand.vue 无申诉操作） | B+F | B：新增 `PUT /v1/admin/errand/{id}/arbitrate?result=refund\|finish`（走 updateErrandStatus 白名单 APPEALING→CANCELLED/FINISHED + P0-2 退款）；F：admin errand.vue 加"申诉中"筛选与仲裁按钮（refund/继续履行） | M |
| P0-7 | 活动报名 | 用户可自行"签到"，主办方无法核销（sign-up/index.vue:299-306） | B+F | B：`SignUpActivity` 增核销码字段（报名成功生成 6-8 位码），新增 `POST /v1/activity/{id}/verify {code}` 仅 ownerId 可调；F：sign-up 页已报名态展示核销二维码（前端 canvas 生成即可）；组织者侧后续 P1 | M |

### P1（体验与增长——上线后 1-2 个迭代内）

| # | 模块 | 差距 | 端 | 具体改法 | 量 |
|---|---|---|---|---|---|
| P1-1 | 跑腿 | 骑手评价接口未暴露（rateErrand 无 Controller） | B+F | B：`POST /v1/errand/{id}/rate {score,tags,content}` + `GET /v1/errand/{id}/ratings`；F：订单 FINISHED 后发布者弹评价（星+标签"准时/礼貌/迅速"）；详情页展示历史评价 | M |
| P1-2 | 跑腿 | 大厅无筛选/排序（orderKind 后端已支持） | F | errand-list 顶部加分类 chips（帮买/帮送/代取/其他）+ "金额↑/最新"排序切换；后端 list 增 `sort` 参数（B-S 配合） | S |
| P1-3 | 跑腿 | 订单时间线缺失（数据字段已齐） | F | errand-detail 增 Steps 组件：发布→支付→接单(startTime)→完成(finishTime)/申诉(appealTime)；空字段置灰 | S |
| P1-4 | 跑腿 | 发布表单不收集 orderKind/orderImg/截止时间 | F | publish 表单加分类选择、图片上传（ossApi.uploadImage 复用 party 页）、"时效"picker → 提交字段补齐 | S |
| P1-5 | 通用 | 五大业务全无分享 | F | 在 errand-detail / party-detail / sign-up / lottery / content-detail(悬赏) 接 `useShareAppMessage`（复用 useShareCard Canvas 海报）；`ShareButton.vue` 已有 | M |
| P1-6 | 组局 | 报名人列表无昵称/头像（BUG-17 遗留，manage/index.vue:47-59） | B+F | B：`GET /{id}/applicants` 联表 user 返回 `PartyApplicantVO{nickName,headimgUrl,sex,joinTime,state}`；F：manage 页移除脱敏兜底；详情页加"已报名头像墙"（前 5 个头像） | S |
| P1-7 | 组局 | 详情页信息残缺（无图/无发布者/无分类/无性别限制） | F | party-detail 渲染 images 轮播、kindName、sexType、payType、发布者行（点击可跳 user-home） | S |
| P1-8 | 悬赏 | 无悬赏列表接口，前端过滤内容流（reward/index.vue:60-62）分页失真 | B+F | B：`GET /v1/reward/list?schoolId&state` 联 Content 返回含 rewardNumber 的列表；F：大厅改调新接口并显示金额徽标；顺带修分页 | M |
| P1-9 | 悬赏 | 无超时关闭/退款语义 | B | Reward 增 deadline + 定时任务：超时未 claim → state=3 已取消（若未来接资金托管则同步退） | S |
| P1-10 | 抽奖 | 无自动开奖、无领奖核销 | B+F | B：`drawLottery` 增定时触发（deadline 到点自动开，创建者关闭开关兜底）；新增 `LotteryRecord`（中奖记录+核销码）与 `POST /v1/lottery/prize/redeem`；F：lottery 页加截止倒计时、参与人数、中奖结果页 | L |
| P1-11 | 活动 | 组织者管理页缺失（用户侧） | F | 新增 `package_misc/pages/activity-manage`：报名名单（复用 participants 接口）+ 核销（P0-7 接口）+ 分享 | M |
| P1-12 | 打卡 | 无连续性可视化 | F | clock-in 页/记录页加 7 格日历 + 连续天数 + 进度环（数据 myRecords 已含 dayIndex/clockDate，纯前端） | S |
| P1-13 | 跑腿 | 骑手/接单者视角无"完成配送"动作的对称说明 | F+产品 | 现状"仅发布者可确认完成"（my-orders/index.vue:57 注释）对骑手不可见：骑手完成送达后应有"通知发布者确认"按钮（走 P0-3 通知）+ 文案解释，避免骑手以为可单方面完成 | S |
| P1-14 | 通用 | 错误态无重试 | F | errand/party/lottery/reward 列表与详情 catch 区分 404 vs 网络：网络错误渲染 `EmptyState` 变体 + 重试按钮；errand-detail 修复"加载失败被显示为订单不存在"（errand-detail/index.vue:64） | S |

### P2（锦上添花 / 长期）

| # | 模块 | 差距 | 端 | 具体改法 | 量 |
|---|---|---|---|---|---|
| P2-1 | 跑腿 | 无取送凭证照片 | B+F | accept/finish 端点增可选 `evidenceImg` 上传；详情时间线展示 | M |
| P2-2 | 跑腿 | 无距离/定位（订单无经纬度） | B+F | 发布接入 `chooseLocation`（app.config.ts:179 已声明权限）存 lat/lng；大厅按距离排序（需 MySQL 地理或 ES） | L |
| P2-3 | 跑腿 | 无打赏 | B+F | `POST /v1/errand/{id}/tip`（小额支付直接入骑手钱包）；详情完成态展示打赏入口 | M |
| P2-4 | 组局 | 无聊天群入口 | F+B | 详情页加"进群"按钮 → 既有 `group-code` 页（package_misc/pages/group-code）；后端提供群码下发 | S |
| P2-5 | 组局 | 签到核销 | 同 P0-7 模式扩展到 Party | M |
| P2-6 | 悬赏 | 接单者主动"应答"模式（对标众包抢单） | B+F | 新增 RewardClaim 表（rewardId,userId,state），发单者从应答者中选定；替代现在"指派任意评论" | M |
| P2-7 | 抽奖 | 开奖公示（种子/名单快照哈希） | B | 开奖时持久化参与者 ID 排序哈希 + 时间戳，详情页展示供校验 | S |
| P2-8 | 抽奖 | joinCondition（邀请条件）参与校验 | B | participate 前校验（如需邀请 N 人），当前字段仅存储 | S |
| P2-9 | 通用 | 空态/骨架统一 | F | errand/reward/lottery/party-detail 换用 `EmptyState.vue` + `Skeleton.vue` | S |
| P2-10 | 管理端 | signup.vue 创建活动无地点/起止时间（DTO 无字段，admin signup.vue:173 注释） | B+F | SignUpActivity 增 activityTime/location 字段，前后台表单+列表补齐 | M |
| P2-11 | 管理端 | 打卡管理无参与数据/明细（clock-in.vue 仅列表） | F+B | 复用 `/v1/clock-in/all-records`（ClockInController.java:132-133）加参与者弹窗；创建打卡活动表单补齐 | S |
| P2-12 | 跑腿 | orderPayNumber 在 ErrandPublishDTO 中可由客户端传入（ErrandPublishDTO.java:35）——支付单号应服务端回写 | B | DTO 移除该字段，由支付回调回写订单 | S |
| P2-13 | 抽奖 | invite-lottery / seven-day 管理页无操作能力（只读名单） | 产品决策 | 明确是否需要代开奖/补发；若运营侧够用则维持只读 | S |

---

## 3. UI/UX 专项建议（结合现有 theme）

现有设计语言：主色 `#4F46E5`（indigo，tabBar/app.config.ts:144、theme.json dark `#6366F1`）、金额红 `#ff4d4f`、组局橙色 `#ff6b35`（party manage）、跑腿金色渐变卡（my-center profit-card）、暗色适配仅 my-orders/my-center/ProfitRanking 有。基于此：

1. **统一品牌色**：errand-detail 的按钮/状态色已是 #4f46e5，但 lottery 页整页红渐变（#ff6b6b→#ee5a6f）、reward FAB 红、组局橙——建议抽奖页保留"喜庆红"为唯一例外，悬赏 FAB 改主色或金色（与跑腿钱包呼应"赚钱"心智）。
2. **暗色模式补齐**：theme.json 已声明 darkmode（app.config.ts:140），但 errand-list/detail/publish、party 全系列、lottery、reward 均无 `prefers-color-scheme` 覆盖——暗色下白卡片刺眼。优先补 party 与 errand（参照 my-orders/index.vue:536-546 的做法），或抽公共 SCSS mixin。
3. **状态色规范**：订单状态 chip 六色定义散落且各页不一致（my-orders/index.vue:386-391 定义了完整 6 态配色，errand-list 的 state 无底色）。建议抽 `<StateTag :state>` 共享组件，统一 0/1/2/5/7/10 语义色。
4. **时间线组件**（P1-3）：建议纵向 Steps：节点=发布→支付→接单→送达→完成，异常分支（申诉/取消）用红色节点；图标沿用现有 emoji 风格（📍⏰👤）保持轻量，避免引入图标库增加包体。
5. **进度条组件**：报名名额（P1-12）、打卡进度、组局人数（numJoin/num）三处复用同一 `<ProgressRing/Bar>`；组局列表卡片的 `n/m` 文本徽标（my-joins/index.vue:26）可升级为迷你进度条。
6. **空态升级**：用现成 `EmptyState.vue` 统一插画+CTA（"去发布"按钮直接带跳转），替代目前"📦+灰字"的裸空态。
7. **底部操作栏模式**：party/publish 已有固定底栏（publish/index.vue:361-365 含 safe-area）；建议 errand-detail、party-detail、sign-up 统一采用"底部主操作 + 次操作（分享/联系）"布局，主按钮 #4f46e5、次按钮白底描边。
8. **防呆文案**：支付相关提示已做得较好（errand-publish/index.vue:55-63 的待支付兜底弹窗是正面样板），建议把"订单已保存为待支付…"的模式复制到打卡/抽奖等任何涉支付页面。

---

## 4. 后端缺失能力汇总（接口契约级）

| 能力 | 建议契约 | 说明 |
|---|---|---|
| 骑手评价暴露 | `POST /v1/errand/{id}/rate` body `{score:1-5, tags?, content?}` → `CommonResult<ErrandRating>`；`GET /v1/errand/{id}/ratings` → `List<ErrandRating>` | 服务层 `rateErrand` 已实现（ErrandOrderServiceImpl.java:479），仅缺路由与鉴权透传 |
| 申诉仲裁 | `PUT /v1/admin/errand/{id}/arbitrate?result=REFUND\|FINISH` | 走 `updateErrandStatus` 白名单（:66-72），refund 分支需联动退款 |
| 取消退款 | cancelErrand / 超时任务内：查 PayRecord(PAID) → 调 PaymentService 退款 | 无新接口，补资金动作 |
| 组局报名人 VO | `GET /v1/party/{id}/applicants` → `List<PartyApplicantVO{id,userId,nickName,headimgUrl,sex,state,joinTime}>` | 联表 user；manage 页与详情头像墙共用 |
| 组局是否已加入 | `GET /v1/party/{id}/joined` → `Boolean`（或 detail 响应增 `joined` 字段） | 修复详情页状态机（P0-4） |
| 组局付费报名 | `join` 前置：price>0 时要求 PayRecord(bizType=PARTY, relatedId=partyId, PAID)，参照 `SignUpServiceImpl.java:87-97` 的 `hasPaidRecord` 模式 | 契约复用统一支付 `POST /v1/pay/create` |
| 组局/活动核销 | `POST /v1/activity/{id}/verify {code}`（仅 ownerId）；Party 同构 | 核销码生成于报名成功时 |
| 组织者活动管理 | `GET /v1/activity/{id}/participants` 已存在（ActivityController.java:220）——需确认非管理员 owner 可访问；缺审批端点 `PUT /v1/activity/{id}/participants/{userId}/approve` | SignUpInfo.state 已有 0/1/2 语义 |
| 悬赏列表 | `GET /v1/reward/list?page&pageSize&schoolId&state` → `PageResult<RewardListVO{id,contentId,title,rewardNumber,rewardState,createTime}>` | 替代前端过滤（P1-8） |
| 悬赏超时 | Reward 增 `deadline` 列 + 定时任务置 state=3 | 对齐取消语义（RewardServiceImpl.java:185 已有"已取消"态） |
| 抽奖自动开奖 | 定时任务：deadline 已过且 state=0 → drawLottery（复用 CAS 锁） | 无新接口 |
| 抽奖中奖记录/核销 | `GET /v1/lottery/my-wins` → `List<{lotteryId,prizeName,redeemCode,status}>`；`POST /v1/lottery/prize/redeem {redeemCode}`（创建者/管理员核销） | 需新表 `lottery_win_record` |
| 跑腿通知生产 | 在 accept/confirmFinish/cancel/appeal 调 `MessageProducer.sendNotification(NotificationType.ERRAND, toUserId=对方, orderId)` | 消费端 `NotificationConsumer.handleErrandNotification`（:209-212 附近）已就绪 |
| 跑腿凭证 | accept/finish 请求体增可选 `evidence`（OSS URL），实体增列 | P2-1 |
| 移除客户端可控支付单号 | ErrandPublishDTO 删 `orderPayNumber`，改由支付回调回写 | P2-12 |
| 活动列表 state 全量 | `GET /v1/activity/list` 支持 `state=-1` 不过滤（当前 state<0 被强制为 0，前端被迫三路并发合并，activity-list/index.vue:98-100 注释自证） | 小改大收益 |
| 钱包"提现中"字段 | 提现流水缺处理中状态（my-center/index.vue:149-151 注释待后端补字段）：提现接口/流水 VO 增 `withdrawStatus` | 已有 TODO 标记 |

---

## 5. 结论摘要

- **资金与信任链路（P0）**：跑腿接单侧的核心漏洞（骑手申请无入口、取消不退款、申诉无仲裁）和组局"AA 制假收款"是上线前必须解决的四件事；通知生产者缺失（`NotificationType.ERRAND` 零生产）让所有多边协作退化成"轮询刷新"，管道本身是现成的，接线成本低、收益极高。
- **横向观察**：后端质量普遍好于前端——CAS/幂等/分布式锁/补偿队列在 r15、v2-d5 两轮修复后已相当扎实（ErrandOrderServiceImpl、ClockInServiceImpl 尤佳），但多个已实现的服务能力（评价 rateErrand、活动 participants 审批语义、打卡 all-records）没有产品出口，属于"有引擎没方向盘"。
- **对标差距最大的模块是悬赏**：无托管、无超时、无主动接单，本质是"帖子打标签"，与对标众包平台差一个完整交易闭环；建议按 P1-8/P1-9（列表+超时）先低成本补齐，资金托管（P2-6）等产品验证后再投入。
- **前端体验**：分享能力（基建已备）与空/错/骨架三态统一是最低成本的高感知改进，建议随 P1-5/P1-14 一个迭代打包完成。
