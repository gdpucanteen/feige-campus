# 跑腿业务全维度深度审查报告 V2

- 检查日期：2026-11-06
- 检查范围：`server-v2`（feige-commerce/feige-money/feige-web/feige-infrastructure/feige-bootstrap/feige-social/feige-identity/feige-contracts）、`apps/mini-program/src/v2`、`apps/admin/src/v2`、`packages/api-contract`、`packages/i18n`
- 检查方法：6 条并行静态审查线（订单生命周期/资金结算/骑手体系/小程序前端/IM·头像/管理后台·契约）+ 4 项只读门禁实测 + 2 条专项探索线（后台设置盘点/跑腿×二手联动）
- 前序报告：`2026-10-12-errand-full-dimension-review.md`（25+ 轮审查-修复循环后的存量基线）
- 结论：**P0×6、P1×17、P2×40+、P3×30+**。与 2026-10-12 前版相比，当时的四处结构性断点（审批/裁决/收益入账/媒体审核）已修复，本轮 P0 为**修复循环之后新引入或新暴露**的问题。多数资损防线（支付幂等/结算三防线/退款防双花/DM 投递语义）工程质量上游，但产品闭环多处断裂。
- 证据边界：**全部为静态代码走读**，未跑测试、未连 Docker/staging；4 项只读门禁（contract-sync/metrics-contract/schema-catalog/docs-index）当轮实测全绿；检查时工作树含未提交改动。本报告不构成 staging/生产可用性证明。

---

## 一、P0（发布阻断级，6 项）

### P0-1 订单取消/过期后用户才付款成功，钱扣了无自动退款
支付单有效期 30 分钟（自发起算）与订单未付款期限 30 分钟（自下单算）错位：第 29 分钟发起支付、第 35 分钟付款成功时订单已过期，钱被 capture 进担保池，只落一条"孤儿支付"审计（注释自认"人工/补偿任务据此退款"），**该补偿任务不存在**。交易域退款闸要求订单"退款中"而订单是 UNPAID；自助退款端点又排除担保户。对比：活动报名同场景有自动原路退款（`TradePaymentEventHandler.java:139-157`），跑腿没有。
证据：`ErrandLifecycleService.java:142-175`（orphan 仅审计，已当轮人工复核）；`ErrandCompletionService.java:362-377`（PAYMENT_TIMEOUT 不查支付事实）；`ErrandSettlementService.java:182-193`（取消/过期不关闭在途支付单）；`MoneyPolicy.java:49`。

### P0-2 新骑手无法入驻（建档死锁）
三条路互相卡死：考试回传因 `requireProfile` 404；交材料因 `training_passed_at` 为空 400；唯一能建档案行的 `acceptTermsAndEnsureRow` 排在培训闸之后。测试没发现：替身放宽了门禁（`CommerceFakes.java:954,976`）、Java 用例先手动建档。**新人供给端为零。**
证据：`rider-onboarding/index.vue:31,83,605,707`；`RiderApplicationService.java:265,335,344`；`RiderSelfServiceGuardTest.java:265`。

### P0-3 骑手被停用后其已送达订单任何方式都完成不了（两条审查线独立发现互相印证）
完成迁移与"结算前资质复核"同一事务，复核抛错→整笔回滚：收货码 403、自动完结只进失败账（不写阻断原因不进救援队列）、管理员 FORCE_COMPLETE 同样回滚、DELIVERED→CANCELLED 状态机不允许。停用不扫在途单、不通知任何人。单测用不回滚的 `passthrough` 事务 → **测试假绿**。
证据：`ErrandServiceSupport.java:228-232,345-352`；`ErrandCompletionService.java:130-135,186-193,244-256`；`JooqUnitOfWork.java:61`；`ErrandSettlementIdempotencyTest.java:129-137,355-368`；`RiderApplicationService.java:426-440`（停用只写 suspended_until）。

### P0-4 资格闸把在途单藏起来
"我接的"与接单广场共用 `eligible=false` 闸：下线/配额满(20)/时段外/停用都让骑手**看不到自己手上的单**，无法取货/送达/交码/放弃/交接，定位心跳停，2 小时后被自动判违约扣款。i18n 文案却承诺"进行中的订单不受影响"（`zh-CN/mini.json:1412`）。
证据：`errand-order/index.vue:56,716,722-723,1127-1131,1756-1758`；`JooqRiderEligibility.java:224-244`；`V2CommerceConfiguration.java:299`。

