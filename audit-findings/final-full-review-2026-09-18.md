# 肥哥校园 · 全功能深度审查终报（2026-09-18）

> 审查基线：当前工作树（分支 `audit/L-frontend-full-review`，迁移 V58）。
> 审查方式：7 个并行深审（支付二手 / 跑腿钱包 / 内容社区 / 私信社交活动 / 课程AI积分 / 管理后台 / 小程序前端）+ 1 个历史卷宗对账（r01~r19、v2-d1~d5、v10~v14、pm-*、dim-*、KNOWN-ISSUES 登记簿）。
> 所有 P0/P1 均经读码核实并附 file:line；P2/P3 亦经实现级确认。本报告只陈述事实与差距，不含修复动作。

---

## 0. 总体结论（TL;DR）

1. **历史审计闭环良好**：V14 终审判定 GO，其后 V50~V58 批次把登记簿大部分 P0/P1 修复完毕（DIMC-01~08、V8-R1 攻击链、D3-08 对账等均已核实关闭），"老账"基本清完。
2. **但本轮全新深审仍发现 4 个 P0**——说明既有审计存在结构性盲区（跨模块链路、前后端契约、MQ 生产者-消费者配对）。**当前工作树不可直接上线**，需先修完 P0。
3. 四个 P0 全部是"单模块看没问题、连起来是断的"：二手直退绕过担保、骑手重复结算、仲裁 finishTime 不变量破坏、IM 实时链路三处断点。
4. 全端 PM 评级：无"顶尖"域，4 个"良好"、3 个"达标"、3 个"落后"（课程、私信IM、组局玩法）。共同短板：**消息触达、审核多模态覆盖、退款动线闭环、运营商业化层**。
5. 【补遗篇 10~16 节】功能 bug 之外的全维度审查又发现约 60 项问题，其中三项**改变结论级别**：① 小程序全局启用 skyline 渲染但未做迁移适配（55/93 页超一屏无法滚动、web-view 页直接不可用、4 页分享钩子静默失效）——真机可用性存疑；② 二手担保默认"平台代持+商家转账"构成支付二清形态，叠加实名制缺位、私信零审核，合规是当前最短板；③ MySQL/Redis/RabbitMQ 全部单实例 + 告警出口断裂（无 Alertmanager）+ 备份从未调度演练——灾备能力与代码工程质量严重不匹配。

---

## 1. P0 问题（4 项，上线阻断）

### P0-1 二手担保交易可被买家单方击穿：直退通道绕过卖家同意，"货+款两得"
- 位置：`PaymentController.java:87-108`、`PaymentServiceImpl.java:1149-1167`（validateBusinessStateForRefund 对 SECONDHAND 放行 escrowState 0/3，不查是否已发货）
- 链路：买家付款（escrow=0）→ 卖家发货（deliveryNo 已写）→ 买家不确认收货，直接调 `POST /v1/payment/refund` → 渠道原路退款，`linkRefundToBusiness`（:1481-1487）把 escrow 置 2 终态 → 卖家货已发出、钱被退回，且 escrow=2 后 `adminForceRelease` 只受理 0/3/4，卖家无追索入口。
- 天阙渠道 `refundByTianQue`（:1506）同样放行。限流 3 次/300s 不构成障碍。
- 定性：担保交易最大资损/欺诈面，闲鱼类产品信任壁垒的核心缺口。

### P0-2 骑手收入可重复结算（两条路径），addIncome 无 orderId 幂等
- 位置：`WalletServiceImpl.java:72-109`（addIncome 直接 balance+amount，无"该订单已入账"判重）；`ErrandOrderServiceImpl.java:634-654`（仲裁"继续履行"无条件 settleRiderIncome）；`AdminErrandController.java:73-93`（updateOrderState 允许 FINISHED→ACCEPTED 回退）
- 路径①：完成（已入账）→ 申诉 → 仲裁"继续履行"（7→5）→ 再入账，骑手得 2×orderCost。
- 路径②：管理员把 FINISHED 重置回 ACCEPTED → 发布者再次"确认完成"（CAS 重新成功）→ 再次入账。

### P0-3 仲裁"继续履行"不回写 finishTime，破坏"finishTime 非空=已结算"不变量 → 平台双向流出
- 位置：`ErrandOrderServiceImpl.java:608-613`（仲裁 CAS 不设 finishTime，对比 confirmFinish:240 有设置）、`:618`、`:627-633`、`:552`
- 链路：接单→申诉→裁"继续履行"（骑手已入账，finishTime 仍 null）→ 再次申诉 → 裁"取消退款"：因 finishTime==null 被判"骑手从未结算"，自动给发布者全额退款——骑手收入未追回，平台双向流出 orderCost。"完成后申诉再取消禁退"防线对经仲裁完成的订单失效。

### P0-4 IM 实时链路端到端断裂（三处独立断点，实时消息/通知 100% 不可用）
- 断点①协议不匹配：`ChatWebSocketHandler.java:282-288` 推送平铺 `{"type":"message",...}`；前端 `useChatWebSocket.ts:24-27` 只处理 `type==='chat_message'` 且读 `msg.data.*` 包络 → 实时消息被静默丢弃。
- 断点②REST 发送不触发推送：小程序走 REST 发消息（`ChatController.java:39-58` → `ChatServiceImpl.sendMessage:40-98` 只落库，无 WS 推送/离线缓冲/未读数）；后端 WS send 分支前端从未调用。
- 断点③通知推送无订阅者：`NotificationConsumer.java:110-122`、`PaymentCallbackConsumer.java:79` 向 Redis 频道 `feige:ws:push:{userId}` 发布，全仓不存在任何订阅者 → 组局/中奖/支付/系统通知实时推送全部静默丢弃，只落库靠拉取。
- 定性：聊天页开着也收不到新消息；所有"实时"名存实亡。

---

## 2. P1 问题（21 项）

### 支付/资金
1. **retryCompensations 事务污染卡死补偿管线** — `PaymentServiceImpl.java:2201-2311`：@Transactional 包整批 50 条，任一条确定性失败（内层 REQUIRED 置 rollback-only）→ UnexpectedRollbackException 整批回滚，含已成功入账与重试计数；一条坏记录可让补偿队列永久空转，该到账的钱永不到账。
2. **PAY_SUCCESS/REFUND_SUCCESS/TRANSFER_SUCCESS MQ 事件全仓无生产者** — `PaymentCallbackConsumer.java:113-120,195-209`：充值/VIP 返积分是死代码；退款侧 `clawbackScoreForRefundSuccess` 却真实执行 → 用户从未得返分、退款反被扣通用积分（不对称账务）。

### 跑腿/二手联动
3. **二手闪送端到端断裂** — `SecondhandServiceImpl.java:2323-2358` 生成 PENDING 跑腿单但无处支付（errand-detail/my-orders 均无支付按钮），30 分钟后被超时任务取消；映射缓存 `feige:secondhand:delivery:{orderId}` 只写不读。功能为死端，fee=3 前端硬编码、服务端信任 `dto.deliveryFee`。

