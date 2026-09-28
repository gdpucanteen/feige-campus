# 跑腿功能深度检查报告与优化路线图（2026-09-28）

审查方式：4 路并行只读深查（后端领域 / 小程序端 / 管理后台与契约 / 事件·观测·文档），全部结论带 file:line 证据。
本文只代表本审查时点状态；发布判据仍以 `docs/operations/V2-RELEASE-CHECKLIST.md` 为准。

---

## 0. 一句话结论

**领域引擎接近顶尖，产品链路没有打通。** 跑腿后端是一台做工精良的"状态机引擎"（三轴状态机 + CAS 抢单 + 资金幂等 + 审批咽喉），但装配层缺四块拼图（支付消费、结算 worker、超时调度、骑手审批），前端只是一个 292 行的演示详情页。**当前跑腿端到端不可用**——这与 `docs/architecture-v2/V2-DELIVERY-AUDIT-2026-09-22.md:921` 的总体 NO-GO 一致。

---

## 1. 系统联动断点（P0，生产链路现在就是断的）

| # | 断点 | 证据 | 后果 |
|---|---|---|---|
| 1 | 支付成功事件无消费者：`consumePaymentSucceeded` 无任何生产调用方，money 队列登记为空 | `ErrandApplicationService.java:255`；`V2EventBusinessHandlerConfiguration.java:77-100`；`NotificationEventHandlersTest.java:495` | 真实运行中订单永远停在 CREATED，进不了 PAID |
| 2 | `commerce_settlement_command` 有写无读：feige-money 无 worker 消费 RIDER_EARNING / ESCROW_REFUND / ESCROW_RELEASE / RIDER_DEBIT | 唯一写侧 `JooqSettlementCommandQueue.java:99`；`ErrandRefundTicketIT.java:69-71` 自认"停在 PENDING 是缺陷现场"；`audit-evidence/w2/w2-5-settlement-loop.md` 六条 grep 取证 | 骑手收益、退款命令永久 PENDING，钱不动，且无指标无告警 |
| 3 | 骑手审批无写入口：`approved_at` 无任何生产写路径（资质"V2 只读"），全仓无管理员审核端点/页面 | `RiderQualification.java:16-25`；`JooqRiderProfileRepository.java:114-126` 钉死 BASIC/未审批；`JooqRiderEligibility.java:76-79` 未审批=INACTIVE | 所有骑手恒 INACTIVE，接单在真实部署中不可能成功 |
| 4 | 超时补偿无调度器：`PAYMENT_TIMEOUT / ACCEPTANCE_TIMEOUT / DELIVERED_AUTO_COMPLETE / SETTLEMENT_SUBMIT` 四类逻辑完备但全仓无 @Scheduled/CronJob | `ErrandApplicationService.java:179-191, 609-650`；@Scheduled 全清单无 commerce 项；`k8s-v2/` 无 kind: CronJob | 未付款单、无人接单单、送达未确认单全部滞留 |
| 5 | 下单入口不存在：控制器无 POST /errand/orders，注释明示"创建订单不在当前 V2 正式产品范围内" | `V2ErrandOrderController.java:86-90` | 产品无源头 |
| 6 | 抢单按钮不可达：骑手详情页只在"我接的"列表定位订单，OPEN 单不在其中；契约也无骑手浏览 OPEN 单的端点 | `apps/mini-program/src/v2/pages/errand-order/index.vue:140-150`；openapi.yaml listErrandOrders role 描述 | 即使有 OPEN 单，骑手也永远到不了能抢单的页面 |
| 7 | 取件码是假凭证：服务端从不下发 pickupCode（恒 null），取件校验只查格式不比对 | `V2ErrandOrderController.java:266, 81-83`；`ErrandOrder.java:140-147`；`JooqErrandOrderRepository.java:49-50` pickup_code 列从不写入 | 骑手乱输 4-12 位即可"确认取件"；UI"仅双方可见"是虚假承诺 |

---

## 2. 业务规则漏洞（高危）

