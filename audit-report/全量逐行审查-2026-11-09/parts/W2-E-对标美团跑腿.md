# W2-E 对标美团跑腿（逐按钮级）

> 切片：跑腿线对标（用户侧 / 骑手侧 / 管理侧）
> 口径：规模 1–3 校、骑手自营/校内兼职（非众包）；容量按单校试点峰值定尺
> 参照：美团跑腿公开可见功能（App 内用户端/骑手端/管理后台常规功能），标注"公开功能观察"
> 系统侧证据：`apps/mini-program/src/v2/pages-trade/`、`apps/admin/src/v2/views/errand|riders`、`server-v2/feige-commerce/.../domain/errand/`
> 时间：2026-11-09；只读审查，未跑真机

## 0. 总判断

本系统跑腿线在**履约状态机、收货码、证据照、SLA 救援队列、争议仲裁、风控等级**这几块的工程完整度高于一般校园跑腿 demo，但**产品形态是"悬赏发单 + 骑手抢单广场"**，与美团跑腿的"平台定价 + 系统派单"是两套逻辑。最关键的结构性事实：

- **接单模型 = 抢单广场，不是派单**。`GET /errand/orders/open` 返回本校 PAID 待接单池（`apps/mini-program/src/v2/pages-trade/errand-order/index.vue:327`），骑手在"接单广场"tab 自己刷列表、点"接单"（`handleAccept` `:1378`），服务端 CAS 裁决唯一胜者。**管理端没有任何"指派给某骑手"按钮**（`apps/admin/src/v2/views/errand/index.vue` 详情抽屉动作区 `:314-333` 只有重置收货码/查看联系方式/裁决争议/标注风险/骑手违约，无派单）。这与任务口径"骑手自营/校内兼职（非众包）"**存在结构性矛盾**：代码留的就是众包抢单口子。
- **计价 = 用户自填悬赏，平台不定价**。`errand-publish/index.vue:118` 悬赏金额由发单人输入，后端 `getErrandQuote` 只返回建议价（`:120-121`），不强制；管理端虽有 `quoteBaseFeeMinor + quotePerKmFeeMinor`（`apps/admin/src/v2/views/errand/settings.vue:53-57`），但用户端无分项展示。
- **取消费、改单、预约时段、保价、重量、加急加价**这六项美团跑腿的常规能力全部缺失。

---

## 1. 用户侧对标（发单 → 支付 → 履约 → 完成 → 售后）

### 1.1 下单表单

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| U1 | 取货地址（地图选点/地址簿/历史地址） | 有 | `errand-publish/index.vue:55-57` 取货点输入 + 地址簿跳转 | 双方都有；本系统无地图选点，纯文本输入（maxlength 120），靠地址簿组件 |
| U2 | 送达地址（地图选点/地址簿） | 有 | `:65-67` | 同上 |
| U3 | 反向/互换地址 | 有 | `:59-62` swapPoints 按钮 | 本系统有，美团也有 |
| U4 | 物品重量（kg，影响加价） | **无** | `errand-publish/index.vue` 全文无 weight 字段；ITEM_TYPES `:187-197` 只有 9 类物品类型，无重量 | **缺口 B**：校园场景重量影响小，但跨校/大件会失真 |
| U5 | 物品类型（餐饮/文件/蛋糕/鲜花/数码等） | 有 | `:187-197` 9 类（CATERING/DOCUMENT/FRESH/CAKE/FLOWER/DIGITAL/CLOTHING/EXPRESS/OTHER） | 双方都有；本系统词表与美团高度重合 |
| U6 | 物品备注/描述 | 有 | `:83` itemDescription（maxlength 120） | 双方都有 |
| U7 | 物品价值声明（保价） | 有声明，**无保价服务** | `:86-87` itemValueYuanText；`:161` 注释明确"价值声明选填——仅作丢损参考，平台不提供保价" | **缺口 B**：美团跑腿有保价（按价值收保费），本系统只声明不承保，丢损无赔付规则 |
| U8 | 送达时限（"尽快"/"预约今天 X 点"/"预约明天 X 点"） | **只有"X 小时内"，无预约具体时段** | `:91-99` WINDOW_OPTIONS = 2/4/6/12/24 小时 chips；无日期时间选择器 | **缺口 B**：美团支持预约明天下午 3 点送达，本系统只能"2 小时内/4 小时内"，无法预约 |
| U9 | 加急加价（"立刻取"溢价） | **无** | 全文无 urgent/加急字段；悬赏金额是用户自填，没有"加急"开关触发加价 | **缺口 B** |
| U10 | 小费/打赏骑手 | **无独立小费字段** | 悬赏总额即全部，无 tip 分项 | **缺口 B**：用户只能通过抬高悬赏表达加急意愿，但无结构化小费 |
| U11 | 计价明细（配送费/距离费/时段费/保价费/优惠分项展示） | **无分项** | `errand-publish/index.vue:118-121` 只展示用户自填总额 + 建议价一行；W1-15b F3 已记"跑腿价格无后端分项展示" | **缺口 A**：用户看不到钱花在哪，与美团"配送费 X 元、距离费 Y 元"明细差距大 |
| U12 | 优惠券/会员折扣 | **无** | W1-15b F1：grep `discount` 在跑腿两页零命中；B2-commerce 报告 §8.2 已记 B2-014 | **缺口 B**：会员线承诺跑腿折扣则属能力缺失 |
| U13 | 起送价/价格区间提示 | 有 | `:179` MIN_FEE_YUAN=2；`:185` MAX_FEE_YUAN=100000；`:119` feeHint | 双方都有 |
| U14 | 距离预估（km） | 有（chips 选择，非自动测距） | `:105-113` DISTANCE_OPTIONS chips | **体验差异**：美团按地址自动算距离，本系统让用户手选距离档位，可能失真 |