### 内容/隐私
4. **匿名帖详情接口泄露作者真实身份** — `ContentServiceImpl.java:567-597`：详情端点对 contentType=2 不掩码，前端拿 res.userId 调 getProfile 渲染真实昵称头像，树洞匿名承诺被击穿（列表流均掩码，唯独详情不掩）。
5. **用户主页泄露匿名帖归属** — `ContentServiceImpl.java:789-811`：getUserContents 不过滤/掩码匿名帖。
6. **搜索结果泄露匿名帖作者** — `ContentServiceImpl.java:687-776`、`SearchServiceImpl.java:59-92`：ES 回查 DB 原始行、MySQL 降级均无掩码。
7. **收藏夹越权读取"仅自己可见"/已下架帖全文** — `CollectFolderService.java:107-129,139-166`：addItem 只判非空，知道 contentId 即可收藏他人私有帖并完整读出。
8. **通知幂等键缺 fromUserId，互动通知被成批吞掉** — `NotificationConsumer.java:52-55`：messageId=`notification-{type}-{bizId}-{toUserId}`，同帖第二个点赞者起全部判重丢弃；作者每帖每天最多 1 条赞/评通知。
9. **收藏不写脏标记，收藏记录长期不落库** — `ContentServiceImpl.java:1009-1020`：toggleCollect 只写 Redis，不同步 `feige:like:dirty`；生产脏集合几乎恒非空 → 纯收藏记录永不入库，Redis 故障即整体蒸发，"我的收藏"查不到。
10. **楼中楼在详情页完全不可见（前后端契约断裂）** — 后端 `pageMainComments` 不返回子评论数组，前端依赖 `comment.children/childCount` 渲染（恒 undefined）→ "查看全部回复"永不出现，用户发的回复任何界面看不到（计数却 +1）。

### 私信/社交
11. **私信历史分页方向错误** — `ChatServiceImpl.pageMessages:110` 升序分页，前端从 page=1 拉"最旧 20 条"整体渲染并向上翻更旧；超一屏的会话永远看不到最新消息；WS 重连兜底还会用旧 20 条整体替换列表。
12. **撤回消息在对方重拉历史时"复活"** — 撤回落库 state=3，但 pageMessages 不过滤 state 且返回完整内容；前端仅凭本地 `_recalled` 渲染 → 重进会话原文重现。
13. **七日情侣互赞配对链路断裂** — 后端仅 judge-like 创建 couple；前端无该接口封装，"Like back"调的是只记录心动的 like → 走正常 UI 永无"配对成功"；batchNum 纯页面参数注入无服务端校验。
14. **七日情侣多重配对竞态 → info 接口永久 500** — `SocialFeatureServiceImpl.java:286-313` check-then-act，并发 judge-like 可插两对 couple，selectOne 抛 TooManyResultsException。
15. **组局"确认"绕过容量与加入校验** — `PartyServiceImpl.updateJoinState:362-411`：确认(state=2) 无前置状态/容量/性别/付费校验，可对已退出成员直接置 2 造成超员。

### 用户/权益
16. **VIP 无续费叠加 + 新购退款误吊销存量会员** — `VipServiceImpl.activateVip:177-186` 在期再购直接失败（付款已发生）；退款吊销不区分订单归属 → 再购失败后退款，旧会员被误吊销。

### 管理后台
17. **14/25 个 admin Controller 无 schoolId 租户过滤** — AdminUser/AdminPayment/AdminDashboard/AdminErrand/AdminParty/AdminComment/AdminTopic/AdminBadge/AdminBlock/AdminPlateModerator/AdminSensitiveWord/AdminTaskOrder/AdminController(旧)/AdminSecondhand 资金裁决：校级管理员可跨校查看与操作（含他校封禁、他校强制放款/退款）。
18. **高危管理操作审计断链** — `bbs_operation_record` 全仓唯一写入点是用户反馈处理；封禁/强放款/强退款/结算切换/内容审核均只 log.info；且 `logs.vue` 列绑定与实体字段错位（userId/target/detail/ip vs operator/targetId/changeInfo/note）→ 操作日志页即使有数据也全列空白。
19. **旧 AdminController 弱化后门** — 旧 `/v1/admin/user/state` 封禁不吊销 access JWT、state 值无校验；旧 content/review 批量改状态无租户无审计；旧 dashboard 与新接口口径不一致。
20. **管理员删除打卡活动=物理删除，已付费用户打卡丢失且退款被永久禁止** — `ClockInServiceImpl.java:106-108`（实体无 @TableLogic 硬删）+ `PaymentServiceImpl.java:1281`（CLOCK_IN 退款一刀切禁止）→ "钱已收、服务未履约、退款被拒"资损闭环。
21. **RAG 聊天先扣 2 积分，所有失败分支均不退费** — `RagController.java:296,305-309,368-377`：Coze 未配置/上游异常/流中断三条路径都白扣；对比 CozeServiceImpl 已有退费。AI 摘要/搜索失败扣 1 分同类（P2）。

---

## 3. P2 问题（38 项）

**支付/二手（5）**
1. 二手自动确认/自动退款任务双重调度；autoConfirmEscrow 无分布式锁（Service @Scheduled 与 PaymentScheduledTasks 双触发线）
2. 结算模式 PROFIT_SHARING→ESCROW 切换不处理在途分账订单：微信侧资金冻结 + 平台钱包重复放款（卖家双重收款）；切换即时生效、无二次确认、无在途预检
3. 管理端强制改状态无 escrow/在途支付守卫，可制造"一物双卖+资金错位"（AdminSecondhandController.java:96-116）
4. 天阙渠道无自有回调端点：启用后天阙支付单永远无法履约（tianqueNotifyUrl 指向微信验签端点）
5. 买家确认收货不要求已发货 + 72h 自动退款与并发发货竞态（退款 CAS 缺 deliveryNo 快照守卫）

**跑腿/任务单/悬赏（6）**
6. RIDER_INCOME_COMPENSATE 消费不校验骑手资质（封禁骑手可经补偿入账）；幂等标记先于入账，崩溃丢补偿
7. 管理端指派骑手绕过支付门槛与资质校验，生成必然卡死的未支付 ACCEPTED 单
8. 编辑地址静默清除默认标志（前端不传 isDefault，后端缺省 false 无条件覆盖）
9. 已支付/已接单订单前端无取消入口（后端 canCancel 支持 PAID/ACCEPTED 自动退款），资金被锁死
10. 悬赏积分零流转（创建不扣/结赏不发）、schoolId 恒 0、前端无创建/领取/结赏入口、发布按钮参数被忽略、实体无金额字段前端显示 ¥0
11. 任务单金额纯展示：orderCost 客户端任意定价、无支付闭环、TASK_ORDER 支付类型后端不存在；详情接口无 schoolId 隔离可跨校读他人学业信息