### P0-5 骑手收入结构性取不出来（两条审查线独立发现互相印证）
收益入 `RIDER_EARNING` 科目，钱包只读 `USER_WALLET`，**全系统无结转路径**；自助提现 fail-closed 503（D1 决策），提示"管理员后台人工处理"，但管理端只有完成/拒绝/回执接口、**没有代提入口**，`requestWithdrawal` 主代码无调用方。前端"可提现余额"指向不含收益的钱包（`rider-earnings/index.vue:79-84`）。跑腿线越跑，账上越多取不出的负债。
证据：`JooqPaymentQuery.java:143-188,239-244`；`WalletApplicationService.java:835-842`；`JooqWalletRepository.java:114-118`；`V2WithdrawalController.java:128-138`；`V2AdminWithdrawalController.java`（全文无创建入口）。

### P0-6 拉黑不能阻断跑腿接触
用户拉黑骚扰者 B 后，B 仍可在广场抢 A 的单，接单后联系窗口打开即见 A 真实手机号。跑腿域 grep `UserBlock/blocked` 零命中；对比私信域有 `requireNotBlocked`（`DirectMessageApplicationService.java:462`）。
证据：`ErrandContactService.java:49-57`。

---

## 二、P1（重大逻辑缺陷，17 项）

### 时序与状态机
1. **接单时刻继承缺陷**（两条线印证）：A 骑手 10:01 接单、11:55 放弃，B 11:56 接手——取货期限仍按 A 时刻算，B 剩 10 分钟，超时判违约**扣款 1%**，旧骑手 escape。`ErrandOrder.java:615-625,1162-1163,579-593`；`JooqErrandOrderRepository.java:486-491`；`ErrandV4FulfillmentFlowTest.java:637`（只断言保留，未测再接单）。
2. **超时扫描饿死**：每类每轮从最小 ID 起、上限 500 行，永久命中的旧单累计超 500 条后新到期单永远轮不到。`CommerceTimeoutDispatcher.java:54,177-200`；`JooqErrandOrderRepository.java:509-525,699-712`。
3. **争议态不在任何扫描**：DISPUTED/POST_COMPLETION_DISPUTE 无超时无自动 SLA，双方资金永久压担保户。`ErrandCompletionService.java:205-207,479`。
4. **用户"要求送达时间"不参与任何超时判定**：`serviceWindowStart` 全链路无人消费；选 2h 送达系统容忍 2h+4h 迟送零后果。`ErrandLifecycleService.java:242-243`；`ErrandCompletionService.java:328-343`。
5. **"我接的"列表按 ID 升序旧单在前**，控制器丢弃 `state` 参数；在途单沉底不启动定位心跳。`JooqErrandOrderRepository.java:427-433,708`；`V2ErrandOrderController.java:127-134`。
6. **定位跳点死锁**：跳点判定不看时间差（150m/30s≈18km/h），判跳后末点不推进，之后永远 `JUMP_DETECTED`；送达时 `stopTracking` 把异常覆盖成 STOPPED 并清空原因 → `LOCATION_ANOMALY` 自动完结分支是死分支；`ERRAND_LOCATION_STALE` 事件和 `LOCATION_STALE` SLA 无生产触发点。`ErrandLocationService.java:81-83,192-198,206-214`；`ErrandOrder.java` 停止链路 `ErrandLifecycleService.java:342`。

### 资金
7. **3% 平台佣金与违约扣款滞留担保负债户**（两条线印证）：`SettlementKind` 无跑腿佣金类型（只有二手 `SECONDHAND_PLATFORM_FEE`），平台收入账少记、担保负债虚高、对账漂移。`CommercePolicy.java:56-85`；`SettlementLegPlanner.java:180-181`；`SettlementCommand.java:41-75`。
8. **违约扣款失败静默吸收**：新骑手（未结算过收益）违约零成本是结构性结果；只打 ERROR 落 audit，无补偿工单无 gauge。`CommerceSettlementWorker.java:210-215`；`ErrandServiceSupport.java:309-325`；`CommerceAnomalyGauges.java:34-102`（四组读数不含 debit 失败面）。
9. **退款到余额非原路** + 自助提现关闭 → **用户拿不回真钱**（只能管理端人工）；契约/文案未明示"退至钱包余额"。`ErrandOrder.java:497-511`；`JooqPaymentQuery.walletAccountOf:207-221`。