1. **可以接自己的单**：`ErrandOrder.accept` 与服务层均无 `riderId != publisherId` 校验（`ErrandOrder.java:325-338`；`ErrandApplicationService.java:307-342`）——发单者可自履约刷履约事实。
2. **配额 TOCTOU**：配额计数与 CAS 非原子，同骑手并发接 N 张单可突破日配额 20（`ErrandApplicationService.java:564-571`；`JooqRiderEligibility.java:104-108`）。
3. **部分退款后余款永久卡死**：`approveRefund` 仅接受 REFUND_REQUESTED，一笔部分回执后落 REFUNDED_PARTIAL，而终态/中止单不可再 cancel/expire，剩余担保资金无路径退还（`ErrandOrder.java:477-478, 498-501, 432`）。
4. **ACCEPTED/PICKED_UP 无超时出口**：骑手抢单后跑路只能等管理员 `declareRiderDefault`，且该用例无任何生产入口（`ErrandApplicationService.java:179-188, 455-477`）。
5. **通知遗漏与重复**：完成不通知任何人（`complete :374-398` 无 notify）；取消不通知任何一方；违约扣款不通知被扣款骑手（`:471-475` 只通知发布人）；接单存在双通道重复通知（直写旁路 `:340` 与事件消费两套去重键互不抑制）；旁路通知只落库、承诺的投递 worker 不存在（`JooqCommerceNotifier.java:20-31` vs `V2PlatformConfiguration.java:612-631`）。
6. **毒消息热循环风险**：`errand.delivered`/`errand.settlementDue` 落在已被订阅的 trade 队列但刻意不登记处理器，`InboxEventDispatcher` 抛异常后不 ack 不 nack、无 DLX、无专项告警 → broker 无限重投 ERROR 热循环（`InboxEventDispatcher.java:60-64`；`V2EventConsumerConfiguration.java:127-131`）。
7. **幂等键只验存在不消费**：accept/pickup/deliver/complete/cancel 的 Idempotency-Key 同键重试得 409 而非同结果（`V2ErrandOrderController.java:328-333`）。
8. **取货/送达 CAS 与审计非事务**（`ErrandApplicationService.java:344-366`）；**fee 无上限、serviceWindowStart 可为过去**（`ErrandOrder.java:160-176`）。
9. **EXPIRED 折叠为 CANCELLED**：用户无法区分主动取消与超时/违约（`V2ErrandOrderController.java:277-291`）；管理员走 C 端 /cancel 必 409（契约无 approvalRef，`:50-54` 自认）；listErrandOrders 声明 state 参数但后端 503 拒绝（`:115-118`）。
10. **无骑手评价事实源**：`positiveRateBps` 自认无事实（`V2RiderProfileController.java:42-45`）；无打赏/小费/加价路径（`SettlementKind.TIP` 存在但跑腿未接线）。

---

## 3. 各端现状盘点

### 3.1 小程序（`apps/mini-program/src/v2/`）
- 跑腿全部前端 = 1 个详情页 `pages/errand-order/index.vue`（292 行）+ feed 快捷入口（`feed/index.vue:21,53`，跳转不带参数，进来即空态死路）。
- 缺失：发单页、订单列表页、抢单大厅、骑手入驻/个人中心（API 封装存在但零调用，`trade.ts:115-129`）、评价、IM/虚拟号联系。
- 支付完全未接线：`Taro.requestPayment` 全仓 0 命中；AWAITING_PAYMENT 态只有"取消"没有"去支付"（`errand-order/index.vue:27-32`）。
- 状态展示仅 onMounted 加载一次，无轮询/下拉刷新/onShow；`STATE_LABELS` 的 CREATED/PAID 是死键（后端折叠为 AWAITING_PAYMENT/OPEN）。
- 订单关键信息（pickup/dropoff 地点、期望时段、各时间戳）契约有、后端返回、模板一概不渲染——骑手即使到达页面也看不到去哪取送哪。
- 无 GET-by-id，靠翻 5 页×50 条定位单条，>250 条的老单直接"不存在"（`:140-150`）。
- 送达凭证靠手输 mediaId UUID，媒体上传 API 齐备但无人用（`:52`；`content.ts:182-190`）。
- 质量问题：样式硬编码靛蓝破坏暗色模式与设计令牌体系（`design-tokens.scss:22-35`）、无 i18n、无 aria、三页样式复制粘贴。
- **做得好（保留）**：服务端状态裁决口径、幂等键全程复用、4xx 不盲重试、ERRAND_ALREADY_TAKEN 专属文案且有测试、金额纯整数分运算。