**内容/审核（8）**
12. AI 审核结果无条件覆盖人工处置：异步窗口内被折叠/下架帖被"复活"；先审后发帖被 AI 直接放行；updateContentState 无前置 CAS
13. /v1/admire/like 与主点赞路径双写脑裂：不更新 upNum；被赞积分/成长值激励挂在 App 不使用的路径上（主路径点赞零激励）
14. 赞-取消循环可刷作者成长值/被赞数（addGrowth 无幂等，30 次/分钟限流内无限刷）
15. 敏感词库 @PublicApi 公开全量字典 + 纯 contains 匹配无归一化，变体字必绕过（=登记簿 A-4 加重确认：前端还全量拉取做本地预检）
16. 图片审核状态无消费方（待审不拦截展示）、送审失败即放行；评论图片零审核、视频帖无任何审核通道
17. 匿名帖作者无法给自己帖子创建投票（Controller 用掩码后的 userId 判归属恒 false）
18. 热度/推荐公式阅读权重恒为 0（realReadNum 唯一写点是无人调用的内部接口）
19. 搜索建议/热门词泄露"仅自己可见"帖标题（无 visibleRange 过滤）

**私信/社交/活动（7）**
20. WS 转发接收者无异常保护：推送失败连带发送者断连且不进离线缓冲
21. 跨实例推送未实现：实例路由键只写不读，pushToUser 只查本实例（≥2 实例部署时全走离线缓冲）
22. 离线消息 chat/remind 共用同一 Redis 队列全量 drain，跨端点串投
23. /v1/operation/signup/create 漏设 schoolId（活动创建后本校列表不可见）；删除端点物理删除孤立报名数据
24. 私信不校验收件人存在性/状态：可向封禁/注销/不存在用户刷消息落库
25. 青少年模式：日限额支付发起即累加、失败不回滚；时段限制不覆盖社交使用
26. 注销冷静期名不副实：无撤销注销端点、登录全禁、存量 accessToken 仍有效；组局解散/结束无成员通知无自动退款，抽奖人数不足永久静默空转

**课程/积分/AI（8）**
27. 积分兑换无跨校隔离：商品全校互相可见、redeem 不校验商品归属校
28. 兑换与下架/改价竞态：库存 CAS 未复查 isActive，可按旧价兑已下架商品
29. 任务中心奖励并发双领（TOCTOU 四步非原子；actionType=10 无幂等；锁冲突静默丢分但提示成功）
30. 评分对象/分类任意用户可创建、无查重无上限 → 同名课程碎片化 + 自建对象精准刷分；两步创建无事务留垃圾对象
31. 评分列表可跨校枚举（无 enforceSchoolAccess，自增主键可遍历他校评分）
32. 教务导入丢单双周（"1-16周(单)"被拉平为全周），对照 Excel 路径口径落后
33. Excel 导入宣称支持 .xls 实际只支持 .xlsx（OPCPackage/XSSFReader），旧格式 100% 失败
34. /v1/edu-system/captcha 无限流，构成对教务系统的无限出站代理

**管理后台（8）**
35. admin JWT payload 用 atob 解析不兼容 base64url，role 概率性为空 → 管理员偶发落入"安全模式"丢 7 个菜单
36. 监控告警阈值仅内存态（重启丢、多实例各自为政），critical 告警仅在管理员主动打开页面时评估
37. Dashboard 日期筛选是前端空操作（后端不接收参数）
38. page-builder 版本回滚无"丢弃未保存草稿"确认；服务端 Jsoup.clean 转义所有字符串值破坏含 `&` 的 URL 与纯文本；MiniApp 全局配置/发布任意校管可改（未限 isSuperAdmin）；AdminContentController.getTopContents 接受任意 schoolId

**小程序端（部分升 P2 的代表项）**
39. 全局 enablePullDownRefresh 泄漏约 48 页：下拉动画永不停止（已知 BUG-19 只修 2 页）
40. 充值页"充值明细"数据源错位：显示积分流水而非资源点充值记录
41. 登录成功后 navigateBack 无兜底：token 过期被踢→重登后被困登录页
42. 暗色模式 AI 聊天 bot 气泡白底白字不可读；手动暗色/强制亮色三通道主题互相打架（.theme-light 无定义）
43. 发布/下单类表单无前置登录拦截，401 强踢丢全部已填内容

---

## 4. P3 问题（45+ 项，按域归组）

- **二手**：submitReview/hasReviewed 缺 userId 判空；推荐接口忽略 userId 且用可刷的 read_num 排序；议价接受=全站改价无买家锁价；响应率 LIMIT 2000 内存扫描只算"是否回复"不算时长；鱼塘为占位（注释自认简化为全校）；评价无晒图/追评
- **跑腿**：状态文案 0(待支付) 显示"待接单"；提现弹窗虚构 1% 手续费、"已累计提现"只统计前 100 条流水；接单不校验学校隔离（跨校可接）；提现日限额回滚 decrement 无负数保护；adjustBalance 无单笔/日上限；ACCEPTED 单无超时治理；双钱包体系分裂（骑手余额 vs 用户钱包）；前端靠匹配中文错误文案关键字判断骑手认证（自注"脆弱契约"）；REST 撤回无时间窗、对方副本±5秒模糊匹配连带撤回、双路径 XSS 消毒标准不一致
- **内容**：评论总数缓存写而不读；删主评论留孤儿且 commentNum 虚高；子评论无分页；表情回应纯 Redis check-then-act 且不校验帖子状态；版主无评论处置能力；热帖库 weight 从未参与选取；Redis 键丢失后无法退出板块；多选投票无上限、票数对未投票者可见
- **核销/抽奖**：6 位核销码限流内可慢速穷举（无失败锁定，错误响应可区分语义）；邀请码抽奖创建者可自中、GET 接口带写副作用；用户主页浏览量可自刷且无跨校限制
- **课程/AI/积分**：教务学号明文进 INFO 日志（与脱敏口径冲突）；AI 聊天经 GET query 传输进网关日志；RAG SSE 读取线程无空闲超时可耗尽线程池；兑换接口无 pageSize 上限；/v1/rating/search 不传 schoolId 恒空、允许 0 分；评分均分子查询口径双标；前端 console.warn 输出教务内部结构；rate 允许打 0 分
- **管理后台**：云端模板删除权限预判与后端不一致且无确认；支付管理无筛选 UI、CSV 仅当前页；多个 admin 列表接口无 pageSize 钳制；通知铃铛死按钮；`.mimosa/` 工具状态目录混入源码树
- **小程序**：暗色硬编码残留散点（secondhand/payment/change-school/errand-publish）；clock-in/admire 支付后不确认即提示成功（无 waitPaid）；9 个 composable 死代码、离线队列从未接线但 toast 承诺"自动重试"；i18n 硬编码漏网（seven-day 整页/dynamic renderers 全部/防诈关键词）；mine 签到无提交中守卫；tabBar 无暗色图标；PostCard 预览用 300px 压缩图；WS 无 pong 超时判定（半开连接僵死）；首页三个首屏请求串行 await；content-detail 缺 id 骨架屏永转；CustomNavBar 栈底返回无兜底；二手已读回执逐条打形成请求风暴
- **后端杂项**：UserCreditService.adjust 读-改-写非原子；ratinglike SETNX 仅 STATUS_ROLLED_BACK 释放；失物招领下匿名开关静默覆盖 contentType；inviteCode 无 @Size；U45/U46/V40/V42 迁移注释笔误