### 数据口径
10. **好评率显示错两个数量级**：契约/后端 rate 0~1，前端按 0~100 再 `Math.round` → **90% 显示 1%、40% 显示 0%**（5 处消费点）。`UserReputationApplicationService.java:36`；`openapi.yaml:14033`；`growth.ts:44`；`user-profile/index.vue:29`；`growth/index.vue:133`；`membership/index.vue:45`；`secondhand-order/index.vue:2060`。user-profile spec 默认 mock `rate:0` 测不出。
11. **时区全线按 UTC**：跑单数据"今日"北京 08:00 才翻日；骑手时段/校园开放时段/配额按 UTC（管理员配 22:00–06:00 实际生效 06:00–14:00）；同仓积分任务已用 Asia/Shanghai。`RiderApplicationService.java:200`；`RiderServiceDay.java:48-52`；`JooqRiderEligibility.java:263-266`；`ErrandCampusZoneService.java:28-29`。
12. **跑单数据口径失真**：契约写"未结算计 0"实际完成即计（不扣违约、已退款不剔除）；档案卡恒显"已完成 0 单"（`completedCount` 未下发）；无准时率/里程/时长。`ErrandOrder.java:738`；`JooqErrandOrderRepository.java:891-901`；`openapi.yaml:15068,15420-15421`；`V2RiderProfileController.java:43-46,191`。

### 风控与入驻
13. **入驻审核形同虚设**：题库和答案在前端，分数客户端上报，`POST {score:100}` 直接过；`approve` 不校验材料/培训/条款；必交材料无定义；不校验学生认证。`RiderApplicationService.java:260-276,400-418`；`V2RiderProfileController.java:51-52`。
14. **媒体必须已过审才能提交证据**（依赖机审配置）：机审未配置/超 1M/判风险全进 PENDING，骑手上传即提交 → `MEDIA_REJECTED`，取货/送达被卡；错误文案还写着"不能作为跑腿证据"。`JooqErrandEvidenceMedia.java:57-63`；`ErrandEvidenceService.java:144-147`；`MediaApplicationService.java:609,617-633`。
15. **小号刷单无防御，自单拦截无直接测试**：只挡同账号；小号下单主号接，¥2 单付 6 分佣金换 +10 积分（无日上限）+每日任务+双向 5 星；无设备/手机号/付款人关联；测试目录自单拦截用例 0 命中。`ErrandOrder.java:545-548,901-909`；`GrowthApplicationService.java:179-185,242`；`ErrandCompletionService.java:315`。
16. **新单不触达任何骑手**：支付成功只通知发布者；无在线骑手扇出、广场不轮询；2h 无人接自动退款——与"加价功能缺失"叠加 = **订单自然死亡率 100%**。`ErrandLifecycleService.java:210`；`TradeOrderNotificationHandler.java:25-27,150-157`；`errand-order/index.vue:1419,1838-1849`。
17. **通知文案错误/裸露**：骑手放弃→发布者收到"跑腿货款已结算"；`picked-up` 对不上文案表 `picked`（标题显示原始键名、正文 JSON）；去重键=模板+订单 → 第二次放弃不再通知。`JooqCommerceNotifier.java:89,91,115,120-124`；`ErrandLifecycleService.java:305,322`。

### 前端
- **订单详情无状态时间线**：契约全量下发 `acceptedAt/pickedUpAt/deliveredAt/completedAt/cancelledAt`，页面只渲染 `createdAt`，5 个时间字段零消费（管理端 orders 页反而有 timeline）。`openapi.yaml:15300-15306`；`errand-order/index.vue:90,714-715`。
- **详情无对方头像/昵称/评分卡**：契约下发 `publisher/rider` 快照（`openapi.yaml:15267-15268,12577-12595`），页面零消费；`getUserRating/getErrandRatingSummary`（`trade.ts:227,601`）已封装零调用。
- **"接单→看号→放弃"可批量收割隐私**：一接单即开放真实手机号，服务端不留痕（只有客户端自报事件），放弃不耗配额。`ErrandContactService.java:53-56,123-129`。
- **DM 离线零触达**：私信通知只走站内 WebSocket 渠道（拍板过的配额取舍），不接微信订阅消息；订阅消息渠道本身已实现且 errand 路由可用。`SocialNotificationEventHandler.java:64,86-93`；`WechatSubscribeMessageChannelAdapter.java:34-35,61-64`。

---

## 三、P2（40+ 项，按域压缩）