### 3.2 管理后台（`apps/admin/src/v2/`）+ 契约（`packages/api-contract/`）
- 唯一触点是 /v2/orders 统一订单队列（二手+跑腿）+ 5 个强动作（FORCE_REFUND / FORCE_RELEASE_ESCROW / FORCE_COMPLETE / FORCE_CANCEL / CLOSE），审计回填 auditLogId、approvalRef 强制、三角色权限——这部分质量高。
- 缺失（契约层就没有，属产品级缺口）：
  - 无 GET /admin/orders/{id}；AdminOrderRecord 13 个扁平字段，无地址/凭证/取件码/时间线 → 退款审批与纠纷裁决没有判断依据（openapi.yaml:2165-2216, 4332-4349）。
  - 骑手治理整体缺失：无骑手列表/审核/封禁/等级端点与页面（admin rider 端点 0 个）；无法单独停接单资格，只能整账号 DISABLE。
  - 无退款待审队列：AdminOrderState 是 order_state 并集，不含 REFUND_REQUESTED 退款在途态，管理员筛不出"待退"。
  - 无提现闭环：契约无提现申请端点，`V2WithdrawalController.java:24-27` 明示拒绝写入——骑手收入无法出金。
  - 无跑腿仲裁：二手有 arbitration 端点，跑腿没有；feedback 工单无交易类目、无订单外键。
  - 无调度/监控/定价/营销配置。
- 契约三方一致性质量高（check-contract-sync 双向门禁 + 棘轮 + 生成类型零 drift），但存在：admin `api/trade.ts` 全模块死代码；两套状态词汇不一致（ErrandOrderState 9 值 vs AdminOrderState 11 值）；过时注释与行为相反（`orders/index.vue:128-129`）。

### 3.3 事件 / 通知 / 观测 / 配置 / 文档
- 架构底座好：事件先落 outbox 与业务同事务（`OutboxAppenders.java:42-49`）、Inbox 幂等消费、命令 business_event_id 唯一。但 `feige.v2.events.transport` 默认 memory（`application.yml:151-153`），生产必须显式 rabbit。
- 观测：跑腿/骑手**零专属指标、零告警、零看板面板**，从未进入指标契约与缺口基线（`V2Metrics.java:10-26`；`v2-alerts.yml` 29 条告警 0 条跑腿；OBSERVABILITY.md 0 提及）。接单时长/完成率/超时率/骑手在线四类核心指标全部不存在；`commerce_settlement_command` PENDING 积压无任何查询/指标/告警。
- 配置：3% 抽成、2h 接单窗、10d 自动确认、5000m 距离、日配额 20 全部硬编码默认值，yml/configmap 无 `feige.v2.commerce` 段，改口径需发版；无任何跑腿 feature flag。
- 文档：`V2-RELEASE-CHECKLIST.md` / `V2-OPERATIONS.md` / `V2-RECOVERY-DRILL.md` / `OBSERVABILITY.md` 对跑腿 **0 处覆盖**（V1 文档反而有完整跑腿对账 SOP）；`EXECUTION-STATUS.md:51`"Task 8 已交付"与 `V2-DELIVERY-AUDIT:250`"进行中"及结算环未修的代码事实三者矛盾；`V2CommerceConfiguration.java:56`"由资金侧消费"注释是愿望不是事实（w2-5 点名后未改）。
- 未验证清单（无实测证据）：端到端生产链路、四类超时任务、结算命令被执行、跑腿观测指标、product-acceptance（0 跑腿场景）、closure 门禁持续 BLOCKED_EXTERNAL。