### 1.2 支付与取消

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| U15 | 微信/支付宝支付 | 有（渠道未装配时 503 fail-closed） | `errand-order/index.vue:1568-1611` handlePay；`:1601-1602` 503 提示"托管支付接入后开放" | 双方都有；本系统支付渠道未真接（C 类待验） |
| U16 | 取消费规则（未接单免费取消/已接单扣 X 元/骑手取消费） | **无规则展示、无金额预估** | `errand-order/index.vue:1556-1561` handleCancel 弹窗文案"按平台规则退款"，无具体金额；后端 `ErrandCloseKind.java:7-20` 有 USER_CANCEL/EXPIRED_NO_RIDER/RIDER_DEFAULT 等枚举，但无取消费比例配置项 | **缺口 B**：美团在取消前明确告知"已接单取消扣 5 元"，本系统只说"按平台规则"，用户无预期 |
| U17 | 改单（修改地址/时间/物品后重新计价） | **无** | 全文无 modify/edit order 入口；发单后只能取消重发 | **缺口 B**：美团支持改地址/改时间，本系统无 |
| U18 | 取消后退款到账时效说明 | **无** | `:1557` 弹窗无退款时效文案 | **体验差异** |

### 1.3 进度追踪与交接

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| U19 | 骑手实时位置地图轨迹 | 有（定位心跳 + 轨迹点） | `errand-order/index.vue:1424` startLocationHeartbeat；后端 `ErrandLocationTrack.java`；管理端 `errand/index.vue:265-279` 展示定位状态/经纬度/失联原因 | **体验差异**：本系统有定位上报与失联检测，但用户端是否展示地图轨迹未在 errand-order 卡片模板中看到地图组件（卡片只展示状态标签），需真机确认 |
| U20 | 骑手到达取货点通知 | 有（状态机 PICKED_UP） | `ErrandOrderState.java:21` PICKED_UP 态 | 双方都有 |
| U21 | 取件码/验证码交接 | 有（4 位收货码） | `errand-order/index.vue:242-247` 发布者可见当前码；`:1074` handleRegenerateReceiptCode；骑手录入码完成（`ErrandFulfillmentTransitionPolicy.java:296-298` RECEIPT_CODE_NOT_VERIFIED 闸） | 双方都有；本系统收货码工程完整（错误锁定/重生成冷却/管理员重置） |
| U22 | 骑手电话/隐私号 | 有（隐私窗口） | 后端 `ErrandOperationSettings.java:37` phoneVisibleMinutes；管理端 `errand/index.vue:281-290` 展示窗口与隐藏原因 | 双方都有；本系统有隐私号窗口配置 |
| U23 | 催单 | 有 | `errand-order/index.vue:266-267` urgeOrder；`:661-676`；后端 `urgeMaxPerOrder` 配置（`ErrandOperationSettings.java:30`） | 双方都有 |