**权限/安全**：搜索接口向全校下发进行中订单敏感信息（双方身份+物品价值+风险等级+争议状态，`JooqErrandOrderRepository.java:456-469`，两条线印证）；用户侧接口对所有管理角色放行绕过管理端权限矩阵且读证据不落审计（`ErrandReadModelService.java:79-86`）；4 位收货码可持续爆破（锁定时计数清零=每 30min 刷新 10 次，锁定事件类型已定义从未发布，`ErrandReceiptCodeService.java:189-198`）；幂等键"只查不用"（accept/release/dispute/cancel/handoff/urge 只检查头存在，契约承诺的"同键不同体 409"未实现，**接单胜者网络重试被误报"已被接单"**，`V2ErrandOrderController.java:291,310,399,416`）；定位隐私窗口过宽（完成后到保留期发布者仍可读、保留期从接单算、无上报频控、前端裸经纬度文本）；距离客户端自报（填 0 绕过骑手 5km 上限，取送点无坐标，`V2ErrandOrderController.java:198,431`）；真实手机号直接下发无隐私号（争议态可见窗口无期限，`ErrandContactService.java:96-139`）。

**资金**：账务并发测试矩阵有洞（缺"提现冻结 vs 消费""退款在途 vs 收益放款""cancel/expire vs dispute-resolve"并发用例）；对账停摆无告警（依赖渠道账单导入三条件，`MoneyJobDispatcher.java:96-127`）；提现无限额配置；高风险订单仍可收货码完成+放款（`ErrandFulfillmentTransitionPolicy.java:295-299`）；售后支持用户但骑手收益已放款 → 无跑腿赔付类型（`CompensationKind` 无对应项）；平台佣金无结算科目（同 P1-7）。

**订单生命周期**：管理员强制取消/完结争议单后争议仍 OPEN（用户被永久锁住，`ErrandOrder.java:701-702,963-983`）；风险标记"免审批"只改控制器服务层仍强制审批（假绿，`V2AdminErrandRiskController.java:259-263`）；证据提交无订单状态限制+交接后旧骑手取货证据不计数（`ErrandEvidenceService.java:116-131`；`ErrandHandoffService.java:90-93`）；交接不需要发布者同意+多条关键路径不发通知（交接发起/确认不通知发布者和承接人、用户/管理员取消不通知骑手、违约只通知发布者被罚骑手不知情，`ErrandHandoffService.java:113-115,173`）；放弃接单零成本无上限不统计（囤 20 单临近超时放弃免违约，`ErrandOrder.java:611-625`；信用分已被 V115 下线）；催单无总次数上限、只有第一次触达（`ErrandUrgeService.java:72-82`）；下单不校验校区服务时段（服务区关闭照常付款→等 2h 退款，`ErrandLifecycleService.java:238-241`）；报价与下单无闭环（报价纯参考，订单金额不可变，`ErrandFulfillmentConfigService.java:370-386`）；履约策略迁移判定只覆盖完成类迁移（接单/取送/取消/争议/交接绕过，P3 升格风险）。

**骑手体系**：停用无通知/无原因/无永久封禁只能手填 RFC3339（协议却承诺永久封禁）；停用无起始时刻（停用前完成未结算的单也被拦，`ErrandServiceSupport.java:346-351`）；违约成本 1% 且骑手不知情（页面无扣款记录取消单显示"待结算"）；接单前看不到到手金额（3% 不透明）；评分口径混杂（rateeSummary 不分角色且无调用方、好评率跨校混跑腿+二手、无样本门槛无去重、退款单计分）；评价读路径缺失（提交状态只在本地、重进页面 409、骑手看不到收到的评价）；交接体验差（手输 36 位 UUID、不通知、放弃后要约残留）；管理端无法处置骑手在途单（无骑手筛选、无转派、`recentOrders` 不渲染、无履约指标列）；审核假闸（前端强制审批单后端不要求，`riders/index.vue:690-691,738`）；收益页路由注释隐藏（`router/index.ts:190-196`）；骑手协议承诺未实现（实名/T+1/结算明细/违规扣分/永久封禁——**合规风险**，`zh-CN/mini.json:2215-2227`）；入驻 P0 修复时必现 `serviceAreas` 空数组崩溃（后端省略字段前端 `.join` 崩，`V2RiderProfileController.java:205`）。