---

## 5. 功能半成品清单（14 条）

1. **二手闪送**：死端（P1-3），配送状态机只在降级分支 Redis 里且无人读
2. **悬赏**：积分零流转+无前端入口+金额假显示（P2-10）
3. **任务单**：无支付闭环、申诉字段无入口（P2-11）
4. **七日情侣**：无心动广场、配对断链、批次无校验、付费参与不校验支付记录（P1-13/14）
5. **RAG 按校知识库**：7 个实体全仓零引用，全校共用一个 bot，跨校知识串台既成事实
6. **积分商城履约**：无地址/核销/发货，status 恒 completed，兑换成功即终点
7. **AI 计费**：固定扣分不计量、无免费额度策略、失败退费覆盖不全
8. **个性化推荐**：空壳（忽略用户）；评论"最热"排序后端已实现前端未接线
9. **表情回应**：纯 Redis 30 天 TTL，无事实源
10. **双收藏体系**：全局收藏与收藏夹互不同步，收藏数无处展示
11. **图片/视频审核**：状态机无消费方、评论图片/视频零覆盖、无音频能力
12. **消息触达**：全端 0 处 requestSubscribeMessage，退后台即失联；无 getUpdateManager 热更新引导
13. **离线弱网队列**：enqueue/flush 从未接线，"自动重试"承诺为空
14. **真 RBAC**：角色管理页是展示页，无权限点/按钮级指令体系；监控阈值"持久化"完成度 50%

---

## 6. 历史卷宗登记的未修/待决策问题（对账后仍有效）

**待决策（上线前必须处理）**
- 二手/帖子 ES 全量重建无工具（r06-BUG-7 残留，KNOWN-ISSUES §5 "上线前必须决策"）
- 教务系统 HTTPS 破坏性默认的发布披露（D2-10）
- sharding 存量数据可见性（V2-7，默认不启用）
- AI_TOKEN 充值高档位"展示让利"客诉风险（服务端只按 1元=100点入账）
- 密钥轮换 SOP 首次执行；PAYMENT_CALLBACK_IP_WHITELIST / TRUSTED_PROXY_PREFIXES 生产必配
- K8s 轨道上线前按 r19 BUG-3/4/5/11 逐项核对

**未修（备排期）**
- 渗透加固 C1~C10（createPayment default 白名单化、ADMIRE bizId 归属、Analytics 白名单、AdminSchool DTO、JWT 熵、涉资 @DecimalMin 等）
- 写端点限流缺口：plate create/join、profile 修改、注销 DELETE /account、bump 零 @RateLimit
- task-order 详情返回原始实体（含学业信息）无 VO 白名单
- 活动核销 verify 缺跨校校验（dim-sec-B#1）
- 性能债：hot/recommend 表达式排序全表扫、ES 关闭期 LIKE 全表扫、管理端积分流水 IN(2万)、评论作者 N+1（一页 20 次 HTTP）、11 项 N+1/热路径、深分页与会话 ROW_NUMBER 物化
- i18n：admin 1073 处 t('中文原文') 绕过语言包、小程序 300~400 处未包装、dynamic renderers 58 组件 0 t()、pay-config 数据与翻译比较反模式、DTO 校验消息硬编码、无语言切换入口、i18n 守护未进 CI
- 可观测性：支付回调失败日志无堆栈无报文摘要、MQ NACK 失败静默丢、无 rabbitmq exporter、补偿 backlog gauge 未实现、prod LOG_LEVEL 硬编码、回调日志无 userId/amount
- 测试质量：64 处包装器盲断言（CAS 状态机零断言）、spy 桩 SUT 资金方法 35 文件、H2 集成测试门禁外空转、openMocks 不 close 54 文件
- 契约：following/followers 裸 Page、错误码语义债（80001 误用 8 处等）、OpenAPI 注解近乎为零、redeem/withdraw 幂等债
- V12 开放项：UserCredit 非原子、ratinglike UNKNOWN 误拒 30 天、失物招领匿名覆盖、inviteCode 限长
- 文档：DATABASE-MIGRATIONS.md 每批复发的漂移（头注仍写 V51，代码已 V58）、U14~U27/U43 回滚缺失、docs-audit B/C 类文档未建、dead-code D 表 209 死方法

**明确接受的风险（不修，含理由）**：check-primitive-null 24% 盲区（宁漏勿误+编译兜底）、资金限流档位偏宽（已被测试锁定）、教务非 HTTPS fail-fast（有意默认）、`.pnpm` 残留、API 命名债、孤儿表白名单、V10-4/V10-6/V10-8.4 备案项。

---

## 7. PM 对标评级（10 域）

| 域 | 评级 | 对标 | 核心差距 Top3 |
|---|---|---|---|
| 二手交易 | **良好** | 闲鱼 | ①担保可被买家直退击穿（P0-1）②物流无可视化轨迹/寄卖 ③推荐空壳+议价无锁价+信任资产薄（无纠纷率/退款率曝光） |
| 跑腿 | **良好偏达标** | 美团跑腿/UU | ①两个仲裁资金 P0 ②无计价模型/零抽成/无超时必赔 ③地址明文广播、无虚拟号、无保险与骑手成长体系 |
| 内容社区 | **良好** | 小红书/即刻 | ①审核多模态代差（评论图/视频零覆盖、先发后审裸奔）②匿名四处泄露+楼中楼不可见 ③推荐纯热度公式、阅读权重恒 0、激励断裂 |
| 私信 IM | **落后** | 微信 | ①实时性归零（P0-4）②分页反序/撤回复活/跨端串投 ③无已读回执/在线状态/多媒体消息/防骚扰组合 |
| 组局与社交玩法 | **落后** | 陌陌/互动吧玩法 | ①七日情侣整体半成品（配对断链）②组局确认可超员、解散零通知零退款 ③邀请抽奖可自中 |
| 活动运营 | **达标** | 互动吧 | ①退款动线断裂（押金/解散/人数不足均无自动退）②无候补递补 ③电子票静态码可冒用、无失败锁定 |
| 课程课表 | **落后** | WakeUp/超级课程表 | ①教务适配单校+单双周丢失+.xls 假支持 ②无导入预览/学期切换/上课提醒 ③教师无实体建模、无课程资料社区 |
| AI | **达标** | 豆包 | ①RAG 校园知识库空壳且跨校串台 ②失败白扣积分、输出无安全护栏（小程序审核风险）③校园场景深度为零 |
| 积分运营 | **良好** | 点评积分/淘金币 | ①商城无履约闭环 ②兑换跨校泄露+双领竞态 ③无风控维度（多账号矩阵可薅） |
| 管理后台 | **良好** | AntD Pro/阿里云/Shopify | ①审计合规断链（资金操作零落库）②租户过滤 11/25、无租户上下文 ③无权限点体系、导出仅当前页 CSV |