### 1.4 异常与售后

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| U24 | 物品损坏/丢失上报（带照片证据） | 有（dispute 表单） | `errand-order/index.vue:252-260` dispute category + description；后端 `ErrandFulfillmentTransitionPolicy.java:304-306` 争议阻断自动完结 | **体验差异**：本系统 dispute 只有 category（文本输入，非选择）+ description，无"损坏/丢失/迟到"结构化选项，无证据照上传入口（dispute 表单 `:254-255` 只有两个 input） |
| U25 | 售后申诉（完成后 N 天内） | 有 | `ErrandOrderState.java:34-35` POST_COMPLETION_DISPUTE；`ErrandFulfillmentTransitionPolicy.java:268-275` postSaleWindowOpen 闸；管理端 `errand/index.vue:252-263` 争议区块 | 双方都有；本系统售后期窗口可配（`postSaleWindowDays` settings.vue:44） |
| U26 | 评价（星级 + 标签 + 文字） | 有 | `ErrandRating.java:21-98` 1-5 星、5 个封闭标签、200 字评论；双向互不可见 | 双方都有；本系统标签词表封闭（POSTER_TAGS/RIDER_TAGS），工程完整 |
| U27 | 投诉骑手/恶意差评申诉 | **骑手侧无申诉入口** | 管理端 `risk-appeals.vue` 是"风险误判申诉"（`ErrandRiskAppealRepository.java:38` appealedBy + reason），不是骑手对差评/超时判责的申诉 | **缺口 B**：美团骑手端有"申诉"入口（超时申诉/差评申诉），本系统骑手端无任何申诉按钮 |

---

## 2. 骑手侧对标（自营骑手视角）

### 2.1 接单方式

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| R1 | 系统派单（自动推送给最近骑手） | **无** | 全文无 dispatch/assign/派单；grep `dispatch|assign|派单` 在 feige-commerce 仅命中 ErrandHandoff（证据交接，非派单） | **缺口 A（结构性）**：本系统只有抢单广场，无派单。与"自营骑手"口径矛盾 |
| R2 | 抢单大厅（骑手自选） | 有 | `errand-order/index.vue:418` tab OPEN = "接单广场"；`:327` GET /errand/orders/open；`:733` squareMode | 双方都有；但这是众包模式，不是自营派单 |
| R3 | 指派单（管理员手动指定骑手） | **无** | 管理端 `errand/index.vue:314-333` 动作区无"指派"按钮 | **缺口 B**：自营模式下管理员应能手动指派，本系统无 |
| R4 | 接单前看距离/悬赏/物品 | 有 | 广场卡片展示悬赏金额、物品类型、距离（脱敏地址 `:763-770`） | 双方都有 |
| R5 | 接单前定位授权 | 有 | `errand-order/index.vue:1389` Taro.getLocation；`:1416-1418` 定位 consent 版本 | 双方都有 |
| R6 | 当日接单上限 | 有 | `ErrandOperationSettings.java:24` riderDailyQuota（默认 20）；`:83` 范围 1-100 | 双方都有 |
| R7 | 配送距离上限 | 有 | `:25` riderMaxDistanceMeters（默认 5000m） | 双方都有 |

### 2.2 打卡与履约

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| R8 | 到店打卡（GPS 围栏 + 拍照） | 有（取货证据照，可选） | `errand-order/index.vue:1431-1443` handlePickup 提交 mediaIds；后端 `ErrandEvidencePolicy.java` 策略裁决必交/可选 | **体验差异**：本系统取货证据照按策略可配 REQUIRED/OPTIONAL，无 GPS 围栏校验（只在接单时取一次定位，取货时不校验是否在取货点附近） |
| R9 | 送达打卡（拍照 + 收货码） | 有 | `:1466-1490` handleDeliver 照片必填（本地拦截 `:1468-1471`）；收货码录入完成 | 双方都有；本系统送达照片本地强制 + 服务端策略双闸 |
| R10 | 中途联系发单人/收件人 | 有（隐私号窗口） | 后端 phoneVisibleMinutes；管理端 `errand/index.vue:383-407` 管理员查看联系方式需审批 | 双方都有 |
| R11 | 误接放弃（退回广场） | 有 | `:1450-1463` handleRelease，二次确认，退回 PAID 态 | 双方都有 |