**IM/头像**：跑腿双方无任何站内沟通通道且**这是设计决定**（`ErrandContactService.java:22` 类注释"跑腿不提供站内 IM"；ORDER 卡片显式 `CAPABILITY_NOT_CONFIGURED`，`V2DirectMessageController.java:446-449`）；头像端到端链路不存在（契约 3 处 `avatarUrl` 恒缺席、identity 无 avatar 列、`AVATAR` 媒体用途零消费方、全界面首字母色块）；DM 四页不渲染头像图片与 feed 口径分裂；正式会话发消息无频控；DM 不支持图片/语音（显式拒绝）；消息正文 90 天不可逆销毁无用户告知（撤回却承诺"争议可核查"）；tabBar DM 红点只在进入 chat/dm-list 时刷新；聊天对手机号/收货码传播无检测；草稿不持久。

**前端**：分享深链角色错位（骑手被当发布者看到发布者按钮全 403，`roleParam` 缺省 PUBLISHER `errand-order/index.vue:712`）；weapp 双导航栏（config 无 `navigationStyle:'custom'`，原生栏+自绘顶栏同屏）；列表无状态筛选（service 已支持 `state` 参数）；地图整体缺失（无 `<map>`/无选点/无 key，骑手位置=文本坐标）；发布页费用区间写死 ¥2–¥100000 不读本校区间（`errand-publish/index.vue:177,183`）；UNPAID 无支付时限提示（契约未下发 expiresAt）；发布页无协议勾选/无跑腿服务协议 docKey（入驻页反而有完整协议流程）；评价不持久/对方评价不可见。

---

## 四、P3（30+ 项，压缩）

原生导航栏标题不随 i18n；rider-earnings 无下拉刷新；tab 切换丢状态；403 专属态缺失（重试永远失败）；金额格式化双轨（formatMoney vs `(minor/100).toFixed(2)`）；价值声明浮点换算；UNPAID 支付时限；交接 UUID 手输；详情视图仍渲染收件箱/FAB/加载更多行；chat v-html（已转义受控）；WS 帧不带引用；催单注释 429 实际 409；契约漂移清单（/cancel 角色含管理员实现只有用户、/release 引用不存在路由、费用 min/max 写死 vs 按校配置、paymentId/settlementId 从不下发、V100 注释公式与代码不一致）；资质等级实际无效（发布页写死 tier=1、无上限可造无人能接的单）；`serviceAreas`/`vehicleType` 装饰字段（接单判定不读）；API 可审批已驳回档案；转校骑手无法建档（主键全局 account_id）；`not-onboarded` 死分支；RIDER_BANNED 原始枚举外露；定位精度缺失按 0 上报、无校园围栏校验、distanceMeters 是档位非实测；逾期方法不校验源状态；售后裁决对无完成事实订单 NPE→500；二手订单通知落地页无订单号直达；`check-ledger-intact.mjs` 守的是文档台账非资金账本（资金账本无"余额=Σ分录"离线试算门禁）。

---

## 五、你点名项直答（2026-11-06）

| # | 问项 | 现状 |
|---|---|---|
| 1 | 配送员（骑手） | 4 个 P0（入驻死锁/停用卡单/资格闸藏单/收入取不出）+ 审核形同虚设 + 放弃零成本——**供给端结构性不可用** |
| 2 | 资金 | 防线扎实（幂等/三防线/防双花），但 4 个结构性断裂（孤儿支付/佣金滞留/收入不可提/违约扣款静默） |
| 3 | 跑腿订单明细 | 详情缺状态时间线/对方信息卡/价格拆解展示——契约字段大量闲置 |
| 4 | 用户历史订单 | 无状态筛选、升序旧单在前、切 tab 丢状态 |
| 5 | 事后打赏 | **不存在**。资金侧仅 TIP 预留枚举全部 fail-closed（`PaymentBizType.TIP`/`SettlementKind.TIP`/`LedgerCategory.TIP` 三处，检索确认） |
| 6 | 太久没接→加价 | **不存在**。V100 注释明写"不做动态溢价"；唯一兜底=付款 2h 后自动取消全额退款；绕行路径（取消重发）的新单反而排在池尾（ID 升序）且旧款未退前资金双占 |
| 7 | IM 消息 | DM 与订单零交集是设计决定；DM 本身工程质量上游（幂等/双闸/WS 治理/投递语义），但离线零触达+正式会话无频控 |
| 8 | 头像 | **全产品无头像链路**（上传→存储→展示全缺）；契约字段恒缺席；全部界面首字母色块 |
| 9 | 跑单数据 | 四桶存在但口径失真（UTC 翻日/收入口径与契约矛盾/完成数恒 0/好评率数量级错误）；无准时率/里程/时长 |
| 10 | 排行榜 | **骑手榜不存在**（仅一个无引用 i18n 键 `riderRankingTitle`）；邀请榜质量不错可作模板（`InviteLeaderboardWindow`/`JooqInviteRepository.java:308-360`） |
| 11 | 地图接入 | **完全缺失**（无 `<map>` 组件/无 `Taro.chooseLocation`/无地图 key）；数据源已是脱敏坐标，上地图零障碍 |
| 12 | UI 细腻度/完善度 | 工程面优秀（幂等/防重/定时器清理/错误面细分/i18n 102 keys 四语言零缺失/按钮矩阵对齐）；细节欠账见 P2/P3 |