**小程序端整体：良好** —— 核心交易链路完整、工程化明显高于同类校园小程序；差距 Top：消息触达缺失、主题三通道打架、弱网离线摆设、支付异常路径收口不齐、账号边界体验（丢表单/困登录页）。
**页面装修 editor：2.8/5（pm-editor 基线，本轮未推翻）** —— 嵌套是假的、属性面板页面设置不落库、保存前零校验；但乐观锁/outbox/URL 白名单/DOMPurify 双端防护是全仓最强模块。

---

## 8. 修复路线图（建议）

**第一批（上线阻断，1 周内）—— 4×P0 + 资金 P1**
1. P0-1：`/v1/payment/refund` SECONDHAND 分支增加"已发货拒绝直退 + escrow=0 未发货退款需卖家同意或转售后流程"
2. P0-2/3：addIncome 增加 orderId 幂等标记；仲裁"继续履行"回写 finishTime；AdminErrand 状态机禁止 FINISHED 回退
3. P0-4：统一 WS 消息协议（前端适配或后端改包络）+ REST 发送后触发 WS 推送 + 实现 Redis pub/sub 订阅者
4. P1-20/21：打卡活动改软删+CLOCK_IN 退款按未履约天数放行；RAG/AI 失败退费对齐 Coze
5. P1-16：VIP 续费顺延语义 + 退款吊销按订单归属

**第二批（1-2 周）—— 隐私与信任 + 管理合规**
6. 匿名泄露四处统一走掩码出口（P1-4/5/6）；收藏夹可见性校验（P1-7）
7. 通知幂等键加 fromUserId（P1-8）；收藏写脏标记（P1-9）；楼中楼契约对齐（P1-10）
8. 私信分页方向+撤回 state 过滤（P1-11/12）；admin 租户过滤补齐 14 个 Controller（P1-17）；操作审计落库+字段对齐（P1-18）；下线旧 AdminController（P1-19）

**第三批（2-4 周）—— P2 清扫 + 半成品决策**
9. P2 全量按域清扫（重点：结算切换在途预检、兑换跨校、任务双领、评分跨校枚举、主题三通道统一、下拉刷新治理）
10. 半成品产品决策：闪送/悬赏/任务单/七日情侣/RAG 校园库/积分商城履约 —— 每项"做完 or 下线 or 显式降级"，不允许假功能在线
11. 消息触达：接入订阅消息模板（交易节点+私信+审核结果）

**第四批（持续）—— 行业顶尖差距**
12. 性能架构债（预计算热度、ES 决策、批量评论作者接口）、i18n 治理（1073 处中文 key 进 CI 守护）、可观测性补盲（rabbitmq exporter、回调日志富化）、测试 CAS 断言强化、运营商业化层（计价模型/抽成/超时赔付/骑手等级）

---

## 9. 与历史卷宗的对账说明

- V14"GO"判定基于当时的发现面（0 P0/P1）。**本报告 4 个 P0 均为 V14 之后未被任何一轮审计覆盖的新发现**（盲区：跨模块链路完整性、前后端协议配对、MQ 生产者缺失），不构成对 V14 方法的否定，但说明"最终 sweep"需要包含链路级专项。
- pm-*（09-09 基线）的大量 P0 已被 V34~V58 批次修复（AI 会话/跨校广场/评分制式/核销自签/二手闲鱼化清单等），本报告已逐条对账，不再重复。
- 卷宗中已过时应销项：V3-R1-6（V55 已落地显式标记）、dim-performance A-P0 三项（V38 已闭合）、dead-code saga 与 4 死实体（已删）、dim-i18n B-1/B-2（已修）。
- 登记簿残留"骑手入账无专项比对任务"与本轮 P0-2/P0-3 相关但不同层：前者是"对账告警缺失"，本轮是"结算逻辑本身有洞"，修本轮 P0 后仍建议补专项比对任务。

---

# 补遗篇：功能审查之外的六个维度（2026-09-18 第二批专项）

> 覆盖：合规法务 / 可靠性 SRE / 数据库与数据治理 / 移动端专项 / 依赖与 CI 供应链 / 测试工程。全部结论经代码与配置实证。

## 十、合规与法务风险（当前全局最短板，评级：落后）

### 合规风险 Top10（按暴露度排序，均有代码证据）

1. **支付二清形态（最高优先级）**：默认结算模式 PLATFORM_ESCROW 下，买家货款付至**平台商户号**（普通 JSAPI），确认收货后给卖家记**平台数据库余额**（`SecondhandServiceImpl.java:754-794` addBalanceInternal），提现走**平台发起的商家转账到零钱**（`WalletServiceImpl.java:362-409`）——"资金池+平台余额打款"即典型二清形态。合规出口 PROFIT_SHARING 虽真实调用微信分账 API（`SecondhandSettlementService.java:142-193`），但**分账接收方 name 传的是昵称**（:242-244，个人收款方需实名姓名），大概率受理失败回退资金池链路；ECOMMERCE_PAY（电商收付通）未接入仅降级告警（:129-131）。
2. **网络实名制缺位**：微信 openid 即可发帖/评论/私信/交易/付款，手机号是并列可选登录而非强制绑定（`AuthController.java:100,127`），全端无 getPhoneNumber 授权调用，发帖/交易前无任何实名或认证门禁；`alumniOnly` 字段存库但查询侧无过滤（`Content.java:130-131`，功能也是假的）。
3. **站内私信零内容审核**：普通私信链路无 msgSecCheck/敏感词校验（`ChatServiceImpl` 全文无审核调用），仅二手聊天有关键词黑名单——私信是内容安全义务的明确覆盖范围。
4. **骑手身份证号明文入库**：`applyRider` 直接 save（`ErrandRiderServiceImpl.java:36-53`），未套用平台已有的 AES-GCM PII 加密体系（对照校友认证 `UserSchoolServiceImpl.java:158` 是加密的）——同库双重标准。
5. **AI 生成内容无输出审核 + 标识不全**：Coze 输出直接 SSE 透传用户，`ai.moderation.enabled` 默认 false 且审核客户端未接入聊天链路（`AIModerationClient.java:29`）；AI 摘要响应无 AIGC 标识字段（聊天/搜索有）；生成式 AI 备案无痕迹；且 `auto_save_history=true` 将用户对话同步留存至 Coze 第三方（`CozeServiceImpl.java:151`）。
6. **未成年人保护无年龄依据**："未成年"全靠管理员手工打标 Redis key（`MinorProtectionService.java:33,53-63`），无任何年龄/实名核验；限额与时段机制本身接线良好但触发前提不存在。
7. **ICP 备案与资质全库无痕迹 + appid 占位**：全仓无备案号（about 页无）、无 EDI/增值电信痕迹，`project.config.json:5` appid 为 `touristappid`；社区+二手电商+跑腿+虚拟支付多业态的类目资质压力极大。
8. **PIPL 权利缺口**：无用户数据导出/可携带接口（全仓 grep 无）；隐私同意仅 BbsConfig 单键覆盖式存储无版本化留痕（`CommonApiController.java:193-231` 自注"简化实现"）；前端隐私弹窗"收集清单"写死 5 条且宣称"不会向第三方共享"，与对话留存 Coze 的事实冲突（`PrivacyPopup.vue:7-25`）。
9. **押金/货款同池托管 + 举报无 SLA**：活动押金、打卡付费、二手货款进同一商户号资金池，无存管隔离；Inform 实体无处理时限字段；订阅消息服务端直发但**客户端全库无 requestSubscribeMessage 授权调用**——发送大概率失败（`WeChatSubscribeServiceImpl.java:59-64`）。
10. **iOS 虚拟支付依赖资质**：AI token/赞赏/VIP 已正确走 `wx.requestVirtualPayment` 虚拟支付通道（技术选型合规），但无端型判断代码，实质合规取决于微信侧虚拟支付类目开通——代码不可验证，属上线前必查项。