---

## 4. 行业对标（美团跑腿 / UU / 闪送 / 校园跑腿类）

| 维度 | 行业顶尖做法 | 本仓现状 | 差距 |
|---|---|---|---|
| 下单体验 | 地图选点/地址库、物品类型重量、期望时段、加价小费、备注 | 无发单页，地址等字段后端有位但全链未用 | ★☆☆☆☆ |
| 定价 | 基础费+距离阶梯+重量/时段溢价+小费，平台抽成 | 发单者任意填一个数，无上限校验；抽成 3% 硬编码 | ★★☆☆☆ |
| 调度 | 抢单大厅+系统派单混合、距离/等级排序、加速抢 | 无大厅（按 ID 接单）、抢单按钮前端不可达 | ★☆☆☆☆ |
| 骑手治理 | 入驻审核、培训、等级、信誉分、违约金、在线状态 | 审核链路断裂（无人能通过）、无信誉、配额可被并发突破 | ★☆☆☆☆ |
| 隐私安全 | 虚拟号、取件码服务端强校验、地址接单后可见 | 无电话建模、取件码假凭证、任意串可取件 | ★☆☆☆☆ |
| 资金 | 担保交易、自动结算、打赏、提现 T+N | 担保+命令设计顶尖但命令无执行方、提现拒绝写入 | ★★☆☆☆ |
| 履约 SLA | 各环节超时自动处置、弃单违约、自动确认 | 超时逻辑完备但无调度驱动；ACCEPTED 停滞无出口 | ★★☆☆☆ |
| 通知 | 全状态订阅消息/推送、催单 | 站内信部分覆盖且完成/取消/违约遗漏、有重复、无触达 worker | ★☆☆☆☆ |
| 运营后台 | 实时监控大屏、热力图、调度配置、客诉仲裁、财务对账 | 最小统一订单队列；无详情/骑手治理/退款队列/仲裁/对账 | ★☆☆☆☆ |
| 观测告警 | 业务漏斗指标+积压告警+值班 runbook | 0 指标 0 告警 0 看板，结算积压无人看 | ★☆☆☆☆ |
| 评价口碑 | 双向评价、骑手分、申诉 | 无评价事实源 | ☆ |

**值得肯定（行业少见的工程纪律，务必保留）**：三轴状态机与组合不变量、CAS 抢单 + `ERRAND_ALREADY_TAKEN` 唯一胜出者、全链幂等键纪律（下单/支付/结算/退款/回执）、退款工单咽喉防重复审核、审批引用强制、租户服务端签发、契约三方双向门禁 + 棘轮、审计回执、真库 IT 与并发单测、技术债全部显式登记不留暗债。

---

## 5. 优化路线图

### Phase 0 — 打通装配层（上线前置，约 1-2 周纯工程）
1. money 队列消费者：接线 `PAYMENT_SUCCEEDED → consumePaymentSucceeded`、`SETTLEMENT_* → recordSettlementResult`、退款回执 → `confirmRefund`（幂等已具备，缺的是登记与路由）。
2. `commerce_settlement_command` worker：money 侧消费 4 类命令 → `SettlementApplicationService.settle`，含失败重试、PENDING 积压指标与告警；顺手把"由资金侧消费"的注释变成事实或删除。
3. 超时调度 job：四类 TimeoutKind 挂上 @Scheduled/JobDispatcher（幂等 + 分布式安全），k8s 侧如需加 CronJob。
4. 骑手审批闭环：admin 端点 + 后台页面 + 平台半区写路径（approved_at/tier），补审核用例。
5. 下单 API + 支付闭环：`POST /api/v2/errand/orders`（含 fee 上限、时段校验、幂等键）+ 小程序 requestPayment/钱包支付与"去支付"入口。
6. 抢单大厅：契约加骑手浏览 OPEN 单端点 + 前端大厅页，修详情页 roleParam 定位逻辑。
7. 同步修 quick win：把 `errand.delivered/settlementDue` 改为登记 noop 处理器或 ACK 策略 + DLX，消除毒消息热循环；补 PENDING 积压告警。
- **验收**：Docker-backed 真库端到端 IT（含并发抢单 IT）全绿 + staging Compose 实测 + RELEASE-CHECKLIST 登记证据；此前一律标注"未验证"。