**已确认正常的方面**：并发抢单 CAS（状态+版本+READ COMMITTED，败者准确 409）；支付幂等+担保业务 live 唯一闸+DB 兜底；结算三防线；退款防双花（一张在途工单+金额≤refundable）；收益与退款互斥；支付回调验签→商户号→租户钉扎→Inbox→三复核→重复回调 DUPLICATE→第二渠道交易号转补偿+原路退；收货码 BCrypt+AES-GCM+明文仅发布者可解；提现安全设计（两阶段冻结/STUCK 绝不解冻/RECONCILE_PAYOUT durable job/MFA+双轨审计）；DM 工程质量（clientMessageId 幂等/IDOR 双闸/逐帧令牌复验/REST 单一事实源+15s 轮询对账/WS 失败回退 REST 同键幂等/afterCommit 推送/重连补发/跨副本扇出补账）；管理端资金强操作 MFA+审批+审计三重保护；i18n 102 keys 四语言零缺失；游标分页代际守卫；防重复提交；定时器全量清理；状态×角色按钮矩阵与后端 guard 对齐；自单自接同账号拦截+交接不能给发布者本人；订单快照隔离配置变更（历史订单永远用快照）。

**PM 缺失能力清单（检索确认全部不存在）**：加价/追加悬赏、打赏、骑手榜、地图选点/实时位置地图、改地址/改备注（跑腿控制器无 PUT/PATCH）、管理员转派、指定骑手/收藏骑手、预约单/定时单、多点取送、重量档（V4 删）、保价/价值风控、恶劣天气补偿、订单分享卡片（深链存在但角色错位）、部分退款/部分赔付、接单后取消费、订单级客服工单、订单聊天室/ORDER 卡片、DM 图片/语音、群聊、客服站内会话（仅微信客服二维码）、头像上传链路、准时率/里程/时长聚合、放弃/违约次数统计、信用分（V115 已删）、派单/接单优先级、保证金、违规记录实体、永久封禁、骑手申诉。

---

## 六、后台设置项盘点（当轮专项探索）

### 表 A：当前可配项总表（四层对照）

**跑腿履约配置**（`errand/settings.vue` ↔ `POST /admin/errand/config/drafts` ↔ `errand_fulfillment_config` V38/V98/V100 ↔ 订单快照/动作热读，按校粒度，版本链+回滚+checksum+change_reason 审计）：
pickupEvidenceReq/Min/Max、deliveryEvidenceReq/Min/Max（REQUIRED/OPTIONAL/DISABLED）、phoneVisibleMinutes(30)、autoCompleteHours(48)、receiptCodeMaxAttempts(5)、evidenceRetentionDays(180)、postSaleWindowDays(7)、riskExempt(false)、minFeeMinor/maxFeeMinor(200/10⁷)、quoteBaseFeeMinor/quotePerKmFeeMinor(300/100)、urgeCooldownMinutes(30)。

**跑腿 zones**（`errand/zones.vue` ↔ `errand_campus_zone` V40）：name/openMinute/closeMinute（跨零点支持）/serviceable，**无地理围栏**；时区 UTC。

**SLA**：层级（WARN/BREACH/CRITICAL）与类型词表（7 种）**硬编码**；时长非配置（唯一自动触发：送达超时直升 CRITICAL，deadline=4h 硬编码）。

**二手设置**（`secondhand/settings.vue` ↔ `secondhand_global_setting.settings_json` V41，按校单行+version 乐观锁+reason）：quota.freeListingQuota(4)/freeUnlimited/membershipTriggerEnabled、membership.plans（≤4 行，快照进权益表）、feePolicy 四项 bps（**二手费率已可配**，对比跑腿佣金硬编码——范式不一致）、graduationSeason、imRetention（前端固定 90 天不可改）、moderation.reviewEnabled、expiryHandling、notificationTemplates（≤8）。