### 2.3 超时与申诉

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| R12 | 取货超时判责（骑手违约扣款） | 有 | `ErrandOperationSettings.java:19` pickupWindowMinutes（默认 120min）；`:22` riderDefaultBps（默认 100bps=1%）；管理端 `errand/index.vue:330-331` declareErrandRiderDefault | 双方都有；本系统违约扣款比例可配 |
| R13 | 送达超时救援（不自动退款，升 SLA） | 有 | `ErrandOperationSettings.java:20` deliveryWindowMinutes（默认 240min）；管理端 `sla-tasks.vue` DELIVERY_OVERDUE 任务类型 | 双方都有 |
| R14 | **骑手超时申诉**（"我迟到是因为发单人没下楼"） | **无骑手端申诉入口** | 骑手端 errand-order 卡片动作区（`:145-194`）只有接单/取货/放弃/送达/录码，无申诉按钮；管理端 risk-appeals 是风险等级误判申诉，不是超时判责申诉 | **缺口 B**：美团骑手端有"申诉"按钮，本系统骑手只能等管理员判责，无自证通道 |

### 2.4 结算与提现

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| R15 | 今日/本周/本月收入汇总 | 有 | `rider-earnings/index.vue`（W1-15b §7）收益桶今日/周/月/累计 | 双方都有 |
| R16 | 单笔收入明细（每单赚多少、抽成多少） | **只有汇总，无逐单明细页** | `rider-earnings/index.vue` 只有 loadMoreOrders 订单列表，无"每单抽成明细"视图；管理端 `riders/earnings.vue` 是管理视角 | **体验差异**：美团骑手端有逐单账单，本系统骑手只能看到订单列表，看不到每单抽成前后金额 |
| R17 | 提现到微信/银行卡 | 有 | `wallet-withdraw/index.vue`（W1-15b §4）；503 fail-closed | 双方都有；渠道未真接（C 类） |
| R18 | 提现状态（处理中/到账/失败原因） | 有 | `withdrawals/index.vue` 三态 + reviewNote（W1-15b §5） | 双方都有 |
| R19 | 单笔提现上限前端校验 | **无** | W1-15b F4：wallet-withdraw 仅校验下限与余额，无 max | **缺口 A**（低） |

### 2.5 证件审核

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| R20 | 入驻申请（姓名/学号/联系方式/证件照） | 有 | `rider-onboarding/index.vue`（W1-15b §8，877 行） | 双方都有 |
| R21 | 管理员审核（通过/驳回/停用） | 有 | `admin/riders/index.vue:146-171` approve/deny/suspend | 双方都有 |
| R22 | 证件照查看（短时效签名 URL） | 有 | `admin/riders/index.vue:139-144` openDocuments | 双方都有 |
| R23 | 资质等级（普通/高级，接不同单） | 有 | `admin/riders/index.vue:175-181` openQualify；后端 `RiderQualification.java` | 双方都有 |
| R24 | 可服务时段/区域配置 | 有 | `admin/riders/index.vue:184-197` serviceWindow + serviceZone；后端 `RiderServiceDay.java` | 双方都有 |

---

## 3. 管理侧对标

### 3.1 调度与派单

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| M1 | 实时调度大盘（在线骑手数/待派单数/热力图） | **无** | 管理端 `errand/index.vue` 只有订单列表 + 救援队列，无实时调度看板 | **缺口 B**：1–3 校规模可人工盯，但扩到 10 校无大盘会失控 |
| M2 | 手动指派订单给骑手 | **无** | 管理端详情抽屉无指派按钮 | **缺口 B** |
| M3 | 改派（骑手接了又转派给别人） | **无** | 只有 handleRelease 退回广场，无改派给指定骑手 | **缺口 B** |