## 十一、可靠性与灾备（评级：达标下沿；灾备维度为"落后"）

### SPOF 清单（按爆炸半径）
1. **MySQL 单实例**（compose/k8s 均 replicas:1，无从库、未开 binlog）——单机盘损=全站数据丢失，RPO=上次备份（最长 24h+，无 PITR）
2. **Redis 单实例**——见下方降级矩阵，事实上的"全站不可用开关"
3. **RabbitMQ 单节点**（无镜像/仲裁队列）——支付回调/通知/审核全停；publisher confirm 失败仅告警不重发、无本地 outbox
4. **告警出口断裂**：prometheus.yml 无 alerting 段、**未部署 Alertmanager**，全部告警规则仅 Grafana UI 可见（Grafana 自身单点）——规则再多也不产生通知；`feige_payment_compensation_backlog` gauge 是僵尸指标（告警引用但代码不存在）
5. **备份不可信**：`docker/backup.sh` 纯手动无任何调度接线；k8s CronJob 仅备份 MySQL 且与生产同集群同域；无异地副本；**恢复演练零次**（上线自评报告明确"未验证"）；监控里 MySQLReplicationBroken 告警是伪覆盖（无从库永不触发）

### Redis 故障降级矩阵（逐功能读码实测）
| 功能 | Redis 挂时的行为 |
|---|---|
| JWT 黑名单检查 | **fail-closed → 全站需登录接口 401**（JWT 本无状态，被黑名单检查绑死） |
| 接口限流 @RateLimit | **fail-close → 全部受保护端点拒绝** |
| @Cacheable 业务缓存 | 无 CacheErrorHandler → **接口 500** |
| 帖子详情点赞/收藏状态读 | **500**（核心页面不可用） |
| ShedLock 全部定时任务 | **整轮跳过**——支付补偿/超时关单/履约对账/审核 outbox 全部停摆 |
| 表情回应（纯 Redis 无 DB） | 500 + **数据永久丢失**（30 天 TTL 无副本） |
| MQ 幂等 | 关键消息 fail-close→DLX（正确）；非关键 fail-open（正确） |
| 敏感词/热搜/ES 搜索 | **已正确降级**（本地缓存/标题回退/LIKE）——三条做得好的路径 |

### 其他可靠性事实
- **优雅停机实际未启用**：application.yml 写的 `server.tomcat.shutdown-grace-period: 30s` 不是 Spring Boot 3.5 有效属性，且未设 `server.shutdown: graceful` → 发布切换瞬间在途请求被掐断
- **归档是死配置**：`docker/data-archive.yml` 全仓无任何代码消费（grep 零命中），90 天归档从未落地；bbs_chat 双副本/bbs_remind/bbs_like_record/pay_record 无限增长，归档清单还遗漏 6 张高频表
- **容量配比失谐**：Tomcat 200 线程 vs HikariCP 20 连接 vs Lettuce 16 连接；K8s HPA 上限 10 副本 × 20 连接 = 200，恰好打满 MySQL 默认 max_connections
- 无 SLO/SLA 定义、无故障演练记录、k6 性能套件存在但明确"不进 CI 纯手动"

## 十二、数据库与数据治理（评级：良好偏上）

- **金额类型健康**：全库记账列均 DECIMAL + 实体 BigDecimal，无 DOUBLE 记账；唯一 Double 入口是二手发布 DTO（已有 @Digits+转换兜底）。真实问题是：悬赏金额存 `reward_allocation VARCHAR(200) JSON`（无 SQL 对账能力）、钱包 DECIMAL(12,2) 与其他表 DECIMAL(10,2) 双口径
- **时区双基准**：MySQL 容器 UTC（NOW()/DEFAULT CURRENT_TIMESTAMP）vs 应用东八区 LocalDateTime 直传，**同一行内两套时间差 8 小时**；日界逻辑已 4 处显式自防，但补偿任务按 createTime（Java）vs NOW()（MySQL）扫窗口有 8h 偏移
- **collation 回潮**：V25 用存储过程统一到 0900_ai_ci 后，V38+ 新表又写死 unicode_ci——混排规则重新引入（JOIN 隐式转换/索引失效风险）
- **唯一键缺口 4 处（涉资金优先）**：① `bbs_clock_in_record` 无 uk(user_id,activity_id,day_index)——`ClockInServiceImpl:176` 的 DuplicateKeyException 兜底**是死代码**，RR 隔离下可同日双打卡双付款；② `task_order_applicant` 无 uk；③ `bbs_block_record` 无 uk（双拉黑后取消残留）；④ `bbs_payment_compensation.order_num` 无 uk
- **最高 QPS 路径缺复合索引**：首页信息流 `(contentState, schoolId, createTime)` 组合无支撑索引（V19/V24/V38 三轮治理均未覆盖），单列索引+filesort
- **sharding 半残（若启用即事故）**：V_sharding_001 使用 MySQL 8.4 不支持的 `CREATE PROCEDURE IF NOT EXISTS`（MariaDB 语法），且 ShardingFlywayConfig 把执行异常 catch 后 **log.debug 静默吞掉**（:166-168）→ 分表可能创建失败且无声；V1~V58 不在分库执行、无存量迁移脚本；**bbs_chat 按 senderId 分片 vs 收件箱读谓词 userId+chaterId → 每次读广播 64 分表**
- **迁移债**：≥9 个版本被原地改写（已有环境必须 flyway:repair）+ target/ 残留旧版本号产物证明版本重排过；U14~U27/U33 共 15/58 缺回滚脚本（恰含钱包 V15、担保 V16 高危变更）