**校区**（`settings/campuses.vue` ↔ `school` 表）：name/status/memberSwitchPolicy(V69)/latitude/longitude(V78)；`student_verification_enabled` 由 access-policy 页管。

**功能总开关**（`settings/switches.vue` ↔ `forum_setting` V52，GLOBAL）：identity.registrationEnabled/loginEnabled、content.postingEnabled、social.commentingEnabled/dmEnabled、commerce.secondhandPublishEnabled/secondhandOrderEnabled、**errand.publishEnabled/acceptEnabled**、reward.checkinEnabled、money.withdrawalEnabled；各域应用服务经 Supplier 每请求热读。

**forum 阈值 32 键**（`forum/settings.vue`+`feed.vue`）：评论页大小/楼中楼/举报折叠阈值/私信撤回窗/离线补发批/收藏夹上限/评论冷却/评论日限/三个机审开关/表态档位/feed.recommendMode/内容页参数/money.payoutReconcileTimeoutMinutes(120)。13 个阈值键 compose-once 重启生效（页面如实提示）。

**钱包/支付/安全**：提现裁决队列（非配置页，MFA 强制）；**未找到提现最低/最高金额、手续费配置**；支付渠道只读+V119 凭据保险柜（WECHAT/TIANQUE，机密只进不出）；security_policy EAV 九条+两条告警阈值；admin_ip_whitelist CIDR。

### 表 B：硬编码候选清单（→ 本轮 V147 落地 14 项）

| 项 | 当前值 | 定义位置 | 通路 |
|---|---|---|---|
| 支付超时 | 30min | `CommerceConfiguration.java:85` | 无 |
| 骑手接单/取货/送达窗口 | 2h/2h/4h | 同上：85-86 | 无（送达窗已作 SLA deadline 来源） |
| 卖家佣金/骑手佣金/骑手违约扣 | 2%/3%/1% | 同上：87；`CommercePolicy.java:57-85` | 无（二手同类已可配） |
| 收货码锁定时长/重生成冷却 | 30min/2min | `ErrandReceiptCodeService.java:191,33` | 无（次数上限已可配） |
| 定位阈值（精度/过期/跳点/保留） | 100m/3min/150m/7d | `ErrandLocationService.java:81-83` | 无 |
| 骑手距离上限/日配额 | 5000m/20 | `V2CommerceConfiguration.java:298-299` | 仅环境变量，无 UI 无租户维度 |
| ETA 公式常量 | 10min+200m/min+5min | `ErrandFulfillmentConfigService.java:379-384` | 无（注释明示不走配置） |
| 物品价值上限 | ¥5000 | `ErrandOrder.java:312` | 无 |
| 催单次数上限 | 无上限 | `ErrandUrgeService.java:72-82` | 无 |
| 积分分值组/签到递增 | 发帖5/评论2/完成10等 | `GrowthApplicationService.java:19,37-38,242-268` | 无 |
| 邀请阶梯档位 | 3人+30/5人+60/10人+150/20人+300 | `InviteTier.java:19-26` | 无（V136 注释明示本轮不做） |
| 培训及格线 | 80 分 | V91 注释+培训接口 | 无 |
| SLA 升级阈值 | DELIVERY_OVERDUE 直升 CRITICAL | `ErrandCompletionService.java:470-485` | 无 |

配置架构三种成熟范式并存：版本链（跑腿，最强：回滚+checksum）、单行 JSON+乐观锁（二手/forum_setting）、EAV（security_policy，最弱无审计链）。配置下发：`ErrandConfigScheduledPublishWorker` 60s 轮询到点切换；运行时无缓存层直接查 `findPublished(tenantId)`；小程序经 `GET /errand/quote` 读到建议价/区间/ETA。i18n 四语言设置页文案齐全。

---

## 七、跑腿×二手联动审查（当轮专项探索）

**总判**：两域在 commerce 模块内**源码级零耦合**（双向 grep 零命中），全部联动发生在契约层（money/event）、资金域路由、共享基础设施（settlement worker/超时调度器/通知/评价聚合）、共享配置与前端共享页面。28 个接触面中最重要的：