### 3.2 SLA 与超时处置

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| M4 | SLA 计时（接单等待/取货/送达三段） | 有 | `ErrandOperationSettings.java:18-20` acceptWindow/pickupWindow/deliveryWindow；管理端 `sla-tasks.vue` 7 种任务类型 | 双方都有；本系统 SLA 工程完整 |
| M5 | 超时分层告警（WARN/BREACH/CRITICAL） | 有 | `sla-tasks.vue:173-174` WARN/BREACH/CRITICAL 三层 | 双方都有 |
| M6 | 救援队列处置（填处置结论） | 有 | `sla-tasks.vue:260-305` closeTask 必填 2-500 字结论 | 双方都有 |
| M7 | 自动完结阻断（争议/证据不全/定位异常/高风险） | 有 | `ErrandFulfillmentTransitionPolicy.java:300-326` 5 种阻断原因 | 双方都有；本系统自动完结阻断逻辑严密 |

### 3.3 争议仲裁

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| M8 | 争议仲裁（支持发单人/支持骑手） | 有 | `admin/errand/index.vue:327-328` openDispute；`:417-421` upholdUser radio | 双方都有 |
| M9 | 仲裁证据查看（证据照/定位/收货码记录） | 有 | `admin/errand/index.vue:237-249` 证据分组展示；`:265-279` 定位区块；`:292-302` 收货码尝试记录 | 双方都有 |
| M10 | 仲裁结论通知双方 | **未在管理端看到通知发送动作** | 管理端裁决后只写审计日志，是否触发通知事件需查后端事件端口（C 类待验） | **缺口 C** |

### 3.4 风控

| # | 美团跑腿公开功能观察 | 本系统有无 | 系统侧证据 | 判定 |
|---|---|---|---|---|
| M11 | 风险等级人工标注 | 有 | `ErrandRiskLevel.java:4-8` LOW/MEDIUM/HIGH/CRITICAL；`admin/errand/index.vue:329` openRisk | 双方都有 |
| M12 | 风险误判申诉 | 有 | `admin/risk-appeals.vue` 全页；`ErrandSlaTaskService.java:162` fileAppeal | 双方都有 |
| M13 | **虚假下单检测**（自买自卖/刷悬赏） | **无规则引擎** | 全文无 fraud/虚假下单/刷单检测逻辑；只有人工标注风险等级 | **缺口 B**：扩到 10 校后需自动化风控 |
| M14 | **恶意取消检测**（频繁取消骑手违约） | **无规则** | 后端 `RiderStanding.java` 有骑手信誉，但发单侧无取消率统计/限制 | **缺口 B** |
| M15 | 黑名单/限制下单 | **无** | 无黑名单配置页；rider 有 SUSPENDED 态（`admin/riders/index.vue:156`），但发单人无限制 | **缺口 B** |

---

## 4. 我们有 & 美团无（或本系统特色）

| 项 | 系统侧证据 | 说明 |
|---|---|---|
| 二手订单代取跑腿联动 | `errand-publish/index.vue:48` sourceOrderId；后端 `ErrandSource`；B2-commerce §8.1 | 美团跑腿无"挂到二手交易单上"的概念，本系统深度耦合校园二手场景 |
| 收货码错误锁定 + 重生成冷却 + 管理员重置 | `ErrandOperationSettings.java:26-27`；`admin/errand/index.vue:321-322` | 美团跑腿也有收货码，但本系统的工程闭环（锁定/冷却/审计重置）更细 |
| 双向评价互不可见策略 | `ErrandRating.java:18` 注释 | 与美团类似，非独有 |
| 定位失联/跳点检测 | `ErrandOperationSettings.java:28-29` locationStaleMinutes/locationJumpMeters | 美团骑手端有，本系统也有 |
| 售后期争议（POST_COMPLETION_DISPUTE 不改写完成事实） | `ErrandOrderState.java:34-35`；`ErrandFulfillmentTransitionPolicy.java:278-289` | 工程上很严谨，美团跑腿也有售后但状态机无此区分度 |

---

## 5. 扩到 10 校结构性风险