## 十三、移动端专项（评级：达标——skyline 迁移完成前真机不可用）

### 三个 P0 级适配缺口（全局启用 skyline 但迁移没做）
1. **55/93 页在 skyline 下超一屏无法滚动**：skyline 无页面级全局滚动（官方明确需 scroll-view 承载），实测 55 页无任何 scroll-y 容器（含 message/mine/chat-list/user-home/dynamic 等 Tab 与列表页）；且全项目 53 处 scroll-view **0 处声明 skyline 要求的 `type="list"`**；4 个 useReachBottom 页面恰在无容器名单里（分页失效）
2. **web-view 页直接不可用**：webview/rules 两页使用 web-view（skyline 暂不支持，官方要求该页单独 `renderer:"webview"`），全项目 0 处 per-page renderer 覆盖
3. **4 页分享钩子静默失效**：Taro 机制要求页面 config 声明 `enableShareAppMessage: true` 才注入分享处理器（taro-loader 源码实证）；cross/detail、hot-posts、**invite（邀请码裂变路径完全不通）**、lottery 四页用了 useShareAppMessage 但 config 未声明 → 用户分享出去是无邀请码的默认卡片
4. 无任何 skyline fallback 配置（rendererOptions: null）、35 处 position:fixed 未适配、content-detail 用旧版 canvas-id API 生成分享卡（skyline 下大概率绘制失败）

### 其他移动端发现
- **全局错误兜底为零**：无 Taro.onError/onUnhandledRejection/onPageNotFound/Vue errorHandler；trackError 与 useErrorHandler 均为死代码——线上异常零可见性
- 键盘体验零调优（全项目 0 处 adjust-position/cursor-spacing）；safe-area token 建了仅 4 文件用；长列表虚拟化工具写了 0 页面用（聊天历史全量渲染）
- **分享覆盖率 14%**（13/93 页），增长触点薄
- 工程杂音：API 地址硬编码 dev/prod.ts 不可注入（无 staging 出包能力）、`appid: touristappid` 占位、app 目录 npm package-lock.json 与根 pnpm-lock 双事实源（绕过 pnpm overrides）
- **做得好的（超同类水准）**：主包 1.42MB/2MB 红线内且全分包化、启动路径克制且全降级、WebSocket 连接代际计数+指数退避抖动重连（教科书级）、定时器/eventCenter 清理配对率近 100%、构建清单有 spec 测试守护

## 十四、依赖与 CI/CD 供应链（评级：良好偏"达标"上半区）

### CI 关卡矩阵核心发现（"纸面门禁"清单）
| 关卡 | 文档宣称 | CI 实际 |
|---|---|---|
| SpotBugs（配置 effort Max/threshold High） | AGENTS.md "发布前必跑" | **❌ 零调用**（-Pci 绑定 verify phase，CI 无任何 verify 步骤） |
| check-migration-consistency | "发布前必跑" | ❌ 不在 CI |
| check-pii-masking / html-sanitizer / primitive-null / test-anti-patterns / deprecated-api | 文档宣称 | ❌ **死门禁**（全仓无调用方，仅 .md 命中） |
| p0:gate 聚合 | 本地 | ⚠️ CI 只吸收一半（route-sync --strict 与 mini-bug-scan 缺位） |
| SonarQube | 可选 | ⚠️ 变量未开启则静默跳过 |
| ZAP DAST | 每日 | ⚠️ 注释明言"失败不中断 CI"非门禁 |
| mvn test / jacoco:check / security-gate / Trivy / dependency-check / kube-linter / pnpm audit | — | ✅ 真门禁 |

### 其他供应链发现
- **CD 产物链断裂**：cd-k8s 部署镜像硬编码 `ghcr.io/owner/feige-backend`（owner 是占位符字面量）、admin 永远 `:latest`；cd.yml staging 在服务器 `git pull + docker compose build` 本地构建，绕过 CI 产物
- CI 基线缺陷：5 个工作流全部无 concurrency 取消、无 timeout-minutes；第三方 action 浮动 major tag 引用（自带的版本固定检查只拦 @master，形同虚设）
- 依赖面整体健康（enforcer 强制收敛 + 版本新近）；风险点：spring-data-elasticsearch 5.4.0 与 Boot 3.5 BOM 错轨、ShardingSphere 5.5.0 旧线、ShedLock 5.16（已停更线）、jsencrypt 3.3.2 停更（登录加密链路）、uuid/webpack-dev-server 跨 2-3 个 major 强制 override、**jacoco 阈值三处矛盾**（注释 17% 实际 / pom 30% 门禁 / CI 评论 50%——实际已 99%+）
- 卫生问题：**vite.config.js + .d.ts 编译产物被 git 跟踪且 Vite 解析 .js 优先于 .ts**（改了 .ts 不重跑 vue-tsc 会在 dev/build 静默用旧配置——机制性地雷）；双 npm lockfile 僵尸文件；无 Dependabot/Renovate；无 SBOM；Dockerfile 基础镜像浮动 tag 未 digest 钉死；16 个调试 ps1/文本入库；**0 个 git tag、无 CHANGELOG、无 release 流程**

## 十五、测试工程现状（评级：良好——单测维度顶尖，金字塔上层空心）