| 接触面 | 方式 | 关键点 |
|---|---|---|
| 结算命令唯一出口 | 共享 `SettlementCommandPort` | 跑腿退款复用二手 `ESCROW_REFUND`；二手有 `SECONDHAND_PLATFORM_FEE`，跑腿佣金无对应类型（P1-7 根因） |
| 支付事件路由 | 同一 `TradePaymentEventHandler` 按 bizType 分流 | `ERRAND→errands.consumePaymentSucceeded`；退款成功联动仅 VIP，SECONDHAND/ERRAND 显式跳过 |
| 管理端统一订单 | 同一 `V2AdminOrderController` | **仲裁显式拒绝跑腿**（:250-252）；订单详情/沟通记录仅二手（:304-357，前端按钮 disabled 注释"不装样子"） |
| IM 会话绑定 | `ConversationListingLinkPort` | **listingId 钉死二手**（bind 校验 `secondhand_listing` 表存在性）；跑腿无会话锚点 |
| 好评率 | `UserReputationApplicationService` 混算两域跨校 | 二手卖家概览只算二手表、跑腿 rating-summary 只算跑腿表——**同一"好评率"三入口口径不一致** |
| 积分 | 同一 GrowthEventPort | `ERRAND_COMPLETE(10)`/`SECONDHAND_DEAL(10)`/`TRADE` 任务双认；无交叉引流 |
| 地址簿 | 共享用户资产 | 跑腿取送与二手自取共用 |
| 认证快照闸 | 共享 `StudentVerificationSnapshotPort` | 二手 8 处消费；骑手流程不校验（P1-13） |
| 媒体用途 | 共享 `MediaPurpose` | 二手商品图复用 CONTENT_IMAGE，**无二手交易凭证用途**（对比 ERRAND_PROOF 完整取证链） |
| 低代码 ORDER 卡片 | 组件已注册、**零数据接线** | `data-source-fetcher.ts`/`action-executor.ts` grep "order" 零命中 |

**已断开的联动**：仲裁只属二手（跑腿显式拒绝）；管理端跑腿详情/沟通记录未建模；ORDER 卡片无数据源；`errand.delivered`/`errand.settlementDue` 事件无消费者（WARN 点名清单）；LedgerCategory 无法按域拆分流水（按 WITHDRAWAL/TIP 筛直接 503）；二手通知落地无订单号直达。

**联动 roadmap（未实施，建议单独立项）**：
1. **二手订单×跑腿配送**（P1 大 feature）：二手 `deliveryMode`（现仅 CAMPUS_PICKUP/EXPRESS/IN_PERSON）加 ERRAND、下单联动建跑腿单、运费快照、双端 UI、资金闭环
2. **会话绑定端口泛化**：`ConversationListingLinkPort` target_type 泛化 → 跑腿订单会话锚点 + ORDER 卡片接线
3. **好评率口径拆分**：按域拆分统计、三入口口径统一
4. **VIP 折扣覆盖跑腿**：会员折扣现仅折二手费率（`SecondhandFeeCalculator.java:26-29`）
5. **二手交易凭证**：`MediaPurpose.SECONDHAND_PROOF`
6. **积分/额度交叉引流**：跑腿完成送二手发布额度（`SecondhandQuotaGuard` 与跑腿完成事件零消费关系）

---

## 八、修复优先级（发布阻断排序）

1. P0-2 骑手入驻死锁（供给端为零）
2. P0-5 骑手收入取不出（干完活拿不到钱）
3. P0-3 停用骑手卡单（资金卡担保+自动完结死循环+测试假绿）
4. P0-1 孤儿支付自动退款（用户钱被扣没订单）
5. P0-4 资格闸藏在途单（看不到自己的单还被违约扣款）
6. P0-6 拉黑不拦跑腿（骚扰链路）
7. P1-1 acceptedAt 继承（新骑手被误罚）
8. P1-16 新单不触达骑手 + 加价缺失（订单自然死亡）
9. P1-10/11/12 数据口径（UTC 翻日/好评率数量级/收入口径）——榜单与数据可信度地基
10. IM×订单 + 头像链路（履约沟通断层+识别度缺失）

**运营注意**（AGENTS.md 登记在案）：裸跑缺省 `EVENTS_TRANSPORT=memory`（投递即成功、无下家、重启即丢），事件驱动功能静默失效——P0-1 的孤儿支付正是该模式的资损放大器，**staging 冒烟必须带 RabbitMQ**。

## 九、本轮配套动作

- **设置项扩展（已同步实施，V147）**：表 B 前 14 项全部迁入 `errand_fulfillment_config` 版本链范式（默认值=现硬编码值，上线行为零变化），详见迁移 `V147__errand_config_operations_expansion.sql` 与 `apps/admin/src/v2/views/errand/settings.vue` 六个新分组。
- 联动 roadmap 六项与 PM 缺失能力清单待排期。