| # | 风险点 | 现状证据 | 10 校时会怎样 |
|---|---|---|---|
| S1 | **校区隔离** | 区域按 campusId 配置（`admin/zones.vue:30-32`），骑手 allowedZone 单区域（`admin/riders/index.vue:104-107`） | 10 校时每校需独立配区域/时段/运营参数；配置中心是租户级还是校区级？`zones.vue:248-257` loadSchoolCampus 只拉"本校"一个 campus，多校切换的运营操作路径未验证 |
| S2 | **骑手跨校** | `riderMaxDistanceMeters` 默认 5000m（`ErrandOperationSettings.java:25`）；骑手 allowedZone 单值 | 跨校跑腿（A 校到 B 校）距离必然超 5km 被拒；若放开距离，跨校计价/取消费/责任归属均无规则 |
| S3 | **调度半径** | 无派单，全靠抢单广场（`errand-order/index.vue:327`） | 10 校时若某校骑手少，订单挂在 PAID 池无人接，只能等 EXPIRED_NO_RIDER 自动取消；无调度大盘（M1），运营看不到哪个校在爆单 |
| S4 | **计价区域差异** | quoteBaseFee + quotePerKm 是校级配置（`settings.vue:53-57`），但用户端不展示分项 | 10 校时各校消费水平不同，需按校定价；但用户端无明细，调价后用户无感知，客诉会多 |
| S5 | **订单量级假设** | 接单广场 `listErrandOrders({role, limit: PAGE_LIMIT})` 游标分页（`:1170`）；riderDailyQuota 默认 20 | 单校日单量假设：若 10 校 × 每校峰值 200 单 = 2000 单/日，广场列表 keyset 分页能撑；但 SLA 救援队列（`sla-tasks.vue`）是单队列，无按校分组，10 校时运营需跨校筛 |
| S6 | **众包口子** | 抢单广场是结构性设计（R1/R2） | 任务口径是"自营骑手"，但代码留的是众包抢单模型。扩到 10 校后若真要自营派单，需新建调度模块（派单算法/改派/调度大盘），不是配置项能解决的 |
| S7 | **风控自动化** | 只有人工风险标注（M13/M14） | 10 校时虚假下单/恶意取消量会上来，人工标注跟不上，需自动化规则引擎 |

---

## 6. 缺口汇总（按处置类别）

### A = 技术缺陷可直接修
1. **计价无分项展示**（U11）：用户端 errand-publish 只展示总额，后端 quote 已有 base/perKm，前端可加分项。
2. **骑手无逐单收入明细**（R16）：rider-earnings 可补每单抽成前后金额列。
3. **提现无单笔上限前端校验**（R19，W1-15b F4）。
4. **骑手超时申诉入口缺失**（R14）：骑手端卡片可加"申诉"按钮，对接后端已有的 risk appeal 通道（但 risk appeal 语义是"风险误判"，需扩展为"判责申诉"）。

### B = 需 PM 决策
1. **是否真的做自营派单**（R1/M2/M3/S6）：当前是众包抢单，与"自营"口径矛盾。需 PM 拍：是接受众包模式，还是投入做派单模块。
2. **取消费规则**（U16）：未接单/已接单/已取货分别扣多少？需产品规则。
3. **改单功能**（U17）：是否支持改地址/改时间？
4. **预约时段**（U8）：是否支持指定"明天下午 3 点"而非"X 小时内"？
5. **保价服务**（U7）：是否提供保价（收保费）？当前只声明不承保。
6. **加急加价/小费**（U9/U10）：是否做结构化加急费？
7. **重量字段**（U4）：校园场景是否需要？
8. **虚假下单/恶意取消风控规则**（M13/M14/S7）：阈值与处罚规则需 PM 定。
9. **调度大盘**（M1）：10 校前是否需要？
10. **争议仲裁通知**（M10）：裁决后是否主动通知双方？
11. **跨校跑腿**（S2）：是否允许？规则？

### C = 需外部环境验证
1. 支付渠道真实扣款/退款（U15）：503 fail-closed 已诚实，但真接微信支付后回调/退款时效未验。
2. 骑手定位心跳真机表现（U19）：用户端是否展示地图轨迹需真机确认。
3. 通知事件触达（M10）：裁决后是否真发推送，需连 compose 验。

---

## 7. 自检

- 抽 3 条回读核对：
  1. R1 无派单：grep `dispatch|assign|派单` 在 feige-commerce 仅命中 ErrandHandoffRepository/ErrandHandoffService（证据交接），确认无派单模块。
  2. U16 无取消费：`errand-order/index.vue:1557` 弹窗文案确为"按平台规则退款"，无金额。
  3. U7 无保价：`errand-publish/index.vue:161` 注释确为"平台不提供保价"。
- 本报告未跑测试/未真机；美团侧均为公开功能观察，未编造其算法/内部风控。