### Phase 1 — 业务正确性（与 Phase 0 交错）
1. 禁止接自己的单（发布者=骑手拒绝）。
2. 配额原子化：按骑手×service_day 计数行（INSERT ON DUPLICATE + 行锁）或唯一约束方案，补并发突破回归测试。
3. 部分退款余款出路：允许 REFUNDED_PARTIAL 继续退款或自动退差价，补测试。
4. ACCEPTED/PICKED_UP 超时出口：取货超时 → 提醒 → 释放重派/违约。
5. 取件码真校验：下单生成、服务端比对、错码计数锁定；送达凭证落库（proof_media_ids 已有列位）。
6. 通知补齐与统一：完成/取消/违约通知发布人与骑手；统一去重键消除接单双通知；接通站内信投递 worker；关键状态接微信订阅消息（开关默认关，显式降级）。
7. Idempotency-Key 消费语义（同键同结果而非 409）；pick/deliver 事务化；EXPIRED 语义区分（超时/违约/主动取消）；admin /cancel 契约补 approvalRef 或移除角色；state 筛选要么实现要么从契约摘除。

### Phase 2 — 产品对标（对齐主流校园跑腿体验）
1. 发单 UX：地址选点（Taro.chooseLocation）、物品类型/重量、期望时段校验、费用公式展示（基础费+距离阶梯）、备注。
2. 状态实时化：轮询/推送（复用现有 WS）、订单状态步骤条组件、订单列表页、下拉刷新。
3. 骑手端：大厅刷新与抢单冲突提示（已有文案）、收入明细、在线开关、配额展示、提现申请走 money 提现闭环。
4. 管理后台：订单详情页（地址/凭证/时间线）、退款待审队列、骑手治理页（列表/审核/封禁/等级）、feedback 交易类目+订单外键、跑腿仲裁流程。
5. 配置外置：`feige.v2.commerce.*` 抽成/配额/超时/距离进 yml+configmap；跑腿总开关（feature flag，未配置显式降级）。

### Phase 3 — 行业顶尖
1. 评价与信誉体系：双向评价落表，`positiveRateBps` 有了事实源，骑手分联动接单排序与配额。
2. 打赏/小费：接线 `SettlementKind.TIP`。
3. 混合调度：系统推荐+加速抢、热力图、实时监控大屏。
4. 业务指标与告警：接单时长、完单率、超时率、骑手在线、结算积压、毒消息，进 OBSERVABILITY.md 契约与 emission 基线，配 runbook。
5. 压测与演练：抢单并发压测、结算风暴、outbox 积压混沌演练，证据入 audit-evidence。

### 排序理由
Phase 0 的 7 项不修，跑腿在真实环境一次完整订单都跑不完，其余一切优化无意义；毒消息与积压告警是 Phase 0 里改动最小、风险最高的两个，最先做。Phase 1 是资金与安全底线（自接单、配额、余款卡死、假取件码都有资损/信任风险）。Phase 2/3 才是"行业顶尖"的产品竞争力部分。

---

## 6. 必须保留的优秀资产清单

- `ErrandOrder` 三轴状态机与 `checkInvariants`、`with()` 单一迁移出口（ErrandOrder.java:570-700）
- CAS 抢单 + 乐观锁 SQL 形状（JooqErrandOrderRepository.java:193-221）
- 幂等键全链纪律与 `idempotent_command` / `business_event_id` 唯一键
- 退款工单咽喉与审批引用强制（Supervision）
- outbox/Inbox 持久化事件底座
- check-contract-sync 双向门禁 + 生成类型零 drift
- 管理端强动作审计回执（auditLogId 必填）
- 现有真库 IT（ErrandLifecycleChainIT 等）与并发单测