- **资产**：597 个测试文件 / 7000+ 用例（后端 378、admin 82 单测+10 E2E spec/101 用例、mini 120、packages 7）
- **覆盖率**：feige-service **99.79%**（2327 tests 全绿，121 条 miss 逐条证据化）、admin 99% 语句（functions 仅 61.95%）、mini 98%——单元层达到同类罕见水准
- **结构失衡**：① 集成测试仅 6 个 @Tag("integration") 类且本地默认排除，feige-web 缺 H2 test 依赖（其 3 个集成测试在 CI 能否真跑通存疑），**全仓 testcontainers 0 处**；② admin E2E 101 用例全部 mock 后端（page.route 拦截 /v1/**），是纯前端 UI 测试非全栈 E2E；③ **小程序无任何运行时测试**（无 simulate/真机自动化）；④ "登录→发帖→支付→订单"关键链路没有一条真实端到端自动化；⑤ 无运行时契约测试（支付回调/机审供应商全靠静态脚本）；⑥ k6 手动、ZAP 非阻断
- **门禁失真**：jacoco 30%/20% 阈值 vs 实际 99%+（7 个月未校准，失去增量约束力）；无 fixture 工厂体系；vitest unhandledRejections 仅 warn
- 上线自评报告（09-12）自己承认："UI、真机和 E2E：未验证"

## 十六、其余维度快览

- **成本治理**：无任何云资源成本监控/预算/OSS 生命周期规则痕迹（定性：空白）
- **无障碍/适老化**：零投入（全局无 aria/字号缩放）
- **客服工单**：feedback 单向无回复 SLA、无客服 IM
- **数据智能**：埋点仅写 Redis（7 天 TTL 无 DB），业务分析能力受限
- **文档**：operations 三件套质量高，但迁移文档每批漂移（已列）、缺 ENVIRONMENT/LAUNCH-CHECKLIST

## 十七、全维度总评级（更新版）

| 维度 | 评级 | 一句话 |
|---|---|---|
| 功能完成度（9 业务域） | 良好 | 无顶尖域、3 落后域（课程/IM/组局玩法） |
| 资金工程 | 良好 | 补偿/对账/状态机深，但有 4 个新 P0 资金洞 |
| 安全纵深 | 良好 | 历史攻击链封堵扎实，残留已登记 |
| **合规法务** | **落后** | 二清/实名/私信审核/资质四大硬伤 |
| **可靠性与灾备** | **达标下沿** | 全中间件单点、告警断链、备份未演练 |
| 数据库工程 | 良好偏上 | DECIMAL 纪律好；时区双基准/sharding 半残/归档空 |
| **移动端工程** | **达标（有条件）** | skyline 未迁移——真机可用性不成立 |
| 管理后台 | 良好 | 租户过滤/审计两块短板 |
| 依赖与供应链 | 良好偏达标 | 版本收敛好；纸面门禁/CD 断裂 |
| CI/CD | 良好偏达标 | 真门禁多；死门禁也多 |
| 测试工程 | 良好 | 单测 99%+ 顶尖；E2E/集成空心 |
| 文档与运维手册 | 良好 | SOP 完整；漂移债反复 |

## 十八、路线图（并入第一批之前，新增"第零批"）

**第零批（上线硬门槛，与第一批并行）**
1. **skyline 决策**：最稳妥是移除全局 `renderer: skyline` 回退 webview（一行），或补 rendererOptions + 55 页 scroll-view 改造 + 2 页 webview renderer + 4 页分享 config —— 不修则真机不可用
2. **支付合规决策**：切换默认结算到 PROFIT_SHARING 并修分账接收方实名 name，或接入电商收付通；明确二清整改时间表
3. **实名制方案**：发帖/交易前手机号绑定（getPhoneNumber）或认证门禁
4. **私信接入内容审核**（msgSecCheck/敏感词与帖子同源）
5. **灾备底线**：backup.sh 挂 cron + 备份推异地 + 写 restore 脚本并演练一次 + 部署 Alertmanager（或迁 Grafana Alerting 双通道）
6. 骑手身份证改 AES-GCM 加密；AI 摘要补 AIGC 标识

第一批~第四批维持原报告不变，另把以下项并入第三批：唯一键 4 处迁移（打卡涉钱优先）、首页复合索引、时区统一、优雅停机修复（server.shutdown: graceful）、SpotBugs 入 CI、死门禁清理或删除、vite.config.js 产物出库、skyline 全量适配、jacoco 阈值校准至 90+。

---

## 十九、动态验证与工作树健康（第三批补遗，2026-09-18 实测）

### 动态验证结果
| 验证项 | 结果 |
|---|---|
| 后端 `mvn compile`（当前工作树） | ✅ 通过 |
| admin `vue-tsc --noEmit` | ✅ 通过 |
| mini `vue-tsc --noEmit` | ❌ **失败**：`package_trade/pages/secondhand/detail.vue:221` 调用 `useAnalytics()` 但缺 import（composable 本体存在） |

- **新发现 [P1]（工作树回归）**：缺 import 在 `<script setup>` 下是运行时 ReferenceError——**二手详情页当前打开即白屏**。该错误位于未提交变更中，说明 mini 的 type-check 脚本虽存在却未被任何提交拦截（husky 未覆盖 type-check 或钩子未安装），也证明"93 页全靠人工过检"不现实——type-check 必须进 pre-commit 与 CI（admin 的 type-check 同样没有 CI 独立步骤，仅被 build 间接覆盖）。
- **工作树风险**：213 个未提交变更挂在 audit 分支上，其中**未跟踪文件包含 `V57__user_privacy_flags.sql` + `U57` 回滚 + `CaptchaService.java`**——生产级数据库迁移只存在于本机磁盘，磁盘损坏即永久丢失；`check-admin-routes.mjs` 同样未跟踪（CI 引用不到，正是"门禁形同虚设"的实例）。建议立即提交或推送备份分支。

### 报告局限性声明（诚实边界）
1. 全部发现来自**静态读码 + 配置实证 + 官方文档比对**；除本节编译/类型检查外未做运行时验证（未启动服务、未连真实 MySQL/Redis、未打真机、未压测、未渗透）。
2. P0 资金类问题（担保直退绕过、骑手重复结算、仲裁 finishTime 不变量）为**代码链路级论证**，非漏洞利用实证——修复前应先写复现测试锁定行为再改。
3. PM 对标基于对标产品（闲鱼/美团跑腿/小红书/微信/WakeUp 等）的公开能力常识，非逐项竞品实测。
4. skyline 三项 P0 基于官方迁移文档 + taro-loader 源码实证推断，**最终以真机验证为准**（第零批第 1 项的前置动作就是一次真机滚动验证）。

### 尚未覆盖的维度（终版诚实清单）
- **战略/商业层**：微信单平台锁定（无 H5/APP 兜底，平台政策即业务风险）、增长基础设施（无漏斗/留存/A-B 实验平台）、商业模式验证（零抽成 + 零广告变现路径，与二清整改存在耦合决策）
- **供应商锁定**：Coze（AI 全家桶）、随行付、正方教务、阿里云 OSS 均无抽象层与替换预案
- **组织流程**：on-call / 应急响应预案 / 事故复盘 / 安全事件响应（ops 手册有 SOP、无演练）
- **法律文本本体**：用户协议/隐私政策正文（规则页机制存在但无默认种子文本，文本合规性未审）
- **容量模型**：无 DAU 假设、无容量规划文档

### 建议的后续动态验证清单
真机 skyline 滚动与分享验证 → ZAP 对 staging 全量跑并升格为门禁 → k6 四场景压测 → 微信支付沙箱全链路走查（含天阙分支去留决策）→ 数据库恢复演练一次 → 修复后全量 `mvn test -Pci` 复跑。

---

*报告生成：2026-09-18（三批共 13 个审查维度 + 1 次动态验证）。审查覆盖 15 大类 184 功能项 + 合规/SRE/数据库/移动端/供应链/测试六维度 + 动态验证。新发现合计约 **170 项**（第一批功能审查 ≈108 项：P0×4/P1×21/P2×38/P3×45+；第二批六维度 ≈60 项，其中 10 项 P0 级；第三批动态验证 +2：mini type-check 失败/useAnalytics 白屏回归、工作树未跟踪迁移风险）+ 历史未修登记约 30 项 + 接受风险 14 项。*
