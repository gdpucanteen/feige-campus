# 校园跑腿优化计划｜履约、后台调度与二手配送

2026-11-29 · Feige Campus V2 · 产品、设计、研发和校运营共用

**目标是一次性完成一套适合校园规模、可配置、可运营、可对账的跑腿服务。** 学生能清楚发起、支付和追踪，骑手能安全接单与交付，校运营能管理本校参数、定向邀约和异常，低代码平台能安全调整允许编排的页面。全流程复用单一跑腿订单和二手来源关系，所有业务切片都属于完整交付目标，不把它们留作“以后再说”。

核查对象是 2026-11-29 本地工作树（含未提交改动，基准 HEAD `f95a3eb84`）的 V2 页面、OpenAPI、服务、jOOQ 查询、迁移和测试源码。本计划用“现有”表示已找到实现，用“风险”表示从跨层调用读出的可能后果。真实发生率、性能分位数、外部渠道送达和上线状态仍待实测。P0/P1 标识依赖与风险先后，S0–S23 是完整交付的必做切片，先后顺序表达依赖关系，不代表可删减范围。性能阈值是建议目标，须以目标环境实测证据复核。

二手资金和配送规则以已确认的 [跑腿费用共担设计](../../operations/ERRAND-V4-FEE-SHARING-DESIGN.md) 为准。同一商品订单的一项未完成配送，只能在原跑腿单于取货前取消、资金处置完成且来源二手订单仍为 `PAID` 时替换跑腿子单；买家合票重试复用冻结运费，卖家垫付重试按当前价重新报价并由卖家确认。买家申请取消二手交易时，未取货按既有整笔交易退款协商处理，卖家拒绝时继续原配送；已取货、已履约、交易已完成或售后争议后不得再建一趟，也不提供返程或退货物流。已取货后运费不退，合票/垫付终止补偿按定稿规则执行。不得把下文的系统补漏误解为新增退款、返程或重派产品。

## 一、对标什么，校园版交付什么

美团把同城跑腿描述为“帮送、帮买”，用户按要办的事进入。校园版取其“先选场景”的做法，普通单提供本项目实际支持的校园取送入口，二手订单内直接显示「叫跑腿配送」。各入口共用一张跑腿单、同一状态机和可核对的资金事实。价格在提交前可解释、各角色清楚下一步、异常有人负责，是验收维度。官网只用于核对公开服务定位，本次没有美团内部性能数据或后台操作实测。[美团配送 · 美团跑腿](https://peisong.meituan.com/paotui)

| 产品选择 | 校园版采用方式 | 控制复杂度 |
|---|---|---|
| 自助接单与人工调度 | 日常走本校接单广场，高峰、即将超时或学生求助时由值班员定向邀约。后台可换人，骑手确认后进入履约 | 沿用接单资格、定位同意、原子接单和现有事件，只维护一份当前骑手事实 |
| 界面与品牌 | 路线、时间、费用在同一屏形成明确阅读顺序。已下单页面围绕当前进度和一个主动作组织 | 复用论坛现有黑白主色、状态色、地址簿、卡片和底部操作栏。信用评分、全城地图调度、算法派单、帮买垫商品款、商业保价均在本期范围外 |
| 运营组织 | 订单工作台承担查单、调度和跟进，原有救援任务及交易资金处置提供执行能力 | 一个运营入口，多套既有权限按动作兑现。学校规模先由单校高峰实测定尺 |

## 二、当前实现与优先风险

| 优先级 | 已核到的事实 | 对学生、骑手或运营的影响 |
|---|---|---|
| P0 · 二手同源下单 | 跑腿在事务前读取二手状态和费用。事务内先查在途，再建单。来源索引为普通索引，同键结果查找在来源校验之后。[下单顺序](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLifecycleService.java#L105) · [来源索引](../../../server-v2/feige-bootstrap/src/main/resources/db/migration/V154__errand_source_link.sql#L18) | 买卖双方同时呼叫、付款后响应丢失、退款与叫单撞在一起时，一张在途与原单可找回缺少真库并发保证。已完成单释放活动位，还要单独检查首趟运费是否已用 |
| P0 · 二手交付与货款 | 取货线看最新一张跑腿单的状态枚举。二手配送发货会看关联单的支付标记。交易自动确认依赖 `shippedAt` 和确认窗口，但发货及截止到期不能替代真实配送完成事实。[取货判定](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandErrandPickupAdapter.java#L25) · [配送发货](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2SecondhandOrderController.java#L1095) · [超时处理](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandOrderService.java#L898) | 配送未送达或进入争议时若仍自动确认，客服、退款和放款会对货物去向作出不同判断。取货后取消不得作为新配送的授权 |
| P0 · 运费账 | 已取货时二手退款上限会保留原始运费，部分退款后放款却按原始三方比例重分剩余款。卖家垫付查询从最新单的垫付及支付标记取整趟费。[退款上限](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandOrderService.java#L195) · [放款分配](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandFeeSnapshot.java#L90) · [垫付扣回](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandApplicationService.java#L609) | 即使各自金额相加正确，余款也可能给错人。取货前取消不产生骑手收益、补偿或卖家垫付成本扣回；买家合票替换复用冻结运费，卖家垫付替换按当前价重新报价并确认，全部只按定稿规则下实际发生的履约成本对账 |
| P0 · 邀约最后一步 | 后台能发邀约。骑手点击“去接单”直接进参与方详情，此时还没有成为订单骑手。通知按单号打开详情时，缺省角色又是发布者。[邀约入口](../../../apps/mini-program/src/v2/pages-trade/rider-invites/index.vue#L115) · [参与方详情](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandReadModelService.java#L81) · [详情角色](../../../apps/mini-program/src/v2/pages-trade/errand-order/index.vue#L734) | 值班员发出了邀请，骑手可能在确认前即遇到权限错误。已接骑手从通知进来也可能看不到取货、送达按钮。开放更多邀约前必须打通 |
| P0 · 取送证据 | 后台分阶段配置必拍、选拍、禁拍及数量，服务端按订单策略判断。小程序把“有送达照片”写成统一按钮条件。[证据设置](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminErrandConfigController.java#L170) · [阶段策略](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandEvidenceService.java#L124) · [送达按钮](../../../apps/mini-program/src/v2/pages-trade/errand-order/index.vue#L194) | 禁拍时，按页面要求传图与按校规提交送达发生冲突。学校发布配置前需预览骑手真实操作，已有订单读取自身快照 |
| P1 · 开关与营业时间 | `errand.publishEnabled`、`errand.acceptEnabled` 已在全局功能开关注册且有服务端消费。按校已有履约配置和区域时段，区域均停用能间接挡接单，零区域按现行规则放行。区域页面输入钟点，服务端以 UTC 当日分钟判断。[平台开关](../../../apps/admin/src/v2/views/settings/switches.vue#L134) · [注册](../../../server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/ForumSettingRegistry.java#L280) · [服务端消费](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandApplicationService.java#L616) · [校区闸](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandCampusZoneService.java#L97) · [营业时间输入](../../../apps/admin/src/v2/views/errand/zones.vue#L233) | 校运营希望独立暂停本校新业务，现有入口容易误动全平台或挨个改区域。对北京时间校园，按墙上时钟直接录入可能产生 8 小时偏差 |
| P1 · PC 查单与干预 | 跑腿工作台已有七项服务端筛选、阻断救援和详情处置。综合订单已有受控取消、退款、完结、收益重投。邀约候选仅取 ACTIVE 前 50，候选列表属于骑手管理权限；重邀会更新当前邀约记录，完整尝试历史尚未持久化。[工作台筛选](../../../apps/admin/src/v2/views/errand/index.vue#L678) · [候选与权限依赖](../../../apps/admin/src/v2/views/errand/index.vue#L843) · [资金与强制动作](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/AdminOrderActions.java#L250) | 值班员可能知道订单号却难定位，能进调度却无法选人。接单后邀约记录难复盘，客服和资金值班员切页时容易丢失上下文 |
| P1 · 列表与救援漏项 | 我的订单契约收 `state`，控制器构造查询时未传入。救援队列按截止时间升序、空值在末尾排序，但从有截止游标进空值段时还要求空值行 ID 更大。[我的订单契约](../../../packages/api-contract/openapi.yaml#L5098) · [查询构造](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2ErrandOrderController.java#L133) · [救援翻页条件](../../../server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqErrandOrderRepository.java#L682) | 点某状态可能仍见其他订单。较早建且无截止时间的阻断单可能跨页漏掉。补真 MySQL 用例，优先于给调度台添加概览数字 |
| P1 · 发布与报价 | 普通报价已返回校级费用上下限，小程序仍有固定金额校验，OpenAPI 创建请求也固定最低 200 分。二手来源按当前商品和重量档重算，小程序统一显示卖家垫付提示，服务端对买家合票核对冻结金额。[报价](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2ErrandQuoteController.java#L38) · [金额约束](../../../packages/api-contract/openapi.yaml#L16742) · [二手估价](../../../apps/mini-program/src/v2/pages-trade/errand-publish/index.vue#L467) · [合票核价](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLifecycleService.java#L192) | 原本符合校规的发单会被挡。已随商品付款的运费遇后台改价可能不能呼叫，买家承担的订单也可能提示再次扣卖家的款 |
| P1 · 列表请求与刷新 | 订单卡会分别请求联系、证据、位置或收货码。详情轮询主单，但部分子资源首读后置位。服务端按列表行分别解析发布者与骑手。[卡片装载](../../../apps/mini-program/src/v2/pages-trade/errand-order/index.vue#L1156) · [位置更新](../../../apps/mini-program/src/v2/pages-trade/errand-order/index.vue#L1885) · [参与方资料](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2ErrandOrderController.java#L585) | 订单越多，首屏可能出现越多请求。位置和收货码首次请求失败时，学生可能只看见持续加载。响应时间和 SQL 数量还须在同一数据集量化 |
| P1 · 骑手准入与服务账 | 小程序本地计算骑手考试分数后只向服务端提交 `score`，达到分数即记录通过。完成单进入售后争议后，收益汇总按当前状态筛选而可能消失，补偿和违约扣款也不在同一汇总中，“今日”按 UTC 日界。[考试提交](../../../apps/mini-program/src/v2/pages-trade/rider-onboarding/index.vue#L691) · [服务端通过条件](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/RiderApplicationService.java#L260) · [完成单汇总](../../../server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqErrandOrderRepository.java#L1033) · [售后争议状态](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandOrder.java#L948) | 准入事实需服务端可核验。PC 收益视图应区分应得、实结、补偿、扣款、冻结与钱包流水，并用本校日期边界统计 |
| P1 · 催单与列表筛选 | 催单请求带幂等键但服务端未消费。我的订单 API 契约含状态筛选，控制器当前没有传入查询。[催单服务](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandUrgeService.java#L77) · [订单查询构造](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2ErrandOrderController.java#L133) | 响应丢失后同键催单重试可能收到冷却冲突。列表点选状态未形成真正筛选，产品与契约不一致 |
| P1 · 低代码跑腿运行时 | 原生跑腿页有 `LowcodeShell` 插槽，但壳组件没有触发 schema `refresh()`。发单页预览使用随包静态 `errand-publish-v1`，不是后台发布版本。订单卡导航只带订单 ID，可能丢失骑手角色。数据源 15 秒缓存和已验证 schema 回退按页面键保存，需验证校区和账号切换隔离。[原生壳](../../../apps/mini-program/src/v2/lowcode/render/LowcodeShell.vue#L53) · [静态预览](../../../apps/mini-program/src/v2/pages-trade/errand-publish/index.vue#L319) · [模板动作](../../../packages/api-contract/src/lowcode/templates.ts#L2484) · [数据源缓存](../../../apps/mini-program/src/v2/lowcode/data/data-source-fetcher.ts#L146) | 独立低代码演示页能加载不代表原生发布、详情、入驻入口已接入。上线前需从真实业务路由发布、预览、回滚并按角色验收 |
| P1 · 后台权限边界 | 候选骑手列表依赖 `errand.riders`，二手重量价目 API 要求 `secondhand.settings`，但价目卡片位于跑腿设置菜单下。骑手自主提现当前 fail-closed，审核入口仍在后台。[价目菜单](../../../apps/admin/src/layout/menu.ts#L78) · [权限校验](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/security/AdminPermissionInterceptor.java#L107) · [骑手收益页](../../../apps/admin/src/v2/views/riders/earnings.vue#L1) | 调度角色需要最小候选查询权限，不应被迫授予完整骑手管理权。二手价目需拆分或按权限加载。计划保留自助提现关闭的事实，后台审核及回执需有清晰状态，不虚构已开通能力 |

以上风险还需在验收中覆盖收货码、照片、轨迹和联系方式的授权与审计，已完成后争议单的售后窗口，骑手离线后的在途操作，人工工单关闭但业务原因仍未消失，以及通知通道不可用时的站内待办。它们属于已有业务的可靠性与可操作性完善，不新增信用评分、全城派单或独立复杂工单平台。

## 三、后台怎么管

已有校级履约配置支持即时发布、定时生效与版本回滚，覆盖费用范围、计价系数、证据策略、时限和骑手配额。骑手管理已有审核、停用和服务时段设置。配置中心保留这些参数；值班员日常页只呈现营业状态、待接和异常。在“设置→功能开关”标明平台作用范围，校级用户可在本校配置中心查看自身的实际状态。[现有设置页](../../../apps/admin/src/v2/views/errand/settings.vue#L159) · [现有骑手管理](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminErrandRiderController.java#L168)

PC 工作台沿用管理后台现有 Element Plus 与 V2 视觉规范，优先给值班员看“待办原因、下一截止、当前负责人和可执行动作”。表格使用固定筛选区、文字状态和清楚的空态/错误态，订单详情用侧栏时间线承接，不新增全屏地图和重复统计卡片。学生端保持论坛现有主色与组件风格，突出取送路线、承诺时间、付款人和单一主动作。

### 0. 校级配置中心的完整字段与效力

目标是让校运营在 PC 上管好日常能调整的服务策略，并让每项配置都能回答“谁能改、影响哪所学校、何时生效、影响新单还是存量单、如何回滚”。当前表单含 32 个校级履约字段，实施时逐项保留校验和消费方，不另建第二套跑腿参数。无发布版本时，表单默认值只是草稿底稿，页面必须明确显示“未发布”，发单仍由服务端拒绝。

| 配置组 | 32 个校级字段、当前默认值和约束 | 生效边界 |
|---|---|---|
| 取送证据（6） | 取货、送达策略各为 `REQUIRED / OPTIONAL / DISABLED`。两阶段最少张数默认 `1`、最多默认 `3`，各为 `0–9` | 随新单快照冻结。必须由同一策略驱动服务端校验、骑手按钮、媒体展示和历史订单回读 |
| 订单时限与售后（5） | 完成后联系方式可见 `30` 分钟 `[0,1440]`，自动完结 `48` 小时 `[1,720]`，收货码错误上限 `5` 次 `[3,10]`，证据保留 `180` 天 `[1,3650]`，售后窗口 `7` 天 `[0,30]` | 随新单快照冻结。执行任务时仍须复读订单当前状态，不能用新配置改写旧单截止 |
| 风险豁免（1） | `riskExempt=false` | 随新单快照冻结。仅影响 MEDIUM/HIGH 风险自动完结，CRITICAL 始终阻断。当前 `approvalId` 只是发布备注，不能显示为审批通过 |
| 跑腿费与报价（5） | 最低费 `200` 分、最高费 `10,000,000` 分，分别 `[1,10,000,000]` 且最低不得高于最高。币种只允许 `CNY`。建议价起步 `300` 分、每公里系数 `100` 分，各 `[0,10,000,000]` | 发布版用于报价和创建校验。订单金额与费率按订单创建时保存的 Money/快照核对，不因后来调价而变 |
| 催单（2） | 冷却 `30` 分钟 `[0,1440]`，每单次数上限 `0` `[0,20]`，`0` 表示不限次数 | 按催单动作读取。冷却设为 `0` 表示禁用催单。幂等重试必须回放已有成功事实 |
| 履约期限与资金比例（6） | 接单、取货、送达窗口分别 `120 / 120 / 240` 分钟，范围分别 `[30,2880] / [15,2880] / [30,5760]`。平台抽成 `300` bps `[0,1000]`，骑手违约扣款 `100` bps `[0,1000]`，违约扣款开关默认开启 | 窗口、抽成和违约比例随新单快照冻结。关闭违约扣款后，新单比例记为 `0`，不重算旧单 |
| 骑手接单门槛（2） | 每日配额 `20` 单 `[1,100]`，最大配送距离 `5000` 米 `[100,50000]` | 骑手每次接单时读取，并在事务内并发复核配额。调度邀约不绕过最终接单校验 |
| 收货码（2） | 错误达上限后的锁定 `30` 分钟 `[5,240]`，重生成冷却 `120` 秒 `[30,3600]` | 在验证或重生成动作时读取，日志不得记录明码 |
| 定位（2） | 失联阈值 `3` 分钟 `[1,30]`，跳点阈值 `150` 米 `[50,1000]` | 在定位动作时读取。学校只能管理失联和跳点阈值，不可扩大他校轨迹可见范围 |
| 物品价值（1） | 校级上限 `500,000` 分 `[0,10,000,000]`，`0` 表示本校不接受价值申报，提交正数申报时拒绝 | 创建或更新申报时读取，既有订单保留申报及当时校级规则 |

配置修改理由必填 `2–500` 字，但它不是第 33 个业务配置。保存草稿、发布、定时生效、取消定时、回滚分别留出操作者、学校、旧值/新值、理由、配置版本和服务端时间。发布前展示差异、校区和受影响订单数量。运行时读值失败必须拒绝新单或回落到当前已发布版本，并显示明确状态，不得悄悄使用表单默认值。前后端对 32 字段数量、范围和“快照/动作时读取”做注册表一致性门禁。[表单默认值与字段](../../../apps/admin/src/v2/views/errand/settings.vue#L427) · [服务端字段校验](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminErrandConfigController.java#L166) · [配置读取边界](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandOperationSettings.java#L9) · [发布与定时生效](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandFulfillmentConfigService.java#L238)

| PC 控制面 | 配置或操作范围 | 权限与限制 |
|---|---|---|
| 平台总控 | 全平台 `errand.publishEnabled`、`errand.acceptEnabled`，平台级支付期限与通知能力 | 仅平台管理员。页面标出全平台作用范围、当前消费者和关闭影响。本校运营只读本校受影响状态 |
| 校级服务设置 | 32 个校级字段、服务区域、校区营业时段、学校暂停新业务/暂停新接单、骑手审核和停用、每日配额与服务可用状态 | `errand.settings` 和 `errand.riders` 分权。校 A 设置不能读取或变更校 B。区域全停和零区域时的含义不得隐式改变 |
| 骑手准入与邀约 | PC 管理审核/停用/恢复、服务时段、邀约有效期（当前默认 `120` 分钟，服务端接受 `5–1440` 分钟）、考试规则版本和适用范围。当前考试通过线为 `80/100`。考试结果必须由服务端根据版本化答案核分，PC 展示通过线和变更记录 | 骑手档案审核使用 `errand.riders`。考试内容/通过线由平台管理员在 PC 发布版本，保留 `80/100` 现状作为初始规则，不给普通校运营任意降低。旧考试结果保留版本，不能靠客户端提交分数通过 |
| 二手价目 | 二手重量档和商品侧配送价格 | 独立使用 `secondhand.settings`。从跑腿设置页拆出有独立菜单的页面，或按权限分区懒加载，不能让跑腿设置权限用户误以为自己拥有二手定价权 |
| 订单操作 | 查单、邀约、跟进、联系、证据查看、收货码重置、风险处理、取消、退款、强制完结、收益重投 | 按 `errand.orders`、`errand.riders` 及既有资金/风险权限逐动作校验。配置权限不自动获得资金动作。每次操作显示预计状态和金额影响并记录审计号 |
| 提现与资金回执 | PC 查看和审核已有提现申请记录，可筛选、审核放款/驳回、确认渠道成功/失败并查看回执 | 使用 `finance.withdrawals` 与现有 MFA/理由校验。骑手自助提现当前关闭，API `POST` 返回 503 且不冻结余额；不增加后台代骑手申请能力，也不在 UI 显示自助提现已开通。支付/出款渠道状态与人工审核状态分开显示 |
| 平台安全规则 | 定位精度上限 `100` 米、时钟偏移 `5` 分钟、轨迹留存 `7` 天、坐标展示精度 `3` 位、证据拍摄时刻偏移 `10` 分钟 | 保持平台级安全与隐私门槛，不开放给普通校运营随意调低。平台管理员变更须说明影响、走审计并带回归 |

计划覆盖所有校运营日常开关、阈值、时段、价格和订单处置入口。身份验证、权限边界、金额与分账、状态转换、平台安全上限作为平台规则，通过 PC 查看和审计，不变成可以任意改写的校园参数。跑腿评价窗口当前固定为完成后 7 天，评价页面和提交校验保持同一规则。本轮明确维持固定值，未来若产品要求可配，应单独定义新旧订单的生效口径，不混用二手评价期限。[跑腿评价窗口](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandRatingService.java#L36) · [平台级支付期限](../../../server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/ForumSettingRegistry.java#L315)

### 1. 校园运营开关

在现有「跑腿配置中心」顶部显示**当前学校、实际生效状态、阻断原因、变更人和时间**。保留全局发布、接单两枚总控。学校只编辑本校运营策略，发布策略、报价时段和紧急暂停在页面上分开。学校可选“正常营业 / 暂停新业务 / 暂停新业务及新接单”，分别对应两项本地准入判断。有效权限取平台总控、本校控制与该动作原有资格或时段校验的交集。缺省继承当前行为，平台停用时展示原因和管理范围。

| 发生的事 | 新发布与新承诺 | 已有订单的行为 |
|---|---|---|
| 学校暂停新业务，例如寒假前收尾 | 独立发单和二手新交易所需配送承诺均在收款前提示本校状态；已售未履行配送保留同项履约或既有整笔交易退款协商路径 | 已被接受的支付请求和回调正常对账。买家合票替换子单复用来源单冻结运费且不重复收费；卖家垫付替换须重新展示当前报价并由卖家确认。取消仅走既有整笔交易退款协商，不增加局部运费退款或交付方式转换路径 |
| 学校进一步暂停接单，例如突发封校 | 广场和邀约展示暂停原因，服务端阻止新业务接单和新邀约；暂停前已售未履行的配送按有限兑现路径或既有整笔退款协商处置 | 已付款无人接的单进入值班队列，告知恢复同项配送或按原交易流程协商整笔取消退款；卖家拒绝取消时继续原配送。已接骑手可继续取送、交证据和处理争议。暂停前已发支付意图仍可查，迟到实收进入待处理或原路退款核对。已关单订单不重新入池，退款与结算回执持续消费 |
| 恢复营业或平台总控优先 | 恢复只影响仍有效的单和新流量，重新判断区域与截止时间。总控关闭优先于学校放行 | 对硬停导致已售配送无法兑现的订单，保留查询、人工处置和既有整笔交易退款协商路径。恢复后不得重复收费、复活已关单或追发过期邀约 |

提交前显示受影响的本校未付款、待接、已接和已预收未呼叫数量及原因。对既有未付款独立单，普通“暂停新业务”可按既有付款时限继续付款，前提是仍允许接单。同项替换仅在原跑腿单取货前取消、资金处置完成且来源交易仍为 `PAID` 时允许；买家合票复用冻结运费，卖家垫付按当前价重新报价并确认。已成功的幂等请求即使在随后关停也能找回原结果。写入携带配置版本，冲突时展示当前值。时段统一用学校当地时间配置，储存口径显式转换，覆盖跨午夜、起止边界和已有时段迁移。营业时间、硬暂停、骑手资格要返回可区分的原因；同一份生效事实供原生入口、低代码入口、PC、发单、付款与邀约使用。

### 2. 订单列表与调度台

在现有「跑腿工作台」提供「需处理」「全部订单」两种工作视图。前者按需要处理的原因聚合**待接临期、取送超时、交付受阻、资金或来源异常**，同一订单一行可有多项原因；后者面向回查。既有救援任务继续承载处理人、截止和处置记录。任务关闭只代表跟进结束，订单、资金状态分别回读。统计与列表共享学校、筛选和服务器时间，避免顶部数字与点开后的单数对不上。

| 区域 | 最少呈现 | 操作与排序 |
|---|---|---|
| 列表 | 单号、独立/二手来源、取送区域、履约状态、下一截止、骑手或待接、待办原因 | 精确搜跑腿单号和来源单号，筛骑手、日期、状态、来源。需处理按最早应处理时间，同刻按 ID；全部订单默认最近创建，广场保留先发先接的顺序 |
| 单单抽屉 | 置顶「为什么在这里、谁负责、下一步」；下方为取送时间线、当前邀约与回应、关联交易、费用归属、证据及处置记录 | 查看证据才读取授权媒体。为保留重邀前后每次尝试，需新增 append-only 邀约事件记录；当前邀约记录本身会被重邀更新。历史事件区分尚未邀请、待回应、拒绝、过期、本人已接、由其他人接和订单已关闭 |
| 人工介入 | 记录承办人、原因、截止和处理结果。列出当前状态和权限允许的动作。联系参与方、收货码重置、风险处理、争议裁决复用既有入口 | 退款、取消、按条件强完结、收益重投复用原交易命令与审批规则。执行前展示对骑手、商品款、跑腿费的影响；执行后区分已登记、执行中、到账、失败，按订单回查审计号 |
| 候选选择 | 以本校授权调度员可见的最小信息查找骑手：称呼、当前接单资格、可服务时段、在途量或不可邀原因 | 支持服务端搜索、游标及第 51 人之后的选择。候选接口只返回调度所需字段。邀约前复核学校、状态、时段和来源双方身份，最终接单仍复核定位同意、配额及并发版本 |

**换人按物品所在位置处理。** 待接单由值班员定向邀约，按钮写「邀请骑手接单」，发出后标为「待骑手确认」，广场继续开放。已接、尚未取货的骑手可自行释放回池，保留原付款与接单截止。已经到期则执行原超时处置。已有承接人时，取货前后都可使用现有中转交接，由原骑手发起、指定骑手确认。取货后由双方在实物交接时确认，沿用原取货时间、履约截止和同一笔配送费。原骑手失联、货物去向不明时，值班员通过救援工单核实去向。PC 必须能发邀约、查看完整交接状态、联系人并登记救援处置，不能伪装骑手确认实物取送。后台换人通过新邀约或现有双人交接命令完成，不直接覆盖 `riderId`。[双人交接](../../../packages/api-contract/openapi.yaml#L5817) · [骑手交接入口](../../../apps/mini-program/src/v2/pages-trade/errand-order/index.vue#L199) · [取前回池](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandOrder.java#L798)

**交接也要验收。** 现有确认流程先取当前时间，随后查询资质，又检查评估时间不得晚于先取的时间。位置记录随换人转挂，确认接口缺少新骑手的独立定位授权。建议试点前用会前进的时钟验收正常承接。接手人须符合本校接单资格和配额，二手来源排除买卖双方，定位同意及首点按接手人单独记录，轨迹按人和时段展示。确认与撤回、释放或取货竞争时只落一个有效结果。建议学校硬暂停期间阻止新增承接，正在配送的原骑手仍可交付。确有安全或失联问题时转人工救援，并记录物品保管人。[交接确认](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandHandoffService.java#L135) · [资质评估取时](../../../server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqRiderEligibility.java#L143) · [轨迹换人](../../../server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqErrandLocationRepository.java#L165)

**交接结算沿用现有单骑手结算语义，不新增多骑手分账系统。** 完成时按已确认交接后的当前 `riderId` 对同一跑腿单结算一次冻结的 `riderEarning`。取货前释放不结算。已取货后若订单因来源取消等合法原因终止，合票/垫付单严格沿用既有 `RIDER_COMPENSATION`：按该单冻结骑手应得收入的 50%、最低 2 元、最高不超过本单全款，按既有付款责任和账本入账。普通自付历史来源单沿现有人工处理语义，不擅自套用该补偿公式。计划增加交接前后完成、取消、重放测试，证明当前骑手身份、取货事实、补偿资格和资金命令唯一一致。若未来业务要给中途离开的骑手拆分正常收益，应先单独取得产品/财务决策并新增资金规则，本次计划不加分账旋钮或手工拆账界面。[现有交接与配额规则](../../跑腿工程执行文档-2026-10-13.md#L920) · [已确认的终止补偿规则](../../operations/ERRAND-V4-FEE-SHARING-DESIGN.md#L1618)

**值班员的验收路径。** 只有调度权限的校 A 值班员输入来源单号 → 打开这笔待接单 → 从超过 50 人的候选里找到可接骑手 → 发邀约 → 骑手确认 → 抽屉显示唯一接单人和历史。另走一次拒绝、他人抢先、过期、订单关闭及通知失败。两位值班员同时处置同单时，只登记一次有效业务结果，另一位能看到已发生的变化。查看校 B 订单、未获授权的资金动作以及敏感联系均由后端执行权限校验。

**认领工单不延长订单时限。** 同一工单由本校值班员按版本认领或转交，交班时能看到负责人、最后一次联系和下一次跟进时间。现有重复开单会返回同单同类型的旧工单。未解决原因持续存在时仍在「需处理」显示，已关闭任务可从原记录恢复跟进并保留历史。两人同时认领只成功一人。验收分三单：无人接到期只关单一次，按实收归属处理应退款项，撤去邀约按钮；取货超时沿用原违约流程；送达超时只开一张救援工单，货物去向明确前继续跟进。[工单去重](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandSlaTaskService.java#L69) · [三类超时处理](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandCompletionService.java#L398)

## 四、二手联动怎么守

二手域持有商品款、交易双方、交付方式、退款和卖家放款，跑腿域持有实际取件、送达、骑手和交付证据，资金域以分录和回执确认钱的去向。通过既有 `SECONDHAND_ORDER` 来源关联三方。对两边只传需要的事实，例如“本趟资金来源、取货时间、送达时间、是否在争议、实际补偿”。跑腿完成与买家确认交易收货分别留痕。

| 场景 | 实施规则 | 验收时逐项核对 |
|---|---|---|
| 独立跑腿 | 按本校范围由发布人确定悬赏，按跑腿单单独支付、退款及结算 | 覆盖未付款取消、已付款未接单取消、已接未取货人工中止、已取货争议/救援、送达待确认异议、正常完成和无人接过期。逐状态确认发布者、骑手或值班员谁可发起，服务费退款、骑手收益/补偿、物品保管和后续状态 |
| 买家承担且已合票 | 从已付款二手订单读取冻结配送费、承担方、实收、已退及被占用的配送费。每次关联建单同时核对该笔运费可用余额与实际担保余额。普通悬赏的当前区间和新重量档价仅作用于相应的新报价 | 买家已付 5 元配送费，之后后台调至 8 元、调整普通下限或修改商品重量，原单仍显示 5 元已付。首个子单在取货前取消后，替换同项配送仍用冻结的 5 元，不再生成支付意图或重复收费 |
| 卖家包邮与历史独立支付 | 首次垫付时显示金额和结算扣回规则。取货前取消没有骑手收益、补偿或卖家垫付成本扣回；卖家重试子单按当前重量价目重新报价并由卖家确认。保留已有独立支付/历史单分支。读不到历史快照按原支付、账本和审计事实还原；无法确认时交人工核单 | 取货后的正常履约成本或终止补偿按定稿规则对账一次。卖家净额不足按现行规则处理，平台承担部分另列，不从卖家追偿 |
| 同源配送占用与同键重试 | 锁定来源订单后，在同一事务校验交易仍为 `PAID`、原子单取货与取消事实、资金处置、运费占用和来源退款事实。数据库约束或等效来源占用保证并发唯一。同键结果校验调用者和请求指纹后回放原单 | 买卖双方用不同键同时呼叫，最多一张有效配送单。原跑腿单仅在取货前取消、资金处置完成且来源仍为 `PAID` 时可替换为同项未履约配送；已取货、已履约、已完成或争议后的来源禁止新建配送。覆盖替换请求、退款与创建的双连接并发 |
| 发货、送达与买家确认 | 二手确认截止按 `shippedAt + 已配置窗口` 计算。跑腿真实送达是自动确认及放款的履约事实闸门，配送未完成、争议、关单或证据不一致时暂停自动确认并转既有处置入口。将起算点改为 `deliveredAt` 属另行产品和财务决策，不在本次范围 | 无人接、取前取消、配送未送达或争议时不得自动确认或放款。确认窗口到期后仍须先核实真实送达；买家确认、退款申请与定时任务竞态只能形成一个合法结果。原自取、当面和快递各走原分支 |
| 退款与取货分界 | 以历史持久化取货事实划分已履约费用。获准的未取货取消按既有交易退款流程退还商品款和合票运费，骑手无收益、无补偿；已取货退款按商品款/服务费可退上限计算并排除已履约运费。来源失效时，已取货普通自付单进入人工处理，合票/垫付单按既有终止及补偿语义处理；未真实收款部分只在原收款处退款 | 用商品 100 元、运费 5 元、商品侧手续费为零的样例核对取货前整笔退款及取货后商品款全退但排除已履约运费，并测试分次退款、已结算后售后、来源失效补偿和重复/乱序回执。普通退款与仲裁执行遵守取货线；管理端显式 `FORCE_REFUND` 作为单独审计例外。逐分核对买家、卖家、骑手、平台及担保账 |
| 取消、已取货补偿与替换配送边界 | 二手订单在商品/服务类型选择阶段确定配送方式。取货前申请取消沿既有整笔交易退款协商流程；卖家同意后关闭跑腿单、商品款和合票运费全额原路退，骑手不结算、不补偿，卖家垫付成本扣回为零。卖家拒绝时继续原配送。取货后普通取消/退款受阻，按争议或仲裁流程处理，已履约运费不退。合票/垫付单已取货终止补偿严格复用 `RIDER_COMPENSATION`；普通自付来源失效进入人工处理。只允许取货前取消后的同项替换，不提供退货物流或交易完成后的第二趟 | 测试取货前含已接骑手时全额退款且骑手收入、补偿和垫付成本扣回均为零；取货后普通退款被拒，仲裁退款上限排除冻结运费，管理端 `FORCE_REFUND` 单独留审计；合票或垫付终止只补偿一次。旧历史独立支付来源无法分类时转人工核账。[已确认取消与取货规则](../../operations/ERRAND-V4-FEE-SHARING-DESIGN.md#L185) · [已确认补偿规则](../../operations/ERRAND-V4-FEE-SHARING-DESIGN.md#L1618) |
| 谁能签收 | 跑腿任务沿用现行发布者收货码及已授权角色。二手买家确认交易收货继续走二手订单既有流程 | 订单详情按现有关系显示相应操作，跑腿收货码仍按原角色权限校验；封校、拒收、失联进入人工核验 |

### 独立跑腿按状态取消、人工中止与退款

| 订单阶段 | 可发起方与 PC 处理 | 资金和物品结果 | 必测回执 |
|---|---|---|---|
| `UNPAID` | 发布者可取消。超时任务按唯一状态转换关闭，工作台显示无需退款 | 未收款不生成退款或骑手收益 | 建单/取消并发、重复取消、超时任务重放 |
| `PAID` 且无人接 | 发布者按现行规则取消。值班员可在付款状态不明时先查支付，不得以页面按钮直接标已退款 | 按原付款人退实收，退款完成前显示处理中。迟到支付可查询并进入原渠道退款核对 | 用户取消与接单并发只落一条结果，退款拒绝、未知、重复/乱序回执不重复出账 |
| `ACCEPTED` 且未取 | 发布者不能绕开现行限制自行取消。值班员走授权中止/退款命令并留审计 | 获准取消后按实际收款全额退款，不结算骑手、不补偿、不扣回卖家垫付成本，订单不重新进入广场 | 普通发布者取消被拒，值班操作留审计，退款回执重试幂等 |
| `PICKED_UP` | 发布者转争议或求助，值班员按取货证据和物品保管事实处理，不提供普通“取消”按钮 | 记录交回、继续送达或其他授权裁决。配送费、骑手分账、补偿分别处理，退款结果未知时保留待处理事项 | 取货后争议、交接后退款、接手失败、对象或账务回执重放 |
| `DELIVERED_AWAITING_CONFIRMATION` / `POST_COMPLETION_DISPUTE` | 走收货码、自动完结或售后争议流程。值班员只能使用有权限的裁决和资金命令 | 争议期间不得误发自动完结或重复结算。处理结果继续可从订单与账本回查 | 自动任务与异议并发、撤回/复核、补偿或扣款回执失败与恢复 |

后台同一订单抽屉必须显示操作者、可用动作、实收金额、退款累计和待处理回执，不把“取消成功”误标成“退款到账”。用户、骑手、管理员三方分别验证授权。此矩阵还需覆盖调用重复、响应丢失和跨状态竞争，任何失败状态都能从 PC 查到下一步责任人。[取消状态转换](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandOrder.java#L1147) · [现有综合订单处置](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/AdminOrderActions.java#L250)

**未取货取消继续走整笔交易退款协商。** 买家申请取消后，卖家同意则按既有退款链路退商品款及合票运费；卖家拒绝则继续原配送。退款只按既有整笔交易取消路径处理，不新增局部运费退款或交付转换分支。退款成功、失败、未知、重复和乱序回执都回到同一处理结果，已取货运费按定稿规则排除在退款上限之外；显式管理端 `FORCE_REFUND` 单独留审计记录。[普通退款迁移](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/trade/SecondhandOrder.java#L635) · [回执处理](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/trade/SecondhandOrder.java#L747) · [已确认退款与取货规则](../../operations/ERRAND-V4-FEE-SHARING-DESIGN.md#L1600)

**二手买家收货时钟共用一份依据。** 确认截止固定按 `shippedAt + 当前有效确认窗口` 计算，默认窗口为 240 小时，可配置范围为 0–8760 小时。跑腿送达时间作为自动确认与放款前的履约事实闸门；截止时间已到但尚无真实送达事实时，跳过自动确认并转人工处理。自动化边界测试可用 24 小时作为加速值：12:00 发货、20:00 跑腿送达，次日 12:00 到期，只有真实送达及其他条件均通过时才最多确认一次。窗口为零时隐藏倒计时并跳过自动确认。明确采用跑腿却缺送达记录，或历史交付方式不明且存在跑腿关联时，交人工核查。将起算点改为 `deliveredAt` 需另行产品和财务决策，不属于本计划已批准范围。确证为非跑腿的存量单沿用其原交付规则。交付方式及关联均缺失、同时缺少可佐证履约资料的历史单，进入核对队列。[详情截止](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandListingReadService.java#L87) · [扫描条件](../../../server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqSecondhandOrderRepository.java#L385) · [任务执行](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandOrderService.java#L898)

按取货事实确定退款上限和终止补偿资格。未取货按现行整笔交易退款协商处理；已取货运费排除在普通退款上限外，合票/垫付终止补偿按责任方和既定资金来源入账。跑腿发布者收货码沿用现有可见范围；二手买家确认交易收货仍在二手流程完成。实施时对存量交易、旧客户端和新订单分别回归。核心金额使用 `Money` 分和币种，补偿、放款与退款通过既有幂等命令和异步回执，运营按来源订单对账。[取货与退款已有断言](../../../server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/SecondhandFreightPickupLineTest.java#L185) · [来源失效已有用例](../../../server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/ErrandSourceLinkTest.java#L329) · [来源失效与补偿分支](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandSettlementService.java#L233) · [收货码可见范围](../../../server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandReceiptCodeService.java#L99)

## 五、学生与骑手怎么用

| 页面 | 建议首屏和主要动作 | 关键异常及可用性验收 |
|---|---|---|
| 学生发布 | 上方是取、送两行，支持地址簿与换位。中间是物品和要求送达时间，选填项折叠。底栏显示“本单悬赏 / 已随商品款支付 / 卖家承担”之一及提交按钮。普通单可看校级建议价、实际金额和计价依据。自报距离标为估算，显示服务范围 | 地址草稿按账号、学校、独立/来源单隔离；相同表单断网重试找回原单。切换距离只采纳最后一次报价。校级休息、未配置、超范围、报价失效分别说明还能做什么。服务端裁定真实时间，用户在表单停留较久时重新展示截止 |
| 骑手广场 / 我的任务 | 卡片从上到下为粗略路线、距离、要求送达时间、费用和「接单」。预估到手可从冻结费率推得时单独标“预估”，已结算收益单列。未接前收件门牌和联系方式保留在授权范围内 | 待接授权、首个位置点与资格判断共用现有接单动作。拒绝定位可查看原因并重试。下线、满配额或暂停接新单的骑手仍能看到自己的历史和在途，继续完成授权范围内的履约 |
| 独立跑腿付款 | 钱已提交但结果未知时，详情显示「支付确认中」和「查询支付结果」。收银台已取消且原意图仍可支付时，显示「继续支付」。按本校、本人和业务单从服务端找回支付意图，首响丢失可用原幂等键找回。新支付尝试须先确认旧意图明确失败或关闭、跑腿单仍可付款 | 取消收银台并退出微信后，重开能续用同一 `paymentId`。建单响应丢失、查询短时断网、微信返回成功但回调延迟时，均能恢复原结果。重复成功回调只收一次钱，独立单只入广场一次。合票与垫付来源单直接显示承担方式 |
| 履约详情 | 首屏显示“谁在处理、应在何时完成、我现在能做什么”；时间线使用已有接、取、送、完成时间。发布者见进度与帮助，骑手见取货/送达，二手买家见关联交易和二手收货确认状态，确认动作进入二手订单流程。照片数量来自本单快照 | 必拍、选拍、禁拍各跑一单，再测最少两张、上传失败和旧单。异议阻断时显示“等待处理”及原因，倒计时按最近一次 `serverNow` 校准。收货码读取失败可重试原码，定位显示上次更新时间，后台/锁屏停止轮询 |
| 邀约、搜索与通知直达 | 邀约收件箱、广场统一用可安全展示的待接摘要。点击接受完成原子接单后才打开参与方详情。已接任务从通知直达时，依据登录者与订单关系决定动作 | 候选骑手进邀约可接受或拒绝，他人先接或订单已取消时明确告知。搜索公开任务只打开允许的摘要；站内通知可找回订单。微信模板未配置或未授权时，显示实际可用渠道和站内待办 |

目前支付意图缓存在小程序进程内，查询异常会清掉记录，服务端对同业务已有在途支付单的再次创建会拒绝。付款恢复应通过订单详情与原支付意图回查贯通，并验证暂停或关单后迟到的实收款有可追踪去向。共享支付流程同步回归二手原有支付入口。[支付意图缓存](../../../apps/mini-program/src/v2/payments/payment-flow.ts#L48) · [支付恢复分支](../../../apps/mini-program/src/v2/payments/payment-flow.ts#L122) · [服务端在途约束](../../../server-v2/feige-money/src/main/java/com/feige/v2/money/application/PaymentApplicationService.java#L289)

复用已有 `FeigeAddressPicker`、`design-tokens.scss`、时间线字段、原生业务页与已有低代码跳转。地址和费用在窄屏、大字体和暗色模式可读，状态包含文字，按钮可单手操作。PC 工作台测 1280px 和 1440px 宽，关键动作与截止列留在首屏。试点让学生、骑手、值班员各 5 人分别完成首次发单、从邀约接单并交付、凭来源单号处置异常，每个任务至少 4/5 人首次独立完成，记录卡住的步骤和用时。[地址选择](../../../apps/mini-program/src/v2/pages/shared/FeigeAddressPicker.vue#L16) · [项目主题](../../../apps/mini-program/src/v2/shared/design-tokens.scss#L42) · [邀约卡](../../../apps/mini-program/src/v2/pages-trade/rider-invites/index.vue#L20) · [骑手视图准入](../../../apps/mini-program/src/v2/pages-trade/errand-order/index.vue#L1358)

### 低代码平台如何改跑腿页面

低代码用于改页面组织和展示，不创建第二个跑腿流程。明确接入原生发单、我的订单/骑手任务、订单详情、骑手入驻和邀约入口。原生入口必须加载该校当前已发布且通过校验的 schema，版本不可用时回退完整原生页面并保留业务能力，报告 schema 版本、失败原因和回退状态。独立 `/v2/pages/lowcode/index` 只作为编辑预览和诊断入口，不能代替真实业务路由验收。

| 允许 PC 低代码编辑的内容 | 必须回到原生业务页和服务端的操作 |
|---|---|
| 页面分区顺序、区块显隐、标题与帮助文案、校内公告、路线与服务范围的只读摘要、报价说明与付款方说明、进度时间线的只读呈现、适配移动屏幕的间距/样式 | 创建订单、支付或退款、接受/释放/转交订单、取货/送达、照片上传、位置授权和上报、收货码展示/验证、骑手入驻审批和考试结果、联系资料/轨迹/证据读取、风险豁免和交易处置 |
| 有类型和权限约束的页面导航，例如打开发布页、邀约箱、订单详情或帮助说明 | 任何可以从 schema 任意调用接口、绕过参与方角色、直接跳过状态校验或写入订单金额/骑手身份的动作 |

PC 编辑器给跑腿提供有版本的页面模板、组件白名单、字段字典、角色预览、校区预览、窄屏预览、发布前校验和草稿/发布差异。页面版本仅通过 `PagePublisher` 的同步 `PUBLISH`、`OFFLINE`、`ROLLBACK` 操作变更，并携带 `expectedVersion`；现有发布器没有定时生效或定时撤销能力。模板组件只读读取服务端已授权的数据源，不在页面 schema 里写业务规则。发布后的页面仍由原生支付、订单、授权及履约服务完成关键动作。将 `RIDER`、`PUBLISHER`、二手买家/卖家等角色上下文与来源关系作为受约束路由参数传入，服务端再次从可信身份判权，禁止信任客户端参数授权。

当前 `LowcodeShell` 未触发 runtime `refresh()`，发单预览使用静态模板，订单卡仅是只读展示。原生真实入口须调用 `refresh()` 并验证运行时加载；静态发布预览不等于 runtime 已切换至发布版。运行时数据缓存键必须至少包含当前账号/身份版本、学校、页面键和数据源参数。登出、切校、角色切换、schema 新版本发布时清缓存并重新判权。低代码媒体签名 URL 缓存目前只按 `mediaId` 键控，也要在登出、切校和换号时清理 `assetUrlCache` 与在途 `assetPending`，并阻止清理前发出的旧请求在清理后回写缓存。已验证 schema 回退也按学校和版本隔离，不可把另一校或旧角色的画面短暂带入当前页面。编辑器预览使用当前草稿 schema 和脱敏样例数据，不能发真实订单、支付或通知。发布失败保留最后一个有效版本，且页面明确告知运营。

改造入口：`apps/mini-program/src/v2/lowcode/render/LowcodeShell.vue`、`apps/mini-program/src/v2/lowcode/render/use-lowcode-page.ts`、`apps/mini-program/src/v2/lowcode/runtime/runtime-page-store.ts`、`apps/mini-program/src/v2/lowcode/data/data-source-fetcher.ts`、`apps/mini-program/src/v2/services/api/lowcode.ts`、`apps/mini-program/src/v2/lowcode/render/components/LowcodeErrandOrder.vue`、`apps/mini-program/src/v2/pages-trade/errand-publish/index.vue`、`packages/api-contract/src/lowcode/templates.ts`、`apps/admin/src/v2/views/page-editor-v3/`、`apps/admin/src/v2/views/page-release/`。验收从真实原生路由覆盖发布、预览、切校、切角色、清媒体 URL 缓存及取消旧请求回写、失效回退、发布和回滚，证明低代码不能替代受权原生动作。[运行时刷新位置](../../../apps/mini-program/src/v2/lowcode/render/use-lowcode-page.ts#L375) · [独立低代码宿主](../../../apps/mini-program/src/v2/pages/lowcode/index.vue#L226) · [媒体租户校验](../../../server-v2/feige-web/src/main/java/com/feige/v2/web/rest/media/V2MediaController.java#L122) · [现有页面发布器](../../../server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/PagePublisher.java#L399)

## 六、性能与可观测性

已有性能报告是单机闭环基线，覆盖信息流、登录及钱包等场景。跑腿需要另立本轮基线。沿用现有真 HTTP 测试框架、游标、订单状态与版本条件更新、骑手配额串行校验、超时扫描索引和监控；先用数据找瓶颈。[现有性能口径](../../../docs/architecture-v2/PERFORMANCE-BASELINE.md#L11) · [现有压测框架](../../../server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/load/V2PerformanceBaselineIT.java#L1) · [广场查询](../../../server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqErrandOrderRepository.java#L490) · [已有索引](../../../server-v2/feige-bootstrap/src/main/resources/db/migration/V84__errand_scan_indexes.sql#L1) · [现有跑腿指标](../../../docs/architecture-v2/OBSERVABILITY.md#L181)

以下数字是**建议试点目标**。采集试点校上学日午晚高峰 7 天的匿名聚合流量，以单分钟峰值为单位。无流量资料时，起测用 10 万历史单、1,000 笔在途、100 个在线骑手与并行操作的客服构造合成数据；设置多所学校并让一校承载大部分流量。缺少真实峰值时，可先用合计 50 次请求/秒，按 80% 查询、15% 履约动作、5% 创建与调度持续 30 分钟，再阶梯加压测出首次突破目标的档位。报告同时记录环境、版本、样本、设备、网络、峰值吞吐与恢复时长，有真实流量后再校准。

| 场景 | 建议验收目标 | 口径 |
|---|---|---|
| 广场、本人订单、PC 查单/调度 | 热态接口 P95 ≤ 300ms、P99 ≤ 800ms；需处理组合筛选 P95 ≤ 500ms | 在 staging 用固定到达率跑真实峰值 2 倍持续 30 分钟，再以 3 倍跑 5 分钟并观察恢复。请求含 API 网关、鉴权、数据库与序列化；冷启动单列。每个关键读场景至少 1,000 个样本 |
| 接单、邀约、创建订单 | 服务内确认 P95 ≤ 500ms、P99 ≤ 1s；有效请求 5xx 率 < 0.1% | 外部支付和微信送达分别计时。单独统计业务冲突、资格拒绝和限流。50 位骑手同抢一单只成功一位；同一名骑手接多单仍满足配额；重复请求造成的重复收费、结算、有效邀约通知均为 0 |
| 小程序首屏 | 已登录、中端实机、4G 环境，打开广场到可点首卡 P95 ≤ 1.5s。20 行卡片首屏不逐卡拉电话号码、收货码、证据及定位；列表业务请求目标 ≤ 3 次 | 安卓与 iOS 各测冷、热启动，建议每组至少 50 次。断网、弱网、后台再回前台另记，提交动作立即给本地反馈。PC 打开列表到可操作 P95 ≤ 2s |
| 队列与时间任务 | 普通负载站内邀约可见 P95 ≤ 5s；自动任务从应执行至系统开始处理 P95 ≤ 60s；恢复故障后积压能够清空 | 人工另记开单至首次响应、转交至接手、未解决工单的最长等待。机器等待、处理、外部回执和最终状态分别计时。注入一次通知通道故障及一次消费者重启，站内待办仍可查、重复投递不重复处置；超出阈值可追到订单与责任队列 |

**按成本排序的改进。** 列表只读摘要，资料按一页去重批取，详情按动作加载敏感数据。首页刷新按页面可见性、状态变化及网络情况合并请求，避免计时器叠加。对广场、骑手查询、来源查询、救援游标检查 `EXPLAIN ANALYZE` 执行计划、实际扫行/返回行、慢 SQL、连接池和锁等待；对比 20 与 100 行时 SQL 往返数是否随订单行增长。压测证据显示查询、索引或读模型瓶颈后，再局部优化。缓存仅用于有学校与权限隔离的读数据，付款、接单和交付以持久化事实为准。

**区分服务性能与校园运力。** 另记进入待接池至首接时间 P50/P90（独立单按入池，合票和垫付单也按入池）、无人接过期率、按承诺时间送达率、邀约确认率、救援首次响应与超期率、二手运费差额和待对账笔数。业务指标按校和高峰比较，工单记录用于定位个案，监控标签避免使用单号/用户 ID。首周作为业务基线；接口再快仍无人接时，值班员应调整本校服务时段或可用运力。

## 七、交付顺序、回归与放行

下列是后续实施顺序。每批从能揭示旧问题的契约、组件或集成用例开始，验证失败后再做最小修复。每批独立评审。先记录第六节的基线，再比较同条件的变化。

| 工作批次（仅表示依赖顺序） | 必做切片 | 负责人及范围 | 退出条件 |
|---|---|---|---|
| 0 · 规则、权限与基线 | S0–S1 | 产品、QA、校运营、财务锁定状态转换、资金规则、角色范围和存量数据基线 | 四种资金来源和独立单各有阶段/权限/分账样例。资金规则、跑腿发布者收货码权限及二手收货流程获确认，存量不明项登记人工核对 |
| 1 · 同源交易与资金正确性 | S2–S5 | 交易与资金研发完成同源并发、冻结运费占用与取货前替换、分账、退款和取消矩阵及二手收货时钟 | 真 MySQL 并发与账本逐分对平。二手的自取、当面、快递、跑腿分支均回归，旧超时任务重放不改变合法新状态 |
| 2 · 支付、骑手与履约可信度 | S6–S10 | 资金、跑腿服务、小程序修复付款恢复、准入、邀约、通知、交接、定位与证据 | 微信中断与迟到回执可恢复。骑手不能伪造考试、跨校看单或绕过定位/配额。交接产生唯一物品保管和可核对收益事实 |
| 3 · PC 配置与人工运营 | S11–S17 | 后台、API、运营完成 32 个设置字段、校级开关及时区、价格权限、搜索、调度、工单与分权 | 校 A/B 隔离。值班员按来源号定位、找任意页候选、邀约/跟进/查历史。资金和敏感数据权限独立验证，异常工单未解决时不从队列消失 |
| 4 · 小程序与低代码真实入口 | S18–S22 | 设计、前端、API 完成发布、我的任务、订单详情、催单/争议/收益呈现和低代码实际接入 | 学生、骑手、二手买卖双方和校运营按角色完成任务。低代码只能调整批准的展示与导航，原生写操作、付款、授权和权限边界不被替换 |
| 5 · 端到端、容量和放行 | S23 | QA、运营、运维跑所有业务矩阵，验收性能、告警、恢复、支付、退款、消息和对象存储 | 所有切片、门禁与跨端路径通过才进入试点。试点是最终发布验证步骤，不是砍掉后续功能的理由。真实流量不足的阈值、外部回调或渠道送达必须标记未验证 |

### S0–S23 切片级实施清单

每个切片都有独立评审与退出条件。提交时先补能复现问题的契约、组件或集成测试，再作最小改动并跑该切片回归。出现“尚未配置”或资金来源不明时，系统要明确拒绝新业务或进入人工对账，不得静默成功。下面列出的实现入口是源码盘点得到的主改动点，实际实施时如需新增文件，只能落在相应 V2 模块并沿用其现有包与测试布局。

#### S0 · 锁定关键产品与财务规则

- **交付**：产品、财务和校运营确认独立单取消矩阵、跑腿发布者收货码权限、二手买家收货确认流程、`shippedAt + 已配置窗口` 的确认截止、取货后交接骑手收入归属、骑手补偿及自助提现状态。跑腿真实送达仍是自动确认与放款前的履约闸门；改变确认起算点另作产品和财务决策。二手交易取消按整笔退款协商处理，卖家拒绝时继续原配送。以已定资金规则生成预期分录表，金额分到分。
- **入口**：本计划第三、四、七节。只读核对 `ErrandOrder`、`ErrandSettlementService`、`SecondhandOrderService`、`SecondhandFeeSnapshot`、`ErrandHandoffService` 和 `ErrandCompletionService`。
- **退出条件**：每个业务阶段写清可发起角色、允许动作、订单状态、买卖双方/骑手/平台的资金去向。尚不明确的历史样本有处理责任人及审计材料，不允许工程自行猜金额政策。

#### S1 · 契约、状态和管理权限基线

- **交付**：画出独立/来源单状态图与外部动作表，逐字段列出学校 scope、角色和信息可见性。分别确定 `errand.settings`、`errand.orders`、`errand.riders`、`secondhand.settings`、资金处置和敏感资料权限，列出小程序、PC、通知、低代码各自的可信身份来源。
- **主入口**：`packages/api-contract/openapi.yaml`、`server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/AdminPermissionCatalog.java`、`server-v2/feige-web/src/main/java/com/feige/v2/web/security/AdminPermissionInterceptor.java`、`apps/admin/src/v2/shared/permissions.ts`、`apps/mini-program/src/v2/pages-trade/`。
- **测试与退出**：权限测试覆盖校 A 对校 B 的列表、详情、骑手候选、轨迹/照片、联系和资金动作。请求体及路由参数中的学校 ID、角色值不能提高权限。接口字段变化须有契约、生成类型、后端校验、前端失败态和四语键清单。

#### S2 · 二手来源订单原子占用与幂等

- **交付**：来源校验、运费余额占用、在途判定、跑腿单写入和幂等结果回放处于一致事务边界。来源仍为 `PAID` 且原跑腿单在取货前取消、资金处置完成时，允许替换同一项未履约配送；已取货、已履约、交易已完成或售后争议后的来源不得再建一趟。买家合票替换复用冻结运费且不新增支付，卖家垫付替换按当前价重新报价并经卖家确认。重复请求校验身份和请求指纹后回放原单。
- **主入口**：`ErrandLifecycleService.java`、来源链接 jOOQ 仓储、`V154__errand_source_link.sql` 后续只增迁移及对应 U 回滚。迁移前盘点历史重复和已关闭/在途订单。
- **测试与退出**：扩展 `ErrandSourceLinkTest`，新增真实 MySQL 集成类 `ErrandSourceLinkAtomicityIT`，用两条连接覆盖买卖双方用不同幂等键同时呼叫、退款与建单竞争、建单响应丢失、取货前取消后替换同项配送、已取货/已履约/争议后拒绝新建。验证买家替换沿用原冻结运费且无新增支付，卖家垫付替换按新价重新报价并确认。最终最多一张有效配送占用和一份可回放原结果。

#### S3 · 骑手结算、退款分配与资金账本

- **交付**：为商品款、跑腿费、平台抽成、骑手应得、卖家垫付扣回、补偿、违约扣款和退款保留独立可追溯事实。来源成本按定稿规则下实际发生的履约支出核算；未取货取消不产生骑手收益、补偿或卖家垫付成本扣回。已取货后合票/垫付单终止补偿按责任方从既定资金来源入账，普通自付来源失效转人工处理。退款沿用 `SecondhandFeeSnapshot` 既定金额顺序，商品佣金不含运费；取货前按规则退还合票运费，取货后运费排在普通可退款项最后且不退。部分退款不按原比例重算运费分摊、不新增账目，交接后收益只按最终 `riderId` 结算一次。
- **主入口**：`ErrandSettlementService.java`、`SecondhandFeeSnapshot.java`、`SecondhandOrderService.java`、`ErrandCompletionService.java`、资金命令与回执处理器。金额核心保持 `Money` 分单位。
- **测试与退出**：扩展 `SecondhandFreightPickupLineTest`、`SecondhandFeeSnapshotPayoutTest`、`SecondhandFeeSnapshotApplicationTest`、`ErrandLifecycleChainIT`，沿用 `SecondhandFeeSnapshot` 核对商品 100 元/运费 5 元的取货前整笔退款、取货后商品款全退但排除已履约运费；商品佣金不含运费，部分退款不重算运费比例或新增账目。覆盖卖家包邮及替换报价确认、重复/迟到回执、交接前后按最终骑手结算一次、补偿与扣款。用 1500 分跑腿费、抽成 300 bps 验证骑手应得 1455 分、合票/垫付取货后终止补偿 727 分。逐笔对平买家、卖家、骑手、平台、托管余额，不重复记账。

#### S4 · 二手发货事实与买家收货时钟

- **交付**：明确跑腿二手单的有效取货、送达、争议和关单事实。详情、到期扫描、后台任务执行前复查共享 `shippedAt + 已配置确认窗口` 截止；真实送达是自动确认与放款的履约闸门。执行旧任务时重新读取当前订单，不仅依赖扫描时快照。改用 `deliveredAt` 起算须另经产品和财务决策，不包含在本次批准范围。
- **主入口**：`SecondhandErrandPickupAdapter.java`、`SecondhandOrderService.java`、`SecondhandListingReadService.java`、`JooqSecondhandOrderRepository.java` 和对应到期任务。
- **测试与退出**：生产默认确认窗口为 240 小时，可配置范围 0–8760 小时；沿用第四节 12:00 发货、20:00 跑腿送达和 24 小时加速测试值，确认截止为次日 12:00。送达事实缺失或争议未解除时，即使截止已到也不自动确认或放款；真实送达并满足其余条件时最多确认一次。覆盖送达重放、先争议后任务、零确认窗口、旧任务重放，以及非跑腿历史单和自取/快递原分支。定向核验 `SecondhandStateMachineTest#buyerAutoConfirmWindowEndToEnd` 与 `SecondhandListingReadServiceTest#autoConfirmUsesDynamicWindow`、`#autoConfirmDeadlineFollowsDynamicWindow`。

#### S5 · 取消、中止、换交付和退款回执

- **交付**：实现第四节独立单按状态取消矩阵和二手整笔交易退款协商。卖家同意后商品款及合票运费一并原路退，卖家拒绝时继续原配送；不新增局部运费退款或交付转换。退款未知/拒绝期间锁住互斥发货、同项替换配送和结算动作。已取货订单进入争议或救援，不将商品和物品状态简化为“已取消”。
- **主入口**：`ErrandOrder.java`、`SecondhandOrder.java`、`SecondhandOrderService.java`、`AdminOrderActions.java`、PC 订单抽屉及原退款回执处理器。仅复用现有 V2 退款、审批、幂等命令。
- **测试与退出**：逐行跑独立订单 `UNPAID / PAID / ACCEPTED / PICKED_UP / DELIVERED_AWAITING_CONFIRMATION / POST_COMPLETION_DISPUTE` 的操作者与资金表。覆盖未取货整笔退款协商的同意/拒绝、已取货商品款全退但排除已履约运费、显式 `FORCE_REFUND` 审计例外及渠道成功/失败/未知/重复/乱序，确认已收款不得重复退款。旧单用途无法还原时进入人工核对。

#### S6 · 独立跑腿支付恢复

- **交付**：以服务端已有支付订单和 `paymentId` 为事实源，按学校、用户、跑腿单查回支付结果。客户端本地缓存只用于加速恢复，不作为唯一索引。只有现有支付关系无法从业务单反查时才补稳定关联，不另建第二套支付台账。覆盖建单首响丢失、微信收银台退出、客户端重启、查询失败和渠道迟到回执。
- **主入口**：`apps/mini-program/src/v2/payments/payment-flow.ts`、`apps/mini-program/src/v2/services/api/trade.ts`、跑腿支付 API、`server-v2/feige-money/src/main/java/com/feige/v2/money/application/PaymentApplicationService.java`、`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2ErrandOrderController.java` 与订单详情付款状态。
- **测试与退出**：小程序支付流程单测及真支付回调集成测试覆盖一个 `paymentId` 重用、成功回调一次入账、迟到支付后关单有退款核对任务、失败意图明确关闭后才可重新发起。二手共享支付入口回归通过。

#### S7 · 骑手准入与资格可信

- **交付**：考试答案/题目版本由服务端核分或使用可验证的一次性考试事实，不能只相信客户端 `score`。PC 可查看审核材料和审核依据、通过/拒绝/停用/恢复并记录操作人。准入、学校范围、服务时间、在途量和每日配额由接单服务端在同一校验路径上复核。
- **主入口**：`RiderApplicationService.java`、`JooqRiderEligibility.java`、`V2AdminErrandRiderController.java`、`apps/mini-program/src/v2/pages-trade/rider-onboarding/`、`apps/admin/src/v2/views/riders/`。
- **测试与退出**：修改 `rider-onboarding/index.spec.ts` 并补服务端准入测试，覆盖伪造/重放分数、真题答题、低分、审核拒绝、跨校候选、停用后在途单可继续履约、并发配额只允许规则内接单。

#### S8 · PC 定向邀约、骑手确认与通知

- **交付**：邀约状态包括创建、待回应、接受、拒绝、过期、他人先接、订单关闭和通知失败。候选骑手从邀约箱进入可接受/拒绝页面。接受先执行原子接单与资格/定位校验，再进入带 `RIDER` 角色的详情。已接骑手由通知返回仍保持其参与方视角。重邀刷新当前邀约有效期并产生新的站内提醒；另建 append-only 邀约事件记录保留每次尝试，因为现有邀约记录会被更新。
- **主入口**：`ErrandRiderInviteService.java`、`V2AdminErrandOrderController.java`、`TradeOrderNotificationHandler.java`、`apps/mini-program/src/v2/pages-trade/rider-invites/index.vue`、`NotificationsPanel.vue`、`errand-order/index.vue`。
- **测试与退出**：补邀约服务和通知测试，扩展 `rider-invites/index.spec.ts`。接受与广场抢单同刻只能成功一次。通知已关闭/模板未配置时站内状态可用。重复邀约更新当前邀请时，每次尝试仍由 append-only 事件可查，期限和通知去重行为一致。

#### S9 · 中转交接、定位授权和收入归属

- **交付**：沿用单订单的双骑手确认交接，按真实交接阶段记录物品保管人、原/新骑手、独立定位同意、首个定位点和轨迹时段。修正时间先取后验的时钟问题。PC 发起候选邀约、查看交接、登记救援和处理待分配结算，不能模拟骑手交接确认。
- **主入口**：`ErrandHandoffService.java`、`ErrandOrder.java`、`JooqRiderEligibility.java`、`JooqErrandLocationRepository.java`、`apps/mini-program/src/v2/pages-trade/errand-order/index.vue`、PC 工作台。
- **测试与退出**：扩展 `ErrandHandoffServiceTest`、`V2ErrandHandoffEndpointTest`、`V2ErrandHandoffInboxEndpointTest`，新增真实 MySQL 集成类 `ErrandHandoffAtomicityIT`，覆盖时钟推进、取货前后交接、撤回/取货并发、学校暂停、交易双方不可做骑手、新骑手需独立位置授权。验证重复完成只按交接后最终 `riderId` 结算一次，不拆分骑手收益。

#### S10 · 证据、联系信息、收货码与位置隐私

- **交付**：订单证据快照决定取货/送达是必拍、选拍或禁拍，按钮和服务端规则一致。敏感联系方式、明码、证件、轨迹只由对应参与角色在有效期限查看，每次查看有审计。照片失败可重试，轨迹失联和异常有原因而非无休止加载。
- **主入口**：`ErrandEvidenceService.java`、`ErrandReceiptCodeService.java`、`ErrandLocationService.java`、`V2ErrandOrderController.java`、`errand-order/index.vue` 及授权媒体组件。
- **测试与退出**：覆盖三种证据策略、各阶段最少/最多张数、拍摄时间偏移、照片上传失败、收货码限错与重签、链接过期、跨校/非参与人、删媒体后的回读。后台禁拍订单的小程序不会强制上传，也不会绕过服务端必拍。

#### S11 · PC 校级 32 字段配置完整闭环

- **交付**：逐项呈现第三节 32 字段、单位、取值范围、默认底稿、消费位置、生效对象和快照/动作时读取。发布前展示差异与影响，支持立即发布、定时生效、撤销定时、版本回滚和审计。无有效发布版、消费异常或学校 scope 不明时明确阻止新单。
- **主入口**：`apps/admin/src/v2/views/errand/settings.vue`、`V2AdminErrandConfigController.java`、`ErrandFulfillmentConfigService.java`、`ErrandOperationSettings.java`、`scripts/v2/check-setting-consumers.mjs`。
- **测试与退出**：扩展设置页单测、配置服务测试和消费方脚本 selftest。32 字段逐项测试边界、跨字段关系、定时切换、回滚、存量订单快照、只改即时读取阈值。`riskExempt` 默认关闭且 CRITICAL 一直阻断。`approvalId` 显示为备注，不冒充审批。

#### S12 · 平台总开关、本校暂停、区域与本地时区

- **交付**：分开显示平台总控与本校营业策略。本校可暂停新发单或暂停新接单并列出影响数量，在途订单、回调、查询、退款和完成仍可用。区域营业时间按学校时区配置和保存，明确零区域、全停区域、跨午夜及夏令时行为，提供迁移预览。
- **主入口**：`ForumSettingRegistry.java`、`ErrandCampusZoneService.java`、`apps/admin/src/v2/views/settings/switches.vue`、`apps/admin/src/v2/views/errand/zones.vue`、校级配置 API/迁移。
- **测试与退出**：平台停用、学校 A 暂停/学校 B 运行、暂停前待付款/待接/已接、恢复、重复支付和硬关单均回归。用 Asia/Shanghai 午夜前后边界及历史区域表测试旧时段迁移无 8 小时偏移。运行 `check-setting-consumers.mjs`。

#### S13 · 报价、价格解释与二手设置分权

- **交付**：报价接口是金额和时效的唯一权威。小程序不固定最低价，金额、币种和误差状态来自最新服务端报价。清晰区分发布人悬赏、二手已合票配送费、卖家包邮垫付。后台把 `secondhand.settings` 重量价目与跑腿设置拆开或按权限定区加载。
- **主入口**：`V2ErrandQuoteController.java`、`V2ErrandOrderController.java`、`packages/api-contract/openapi.yaml`、`errand-publish/index.vue`、`apps/admin/src/v2/views/errand/settings.vue`、`apps/admin/src/layout/menu.ts`。
- **测试与退出**：报价变化/过期/距离上限/服务范围/负数和边界金额测试。角色仅有 `errand.settings` 或仅有 `secondhand.settings` 时各看不到对方私有表单但可访问自己的入口。二手旧单固定原付款事实，绝不重收。

#### S14 · PC 订单队列、筛选、搜索和稳定翻页

- **交付**：跑腿工作台统一需处理与全部订单视图，支持跑腿单号、来源单号、状态、骑手、日期、校区范围筛选。服务端返回统一服务器时间和有意义的下一步原因。救援队列对空截止值稳定排序及翻页，修复本人订单状态筛选未落查询的问题。
- **主入口**：`V2AdminErrandOrderController.java`、`V2ErrandOrderController.java`、`JooqErrandOrderRepository.java`、`apps/admin/src/v2/views/errand/index.vue`、`apps/mini-program/src/v2/pages-trade/errand-order/index.vue`。
- **测试与退出**：扩展两端页面测试和 MySQL 查询集成测试，覆盖第 51 名之后、空值游标跨页、同截止按 ID、校区过滤、组合筛选、状态筛选。结果无遗漏/重复，查询计划和列表查询次数达到第六节基线要求。

#### S15 · PC 候选骑手、邀约记录与安全换人

- **交付**：调度员通过最小候选 API 搜索全量本校可用骑手，不需授予全量骑手维护权限。抽屉从 append-only 邀约事件展示每次尝试和失败原因。人工重新指派只会发出邀请或使用真实双人交接，接单结果由骑手确认且服务端并发复核。
- **主入口**：`V2AdminErrandOrderController.java`、`V2AdminErrandRiderController.java`、`ErrandRiderInviteService.java`、`apps/admin/src/v2/views/errand/index.vue` 和相应 API client。
- **测试与退出**：专门只有 `errand.orders` 的角色可读取最小候选并邀约，但不能读证件、账户、私密轨迹或资金。候选超 50 人搜索游标、停用/满额/不在时段、邀约重复、他人先接和拒绝/过期均有明确回执。验证后端学校与交易参与方校验。

#### S16 · 人工工单、认领转交、SLA 与异常恢复

- **交付**：需处理队列把待接临期、取送超时、支付/退款回执不明、交接中断、二手来源异常和争议关联到同一订单。值班员按版本认领/转交并记录首次响应、下一次跟进和处置结果。关闭工单只关闭跟进任务，底层业务风险仍在时订单继续留队列。
- **主入口**：`ErrandSlaTaskService.java`、`ErrandCompletionService.java`、`V2AdminErrandRiskController.java`、`apps/admin/src/v2/views/errand/sla-tasks.vue`、`errand/index.vue`。
- **测试与退出**：重复建单复用原任务，两值班员并发认领只一人成功，机器 SLA 不因人工认领延长。新增真实 MySQL 集成类 `ErrandSlaTaskClaimIT` 覆盖双人认领、旧版本转交、扫描任务重启和风险未解除时重新入队。超时扫描不重复退款、补偿、关闭或通知。队列能查看负责人和未处理原因。

#### S17 · PC 资金处置、隐私审计与操作结果回读

- **交付**：订单抽屉集中显示关联二手订单、当前/历史骑手、金额拆分、支付/退款/提现/补偿回执、证据读取权限、交接和处置审计。退款、取消、争议裁决、强制完结、收益重投使用既有受控命令，按动作独立授权，先展示影响，再回读真实结果。
- **主入口**：`AdminOrderActions.java`、`V2AdminErrandRiskController.java`、`apps/admin/src/v2/views/errand/index.vue`、`apps/admin/src/v2/views/orders/`、资金流水和敏感媒体授权服务。
- **测试与退出**：逐角色测试“可查/不可见/可操作”，校 A 无法查校 B，调度员不能退款或强完结，资金人员也不能越权看完整骑手证件。执行状态区分已登记/处理中/到账/失败。操作后可按原订单和审计号回读。

#### S18 · 学生发布、付款方说明和本人订单体验

- **交付**：发布页按取送地址、时间要求、物品要求、价格/付款人和提交动作分层。选填项折叠。显示服务边界、当前校策略和报价依据。我的跑腿列表按真正的状态筛选，付款与取消态可恢复。错误给出可以执行的下一步。
- **主入口**：`apps/mini-program/src/v2/pages-trade/errand-publish/index.vue`、`errand-order/index.vue`、`FeigeAddressPicker.vue`、`services/api/trade.ts`。
- **测试与退出**：页面测试覆盖正常报价、校级暂停、未发布配置、距离不合规、超时报价、非本人来源单、合票/卖家垫付显示、断网重试及旧客户端历史单。支付恢复覆盖小程序重启后找回同一 paymentId、建单响应丢失、支付查询断网重试，以及渠道回调迟到时显示确认中且不重复拉起支付或收费。状态筛选同时断言 mini 请求参数和后端查询结果。窄屏/大字体下费用与主动作始终可见。

#### S19 · 骑手接单、邀约、在途和失败恢复体验

- **交付**：跑腿订单详情仅按服务端关系开放给发布者、当前骑手和管理员；骑手下线、学校暂停接新单或资格暂时失效，不撤销其本人在途单读取和允许的履约动作。二手交易另一方从其有权读取的二手订单详情查看跑腿单号、状态和发起时间摘要，不获得跑腿详细地址、定位、证据、联系方式或履约动作权限。接单、释放、交接、取货和送达按钮对应清楚的当前状态。
- **主入口**：`errand-order/index.vue`、`rider-invites/index.vue`、`rider-onboarding/index.vue`、`services/api/trade.ts`、通知跳转处理。
- **测试与退出**：邀约未接受者必须先走受授权的 accept 路径，接受成功后才切为骑手履约视角；已接骑手从通知进入须恢复骑手身份视角。通知参数和 `role=RIDER` 本身不能赋权。真实二手买卖双方可从被授权的二手订单详情看到已关联跑腿摘要，但直接读取跑腿详细订单仍被拒绝；摘要不含精确地址、定位、证据、联系方式和履约按钮。骑手下线或资格变化后，自己已承接的在途单仍可查看并执行被允许的履约动作，新接单仍受资格闸门限制。定位和收货码首读失败后可重试同一读取；多图上传部分失败时保留成功媒体 ID，重试不得重复上传或遗留不可见媒体。页面隐藏/后台时停止密集刷新，返回后按服务端状态恢复。媒体验收必须区分“上传未完成”和“上传完成但未挂单”：现有 24 小时孤儿清扫只覆盖仍为 `PENDING_UPLOAD` 的对象；不得将它描述为已回收完成上传但未关联的凭证。后者只有在媒体登记、全站引用写入与持久删除租约具备同一媒体行的事务级互斥/栅栏后，才能启用自动清理；在此之前只保证迟到结果不进入订单提交，不扩大通用媒体清扫谓词。

#### S20 · 通知、催单、评价、争议与帮助闭环

- **交付**：站内通知对邀约、接单、取货、送达、争议和处理结论都可查询且可从订单恢复上下文。催单幂等键由服务端消费并回放成功事实，冷却和次数按校级设置。评价时间按跑腿固定 7 天。用户/骑手遇到问题能进入当前订单对应帮助和工单状态。
- **主入口**：`ErrandUrgeService.java`、`ErrandRatingService.java`、`TradeOrderNotificationHandler.java`、`NotificationsPanel.vue`、`apps/mini-program/src/v2/pages-trade/` 相关页面。
- **测试与退出**：催单丢响应同键重试成功回放，不多扣次数/不多发通知。验证冷却边界、次数达到上限、通知渠道故障后的站内可见、评价截止前后及争议期间的正确操作。新增跑腿通知 target 到原生订单详情的路由断言，并核实服务端关系恢复发布者/当前骑手视角，通知面板分类和身份切换不能授权操作。

#### S21 · 收益、提现和对账视图

- **交付**：骑手收益页与 PC 收益页展示应得、已结、待结、补偿、扣款、冻结、可提现余额和提现回执。完成后争议订单仍保留原收入事实，单据能钻取回跑腿单与资金分录。收益“今日”按学校/平台明确时区计算。
- **主入口**：`apps/admin/src/v2/views/riders/earnings.vue`、`apps/admin/src/v2/views/settings/withdrawals.vue`、`apps/mini-program/src/v2/pages-trade/rider-earnings/index.vue`、`server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqErrandOrderRepository.java`、骑手收益/提现服务和资金台账。
- **测试与退出**：对完成、售后争议、补偿、扣款、最终 `riderId` 单次结算、退款及已有 PC 提现申请记录的查看/审核/渠道回执逐笔对账。当前自助提现关闭，API `POST` 返回 503 且不冻结余额；PC 只处理已有申请，不代骑手新建申请。审核仍依 MFA 和资金权限。未配置出款渠道时不会冻结资金或伪报成功。跨 UTC/学校自然日边界统计一致。

#### S22 · 低代码页面真实接入与安全约束

- **交付**：让原生发单、订单列表/详情、骑手入驻和邀约入口加载后台已发布 schema。保留并验证现有 `errand-order-shell`、`errand-order-lowcode`、`errand-publish-slot`、`rider-onboarding-shell`、`rider-onboarding-lowcode` 与邀约入口 `rider-invites-shell`。邀约稳定 key 已登记于路由注册表并由 `rider-invites/index.vue` 挂载 `LowcodeShell`；仍须以对应契约、壳挂载和真实发布 runtime 回归核实，不能仅凭登记声称端到端接入。原生 `LowcodeShell` 调用 `refresh()` 后才验证 runtime 加载。页面版本沿用 `PagePublisher` 的同步 `PUBLISH`、`OFFLINE`、`ROLLBACK` 操作和 `expectedVersion`，不纳入定时生效或定时撤销。跑腿模板提供只读路线/进度/费用、公告、说明和批准的跳转组件。身份/校区切换使页面、数据和媒体 URL 缓存失效并清除在途请求。
- **主入口**：`apps/mini-program/src/v2/lowcode/render/LowcodeShell.vue`、`apps/mini-program/src/v2/lowcode/render/use-lowcode-page.ts`、`apps/mini-program/src/v2/lowcode/runtime/runtime-page-store.ts`、`apps/mini-program/src/v2/lowcode/data/data-source-fetcher.ts`、`apps/mini-program/src/v2/services/api/lowcode.ts`、`apps/mini-program/src/v2/lowcode/render/components/LowcodeErrandOrder.vue`、`apps/mini-program/src/v2/pages/lowcode/index.vue`、`packages/api-contract/src/lowcode/templates.ts`、`apps/admin/src/v2/views/page-editor-v3/index.vue`、`apps/admin/src/v2/views/page-release/index.vue`。
- **测试与退出**：扩展 `apps/mini-program/src/v2/lowcode/shell-slots.spec.ts`、`apps/mini-program/src/v2/lowcode/render/__tests__/use-lowcode-page.spec.ts` 和低代码媒体 URL API 测试，用真实跑腿原生路由验证 `refresh()` 后的 runtime 发布版加载、编辑器草稿预览、同步停用回退、`PUBLISH`/`OFFLINE`/`ROLLBACK` 与 `expectedVersion`、学校/身份隔离。数据源与 schema 缓存键含账号/身份版本、学校、页面键和请求参数；切换身份时让旧请求在途，清缓存后再完成旧请求，不能回填新身份。runtime 失败不能复用另一校或旧角色的回退 schema。自动化断言 schema 不能触发支付/履约写接口，也不能绕过原生角色授权。静态内置预览不作为线上 runtime 发布验收。

#### S23 · 性能、观测、兼容与最终放行

- **交付**：测广场、本人订单、后台需处理队列、候选搜索、接单/邀约、创建/支付、取送、退款、交接、收益查询的全链路。补齐响应耗时、SLA 积压、回执年龄、支付/退款差异、无人接率和异常处置指标，敏感标签不带单号、用户 ID 或精确定位。
- **主入口**：跑腿服务及 repository、`docs/architecture-v2/OBSERVABILITY.md`、`V2PerformanceBaselineIT.java`、`scripts/v2/` 门禁、staging 部署与恢复手册。
- **测试与退出**：按第六节数据规模、到达率、2 倍/3 倍压力和真机方式出具结果，核对 P95/P99、错误率、积压恢复、慢 SQL 和隔离。运行本节 V2 全部门禁与真 MySQL/RabbitMQ 集成测试，检查执行数和 skipped。完成真实支付/退款回调、通知、对象存储、时钟、告警和恢复演练后登记可验证证据。任何关键路径未测或失败均不得标为完整交付。

**实现入口和交付纪律。** 接口只走 `/api/v2/**`，校身份取服务端可信上下文。接口字段变动先更新 OpenAPI、生成 TypeScript 类型并同步两端、契约测试和四语。新增和修改的客户端业务均在各自 `src/v2/` 内，既有外壳通过现行入口承载。既有全局开关继续使用原注册项；按校设置接入现有校级配置及其生产消费、审计和版本管理。数据库如需增加来源唯一约束、交付或分账事实，先查历史重复与未完成退款，再按只增兼容迁移、可核对回填、约束启用的顺序实施，并附 Flyway V/U。涉及资金用同一事务边界、幂等约束与真库并发回归；不明历史账进入人工核对。

**后续实施验证。** API 变更执行 `pnpm api:generate`、`pnpm type-check`、`pnpm test`、`pnpm build` 和 `node scripts/v2/check-contract-sync.mjs`。后端在 `server-v2` 执行 `mvn -B -ntp clean test` 与有 Docker 的 `mvn -B -ntp -Pintegration test`，核对 Surefire 各关键套件执行数与 skipped。按变更运行 `assert-v2-only.mjs`、`check-setting-consumers.mjs`、`check-deadline-honouring.mjs`、`check-i18n-keys.mjs`、`check-v2-migrations.mjs`、`check-schema-catalog.mjs`、`check-metric-emission.mjs` 等 V2 门禁。关键跨域用例从 HTTP 入口开始，穿过真实 MySQL、RabbitMQ（`EVENTS_TRANSPORT=rabbit`）、后台任务、对账分录直至小程序或后台回读。

**发布与止损。** 试点前验证支付/退款回调、实际订阅授权与通知、对象存储上传和授权回读、时钟、备份恢复及目标环境告警。发现重复在途、资金差额、已取货误退款、跨校读取或取送无法完成，立即暂停相关学校的新流量，保留在途查单、履约、回调与对账能力。记录受影响单、最后成功回执及恢复负责人，通过已有 V2 发布、恢复和补偿机制处理；已有入账用可追踪的补偿分录处理。试点报告登记当轮版本、时间、环境、样本、实际值和未验证项。[V2 发布判据](../../operations/V2-RELEASE-CHECKLIST.md) · [恢复演练](../../operations/V2-RECOVERY-DRILL.md) · [证据时效](../../operations/V2-EVIDENCE-POLICY.md)

## 八、工程师执行手册

这部分与上文 S0–S23 合并为本轮唯一的跑腿实施基线。每个切片按依赖顺序单独实现、评审和验收。上文的源码入口与业务决策是范围依据，本节给出工程师的落地顺序、可复用测试入口和完成判据。

### 开工前检查

1. 阅读仓库根目录 `AGENTS.md`，再阅读本计划、[费用共担定稿](../../operations/ERRAND-V4-FEE-SHARING-DESIGN.md)、[V2 发布清单](../../operations/V2-RELEASE-CHECKLIST.md) 和相关 V2 运维手册。`docs/跑腿工程执行文档-2026-10-13.md` 留作旧轮次背景，不覆盖本计划与已确认的费用规则。
2. 用 `git rev-parse HEAD` 与 `git status --short` 记录代码基线。当前工作树存在大量无关改动，实施须从干净且隔离的工作树或分支开始。只纳入本切片文件，不运行 `git reset --hard`、`git clean -fd`，不覆盖或顺手清理其他人的工作。
3. 先为要修的行为增加失败测试，运行对应切片的定向测试确认复现，再实现。只改 V2 服务、V2 小程序、V2 管理后台与 `/api/v2/**` 契约。任何新客户端业务代码放入各自的 `src/v2/`。
4. 每次 API 字段变动先改 `packages/api-contract/openapi.yaml`，再运行 `pnpm api:generate`，同步服务端 DTO、小程序、管理端、契约测试和四种语言。每次数据库变化先查在途单、重复来源和未完成资金回执，再新增 Flyway V/U 兼容迁移。金额业务使用 `Money` 分和币种，不能用浮点或各自重复退款。
5. 不把本机单测、源码走读或 `BUILD SUCCESS` 记为 staging/生产验证。真实 MySQL、RabbitMQ、支付和退款渠道、微信通知、对象存储、目标环境恢复、告警送达都按本计划的证据要求独立实测。

### 切片执行卡

#### S0 · 冻结决策和验收口径

产品、交易研发、财务、校运营和 QA 对照本计划第三至七节签认状态和资金矩阵。已由 owner 确认的取货分界、`FORCE_REFUND`、`RIDER_COMPENSATION`、不做退货物流和二次叫单、240 小时确认窗口及自助提现关闭沿用现行规则，不在实施中改写。业务待决项写明选择、责任人、生效条件和需要的资金审批。起算点改为 `deliveredAt`、扩充跑腿收货码读者、正常完结收益多人拆分均先取得独立产品与财务决定。

金额评审用以下两个可复算样例。买家合票商品 `10000` 分、跑腿费 `500` 分、商品侧服务费为零，买家实付 `10500` 分。商品佣金只按既有商品快照计算，`500` 分跑腿费不进入商品佣金基数。取货前卖家同意取消，商品款和合票运费按同一原路退款链路退，骑手收益和补偿均为零。取货后普通退款上限排除跑腿费，管理端 `FORCE_REFUND` 是独立且需审批、MFA 和审计回执的人工全额退款例外。合票或垫付跑腿费 `1500` 分、冻结骑手应得 `1455` 分时，取货后合法终止的补偿为 `727` 分，使用既有责任方资金来源；普通自付历史来源不套该公式。

交付物为已签认的状态表、角色和权限表、退款及补偿分录样例、历史账无法分类时的人工核对负责人。相关测试 `CommercePolicyRiderCompensationTest`、`SecondhandFreightPickupLineTest`、`ErrandSourceLinkTest`。

#### S1 · 定义契约与授权基线

以 `packages/api-contract/openapi.yaml` 中现有跑腿和管理端端点为起点，为每个读写动作标记可信学校来源、角色、订单状态、返回错误、幂等键和敏感字段。按 `errand.settings`、`errand.orders`、`errand.riders`、`secondhand.settings`、`trade.orders`、`finance.withdrawals` 拆分授权。把 `PUBLISHER`、当前 `RIDER` 和二手交易参与方分别画进状态图。通知链接与低代码 URL 参数只帮助导航，授权最终由服务端可信身份和订单关系判断。

修改契约时同步 `AdminPermissionCatalog`、`AdminPermissionInterceptor`、`apps/admin/src/v2/shared/permissions.ts`、生成类型和四语言失败提示。补校 A/校 B 同资源测试，校 B 资源对校 A 返回不泄露存在性的响应。验收新增路由没有 V1 别名，没有客户端传入学校 ID 可以扩大权限，敏感联系、收货码、媒体和资金都需要动作级授权。

#### S2 · 来源二手单占用、替换与幂等

1. 在 `ErrandSourceLinkTest` 先补来源状态为 `PAID` 的首次发单、取货前取消后的同项替换、取货后及成功送达后拒绝新单、售后争议和来源退款后的拒绝。补上买家合票替换沿用冻结运费且不创建新支付的断言，以及卖家垫付按当前价重新报价的确认路径。
2. 锁定或以等效并发机制保护二手来源行。在同一个事务内读取来源状态、资金快照、已付款和已退款事实、首趟取货/送达/取消结果、同源有效跑腿单及幂等记录，再写跑腿单和幂等结果。重复 key 校验调用者和请求指纹后回放原单。只有原单在取货前取消、资金处置完成且来源仍 `PAID` 时，才能创建同项未完成配送的替换子单。
3. 查看 V154 来源索引及历史数据后再判断是否增加唯一约束。新增迁移使用只增兼容方式和匹配的 U 文件。两条真实 MySQL 连接同时发单、退款和创建同时发生、响应丢失后同 key 重试都只能得到一个有效配送占用和一份原结果。

#### S3 · 资金快照和逐分对账

从 `SecondhandFeeSnapshot` 和已存在资金命令逐项画出买家实付、卖家净额、商品佣金、跑腿费、骑手应得、平台垫付、退款和补偿。保留既定退款顺序。商品佣金不含跑腿费。取货前退款按原交易规则包含合票运费，取货后跑腿费排在普通可退款金额最后且不退。部分退款不按原比例重算跑腿费分摊，也不新增第二套账本。来源失效时，合票/卖家垫付按既定终止补偿，自付旧来源无法分类时转人工核账。交接完成后按最终 `riderId` 结算一次。

以 `Money` 贯通应用命令、账本幂等键、渠道回执和读模型。每个终止分支演练同一 webhook 重复、退款已提交但回执未知、提交后服务重启及资金命令重投。验证 1500/1455/727 分样例和商品 100 元、跑腿费 5 元样例。账本逐分对平后再合入。定向使用 `SecondhandFreightPickupLineTest`、`ErrandSettlementIdempotencyTest`、`CommercePolicyRiderCompensationTest` 和真库 `ErrandLifecycleChainIT`、`ErrandRefundTicketIT`。

#### S4 · 二手发货、跑腿送达和自动确认

保留 `shippedAt + 已配置买家确认窗口` 作为二手确认截止的唯一计算口径，默认 240 小时、范围 0–8760 小时。查询投影、到期扫描和执行时复查都读取同一政策。跑腿真实送达、订单未关闭、无未决争议及其他既有自动完结资格，是自动确认与放款的必要事实闸门。截止时间到了但配送未送达时，暂停自动确认并进人工队列。不能把送达时间偷换成确认时钟起点。

使用 12:00 发货、20:00 跑腿送达、24 小时测试窗口，预期截止是次日 12:00。次日 12:00 只有送达事实和所有安全条件都成立时可自动确认一次。旧扫描任务在此期间遇到关闭、退款、争议或状态版本变化时需重新读取并跳过。测试采用短窗口只为加快边界用例，线上默认仍为 240 小时。

扩展 `SecondhandFreightPickupLineTest` 及 `SecondhandOrderService` 到期扫描用例，覆盖晚送达、无送达、重复/迟到送达、先争议后旧任务、零窗口和 `shippedAt` 到期竞态。自取、当面、快递和旧订单保持原起算与状态行为。未来任何 `deliveredAt` 起算提案单独走产品、财务与客户端提示评审。

#### S5 · 取消矩阵和人工资金动作

逐状态按独立订单 `UNPAID`、`PAID`、`ACCEPTED`、`PICKED_UP`、待收货确认、完成后争议做角色与资金表。`ACCEPTED` 且未取货取消不结算、不补偿。二手买家申请取货前取消沿既有整笔退款协商，卖家同意即关闭并退款，卖家拒绝继续原配送。取货后普通退款排除已履约跑腿费，合票/垫付终止补偿按定稿规则执行，普通自付来源异常进入人工处理。PC 每个动钱动作先显示金额影响，重用原交易命令、审批、MFA、幂等键和结果查询。`FORCE_REFUND` 必须作为人工全额退款单独留痕，不能并入普通退款上限测试。

扩展 `ErrandRefundTicketIT` 与 `SecondhandArbitrationSettlementIT` 覆盖回执成功、失败、未知、迟到、乱序、重复和响应超时后重放；二手退款再由 `SecondhandArbitrationChainIT` 核验真实资金出账和旧订单不得复活。任何 UI 的“已取消”不得代表“退款已到账”。确认不存在仅退运费后继续同笔二手交易的隐藏按钮或服务端分支。用 `ErrandOrderStateMachineTest`、`SecondhandFreightPickupLineTest`、`SecondhandRefundNegotiationTest`、`V2AdminOrderControllerTest` 和上述真库 IT 验证。

#### S6 · 支付恢复

沿用 `payment_order` 的 `bizType=ERRAND`、`bizId=errandOrderId` 和现有 `paymentId`。补按学校、本人和跑腿单恢复支付状态的读路径。退出收银台、杀进程、登录后重开、查询超时、渠道已成功但回调迟到，都回到原支付意图。只有旧支付明确失败或关闭且订单仍允许付款时才发起新支付。若订单已关而渠道后来报告实收，进入已有退款核对任务。

定向测试 `PaymentCallbackWiringTest`、`CallbackReplayTest`、`PaymentDuplicateCaptureCompensationTest`、`SameKeyCreatePaymentConcurrencyTest`、`PaymentCallbackControllerTest`、`ErrandV4FulfillmentFlowTest` 和 mini `payment-flow.spec.ts`。真 MySQL 测试覆盖同业务在途支付唯一约束，`PaymentBizRefIT` 与 `ErrandLifecycleChainIT` 检查重复回调只收一次、不重复入广场，并与二手共享支付入口回归。

#### S7 · 骑手资格与服务准入

把现在客户端提交分数的入驻考试改为服务端核验题目版本和答案，记录题版、提交事实和核分结果。保留既有 `80/100` 首版门槛、材料审核、条款确认和本校服务时段。PC 可查看材料、审核依据、通过/拒绝/停用/恢复操作者。停用阻止新接单，在途履约继续按订单状态判权。考试 ID 或答案不可跨学校复用，无法核实的旧通过记录保留来源并进入兼容策略评审。

执行 `RiderApprovalGuardTest`、`RiderDenialGuardTest`、`ErrandRiderQuotaServerSideTest`、Admin `riders/index.spec.ts` 和 mini `rider-onboarding/index.spec.ts`。验证伪造 score、重放旧答案、低分、跨校候选、并发接单超过日配额都失败。

#### S8 · 邀约接受、通知和操作历史

PC 定向邀约仅对 `PAID` 且没有 `riderId` 的订单生效。骑手接受仍调用原子接单并复核资格、学校、区域、配额和定位同意，随后按真实参与方关系打开详情。PC 的“指派”语义是邀请骑手确认，不可直接写入 `riderId`。当前重复邀约更新同一行并刷新期限。若产品要在订单抽屉看到逐轮记录，先加 append-only 邀约事件记录，写清创建、重邀、接受、拒绝、过期、他人抢单、订单关闭与通知结果。站内待办作为核心可用性来源，外部通知失败不可回滚邀约。

覆盖两骑手并发抢单、邀约与广场接单并发、拒绝、超时、同骑手重邀、失败通知后收件箱读取。验证有效期默认 120 分钟、允许范围 5–1440 分钟。运行 `ErrandRiderInviteServiceTest`、`TradeOrderNotificationHandlerKeysTest` 和 mini `rider-invites/index.spec.ts`。

#### S9 · 交接、物品保管和轨迹边界

沿用现有 `/handoff`、`/handoff/confirm`、`/handoff/cancel` 与 incoming 接口。补同一统一时钟下的资格复验，并在事务内完成交接确认和定位轨迹切段。撤回、取货和确认同时发生时只允许一个有效胜者。新骑手需独立同意定位并产生首个合法位置点，原骑手交接后失去在途操作权。PC 可发邀约、查看确认状态、联系当事人并建救援任务，不能代骑手确认实物已交接。

单据正常完结按最终 `riderId` 结算一次冻结的骑手收益。取货前交接释放不结算。取货后合法终止时按 S0 资金规则区分合票/垫付与普通自付来源。新增正常收益拆分需要另行产品和财务决策，不能在本轮引入手工拆账。运行 `ErrandHandoffServiceTest`、`V2ErrandHandoffEndpointTest`、`V2ErrandHandoffInboxEndpointTest` 和 `JooqErrandHandoffRepositoryTest`。

#### S10 · 证据、收货码、联系人和位置

订单创建时冻结取货及送达证据策略。前端按钮、API 校验、历史订单读取统一使用该快照。`DISABLED` 允许零图且拒绝上传，`OPTIONAL` 不阻止送达，`REQUIRED` 依最少张数和上传完成状态判定。照片上传失败只重试该证据，不复用旧签名 URL。

跑腿收货码仅按既有发布者/被授权角色读取与重生成，当前骑手验证。后台只看次数、锁定等状态，并使用已有审计重置能力。二手买家确认二手商品收货仍走二手交易入口，不扩大为跑腿明码读取者。联系人、坐标、轨迹、证据和证件分别按最小权限以及订单有效期加载，日志不落明码、精确坐标或签名 URL。

运行 `ErrandEvidenceReconciliationTest`、`ErrandEvidenceRetentionTest`、`ErrandContactServiceTest`、`V2ErrandOrderControllerTest` 和 mini `errand-order/index.deep.spec.ts`。覆盖跨校、非参与人、链接过期、删除媒体、禁拍、照片缺失、收货码达到次数上限、重签冷却及定位过期。

#### S11 · PC 校级配置

逐一将第三节列出的 32 项映射到 DTO、校级发布配置、管理端表单、服务端生产消费与自动测试。新增校级配置覆盖门禁，不能用 `check-setting-consumers.mjs` 全局设置门禁代替。每项记录单位、范围、默认值、消费方、`快照` 或 `动作时读取` 和旧订单效力。

特别验证 `itemValueCeilingMinor=0` 的真实语义为本校不接受正数申报。PC 保存 0 后，下单页允许省略申报，拦截正数，服务端直发 POST 仍返回校验错误。`0→500000` 发布后新订单按新上限，旧订单不回算。`riskExempt` 默认 false，CRITICAL 永久阻断，`approvalId` 文本不当作审批完成凭证。运行 `ErrandFulfillmentConfigServiceTest`、`ErrandOperationSettingsTest`、`ErrandV4FulfillmentFlowTest#itemValueCeilingFromCampusConfig` 和 Admin `errand/settings.spec.ts`。

先建两校、旧单与新单，再逐格验证立即发布、未来生效、取消定时和回滚。回滚生成新配置版本，保留旧单快照。并发修改按 revision 拒绝旧写并让页面重载。完整地测试 32 个键、跨字段校验、审计人、原因和生效范围。

#### S12 · 平台开关、本校营业和时区

在全局 `errand.publishEnabled`、`errand.acceptEnabled` 之外新增明确的校级新发单/新接单控制。测试按平台开关、本校策略、营业时段、区域和骑手资格交集裁定。暂停本校不影响另一校。已接骑手可继续允许的履约，支付、退款、回执和存量订单查询继续可用。PC 显示暂停影响量和恢复条件。新时区数据先预览历史 UTC 时段转换，再按只增迁移上线，提供转换前后差异及回滚依据。

测试 Asia/Shanghai 跨午夜、区域跨日和边界相等场景。已付款未接、支付意图在途、暂停后迟到回调、学校恢复、重复切换均使用真实数据库核验。旧 UTC 配额日界不因收益报表时区调整而改变。运行 `ErrandCampusZoneServiceTest`、`V2AdminErrandZoneControllerTest`、`ErrandHandoffServiceTest`、Admin `settings/switches.spec.ts` 与 `errand/zones.spec.ts`，并运行 `check-setting-consumers.mjs`。

#### S13 · 报价和二手价目权限

保留普通单由发布者确定悬赏、服务端 quote 提供建议价与上下界的当前语义。页面以最新报价校验范围、币种和距离，过期重取。二手重量价目继续由 `secondhand.settings` 控制，从混合跑腿配置页按权限拆开或独立懒加载到现有二手设置入口。修改价目采用 expected revision，旧交易按冻结快照显示。买家合票不再扣款，卖家包邮替换前展示新价格并再次确认。

测零距离、距离上限、超限、边界金额、报价失效、负值、价目版本冲突和权限只带 `errand.settings` 或 `secondhand.settings` 的情况。运行 `V2ErrandQuoteControllerTest`、`SecondhandErrandPricingServiceTest`、Admin `errand/settings.spec.ts` 与 `layout/menu.spec.ts`、mini `errand-publish/index.spec.ts`。

#### S14 · PC 查单、过滤、翻页和查询量

扩展 `/v2/errand` 工作台使用现有服务端订单查询。列表支持跑腿单号、二手来源号、状态、骑手和日期条件。服务端只对当前可信学校查询。救援任务需说明“为什么入队、最晚处理时间、当前负责人和下一动作”。游标 SQL 与 `ORDER BY` 使用相同的截止时间、NULL 排序及稳定 ID 规则。普通我的订单将 API 中 state 条件传入 repository。

准备校 A 60 条以上同截止和 NULL 分布订单，校 B 放相同过滤值，翻完所有页无重项漏项，状态组合筛选与详情一致。新增真实库用例 `V2AdminErrandOrderPagingIT`，验证第 51 条之后、NULL 截止同序和跨校组合筛选。验证 EXPLAIN、查询往返数量和 20 对 100 行时是否退化为逐行查询。运行 `JooqErrandOrderRepositoryTest`、Admin `errand/index.spec.ts`、mini `errand-order/index.spec.ts` 及该 IT。

#### S15 · 候选骑手、定向邀约和真实交接

现有候选只读 ACTIVE 前 50 人且读权耦合骑手管理。增加最小字段、游标搜索的候选 API，授权到 `errand.orders`，仅返回本校昵称、资格、可否邀约和不可用原因。不能返回证件、账户、私密定位或资金。邀约操作 re-read 订单与候选，接单成功由骑手确认。重邀事件按每次追加保存，邀请表仍保留当前有效投影。取前换人重走邀约，取后换人必须走双方真实交接。

用第 51 位骑手验证搜索，不赋予完整 `errand.riders` 也能邀约。跨校、停用、满配额、不在时段和二手交易参与方自接等要被拒。新增或扩展 `V2AdminErrandInviteControllerTest` 覆盖只持 `errand.orders` 的候选/邀约权限矩阵，拒绝证件、账户、私密定位和资金字段读取。邀约与公开接单和过期重邀并发时只有一个承接人。运行 `V2AdminErrandControllerTest`、`ErrandRiderInviteServiceTest`、`ErrandHandoffServiceTest`、Admin `errand/index.spec.ts` 和 mini `rider-invites/index.spec.ts`。

#### S16 · 救援任务认领、转交和持续风险

现有救援单具有 owner、截止和版本及去重逻辑。新增认领、转交、首次响应和跟进时刻时使用 expectedVersion 与当前可信操作人。人工关掉跟进任务只结束该任务，机器风险未消失时主订单继续留在需处理列表。认领不延长订单原 SLA。并发认领最多一人成功。关闭后恢复从旧记录创建后续跟进，保留先前承办人和结果。

真实 MySQL 测重复建单、双人认领、旧版本转交、消费者重启和资金回执延迟。核对无人接超时只退一次、取货超时沿用既有违约、送达超时只建立一条救援任务。运行 `ErrandSlaTaskServiceTest`、Admin `errand/sla-tasks.spec.ts` 与 `errand/index.spec.ts`。

#### S17 · PC 人工处置和资金权限

为跑腿资金岗提供受限财务事实投影，补齐当前 `/v2/orders` 只展示二手详情的空白。工作台按 capability 分区显示订单关系、支付/退款/补偿/结算回执、当前骑手和来源订单。联系、证件、照片、收货码、轨迹用不同权限和审计。退款、取消、强制完结、收益重投和争议仍调用既有命令，动作前显示金额影响，动作后按 auditLogId 和渠道回执重新查询。

权限交叉验收让调度员能查来源和邀约但不能动钱，资金人员能看金额和回执但无骑手证件权限。动钱操作验证审批、MFA、失败重试和调用重放只产生一份资金事实。PC 执行状态明确显示登记、处理中、渠道受理、到账、失败或待核。运行 `V2AdminOrderControllerTest`、`V2AdminErrandControllerTest`、`V2AdminWithdrawalControllerMfaTest`、Admin `orders/index.spec.ts` 与 `errand/index.spec.ts`。

#### S18 · 学生发布和我的订单

按取件地址、送达地址、时限、物品要求、支付方/悬赏和提交动作排列页面。报价由服务端返回。二手商品款与跑腿费展示已付、卖家承担或仍需付，不能混为第二次收费。草稿键包含账号、学校、来源二手订单和新建请求幂等键。超时、断网和重复点击可查询原结果。状态筛选下推到服务端查询。

断网重试同键、报价过期刷新、学校暂停、价目未发布、距离超界、合票 5 元、卖家包邮重报价和旧版本订单各跑一遍。覆盖小程序重启后找回同一 paymentId、建单响应丢失、支付查询断网重试和迟到支付回调的确认中状态，确保不重复拉起支付或收费。状态筛选同时断言 mini 请求参数及后端筛选结果。用窄屏和放大字体检查主动作及费用行始终可见。运行 mini `errand-publish/index.spec.ts`、`errand-order/index.spec.ts` 和 `payment-flow.spec.ts`。

#### S19 · 骑手任务、订单详情和恢复体验

分别从接单广场、邀约箱、站内通知和分享回到任务详情，覆盖未入驻、已邀约未接受、已接、已取、已送达和交接后当前骑手。邀约未接受者先走授权的 accept 路径，接受成功后进入骑手履约态；通知参数或 `role=RIDER` 不得赋权。已关联二手交易的买卖双方在各自有权读取的二手订单页查看跑腿单号、状态和发起时间；不得因此读取跑腿详细地址、定位、证据、联系方式或获得履约动作。骑手下线或资格变化后，已承接订单仍可查看和完成允许的履约动作，新接单继续受资格闸门控制。定位和收货码首读失败后能重试同一读取；多图上传中途失败保留成功媒体 ID，重试不重复上传且无孤儿媒体。页面隐藏、锁屏或后台停止高频轮询，恢复时读服务端当前订单版本。

运行 mini `errand-order/index.spec.ts`、`errand-order/index.deep.spec.ts`、`rider-invites/index.spec.ts`，加 Android/iOS 真机、慢网、拒绝定位和通知返回场景。收货码权限只按 S10 既有范围。

#### S20 · 站内通知、催单、评价和求助

由服务端消费催单幂等键。同键重试回放之前结果，不重复扣次数、不再投通知。冷却为 0 表示禁用，每单上限 0 表示不限制。只在现有 `ACCEPTED`、`PICKED_UP` 等业务允许状态催单。跑腿评价窗口固定完结后 7 天，与二手评价窗口和售后时限分开。站内通知保留业务事实，渠道未配置、用户拒绝订阅或消费者重启时仍能回到订单。

测同键重复、并发催单、冷却临界、上限临界、禁用、超时提交及异步通知故障。补 mini `NotificationsPanel.spec.ts` 的 `ERRAND_ORDER` 通知详情跳转和参与方身份断言，通知参数不能授权订单操作。运行 `ErrandRatingServiceTest`、`TradeOrderNotificationHandlerKeysTest`、mini `NotificationsPanel.spec.ts`、`rider-invites/index.spec.ts` 和 `errand-order/index.spec.ts`。

#### S21 · 收益读数、账本和提现状态

收益按事实分层展示应得、已结、待结、补偿、扣款、冻结及钱包可用余额。售后争议不能抹掉已经结算的历史。订单事实可钻到 settlement record 和 ledger。收益统计可按校区日历展示，但现有 `RiderServiceDay` 的 UTC 接单/交接配额日界不在本切片中改动。

PC 只管理已有提现申请记录的查看、审核和渠道成功/失败回执。当前小程序自助提现 capability 固定 disabled，申请 API 返回 503 且余额不冻结。系统不得伪造提现单或用财务页面代学生创建提现。测试已有状态 PENDING、渠道受理、到账、失败及待核。运行 `ErrandRiderIncomeNullContractIT`、`ConcurrentSettlementIT`、`V2AdminWithdrawalControllerMfaTest`、`V2WithdrawalControllerTest`、Admin `riders/earnings.spec.ts`、`settings/withdrawals.spec.ts` 和 mini `rider-earnings/index.spec.ts`。

#### S22 · 跑腿原生页面与低代码

PC 原生配置和跑腿工作台负责真正改变业务行为。低代码编辑器仅编排经白名单批准的只读内容、区块顺序、显隐、文案、公告、样式和类型化导航。订单创建、接单、转交、收货码、定位、照片、支付、退款、审核、金额、来源关系始终回到受权限保护的原生界面和 API。

从真实 `errand-publish`、订单列表/详情、骑手入驻和邀约路由开始。调用 `LowcodeShell` 的 `refresh()`，通过 `/api/v2/lowcode/pages/{pageKey}/runtime` 读取当前校级发布版。编辑器草稿预览是草稿视图，随包静态模板不作为 runtime 发布验收。已有 `errand-order-shell`、`errand-order-lowcode`、`errand-publish-slot`、`rider-onboarding-shell`、`rider-onboarding-lowcode` 按学校验证，邀约 page key 需登记。发布、停用和回滚沿 PagePublisher 的同步操作及 `expectedVersion`，不假设有定时生效。

缓存验收覆盖页面 schema、数据源、已验证回退和签名媒体 URL。缓存键包含身份版本、学校、页面键与数据源参数；切账号、切校、退出登录或角色变更时清缓存并取消在途请求，旧 Promise 完成不能回填另一身份缓存，runtime 失败也不能回退到另一校或旧角色 schema。草稿预览使用脱敏数据，自动化证明 schema 不能写业务 API。运行 mini `shell-slots.spec.ts`、`use-lowcode-page.spec.ts`、`services/api/lowcode.spec.ts`、`services/api/lowcode-api-contract.spec.ts`、`runtime-page-store.spec.ts`、`data-source-fetcher.spec.ts` 和 `LowcodeErrandOrder.spec.ts`；Admin 页面编辑器及发布测试、契约模板测试。Admin build 后运行 `check-editor-budget.mjs`、`audit-lowcode-style-consumption.mjs --check`、`check-schema-catalog.mjs` 与 `check-contract-sync.mjs`。运行 `PagePublisherTest`、`LowcodeSchemaPrecheckTest` 和 Docker IT `PageLowcodeAdaptersIT`。

#### S23 · 端到端性能和放行

以单校真实峰值及匿名聚合的多校样本建立性能基线。没有流量数据时使用第六节规定的合成数据和起始到达率，先测后调。真实接口请求经网关、权限、MySQL 和序列化。输出各场景 P95/P99、有效请求错误率、慢查询、连接池、数据库锁等待、队列积压及故障后清空时长。Android/iOS 各执行冷/热启动、弱网、后台恢复和首屏基线。跑腿业务指标单列首接等待、无人接率、准时送达、邀约接受、救援响应和资金差异。

压测或真实单据不能带单号、用户 ID、联系方式和精确坐标作为指标标签。指标需要在 Prometheus/Grafana 中通过固定校验确认存在且无高基数。RabbitMQ 消费者重启、通知故障、支付回调迟到、对象存储上传失败和恢复演练各留时间戳证据。所有失败或没测到的外部项明确标未验证，不用单元测试替代。

### 定向测试命令

以下命令均从仓库根目录使用 PowerShell 运行。切片变更期间先跑相应定向命令，批次合入前再跑该批门禁。

管理后台跑腿、人员、收益和低代码相关测试。

```powershell
pnpm --filter @feige/admin exec vitest run src/v2/views/errand/settings.spec.ts src/v2/views/settings/switches.spec.ts src/v2/views/errand/zones.spec.ts src/v2/views/errand/index.spec.ts src/v2/views/errand/sla-tasks.spec.ts src/v2/views/errand/risk-appeals.spec.ts src/v2/views/orders/index.spec.ts src/v2/views/riders/index.spec.ts src/v2/views/riders/earnings.spec.ts src/v2/views/settings/withdrawals.spec.ts src/layout/menu.spec.ts src/v2/views/page-editor-v3/index.spec.ts src/v2/views/page-editor-v3/index.deep.spec.ts src/v2/views/page-editor-v3/preview-sync.spec.ts src/v2/views/page-editor-v3/fallback-canvas.spec.ts src/v2/views/page-release/index.spec.ts
```

小程序付款、发布、订单、入驻、邀约、收益与通知相关测试。

```powershell
pnpm --filter @feige/mini-program exec vitest run src/v2/payments/payment-flow.spec.ts src/v2/pages-trade/errand-publish/index.spec.ts src/v2/pages-trade/errand-order/index.spec.ts src/v2/pages-trade/errand-order/index.deep.spec.ts src/v2/pages-trade/rider-onboarding/index.spec.ts src/v2/pages-trade/rider-invites/index.spec.ts src/v2/pages-trade/rider-earnings/index.spec.ts src/v2/pages/shared/NotificationsPanel.spec.ts
```

低代码 runtime、缓存和模板契约测试。

```powershell
pnpm --filter @feige/mini-program exec vitest run src/v2/lowcode/shell-slots.spec.ts src/v2/lowcode/render/__tests__/use-lowcode-page.spec.ts src/v2/services/api/lowcode.spec.ts src/v2/services/api/lowcode-api-contract.spec.ts src/v2/lowcode/runtime/runtime-page-store.spec.ts src/v2/lowcode/data/data-source-fetcher.spec.ts src/v2/lowcode/render/components/LowcodeErrandOrder.spec.ts
pnpm --filter @feige/admin exec vitest run src/v2/views/page-editor-v3/index.spec.ts src/v2/views/page-editor-v3/index.deep.spec.ts src/v2/views/page-editor-v3/preview-sync.spec.ts src/v2/views/page-editor-v3/fallback-canvas.spec.ts src/v2/views/page-release/index.spec.ts
pnpm --filter @feige/api-contract exec vitest run tests/templates.spec.ts tests/templates-valid.spec.ts tests/data-source-registry.spec.ts tests/preview-channel-v3.spec.ts tests/contract.spec.ts tests/contract-consistency.spec.ts
```

后端普通单测从仓库根目录运行。指定 suite 不存在时 Maven 可能因模块跳过，本命令将 `surefire.failIfNoSpecifiedTests` 设为 false，但仍需检查命令输出中目标模块有目标测试执行。计划起草时标注的测试类缺失状态现已过期：`V2AdminErrandInviteControllerTest`、`ErrandHandoffAtomicityIT`、`ErrandSlaTaskClaimIT` 与 `V2AdminErrandOrderPagingIT` 当前均有源码；来源订单并发验收现名为 `ErrandSourceLinkConcurrencyIT`（而非旧名 `ErrandSourceLinkAtomicityIT`）。后续证据必须按当前类名检查 Surefire 实际执行数，不能把“类不存在时未报错”记为通过。

```powershell
mvn -f server-v2/pom.xml -B -ntp -pl feige-commerce -am "-Dtest=ErrandSourceLinkTest,ErrandOrderStateMachineTest,ErrandSettlementIdempotencyTest,ErrandV4FulfillmentFlowTest,ErrandFulfillmentConfigServiceTest,ErrandOperationSettingsTest,ErrandCampusZoneServiceTest,ErrandRiderQuotaServerSideTest,ErrandRiderInviteServiceTest,ErrandHandoffServiceTest,ErrandSlaTaskServiceTest,ErrandEvidenceReconciliationTest,ErrandEvidenceRetentionTest,ErrandContactServiceTest,ErrandRatingServiceTest,SecondhandFreightPickupLineTest,SecondhandFeeSnapshotPayoutTest,SecondhandFeeSnapshotApplicationTest,SecondhandRefundNegotiationTest,SecondhandStateMachineTest,SecondhandListingReadServiceTest,CommercePolicyRiderCompensationTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -f server-v2/pom.xml -B -ntp -pl feige-web -am "-Dtest=V2ErrandOrderControllerTest,V2ErrandQuoteControllerTest,V2SecondhandOrderControllerTest,V2AdminErrandControllerTest,V2AdminErrandZoneControllerTest,V2AdminOrderControllerTest,V2AdminOperationControllerTest,V2AdminWithdrawalControllerMfaTest,V2WithdrawalControllerTest,V2ErrandHandoffEndpointTest,V2ErrandHandoffInboxEndpointTest,PaymentCallbackControllerTest,V2AdminErrandInviteControllerTest,AdminPermissionRegistryTest,AdminPermissionCoverageTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -f server-v2/pom.xml -B -ntp -pl feige-money -am "-Dtest=PaymentCallbackWiringTest,CallbackReplayTest,PaymentDuplicateCaptureCompensationTest,SameKeyCreatePaymentConcurrencyTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -f server-v2/pom.xml -B -ntp -pl feige-infrastructure -am "-Dtest=JooqErrandOrderRepositoryTest,JooqErrandHandoffRepositoryTest,JooqSecondhandOrderRepositoryTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -f server-v2/pom.xml -B -ntp -pl feige-platform -am "-Dtest=PagePublisherTest,LowcodeSchemaPrecheckTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

Docker-backed 跑腿并发、二手退款、支付和资金集成测试及完整集成泳道。`ErrandSourceLinkAtomicityIT`、`ErrandHandoffAtomicityIT`、`ErrandSlaTaskClaimIT`、`V2AdminErrandOrderPagingIT` 均为本计划要求新增的真实库测试类。

```powershell
mvn -f server-v2/pom.xml -B -ntp -Pintegration -pl feige-bootstrap -am "-Dtest=ErrandLifecycleChainIT,ErrandSourceLinkAtomicityIT,ErrandHandoffAtomicityIT,ErrandSlaTaskClaimIT,ErrandRefundTicketIT,PaymentBizRefIT,ErrandRiderIncomeNullContractIT,ConcurrentSettlementIT,CommercePartyPagingCursorIT,SecondhandArbitrationSettlementIT,SecondhandArbitrationChainIT,PageLowcodeAdaptersIT,V2AdminErrandOrderPagingIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -f server-v2/pom.xml -B -ntp -Pintegration test
```

指定类命令只用于定位。Docker 集成泳道完成后，用完整报告门禁证明实际执行数、IT 类数和跳过数。以下 PowerShell 片段在 Maven 命令前记录 UTC 开始时间，门禁以此过滤本轮新报告。

```powershell
$integrationStartedAt = (Get-Date).ToUniversalTime().ToString('o')
mvn -f server-v2/pom.xml -B -ntp -Pintegration test
node scripts/v2/assert-surefire-ran.mjs --only=feige-bootstrap --require-suffix=IT --min-suffix=30 --require-each=IT --min-tests=150 --max-skipped=0 "--since=$integrationStartedAt"
```

前端完整验证、低代码编辑器预算和契约生成。

```powershell
pnpm api:generate
pnpm type-check
pnpm test
pnpm build
node scripts/v2/check-contract-sync.mjs
pnpm --filter @feige/admin build
node scripts/v2/check-editor-budget.mjs
```

后端全量单测和 V2 共享门禁。

```powershell
$unitStartedAt = (Get-Date).ToUniversalTime().ToString('o')
mvn -f server-v2/pom.xml -B -ntp clean test
node scripts/v2/assert-surefire-ran.mjs --min-tests=1500 --max-skipped=0 "--since=$unitStartedAt"
node scripts/v2/assert-v2-only.mjs
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-contract-sync.mjs
node scripts/v2/audit-lowcode-style-consumption.mjs --check
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-baseline-table.mjs
node scripts/v2/check-ledger-intact.mjs
node scripts/v2/check-metric-emission.mjs
node scripts/v2/check-metrics-contract.mjs
node scripts/v2/check-gate-runtime.mjs --json
node scripts/v2/check-setting-consumers.mjs
node scripts/v2/check-setting-consumers.mjs --selftest
node scripts/v2/check-deadline-honouring.mjs
node scripts/v2/check-deadline-honouring.mjs --selftest
node scripts/v2/check-i18n-keys.mjs
node scripts/v2/check-i18n-keys.mjs --selftest
node scripts/v2/check-docs-index.mjs
```

全量 `pnpm test`、`mvn clean test`、`mvn -Pintegration test` 和门禁通过后，仍需由 QA、运营、财务、安全/隐私和运维完成浏览器、真机及 staging 验收。定向测试和完整集成测试不可相互替代。`check-setting-consumers.mjs` 目前检查全局 `ForumSettingRegistry`，32 项校级跑腿配置还需运行本计划 S11 新增的字段消费一致性门禁。

### 每切片完成记录与发布前签核

每个切片合入时在 PR 描述或工程变更记录中逐项填入日期与时区、分支和 HEAD、修改的契约/迁移/页面、运行的完整命令、目标套件的 tests/failures/errors/skipped、真实 MySQL 和外部依赖情况、视觉/权限结果、未验证项目、回滚触发条件及负责人。项目证据依 [V2 证据规范](../../operations/V2-EVIDENCE-POLICY.md) 保存到带时间戳的 `audit-evidence/` 路径，并保留完整命令和输出。

每批代码合入前至少由另一名工程师审阅 API 契约、租户隔离、金额守恒、并发/幂等、失败恢复和低代码边界。迁移评审需同时检查 V/U、旧数据盘点、回填可重跑和老版本兼容。高风险资金变更再由财务核验逐分样例。遇到不明来源账务、重复支付或回执状态未知，停止该批次和新流量扩展，保留查单、履约、回调消费与对账能力，按既有 V2 运维手册恢复。

只有 S0–S23 全部具有验收记录，全部适用静态门禁和测试通过，并且实际支付/退款、RabbitMQ、通知、对象存储、监控告警及恢复演练按 [V2 发布清单](../../operations/V2-RELEASE-CHECKLIST.md) 留有有效证据，才能将跑腿标为完整交付。未接入的真实渠道和没有发生过的目标环境演练保持“未验证”，不以计划、假数据或旧报告替代。


### 2026-11-30 执行记录（S17b、S18 补强）

本轮已把执行计划从审查推进到可回放的工程交付。S17b2a 敏感分区的 25 文件增量已按三方内容合入主工作区，保留 S18 支付回放及现有导航/制裁并行改动；S17b2b1 资金影响预览的 22 文件修复已合入，`AdminStateVocabulary` 仅按 hunk 手动补登记，避免覆盖并行值域。两批的隔离 SHA、原始 before、回放和复审报告位于 `audit-evidence/20261129T2040Z-campus-errand-s17/`。

敏感读取已验证收货码原键恢复、联系人迟到响应、切单隔离、证件和位置分区、位置保留截止的 UTC `DATETIME(6)` 读写、审计正文与权限边界。资金预览现区分原命令 `REJECTED` 与本次 `RETRY_ORIGINAL_KEY`，预览读取使用共用 `UnitOfWork`，实际同键重投保持一条命令。

S18a 支付恢复已通过独立复审并合入：活动报名在取消后重报复用同一报名 ID 时，旧支付引用不会覆盖新支付；原 POST 回执由捕获的报名尝试 key 写回。列表迟包、第二页面旧报名、应用重启、报名查询 404/503、支付查询失败均保持同一原 paymentId，报名 POST 次数不重复。

本轮又补齐 S18 学生跑腿发布页的账号/学校/二手来源分区草稿、未知 POST 结果持久化、原请求键恢复、身份切换取消在途回调、导航失败回到已建订单，以及损坏存储 fail-closed。新增 `draft.ts` 与回归测试；小程序全量 221 文件、2946 测试通过，Statements 84.54%、Branches 78.06%、Functions 78.48%、Lines 87.98%，覆盖率门槛通过；发布页/支付恢复聚焦 130 项通过；小程序 type-check 通过，H5 构建通过；Admin 89 项敏感区测试、Admin type-check 和 build 通过。

主树后端复验：支付回放与资金预览 5 项真实 HTTP/MySQL 为 5/5；敏感读取重试 8 项真实 HTTP/MySQL 为 8/8；Web 定向测试因与另一 Maven clean 并发造成一次文件锁失败，随后顺序重跑 BUILD SUCCESS，结果以顺序重跑为准。首轮合并敏感 HTTP 在 `Mockito` 对 final audit gateway 的重定义上失败，非业务断言失败；未修改生产逻辑，单独重跑同一类 8/8 通过。

当前仍未完成：S17b2b2 审批绑定后的持锁执行复核、原回执重放和双连接并发尚在隔离实现；S22/S23 真实 staging、外部支付/通知/RabbitMQ、对象存储、真机、目标集群和压测/恢复仍未验证。全仓 `check-contract-sync` 仍有并行 `sanction-appeals` 值域差异，不能描述为全仓门禁通过。


### 2026-11-30 S17b2b2 执行复核增量（仍未放行）

审批执行隔离实现已增加执行前承诺校验：订单行锁内读取审批 commitment，校验 `orderVersion`，并尝试按冻结 action/amount 重读当前预览的 `impactRevision`；检查在资金 action 之前执行。`feige-web` compile BUILD SUCCESS，平台审批测试 9/9 通过。11 文件隔离补丁及逐字节回放见 `C:/Users/Admin/AppData/Local/Temp/feige-s17b2b2-approval/b2-execution-report.md`。

S17b2b2 仍未放行：完整双连接并发、原资金回执同键重放、全部资金腿/方向/事件键回归尚无零失败证据；审批 HTTP 基线存在审批创建冲突，未将其误报为执行绿证据。

### 2026-11-30 S17b2b2 通过与 S17c 分片交付

本条为上述 S17b2b2 历史状态的后续更新。资金执行已完成独立复审并合入：冻结精确决定与影响，当前持锁事实重算，原请求完整回执恢复，跨审批同 key 的数据库唯一约束，以及业务、资金命令、成功审计和审批消费的事务原子性。跑腿迁移最终为 `V213/U213`，保留并行 V209–V212；非空回滚拒绝、空表回滚重装均已真库验证。

S17c 已交付审批中心复核与资金执行恢复两片：四种争议决定分别申请，复核前读取匹配的冻结详情，金额和受益方向不在客户端重算；订单、争议和违约入口补齐 MFA、持久原 key/body、会话和弹窗代次隔离。Web Locks 覆盖跨标签的领取、HTTP 与清理，未知结果后的拒绝不会丢失原请求；恢复时显示并锁定原决定。验证码提交后清除并掩码显示。

最终主树指定后端 14 个套件 240 项全绿，含 25 项真实 HTTP/MySQL 与 1 项迁移演练，零失败/错误/跳过；本次显式关闭 JaCoCo，不是完整后端覆盖率验收。全仓前端测试 7/7 任务成功（Admin 1790、小程序 2946、契约 293；2 项 Turbo 缓存），类型检查 9/9（4 项缓存），Admin 构建及编辑器 358.4KB/500KB 预算通过。Chromium 159 真实双标签的 6 项锁与恢复用例通过。契约、迁移、schema catalog、V2-only、设置消费、超时、四语、账本、文档索引和低代码样式消费门禁通过。

源码冻结、RED/GREEN、完整命令、指定 Surefire XML、后端 28 文件补丁逐 SHA 回放及三份独立复审见[本轮验收](../../../audit-evidence/20261130T0105Z-campus-errand-s17b2b2-c/root-acceptance.md)。此前编译半写、Docker 中断、覆盖率及翻译门禁失败均保留，不用最终结果覆盖历史证据。

整个 S17 仍不标完成：普通未付 CLOSE/取消的预览版本和原键回执、执行弹窗实时影响预览及完整状态回读继续下一分片；S18–S21 剩余项仍按本计划逐项验收。S22/S23 的目标环境、真实支付/通知/RabbitMQ、对象存储、真机、压力与恢复演练未验证。本轮未部署。

### 2026-11-30 S17c 实时影响预览补片

订单管理页已接入跑腿 `GET /api/v2/admin/errand/orders/{id}/action-preview`。跑腿动作弹窗在提交前显示服务端冻结的订单版本、动作、资金影响和无影响提示；`approvalRequired`/`mfaRequired` 由当前事实决定，未付款关闭/取消不再强制填写审批单或 OTP。新执行会再次读取预览，订单版本或 `impactRevision` 变化时停止提交并要求重新核对；预览读取失败提供就地重试，未知结果恢复保留原请求，不会因新预览故障丢弃原 key。预览迟到响应按订单、动作、窗口代次和当前会话隔离，内部原因码不直接展示。

本片变更集中在 `apps/admin/src/v2/api/admin.ts`、`apps/admin/src/v2/views/orders/index.vue`、订单/审批测试、`views/approvals/impact.ts` 和四语 Admin 词典。定向订单与审批测试 59/59、Admin 全量 1794/1794、Admin type-check、build、契约同步、四语 key、V2-only、编辑器 gzip 358.5KB/500KB 均通过。后端普通未付动作的原键回执与状态回读仍需下一片补齐；真实支付、通知、RabbitMQ、对象存储、真机、目标环境和容量/恢复仍未验证。

归档复核保留了并行架构调整：审批 JSON 通过 `V2ApprovalJson` 包装现有 MVC `JsonMapper`，U213 增加 IF EXISTS 并保留首条非空保护。对应 92 项控制器单测、3 项真实 HTTP 和 1 项迁移演练共 96/96 通过，零跳过；调整后独立复审无 Critical/Important。当前精确回放包为验收目录的 `integration-adjusted-backend.patch`（29 文件），取代前一阶段 28 文件冻结作为当前源码依据。

### 2026-11-30 S17c 未付款处置预览与原回执补片

普通未付 `CLOSE/FORCE_CANCEL` 已补端到端预览绑定与原请求恢复。PC 固化 `expectedVersion/impactRevision`；后端在原有源单和跑腿订单锁内重查当前权限、版本、付款、骑手补偿及同源影响。付款在 POST 前或锁等待期间发生，都返回 `OPTIMISTIC_LOCK_CONFLICT`，不自动切换为资金执行。首次正式冲突可重新预览；此前响应未知时继续保留原 key/body。相同身份与完整请求返回原回执，版本后来变化也不重复执行。

独立复审发现并修复等待锁后撤权、POST 前付款错误分级、审批/免审批两条路径 key 分离三项问题。`V220/U220` 增加共同回执表，两条路径共用 `(tenant_id, actor_id, key_hash)` 唯一约束，业务、资金命令、成功审计、审批消费及共同回执在同一事务；升级前审批回执仍保持原 key 占有。非空拒绝回滚、空表回滚重装已实测；二手仲裁规则保持原调用约定并纳入单测回归。

最终指定后端 83 项通过：Web 单测 42、真实 HTTP/MySQL 40、迁移回滚重装 1，零失败/错误/跳过，显式关闭 JaCoCo。HTTP 在独立源码与独立本项目 Maven artifacts 仓库运行，Surefire 的当轮起点/数量/skipped 门禁通过；17 文件冻结与后端测源 SHA 已核。前端根测试 7/7 任务成功（1 项缓存），Admin 1802、小程序 2950、契约 294；定向用例包含在全量中，不重复相加。契约、迁移、catalog、账本、设置、超时、四语、V2-only 与低代码样式门禁通过，独立最终静态复审无新增具体阻断。

本轮整仓 type-check/build 被片外 `nav-config/index.vue` 缺 `idleBorderColor/idleBorderWidth/idleBorderOpacity` 的 `TS2739/TS2345` 阻断，未修改并行页面，不称整仓构建通过。类加载失败的原日志及隔离排查一并保留。完整结果、源码摘要与失败记录见[本片验收](../../../audit-evidence/20261130-campus-errand-unpaid-execution/root-acceptance.md)。

普通未付预览及原回执缺口已关闭；S17 整体仍待完整资金状态回读与 PC 分区逐项核对，S18–S21 剩余项继续按计划执行。S22/S23 的真实渠道、RabbitMQ、通知、对象存储、真机、目标集群、容量和恢复演练未验证。本轮未提交或部署。

### 2026-11-30 S17 PC 财务事实回读与整片收口

PC 订单列表现在只在权限加载完成且具备 `trade.orders` 时，为 ERRAND 订单提供只读财务入口。独立财务抽屉回读摘要、支付、退款、结算、账本、骑手和审计事实；审计结果由操作员按需读取。金额按契约整数分和币种格式化，明确区分登记供资与支付票据收款；对缺少来源快照的卖家回款、订单级提现或完整骑手历史不作推断。摘要、分类事实和审计均提供失败重试，权限撤回、切单、切类别、关闭或卸载后，迟到响应不会回填。

前端定向 220/220、Admin type-check、四语 key、V2-only 及 selftest 通过；独立规范/质量复审均 PASS，无 Critical/Important/Minor。服务端三条读取端点的 `trade.orders` 授权与可信身份租户范围已按既有控制器及 S17b1 真实 HTTP/MySQL 证据核对。`check-contract-sync` 仍因片外 `CommentPinReceipt` 三项漂移失败，不记为通过。本片未改后端、契约、迁移或资金写路径，也未运行 Maven/staging/生产验证。详细记录见 `C:/Users/Admin/AppData/Local/Temp/feige-s17c-finance-ui/report.md` 与同目录 `review.md`。

至此 S17 的资金权限、预览与执行回执、敏感信息分区、PC 按单财务事实和审计结果回读均有实现及对应验收记录，S17 标记完成。S18–S23 继续按切片验收；真实渠道、消息送达、对象存储、真机、目标集群、容量和恢复演练仍未验证，未部署。

### 2026-11-30 S18 验收记录

学生跑腿发布页已完成账号/学校/二手来源分区草稿、未知发单结果持久化和同键恢复、身份切换隔离、建单后导航失败回到既有订单及损坏存储 fail-closed。独立活动报名支付恢复避免复用 signupId 时把旧 paymentId 写入新尝试；跑腿支付回放按同一持久请求摘要恢复原 paymentId，拒绝旧/不匹配摘要和异键重复收费。真实 HTTP/MySQL 回放与独立复审分别见 `audit-evidence/20261129T2234Z-campus-errand-s18/` 和 `C:/Users/Admin/AppData/Local/Temp/feige-s18b-rev2/`，学生发单及支付恢复的前端覆盖记录见同一证据目录。S18 切片完成。

验证边界：隔离前端全量 2946 项、发布/支付恢复聚焦 130 项及 type-check/H5 构建通过的记录来自此前冻结批次；支付 HTTP/MySQL 复验使用 Testcontainers 与测试网关。真实支付渠道、真机、当前主树全量覆盖率和 staging/生产未验证。

### 2026-11-30 S19 订单恢复补片（S19 仍执行中）

完成三项小程序修复：收货码只读 GET 首次失败后，订单刷新可重试同一读取；骑手资格失效或学校暂停时，仍可打开本人已承接订单，资格闸继续拦接单广场和新的接单；订单详情角色由 `/auth/me` 与服务端订单参与者 ID 比对确定，忽略 URL `role`，身份无唯一匹配时 fail-closed。骑手 `PAID` 接单操作只出现在 `OPEN` 接单广场。精确实现及 RED/GREEN 证据位于 `C:/Users/Admin/AppData/Local/Temp/feige-campus-s19-impl-20261130/`，独立复审 Spec Compliance/Task quality 双 PASS，无未关闭问题。

三套定向 mini 套件在隔离版与主树回放后均 90/90 通过；主树 `pnpm --dir apps/mini-program type-check` 通过，`git diff --check` 通过。首次执行的 `runner` 配置加载器提示 deprecated，切换 bundle 后仍有既有 Vite 配置兼容提示，测试通过；不改片外配置来消除提示。完整 S19 分享/通知入口矩阵、上传中断恢复、真机慢网、定位拒绝与后台恢复尚未完成，故本条只关闭本补片，不将 S19 标为完成。无 staging/生产验证或部署。

### S20 催单同键原回执恢复（后端补片已合入工作树）

真实 MySQL/随机端口 HTTP RED 曾证明：同一发单人、订单和 `Idempotency-Key` 首次成功后重试被冷却 CAS 拒绝为 409，未回放原回执。当前补片以学校+操作者+幂等键摘要作唯一身份，回执指纹绑定订单；同键返回原 `urgeCount/urgedAt/cooldownUntil`，同键跨订单返回 `IDEMPOTENT_KEY_REUSED`。首次回执、订单冷却 CAS 和站内通知持久化处于同一 `UnitOfWork`；不同键冷却仍冲突，非参与者仍 403，跨校订单仍 404。首次响应时间截断到 MySQL `DATETIME(6)` 精度。

隔离版本真实 HTTP/MySQL `S20UrgeReplayHttpIT` 1/1、迁移排演 7/7、跑腿服务单测 34/34；独立逻辑复审无阻断。当前工作树定向 Maven 命令 `mvn -B -ntp -Pintegration -Djacoco.skip=true -Dtest=S20UrgeReplayHttpIT,V2MigrationRehearsalIT,ErrandV4FulfillmentFlowTest -Dsurefire.failIfNoSpecifiedTests=false -pl feige-bootstrap -am test` 成功，三套分别为 1/1、7/7、34/34，零失败/错误/跳过；JaCoCo 明确跳过，因此不是覆盖率验收。集成期间 RabbitMQ listener 有 `Connection refused` 重试日志，故只证明 HTTP/MySQL 和迁移行为，不证明 RabbitMQ 或外部通知送达。`check-v2-migrations`（V1..V222 与 HEAD 链）及 `check-schema-catalog` 均通过。

小程序同键恢复已补齐：`urge-recovery.ts` 在发请求前把键持久化，存储按账号、学校和订单分区；HTTP 断网/未知 5xx 后重进页面复用原键，收到成功回执后清理，明确 4xx 业务拒绝清理失败尝试；损坏记录和存储写失败均 fail-closed，不发送没有持久化键的催单。API 允许调用方传递持久化键，OpenAPI 已同步描述同键回放。订单页、存储恢复、API 三组测试共 146/146，mini type-check、`api:generate`、契约同步和四语 key 检查通过。当前仍未验收站内通知全入口路由、评价时限边界、争议/帮助闭环及外部送达，因此 S20 整片继续执行中。前端全套命令和门禁以本次执行记录为准。

追加 S20 用户闭环补片：平台通知点击集成测试现覆盖 `TRADE + ERRAND_ORDER + targetId`，断言先调用平台标记已读，再路由到 `/v2/pages-trade/errand-order/index?id=...`；该落点实现早已存在，本次锁定真实通知面点击链路。本人订单卡片增加“订单帮助 / 联系客服”入口，进入既有反馈页并按 `OTHER` 类别预填当前订单号，用户可在反馈历史查看管理员回复；避免新增平行工单系统。跑腿评价单测明确覆盖完结后 7 天整允许、超过 1 纳秒拒绝。相关 mini 五套测试 179/179，type-check、四语 key、契约同步、文档索引通过；跑腿服务 `ErrandRatingServiceTest` 7/7。S20 仍未完成通知事件全矩阵、RabbitMQ 实际投递/失败恢复及真实客服工单的生产可达性验证；RabbitMQ 连接拒绝日志只证明未连通，不当作已送达证据。JaCoCo 输出含旧执行数据与当前类不匹配警告，本片仅认单测结果，不作覆盖率结论。

### 2026-12-01 事件基础设施回归与全量集成复核

在全量 `mvn -B -ntp -Pintegration test` 中，Surefire 本轮 112 套件、586 项出现 2 failure/0 error/0 skipped。其一是 `V2EventBackedE2EIT.eachDeadLetterLandsInExactlyItsOwnQueue`：逐条 `basicGet` 后立即 `basicNack(requeue=true)` 令队首消息重复可见。现增加 foreign 原件回归，扫描按每条 DLQ 的初始 ready 深度读取，缓存 delivery tag 后逐条 requeue，并确认原件保留；完整 RabbitMQ 4.4 E2E 类 7/7 通过。独立审查无阻断。

另一项 `V2SchoolActionQueryScaleIT` 全量首跑 500 在完整类复验后通过：单类 Surefire 过滤未将共享 helper `V2E2EContainers` 纳入 classpath；显式加入 helper 后全类 3/3 通过，通知 20/50 行规模的三个策略查询数固定为 3/3/2。本项只记录为复跑通过，未改业务代码。完整命令、Surefire 报告位置和 Docker 版本见[时间戳验证证据](../../../audit-evidence/20261130T1821Z-campus-errand-e2e-regression/README.txt)。该定向复测跳过 JaCoCo；全量集成首跑保留失败事实。此记录不关闭 S19/S20/S21，也不替代 S22/S23 的真机、staging、外部渠道、压力和恢复验收。

### 2026-12-01 S20 履约通知参与方回归

`ErrandV4FulfillmentFlowTest` 新增付款、取货、送达阶段的通知收件人回归，并断言租户和目标订单。付款时尚无当前骑手，仅通知发布者；后续取货/送达均通知发布者。`mvn -B -ntp -pl feige-commerce test` 664/664 通过。过程中按生产调用核实而修正过一次错误的测试期望，未改业务代码。完整报告路径和外部验证边界见[带时间戳验收](../../../audit-evidence/20261130T1828Z-campus-errand-notification-recipients/README.txt)。

### 2026-12-01 S21 收益历史与结算金额口径补片

收益汇总曾按当前 `order_state LIKE 'COMPLETED%'` 选单，导致完成订单进入 `POST_COMPLETION_DISPUTE` 后其已完成单量和结算收益从历史桶消失；同时直接汇总 `rider_income_minor` 会把 `SETTLEMENT_REQUESTED` 的未结算金额显示为已结算收益。现收益桶保留三种完成状态及售后争议状态的完成单量，按 `completed_at` 使用原时间边界；收入金额仅计 `settlement_state=SETTLED` 的 `rider_income_minor`，待结算订单收入计 0。没有改变订单上的冻结收益、结算命令或售后资金处理。骑手“今日”桶使用可信本校策略时区计算本地零点；服务层固定时刻测试验证 `Asia/Shanghai` 日期边界。无本校策略时沿用策略服务定义的 UTC 默认值。

新增真 MySQL 回归先观察到 RED：售后争议完成单被漏计；扩展到已结算争议单 + 待结算完成单 + 未完成单后，旧聚合把 500 分待结算金额并入，读成 1500 分而预期 1000 分。最终 `ErrandRiderIncomeNullContractIT` 4/4 通过，Testcontainers MySQL 8.4 从空库实际执行 223 条 Flyway 迁移；本次命令显式跳过 JaCoCo，不作为覆盖率证据。代码、命令、Surefire 报告位置及 RED/GREEN 记录见[带时间戳验收](../../../audit-evidence/20261130T1844Z-campus-errand-s21-income-settlement/README.txt)。时区服务层测试和 665 项 commerce 单测通过，见[日界验收](../../../audit-evidence/20261130T1852Z-campus-errand-s21-school-day/README.txt)；真实 HTTP 到校级持久策略的贯穿、外部支付/提现到账、staging/生产仍需单独验收，未因本补片标记 S21 或 S0–S23 整体完成。

### 2026-12-01 S21 骑手收益明细结算状态呈现补片

收益列表此前把“收益金额已经固化”当成“资金已经结算”，可能把 `SETTLEMENT_REQUESTED` 展示为“已结算”。订单 API 现返回真实 `riderEarningSettlementState`；小程序收益明细仅在状态为 `SETTLED` 时显示“已结算”，其他有固化金额的状态显示金额及“待结算”，无金额时也显示“待结算”。这不改变收益金额固化、资金账本、结算命令或提现行为。

RED/GREEN、完整命令输出和时点 HEAD 见[验收证据](../../../audit-evidence/20261130T1907Z-campus-errand-s21-settlement-state/README.txt)。定向 mini 11/11、mini type-check、API 生成检查和类型检查、contract-sync、schema catalog、low-code style、服务端 `LowcodeSchemaPrecheckTest` 41/41 与 `V2ErrandOrderControllerTest` 38/38 通过。单文件 mini 测试的全局覆盖率阈值与本片定向覆盖无关，实际验收采用无覆盖率门槛的 Vitest 定向命令；Maven 显式跳过 JaCoCo。此补片不代表 S21 或 S0–S23 完成，外部结算、staging/生产和真机仍待验证。

### 2026-12-01 S21 PC 骑手收益逐单资金事实接线

PC 骑手收益页原来的“逐单配送明细”始终为空，也没有从收益页进入单笔资金事实的路径。现按已选骑手调用现有本校跑腿订单列表（`riderId` 筛选，20 条一页），每行复用 S17 已有的只读财务抽屉查看应得、已结、补偿、扣款、结算、账本和审计事实。列表需要 `errand.orders`，打开财务抽屉另需 `trade.orders`；不满足权限时前端不发对应请求。切换骑手清空旧行并关闭抽屉，迟到响应按请求代次丢弃；后续页失败保留已读行，并用同一游标重试。四语文案已同步，明确空订单态。

Admin 定向 24/24、类型检查、四语 i18n key 门禁、i18n 全量语言校验与差异空白检查通过，含打开订单时调用同一订单财务摘要和事实端点的断言。最终复验结果见[带时间戳验收](../../../audit-evidence/20261130T1930Z-campus-errand-s21-pc-facts/README.txt)；此前 19:25 的 i18n 全量校验曾遇到两条片外 zh-TW 简体字残留，在 19:30 复验中已通过。此片复用现有按单财务 API，未新增跨订单待结/补偿/扣款汇总，也未验证真实运行时权限或 staging/生产；S21 与 S0–S23 不因本补片标为完成。

### 2026-12-01 执行追记：S22 与 S23 本地验证

S22 的邀约低代码槽本地代码和定向验证已完成：编辑器可识别 `rider-invites-shell-v1`，四语名称与说明已登记；mini、Admin、API contract 定向测试分别 112/112、128/128、59/59，相关 type-check、platform 64/64、MySQL `PageLowcodeAdaptersIT` 3/3、Admin build、363.4KB/500KB 编辑器预算、style/schema/contract/i18n 门禁通过。摘要与 transcript 见 `audit-evidence/20261130T2019Z-campus-errand-s22/README.txt`。此项不替代真实 staging 发布、停用、回滚和真机验证。

S23 本地 metric contract 对账通过：消费面 78、Java 发射面 77、现读缺口 0。新增真实 HTTP/MySQL 的本人订单列表基线，100 条数据下 1000/1000 请求 HTTP 200；最终源码版本 P95 30.8ms、P99 34.8ms、37.8 rps，环境为 Windows Docker Desktop 单机闭环。夹具 UUIDv7 `PublicId` 主键按时间升序生成。样本量由 `-Dv2.load.errandRows` 配置，默认 100，避免常规集成测试固定耗时装载十万行。两次 100,000 行专项均在 MySQL 装载阶段超过台架窗口后中止，未取得该量级列表性能结论。早期 UUIDv4 请求 400、非法订单状态 409、测试代码编译失败和专项中止均保留原始证据，不覆盖为成功记录。详见 `audit-evidence/20261130T2021Z-campus-errand-s23-local/README.txt`。

S23 以及 S0–S23 整体仍未完成。其余跑腿端到端关键路径、2x/3x 到达率、staging、真实支付/退款/通知、RabbitMQ 投递、对象存储、真机、告警送达和恢复演练仍没有有效证据；本机日志中 RabbitMQ 持续 `Connection refused`。本轮没有部署，也没有将定向 JaCoCo skip 描述为覆盖率验收。后续继续按 S23 退出条件补齐，不得以本地 100 行基线替代容量或发布结论。

#### 2026-12-01 补充：RIDER 命中历史 100k 本地验证

前述 2026-11-30 记录中“未取得 100k 列表性能结论 / RIDER 尚无命中历史负载”是当时的时点结论。其后使用隔离性能夹具生成 100,000 条 rider-owned 历史，并经真实 HTTP/MySQL 验证 PUBLISHER 本人列表和 RIDER 命中列表各 1,000 次，全数 HTTP 200，P95/P99 分别 10.4/13.1ms 与 9.7/11.5ms；定向 Surefire 1/1，Maven BUILD SUCCESS，定向覆盖率门禁跳过。RIDER 100 行红测确认旧夹具无命中，修订后命中数据分支通过；默认 publisher-only 100 行回归也确认 rider 空列表通过。证据及 SHA 清单见[专项目录](../../../audit-evidence/20261201T0253Z-campus-errand-s23-open-loop-50rps/rider-owned-history-20261201/README.txt)。

这是单机、单校、单账号、并发 1 的 synthetic history 闭环读测试，更新了 RIDER 命中历史一项本地证据；不更新为 100 在线骑手或 80/15/5 多用户混合场景通过，也不代替 staging 2×30m/3×5m 的业务矩阵、写路径、故障恢复、Rabbit/真实通知支付、真机和发布环境验收。S23 与 S0–S23 继续 `in_progress`。

### 2026-12-01 前端全量复跑与订单筛选台账修正

Admin 订单页新增的二手免费赠送筛选经 OpenAPI、V2 Admin controller 与 jOOQ 查询核实：`freeGift` 是有服务端消费的 Boolean 条件，且服务端要求同用 `bizType=SECONDHAND`。原筛选台账测试只登记了业务类型和状态枚举，漏掉 Boolean 的空/true/false 值域。现补充值域登记及 `freeGift=false` 会传为布尔 false、并自动限定 SECONDHAND 的回归；筛选台账 + 订单页定向测试 102/102 通过，Admin 全量在本轮 `pnpm test` 中通过，Admin type-check 通过。

跑腿小程序订单/发单/骑手邀约/收益/国际化六套定向测试 208/208 通过。全仓 `pnpm test` 仍失败：Mini 226 文件中 223 通过、3 失败；3047 项中 3043 通过、4 失败。失败均落在并行工作树两张 legacy 评论页引入的无障碍字号裸值、`100vh` 缺少 `100dvh`、详情路径重复拼接和直接 `Taro.showToast` 四项静态棘轮。未修改这些非跑腿范围页面；逐项原始输出见同目录 `frontend-root-test-20261201.log`。根任务其它 5 个任务成功，失败任务只有 `@feige/mini-program#test`。

本轮 Mini/Admin 跑腿定向回归和 Admin 类型检查通过，不代表全量前端测试、真机、staging/生产或 S19/S0–S23 完整验收。全量测试原始日志已纳入目录 SHA-256 清单。

### 2026-12-01 Admin 低代码换肤弹窗可访问性与最终前端复核

Admin 全量首跑发现新增 `page-editor-v3/ThemeStudio.vue` 有两项门禁退化：弹窗未归还焦点，900px 宽度未进入已登记宽度档。该面板属于低代码编辑器换肤能力，本轮为它接入既有 `useDialogFocusReturn`，并将宽度调整为 720px。焦点棘轮、宽度棘轮与 `ThemeStudio.spec.ts` 定向 14/14；Admin 全量 127 文件、1858/1858 通过，覆盖率摘要 Statements 78.10%、Branches 72.06%、Functions 67.94%、Lines 82.62%。独立 Admin 全量日志见 `admin-full-test-20261201.log`。

根 `pnpm test` 修复后重跑：Admin 及其他非 Mini 任务通过；仍因 Mini 全量 226 文件中 3 文件/4 项失败而退出 1。Mini 跑腿定向 208/208、Admin 跑腿 102/102 与订单定向、Admin type-check、Mini type-check 均通过。Mini 4 个失败落在并行 legacy 评论页引发的字号缩放、100dvh、详情路径去重和直接 Toast 棘轮；未触碰这些跑腿范围外页面。最终根日志见 `frontend-root-test-20261201.log`。

同目录保留先前 Admin 全量两项失败后的最终通过记录及根前端失败原始记录；SHA-256 清单包含这些日志。工作树全量前端测试目前仍非全绿，S19 设备验收、staging/生产和 S0–S23 总体仍未完成。

Admin 构建补充验证：`pnpm --filter @feige/admin build` 成功；`node scripts/v2/check-editor-budget.mjs` 通过，编辑器路由 gzip 363.5KB/500KB。构建中的通用 `index.esm` 超 500KB 提示不属于编辑器路由预算对象；专用预算脚本已按契约检查路由 JS+CSS 并通过。本次构建产物未纳入源码或证据哈希清单。

只读 staging 部署清单预检：`pwsh -NoProfile -File scripts/v2/verify-deploy.ps1 -Environment staging` 退出码 0，Compose 结构与 `kubectl kustomize` staging 渲染通过，脚本判定清单层 PASS；完整输出见 `deploy-preflight-staging-20261201.txt`。该脚本仅渲染/静态校验，没有 apply、启动服务或迁移数据库，因此不构成 staging 运行时验证。此前只读环境观测仍显示既存后端数据库迁移版本 221、当前源码 V229，Alertbridge unhealthy、mysql exporter restarting、Prometheus 宿主端口不可达，Android adb 无设备；真实通知/支付/退款、外部对象存储、告警送达、恢复演练和真机仍未验证。

### 2026-12-01 Mini 生产构建、分包体积和 H5 路由烟测

`pnpm --filter @feige/mini-program build:weapp` 成功，Webpack 报 `common.js` 1.23MiB 的建议体积警告；按生成 `dist-weapp/app.json` 的 20 个 `subPackages` 根目录排除后，主包实测 2,038,406 bytes = 1,990.6KiB，微信 2,048KiB 限额余量 58,746 bytes = 57.4KiB，最大分包 `v2/pages-trade` 为 852KiB。此主包余量偏窄，应作为后续新增能力的硬预算观察；当前仅手工核算，没有持久化的自动预算门禁。计算方法和读数见 `mini-weapp-package-budget-20261201.txt`。

`pnpm --filter @feige/mini-program build:h5` 成功并写出 Brotli 预压缩资源；Webpack 有 chunk 与入口体积建议警告，app 入口合计约 1.06MiB。启动现有 H5 preview server 后，以 Edge headless 375×812 打开 `/v2/pages-trade/errand-order/index`，DOM 显示跑腿订单页标题和未登录提示，确认 SPA 路由能落页及未登录态受登录闸拦截；因为没有会话和真实后端数据，这不是登录后订单交互验证。preview server 已停止。WeChat DevTools CLI 在本机存在，但未通过它生成预览或上传；`adb devices` 仍无设备，Android/iOS 真机、定位权限、锁屏/后台恢复和实际慢网未验。

原始构建日志：`mini-weapp-build-20261201.log`、`mini-h5-build-20261201.log`；headless 结构化读数 `mini-h5-headless-smoke-20261201.txt`。本机构建不改变 S19 真机或 S23 目标环境状态。

### 2026-12-01 Mini 全量门禁恢复与最终构建验收

修复全量前端门禁实际指出的两张 legacy 评论页问题：字号声明改为乘 `--feige-font-scale`，整屏高度在 `100vh` 后紧跟 `100dvh`，论坛评论详情跳转改用共享 `contentDetailPath`，三个直接 `Taro.showToast` 改用既有 `feigeToast`。相关静态与组件回归 5 文件 19/19；Mini 全量 226/226 文件、3047/3047 项通过，覆盖率 Statements 84.65%、Branches 78.20%、Functions 78.78%、Lines 88.12%；Mini type-check 通过。

根 `pnpm test` 最终 7/7 Turbo 任务成功：API contract 295、API core 57、UI 58、Mini 3047、Admin 1858；最终完整日志 `frontend-root-test-final-20261201.log`。WeChat 与 H5 生产构建在最终源码上均成功，相关日志为 `mini-weapp-build-final-20261201.log` 与 `mini-h5-build-final-20261201.log`。WeChat 主包 2,021,538 bytes / 1,974.2KiB，较微信 2,048KiB 上限余 75,614 bytes / 73.8KiB；20 个分包中 `v2/pages-trade` 最大，为 852KiB。手工包体核算见 `mini-weapp-package-budget-20261201.txt`，尚无自动预算门禁。WeChat common.js 仍报 1.23MiB 建议大小警告；H5 app 入口约 1.06MiB 并报 bundle 体积建议警告，均未阻断构建。

H5 headless smoke 为匿名路由渲染；登录后真实数据、微信模拟器上传、Android/iOS 真机及后台定位恢复仍未验证。所有本地全量前端失败项现已关闭；S0–S23 仍因真实外部渠道、消息/告警送达、生产/staging 运行时、恢复演练和设备验收等证据缺口保持 `in_progress`。

### 2026-12-01 S19 骑手位置摘要失败重试补片

当前订单刷新会重新执行 `syncFulfillmentPanels`，但骑手位置摘要首读失败后 `riderLocationRequested[orderId]` 一直为 true，导致刷新也跳过后续读取。新增 `errand-order/index.spec.ts` 回归：首次 GET 失败，刷新本人订单后同一 GET 再试并渲染服务端坐标。RED 确认旧逻辑请求次数停在 1；清除失败订单的请求闸后 GREEN 为 2 次，参数仍是 `skipCache: true`，没有触发定位授权、写位置或其他副作用。跑腿订单主/深度、邀约箱、通知面和 legacy 评论页六套定向用例 130/130；Mini type-check 通过。

根 `pnpm test` 最终 **7/7 Turbo 任务成功**：Mini 226 文件、3048 项通过；Admin 127 文件、1858 项通过；API contract 295、API core 57、UI 58。最终根日志 `frontend-root-test-final-20261201.log`。最终 Mini WeChat 与 H5 构建成功。WeChat 主包按生成 `app.json` 手工核算 2,024,839 bytes / 1,977.4KiB，距 2,048KiB 上限 70.6KiB；无自动预算门禁。完整产物大小见 `mini-weapp-package-budget-20261201.txt`。H5 app 入口 1.06MiB 与 WeChat `common.js` 1.23MiB 的 webpack 建议大小警告保留，但不阻断构建。

同目录已记录改动前的 3047 项全量通过日志，最终日志为 3048 项；两次成功读数分别保留，避免覆盖历史。匿名 H5 路由烟测不等于登录履约验收；微信上传、Android/iOS 真机、系统定位授权、锁屏/后台恢复、staging/生产和真实外部渠道仍未验。S19 只关闭本地可验证补片，S19/S0–S23 整体验收继续 `in_progress`。

### 2026-12-01 S19 页面隐藏期间定位心跳生命周期竞态补片

生命周期审查确认：隐藏时停止计时器后，未完成的订单列表/详情请求仍可能返回并重新创建定位心跳；返回前台时也会先按旧订单状态启动，再等待服务端刷新。连续 `didShow` 的并发详情回读还可能让较旧状态覆盖新状态。接单成功路径还直接启动心跳，绕过同步函数；路由卸载也需要阻断迟到响应。现增加页面作用域可见标志和详情回读代次；`useDidHide`、`useUnload` 和组件销毁先关闭标志、使在途详情回读失效再停止轮询/心跳，状态同步和直接启动入口均拒绝非活动页面启动；`useDidShow` 只开启标志，等最新成功的服务端静默回读来决定恢复。

生命周期回归覆盖隐藏后列表/详情响应迟到、接单 API 迟到成功、路由卸载及 Vue 销毁后详情回读迟到、旧详情回读覆盖新终态、初始载入期间 hide→show、非路由默认 tab 下恢复列表、OPEN 资格后台撤销。修复让在途详情/列表请求失效，恢复时重读当前 tab 并保留筛选；资格失效时结束 loading 并丢弃旧广场响应。GREEN 后订单页主/深度 99/99、Mini type-check 通过，最终根 `pnpm test` 7/7 Turbo 任务通过，Mini 226 文件/3058 项通过；修改后 WeChat/H5 build 也成功，主包余量 70.6 KiB。日志和 SHA-256 见 `audit-evidence/20261201T0611Z-campus-errand-s19-lifecycle-guard/README.txt`。这仍是本地代码/测试/构建验证；平台已开始执行的定位/网络请求无法被生命周期撤销，微信/Android/iOS 真机锁屏恢复、权限和慢网仍未验。S19 与 S0–S23 保持 `in_progress`。

### 2026-12-01 S19 骑手关系迟到结果与媒体孤儿边界复核

订单页主/深度和骑手邀约箱定向回归 107/107、Mini type-check 通过。新增用例锁定无 `role` 通知按服务端订单参与关系恢复骑手视角、交接后原骑手不能继续作为当前骑手，以及身份/阶段改变后迟到凭证上传结果不得进入新提交集合。根 `pnpm test` 退出码 0，7/7 Turbo 任务成功，其中 Mini 226 文件/3062 项、Admin 1858 项、API contract 295、API core 57、UI 58；当前 Mini WeChat build 与 H5 build 均退出码 0。WeChat `common.js` 1.23MiB、H5 app 入口约 1.06MiB 的建议体积告警仍存在，不是构建失败。契约同步、四语 key 检查和目标文件 `git diff --check` 通过。

媒体生命周期审查确认：`MediaReclaimWorker` 定时调用 `MediaApplicationService.sweepOrphaned`，只回收超过 24 小时仍为 `PENDING_UPLOAD` 的未完成登记及其对象字节；已完成上传但因身份/订单/阶段切换而未关联的凭证已离开此谓词，当前没有已验证的自动回收链。前端不提交迟到 ID；该动作只保护订单关联，不能据此宣称媒体字节已清理。

历史轮次的关系安全复核：详情控制器调用 `ErrandApplicationService.findForParticipant`，仅允许发布者、当前骑手或管理员读取，并以可信 `ActiveTenant` 租户加载订单。当轮真实 HTTP/MySQL 窄矩阵通过直接切换数据库 `rider_id` 验证了关系变更后的授权，但尚未贯穿交接 HTTP API。下面 2026-12-01 续验已补齐真实交接 API 到详情权限闭环；真实二手 source 买家身份、真机与目标环境仍是 S19 未完成项。历史日志与后续完整证据见 `audit-evidence/20261201T0930Z-campus-errand-s19-recovery-final/README.txt`。S19 与 S0–S23 仍保持 `in_progress`。

2026-12-01 续验：将 S19 参与关系 HTTP/MySQL 测试扩展为真实交接 API 闭环。隔离 Testcontainers 环境通过 `/handoff`、`/handoff/confirm` 完成换手；目标骑手之后可读订单、原骑手被拒、跨校和非参与者仍被拒、非发布者付款仍被拒。新增第二项真实 MySQL + Spring HTTP 场景，建立有效二手 PAID 订单与来源跑腿单；买家、卖家均能在二手订单详情看到跑腿单号/状态，来源对手方直接读取跑腿详情仍为 403；Jooq 来源查询按租户隔离。集成类 2/2、零 failure/error/skip，Maven `BUILD SUCCESS`；本地运行筛选单类时按仓库设置跳过模块总 JaCoCo 阈值，测试源码、完整日志与哈希见 [S19 骑手关系证据](../../../audit-evidence/20261201T0930Z-campus-errand-s19-recovery-final/README.txt)。本机数据库 `UTC_TIMESTAMP(6)` 与应用 UTC `TimeProvider` 观察到 8 小时时差，测试造数改用固定历史 `paid_at`；生产逻辑未调整。二手订单详情的只读摘要映射另以 108 项定向测试核实；设备/后台定位及 staging/production 仍未验，S19 与 S0–S23 不标完成。

本次 WeChat `dist-weapp` 手工复算主包 2,038,406 bytes / 1,990.6 KiB，距 2,048 KiB 限额余 58,746 bytes / 57.4 KiB；与上一批构建读数不同，以本轮产物和 [体积明细](../../../audit-evidence/20261201T0930Z-campus-errand-s19-recovery-final/mini-weapp-package-budget.txt) 为准。该计算没有自动门禁，也没有 WeChat DevTools 上传或模拟器验证。

补充真实 HTTP/MySQL：隔离 Maven 副本新增 `S19ErrandParticipantRelationshipHttpIT` 1/1，0 failure/error/skipped，BUILD SUCCESS。它验证本校发布者能读取本人 UNPAID 单，另一普通学生不能读/不能支付，跨校学生不能读。该用例未绑定真实二手 source 订单，也未覆盖接单骑手/交接旧骑手资格，因此关系矩阵仍不完整。原始输出和测试源 SHA 见 `audit-evidence/20261201T0930Z-campus-errand-s19-recovery-final/`。

S19 骑手关系 HTTP/MySQL 扩展：隔离 Maven 副本 `S19ErrandParticipantRelationshipHttpIT` 1/1，0 failure/error/skipped，BUILD SUCCESS。真实 HTTP 对已付款/已分派订单验证发布者和当前骑手可读，非参与者与跨校用户不可读，非发布者不可付款。更新持久化当前 `rider_id` 后，新当前骑手可读、原骑手被拒。该用例直接切换数据库关系以聚焦授权读取，没有调用交接 API；交接确认/撤回原子性由现有 `ErrandHandoffAtomicityIT` 覆盖。故这不是“交接 API 到详情权限”的单次端到端测试。输出及测试源 SHA 见 `audit-evidence/20261201T0930Z-campus-errand-s19-recovery-final/`。

### 2026-12-02 接单资格矩阵测试夹具与搜索隔离续验

复核全量 Surefire 中跑腿动作矩阵 4 项接单/交接资格时间窗失败后，确认需要同时处理两个测试夹具边界：支付 `DATETIME(6)` 回读相对应用 UTC 时钟可能落在未来；关键词搜索用例复用固定词，历史同词数据可能挤出首屏。测试夹具现将 `paidAt` 放到当前日前一日而保留当前服务窗口/创建时间，搜索用例改为唯一 token。生产资格闸、搜索实现均未放宽/改写。真实 HTTP/MySQL 全类复验 9/9，零失败/错误/跳过，隔离 reactor `BUILD SUCCESS`；JaCoCo 模块阈值按定向测试配置跳过，不作覆盖率验收。目标文件 SHA、命令及边界见[专项证据](../../audit-evidence/20261202T-campus-errand-accept-matrix/README.txt)。这只关闭接单动作矩阵的本地测试夹具问题；S0–S23 仍因其它本地缺口及真实环境验证保持 `in_progress`。

### 2026-12-03 S21 时区收益日界与 E2E 租户隔离续验

`ErrandRiderEarningsHttpIT` 新增持久化学校时区边界：学校本地零点前 10 分钟的完成单不计入 `today`，日内单计入，HTTP 与累计金额/单数均准确。调查确认失败原因是共享 E2E JDBC URL 用 `serverTimezone=UTC`，而生产 `application.yml` 规定 `Asia/Shanghai`；`LocalDateTime` 下界比较受测试连接配置影响。E2E URL 已与生产一致，repository/HTTP 边界验收通过，未改收益生产逻辑。

同轮跨类回归发现 `ErrandSensitiveReadsHttpIT` 的 rescue 队列测试复用 `SCHOOL_A`，容易被同 JVM 前序类的 SLA/risk 记录挤出默认页。该测试改用独占 school `7391`，夹具按管理员会话 tenant 写入，权限角色用户也使用同租户；生产查询和权限实现未变。最终 `ErrandFundsAuthorizationHttpIT` 41/41 + `ErrandSensitiveReadsHttpIT` 8/8 合计 49/49、0 failure/error/skipped，12 模块 reactor `BUILD SUCCESS`；同时 `ErrandRiderEarningsHttpIT` + `ErrandWithdrawalDisabledHttpIT` 3/3、BUILD SUCCESS。命令、哈希和边界见 [S21 收益 HTTP/MySQL 证据](../../../audit-evidence/20261203T-campus-errand-s21-rider-earnings-http/README.txt) 与 [跑腿跨类矩阵证据](../../../audit-evidence/20261203T-campus-errand-http-matrix-isolation/README.txt)。定向 Maven 命令显式跳过 JaCoCo。

较宽动作矩阵曾因 Testcontainers MySQL `Connection refused` 中断；2026-12-03 已在隔离副本串行复验 8 类动作，Surefire 16/16、12 模块 `BUILD SUCCESS`，并通过 S21 提现所有者/骑手/学校隔离 HTTP/MySQL 1/1 关闭本地矩阵缺口，详见本计划后续记录。S20 裁决 Mini 展示语义仍待产品确认。外部渠道、RabbitMQ 集群/送达、真机、对象存储、告警、目标 staging/production、跨节点容量及恢复演练继续未验证。S0–S23 保持 `in_progress`。

### 2026-12-03 本地缺口续验

S21 提现既有持久状态的所有者/骑手/学校隔离补齐：`ErrandWithdrawalOwnershipHttpIT` 在隔离 Maven 副本真实 HTTP/MySQL 1/1，验证 `PENDING/PAYOUT_ACCEPTED/SETTLED/FAILED` 本人列表/详情映射，以及同校他人、跨校详情隐匿和本人骑手列表隔离。测试不创建真实出款或账务事实，源文件 SHA 与主树一致。同期将 8 类校园跑腿动作矩阵独立串行复跑，Surefire 16/16、0 failure/error/skipped，12 模块 `BUILD SUCCESS`。命令、报告和边界见 `audit-evidence/20261203T-campus-errand-s21-withdrawal-owners/README.txt`。定向验证跳过 JaCoCo 覆盖率门槛，不是 coverage 通过证据；S20 用户争议裁决 Mini 展示语义仍待产品确认，真实外部渠道/集群/设备/目标环境/告警/对象存储/恢复等仍未验。S0–S23 状态保持 `in_progress`。

S22 入口 key 核查发现旧计划文本中的邀约页登记缺口已在现有实现中关闭：`rider-invites-shell` 已有 TS/Java 一致路由注册、模板目录项、邀约页壳挂载和 `LowcodeShell.refresh()` 生命周期。契约路由/模板/Java parity 59/59、Mini shell/runtime 状态机 71/71。证据 `audit-evidence/20261203T-campus-errand-s22-rider-invites-shell/README.txt`。这不是管理员真实发布 schema 后的 staging/生产运行验证；S22 整片仍需目标环境、真实登录和设备验收。

本轮强制冷跑 `pnpm exec turbo run test --force` 7/7 任务通过，`pnpm type-check` 9/9 tasks 通过，Admin 全量 127/1868；mini WeChat build/package budget、Admin build/editor budget 随 type-check 依赖执行。V2-only、settings/deadline/i18n selftests、迁移/schema/contract/docs 与修复后的 low-code style-consumption gate 均当轮通过。后端 `mvn -B -ntp test` 没有全绿：在 `feige-web` testCompile 因现存类无法解析失败，故未运行 Bootstrap 普通全量测试；独立 S21/S0 动作集成矩阵仍各按归档报告通过，二者结论不混为一谈。

### 2026-12-03 普通 Maven 测试结论更正

上一段中的普通 Maven 失败是共享 `target`/并行改动造成的瞬态，已由当轮串行复跑更正。`cd server-v2; mvn -B -ntp test` 于 2026-12-03 13:38–13:40（Asia/Shanghai）实际退出码 0，12 个 reactor 模块全部 `SUCCESS`；`feige-web` 1,314/1,314、`feige-bootstrap` 334/334，已观察模块均为 0 failure、0 error、0 skipped，最终输出为 `BUILD SUCCESS`。这只修正普通单测/测试编译状态，不覆盖全量 integration。

同日再次启动 `mvn -B -ntp -Pintegration test` 后，Testcontainers 多次出现 MySQL `Connection refused`，并暴露 `JooqAgreementDocumentRepository` 构造器 `NoSuchMethodError`，显示共享 `target` 与多套 Testcontainers 生命周期/编译产物不一致；在未形成可信汇总前已停止该轮。全量 integration 仍记为未验收，不能把该轮的部分执行结果当作失败或通过。跑腿定向 HTTP/MySQL、事件/支付回调矩阵、前端门禁与静态 V2 门禁继续以各自证据目录为准。

### 2026-12-03 `mvn clean test` 最新结果（片外阻断）

### 2026-12-03 clean test 与 integration 串行复核

14:30:02（Asia/Shanghai）在无并行 Maven/Java 测试进程时执行 `cd server-v2; mvn -B -ntp clean test`，退出码 0，12 模块全部 `SUCCESS`，Surefire XML 合计 5,042 项、0 failure/error/skip；`feige-web` 1,314/1,314、`feige-bootstrap` 334/334，`FlywayBaselineTest` 6/6。此前 14:19 的 V234 `AUTO_INCREMENT` 失败为历史记录，当前普通 clean test 已复绿；普通测试不等于 integration。

随后从 clean target 重试 `mvn -B -ntp -Pintegration test`，日志 `audit-evidence/20261203T-campus-errand-integration-clean-target-retry.log`。**以下为命令运行中的历史中间状态，已由下方最终收口记录更正：**当时已结束套件均零失败/错误/跳过；最终退出码和唯一片外失败见下方“全量 integration 收口（最终）”。

共享工作区随后完成一轮 `cd server-v2; mvn -B -ntp clean test`。截至 14:19（Asia/Shanghai），`feige-bootstrap` Surefire 汇总为 67 个套件、334 项，0 error、0 skipped，但 `com.feige.v2.db.FlywayBaselineTest` 的 6 项中 1 项失败：`agreement_revision` 表含 `AUTO_INCREMENT`，违反 V2 迁移结构门禁“不得使用自增主键”。问题来自并行协议修订迁移 `V234__agreement_published_revision.sql`，不是校园跑腿实现或跑腿测试断言；本轮不修改该片外文件，也不将全量 Maven 记为通过。跑腿定向证据和本地静态 V2 门禁仍按各自报告有效。
### 2026-12-03 全量 integration 收口（最终）

clean target 串行运行 `cd server-v2; mvn -B -ntp -Pintegration test` 于 17:53:12（Asia/Shanghai）退出码 1，最终 `BUILD FAILURE`。`feige-bootstrap` 本轮 706 项中只有 1 failure、0 error、0 skipped：`AgreementPublishedRevisionIT.publishedVersionsRemainReadableAfterNewDraftAndRepublish` 在第 56 行比较协议 HTML 时，实际值保留换行，期望值为紧凑 `<section>` 序列化。该失败属于并行协议发布模块，不是跑腿生产代码或跑腿测试；其余已生成的 integration XML 仍为 0 error/skip，跑腿相关矩阵均未新增失败。完整日志见 `audit-evidence/20261203T-campus-errand-integration-clean-target-retry.log`。

本结果只证明整轮测试已自然结束并精确暴露一个片外阻断，不能声明全量 integration 绿，也不改变已归档的跑腿定向通过证据。协议 HTML 契约修正及重跑应由协议模块负责人单独处理；在此之前 S0–S23 不得标记 complete。真实目标环境、外部支付/通知/存储、RabbitMQ 集群、设备定位、告警、容量和恢复演练仍未验证。

### 后续复验更正（2026-12-03 18:07）

使用 `mvn -B -ntp -Pintegration -pl feige-bootstrap -am '-Dtest=AgreementPublishedRevisionIT' '-Dsurefire.failIfNoSpecifiedTests=false' test` 按源码 reactor 复跑，12 模块 `BUILD SUCCESS`，目标 IT 1/1 通过。未带 `-am` 的单模块窄命令曾因旧依赖产物报 `NoSuchMethodError`，不计测试失败。全量运行中的 HTML 差异目前未复现，未改协议代码；全量 integration 仍须完整串行复跑，不能凭该窄测试通过宣称全量通过或关闭 S0–S23。

随后全量 `mvn -B -ntp -Pintegration test` 在 `feige-platform` `testCompile` 失败并退出码 1，尚未执行 integration：共享工作树 `AgreementServiceTest.java:65` 调用了当前 `AgreementService` 不存在的 `createArticle(...)`，第 330 行有 `@Override` 不匹配。该并行协议源码编译错误非跑腿问题，本轮未修改；全量 integration 当前没有新测试结论，待协议变更稳定后再执行。
### 2026-12-03 全量 integration 资源快照失败与定向复核

串行 `cd server-v2; mvn -B -ntp -Pintegration test` 已自然退出，退出码 1。Surefire 当前报告快照合计 5,750 项、1 failure、0 error、0 skipped；唯一失败为 `V2MigrationRehearsalIT.fullRollbackDrillTearsDownAndReinstalls`，全量运行载入的 classpath migration 数为 234，但源码 rollback 目录有 235 个脚本。当前工作树 `V235__forum_comment_legacy_republish_mapping.sql` 与配套 `U235__forum_comment_legacy_republish_mapping.sql` 均存在，判定与并行改动期间旧 `target/classes` 资源快照相符，不是跑腿业务断言，也没有证据说明 U235 缺失。

当前源码 reactor 定向重编译后重跑该类：`mvn -B -ntp -Pintegration -pl feige-bootstrap -am '-Dtest=V2MigrationRehearsalIT' '-Dsurefire.failIfNoSpecifiedTests=false' test`，12 个 reactor `BUILD SUCCESS`，`V2MigrationRehearsalIT` 10/10、零 failure/error/skip，当前 235 迁移回滚/重装闭环通过。注意这是窄类复核，不等于重新通过整套 integration。证据记录：[2026-12-03 full integration 复跑](../../../audit-evidence/20261203T-campus-errand-integration-full-rerun/README.txt)。

本轮 `check-docs-index` 通过；`git diff --check` 因并行工作区三份英文/日文/中文 Mini locale JSON 的尾随空白退出失败，未改这些片外文件。下次全量验收需使用 clean target、冻结并行源码/迁移资源后串行复跑。S0–S23 仍为 `in_progress`，外部 staging/production、支付/通知渠道、RabbitMQ 集群、真机定位、对象存储、告警、容量和恢复演练均未因此得到验证。

### 2026-12-04 资金执行恢复与当前 clean 单测复核

当前树 Admin `shared/errandExecution.spec.ts` 为 9/9 通过，确认同会话同订单 Web Lock 串行化、首次确定拒绝可释放、未知结果后的同键拒绝保留原请求、完成回执清理和异常恢复体 fail-closed。该本地共享逻辑回归通过，不替代 Playwright/Chromium 浏览器矩阵或后端资金事实验收。

当前共享工作树 clean 报告快照为 11 模块 652 份/5,064 项，1 failure、0 error、0 skipped；唯一失败是片外 `FlywayBaselineTest.rollbackFilesCoverEveryMigration` 对未跟踪 `V236__agreement_online_draft.sql` 配套 `U236__agreement_online_draft.sql` 的静态断言，因其使用 `DROP TABLE agreement_online_draft` 而未使用 `DROP TABLE IF EXISTS`。Maven 最终控制台退出状态未捕获，故不得登记为全量 `clean test` 通过；无跑腿测试断言失败证据。本轮没有修改该协议迁移或测试。契约同步、设置消费者、deadline、i18n key 与 docs index 当轮通过。全量 integration 及 staging/生产、真实渠道、设备、集群、容量和恢复仍按各自缺失/阻断状态处理；S0–S23 不标完成。

### 2026-12-04 U236 当前树定向更正

上一段保留的是当时 clean 快照中的历史失败，不能继续代表当前工作树。当前源码已经存在 `rollback/U236__agreement_online_draft.sql`，且内容使用 `DROP TABLE IF EXISTS agreement_online_draft`。在无其它 Maven 测试进程占用时，按当前源码 reactor 执行 `mvn -B -ntp -pl feige-bootstrap -am '-Dtest=FlywayBaselineTest' '-Dsurefire.failIfNoSpecifiedTests=false' test`，命令退出码 0，12 个模块全部 `SUCCESS`，`FlywayBaselineTest` 6/6、0 failure/error/skipped，最终为 `BUILD SUCCESS`。该结果只更正 U236 回滚门禁的当前状态，不把先前未捕获退出码的全量 `clean test` 改写为通过，也不替代全量 integration、目标环境或外部渠道验收。S0–S23 继续 `in_progress`。

### 2026-12-04 当前树普通 clean test 收口

在上述定向更正后、且无其它 Maven 测试进程竞争 `target` 时，串行执行 `cd server-v2; mvn -B -ntp clean test`。命令于 03:46:13（Asia/Shanghai）自然结束，退出码 0，12 个 reactor 模块全部 `SUCCESS`，最终 `BUILD SUCCESS`；本次 clean 生成 652 份 Surefire XML，合计 5,064 项，0 failure、0 error、0 skipped，其中 `feige-web` 1,322/1,322、`feige-bootstrap` 334/334、`FlywayBaselineTest` 6/6。完整日志为 `audit-evidence/20261204T-current-clean-test.log`，SHA-256 为 `10133DDBCB42656CDD171F4B3689BDF700B5C2C2AC6BD9C17BBAECFFE173B0B6`。这证明当前树普通单元/组件测试基线通过，不替代 `-Pintegration`、staging/production、真实支付/通知、RabbitMQ 集群、设备、对象存储、告警、跨节点容量或恢复演练；S0–S23 继续 `in_progress`。

### 2026-12-04 S20 Mini 裁决结果闭环

按既有领域终态关闭 S20 最后一项本地产品缺口：复用 `ErrandOrder.disputeStatus`，`RESOLVED` 明确表示“支持用户”，`REJECTED` 明确表示“维持原判”。Mini 跑腿订单页现在向发布者和当前骑手展示履约期或售后期裁决结果；终态不再显示重复申请入口，`OPEN` 仍按处理中禁用重复提交。页面只消费稳定枚举，不新增迁移、接口或第二套争议模型，也不展示管理员自由文本、内部工单和资金细节。OpenAPI 同步补充四值语义与隐私边界，四语文案及契约/页面回归同步更新。

本片定向验证：API contract 47/47、Mini 跑腿订单页 96/96、Mini type-check、`pnpm api:generate`、i18n `verify-all`/build、契约同步与四语 i18n key 门禁均通过。先前隔离 `server-v2` 快照的三条 integration error 经复核属于打包资源缺失：`V2AdminRequiredCellPresenceE2EIT` 缺仓库根 `packages/api-contract/openapi.yaml`，`V2EventBackedE2EIT` 缺 `docker-v2/rabbitmq/definitions.json` 等 Rabbit 拓扑资源；完整仓库中前者 3/3、12 模块 `BUILD SUCCESS`。后者必须在无并行 Maven 清理/覆盖 `target` 时重新取得独立 Surefire 报告，不能仅以容器启动或进程退出码记为通过。

独占重跑已完成：`mvn -B -ntp -Pintegration -Dv2.coverage.module.skip=true -Dtest=V2EventBackedE2EIT -Dsurefire.failIfNoSpecifiedTests=false -pl feige-bootstrap -am test` 在 Testcontainers MySQL 8.4、Redis 7.4 与 RabbitMQ 4.4 上运行 14/14，0 failure/error/skipped；12 模块全部 `SUCCESS`，最终 `BUILD SUCCESS`，Maven 退出码 0。完整控制台证据为 `audit-evidence/20261204T-s20-event-backed-current.log`。该结果证明本地真实 broker、Outbox、消费者、Inbox、幂等与 DLQ 路由，不证明目标 RabbitMQ 集群、集群故障恢复或外部通知渠道送达；定向命令跳过的是 bootstrap 全模块 JaCoCo 门槛，不是测试。

同日一轮共享工作区全量 `mvn -B -ntp -Pintegration clean test` 的 Surefire 子进程自然结束，现存快照为 59 类/283 项、0 failure/error/skipped，但 Maven 最终退出码、reactor 汇总和全部预期测试类均未留下，`V2EventBackedE2EIT` 也不在该快照中。因此该轮只登记为“部分报告无失败”，不得写成全量 integration 通过；本段独占 14/14 结果也不反向改写全量轮结论。

至此已发现的 S0–S23 本地可实现产品切片均已落地；总体状态仍为 `in_progress`，因为真实 staging/production、支付/退款/出款、外部通知送达、目标 RabbitMQ 集群、真机定位/权限/锁屏与后台恢复、对象存储与病毒扫描、告警实际送达、跨节点容量和目标环境恢复演练没有本轮当前有效证据。这些项目只能由对应外部环境验收关闭，不得用本地测试替代。

### 2026-12-04 最终本地验证记录

当前 clean reactor 的普通测试已通过：`mvn -B -ntp clean test`，12 个模块 `BUILD SUCCESS`，证据为 `audit-evidence/20261204T-current-clean-test-final.log`（SHA-256 `42237537C2B606C84C3505A81E3EA37C1EBF4BEC65E8F8E875274A40994DD04B`）。

全量 integration 的唯一错误是 `ErrandRiderFinanceSummaryIT` 找不到 `V114__commerce_claim_request_fingerprint.sql`，同时运行前后源码指纹不稳定，故不能登记为全量通过。重建 reactor 后该 S21 用例独占重跑 1/1、0 failure/error/skipped，12 模块 `BUILD SUCCESS`，证据为 `audit-evidence/20261204T-errand-finance-summary-it-rerun.log`（SHA-256 `6B6508FF1A8EA5284CBFFB497274A4294E28D56577282221E0AAA43C17AFFD5F`）。这确认定向用例通过，不扩大为全量 integration 通过。

`check-docs-index` 与 `check-v2-migrations` 通过；`git diff --check` 的尾随空白属于既有多语 locale 并行改动，本轮未清理。S0–S23 本地可执行切片保持已落地，但计划状态仍为 `in_progress`，直到 staging/production、真实资金渠道、外部通知、目标 RabbitMQ 集群、真机定位权限、对象存储/病毒扫描、告警送达、容量与恢复演练获得当前证据。

### 2026-12-04 当前树全量 integration 最终结果

全量 `mvn -B -ntp -Pintegration clean test` 已自然结束，退出码 1、`BUILD FAILURE`；Bootstrap 723 项，唯一 failure 是 `V2MigrationRehearsalIT.fullRollbackDrillTearsDownAndReinstalls`：classpath rollback 数 241、源码 rollback 目录数 245，差异为第二手 `U242`–`U245`。源码当前 245 条迁移的独占源码 reactor 重跑该类 10/10、0 failure/error/skipped，12 模块 `BUILD SUCCESS`，确认当前树完整 245 迁移回滚/重装通过；但这是窄类复验，不把全量 integration 改写为通过。全量 log SHA-256：`26D5D71E9E0B6402B8D3760441008420C760A44A1961B1AD7795336A1CE15848`，路径 `audit-evidence/20261204T-current-full-integration-rerun.log`。资源差异与全量 clean/复制时共享工作树迁移资源变化一致，但日志不含源码前后指纹，故不声称精准证明并行变更的时序。跑腿专项在该全量 Surefire 集合中均零 failure/error/skip，包括 funds auth 41/41、accept pool 9/9、S18 5/5、S19 2/2、S20 urge 1/1、event-backed 14/14。全量 reactor 仍失败，因此不以这些局部绿结果宣称整体验收通过。

本地已发现且可安全在校园跑腿范围内实施的 S0–S23 产品切片均已落地；跨模块媒体孤儿回收的引用写入/清扫并发安全栅栏仍未实现，扩大清扫可能物理删除仍被引用对象，作为跨模块数据安全阻断保留。真实 staging/production、资金渠道、外部通知、目标 RabbitMQ 集群/恢复、真机定位/后台恢复、生产对象存储/病毒扫描、告警送达、跨节点容量及目标环境恢复演练均无当前证据。总体仍 `in_progress`，不能报告全部完成。

### 2026-12-04 既有全量失败根因收口与最终稳定复验

对后续全量轮（Bootstrap 733 项、3 failures、0 error、0 skipped）逐项最小复现：`V2ConcurrencyGuardIT.concurrentRegistrationHasNoDuplicates` 在独占复跑及三项合并复跑中均为 100/100 HTTP 201；`V2MigrationRehearsalIT.fullRollbackDrillTearsDownAndReinstalls` 在当前资源快照回滚并重装成功。原全量迁移失败发生在长测编译后、运行中源码又新增 V246–V252 的窗口，启动快照 245 与执行时目录 252 不一致，属于共享工作树漂移，不是缺少 U 文件。

唯一持续失败是 `V2VerifiedAuthorE2EIT` 把策略动作目录数量硬编码为 93，而 `BusinessAction` 已合法新增 `secondhand.listing.sold_offline`，接口实际返回 94。测试已改为把响应中的每个 `key` 与 `BusinessAction.values()` 做无序精确集合比对，并同步收紧另一处“至少 93”的弱断言；因此目录漏项、重复项或未知项都会失败，后续新增合法动作也不需手工维护常量。相关两用例 2/2 通过；三个原失败点合并复验 3/3、0 failure/error/skipped，12 模块 `BUILD SUCCESS`。该合并命令显式跳过 Bootstrap JaCoCo 阈值，只用于失败根因复验，不作为覆盖率通过证据。

为取得稳定全量结论，已于 20:25（Asia/Shanghai）在迁移 V/U 各 252、迁移内容指纹 `437657967C74BCE6AC0294D83EF91AEAD4F37858EBFB3FC98AEDE38C3E1319EA` 的快照上启动 `mvn -B -ntp -Pintegration clean test`，原始输出写入 `audit-evidence/20261204T2025-current-full-integration-final.log`。本条仅登记启动条件；最终状态必须等待自然退出、核对 Surefire 与运行后指纹后补写，不能提前记为通过。

### 2026-12-05 当前树 integration 最终复核

前一轮 V252 快照后，当前树全量重跑自然结束，`mvn -B -ntp -Pintegration clean test` 为 152 个 suite、760 项、1 failure、0 error、0 skipped，最终 `BUILD FAILURE`。唯一失败为 `S3BlobStorageIT.uploadedAndProxiedImagesRemainPrivateImmutableSnapshots` 第 150 行：MinIO 签名 GET 期望 200、实际 403；跑腿与二手业务动作矩阵均通过。完整日志 `audit-evidence/20261205T0417-stable-257-full-integration.log`，SHA-256 `A21A069D2F336A047959AF68F92366A481E61735C502AEBBAC67BA4805C2D680`。迁移演练在该轮无失败；后续工作树增加 V258 后，当前 V1..V258/U1..U258 静态门禁通过，`V2MigrationRehearsalIT` 在当前 258 快照 10/10、12 模块 `BUILD SUCCESS`，日志 `audit-evidence/20261205T0806-migration-rehearsal-v258-isolated.log`（SHA-256 `82A8D5028AFC33BBF8CE563FEE1CCF3951F289ABC41199C790807B0784CB9813`）。

唯一全量失败类随后独立重跑为 `S3BlobStorageIT` 3/3、12 模块 `BUILD SUCCESS`，日志 `audit-evidence/20261205T0805-s3-storage-it-isolated.log`（SHA-256 `FF638692C29488A76CC9AC5BCA7EB33CDC64806B6EC91AAA59D4079AC55EA3C2`）；403 未在单类复跑中重现，但根因尚未确定，故不能把独立复跑当作全量绿或把失败归结为环境。当前 docs-index、迁移、contract-sync、setting-consumers、deadline、四语 i18n、metrics contract、low-code style 与 `git diff --check` 均通过。S0–S23 仍为 `in_progress`；真实 staging/production、资金与通知外部渠道、RabbitMQ 集群、真机、对象存储生产配置/扫描、告警送达、跨节点容量和恢复演练没有因此获得验证。

本轮当前树前端冷跑也通过：`pnpm exec turbo run test --force` 7/7 task，无缓存，Mini 227 文件/3,102 tests、Admin 127 文件/1,912 tests、API contract 300、API core 57、UI 58；日志 `audit-evidence/20261205T0816-current-pnpm-test-cold.log`，SHA-256 `B22B7B5CDAB46F4EE6C0ABFB15878B5BD4F37290F5CFCE94ADE8467CC3289819`。`pnpm exec turbo run type-check --force` 9/9 task 成功，包含 Admin build/editor preload 与 Mini WeChat build/type-check；Mini raw package budget pass，主包 2,060,462 bytes（2012.2 KiB）；日志 `audit-evidence/20261205T0820-current-type-check-cold.log`，SHA-256 `833E0D63F50751FA998F85CDC81D6140707553C6EC0731D007EBEC946972E489`。Admin editor route gzip 365.2/500 KB（`check-editor-budget` OK）。这仍是本地证据，不关闭真机/目标环境验收，也不改变后端全量 1 failure 的结论。

### 2026-12-05 S3 间歇 403 定向稳定性复核

按 PowerShell 参数引用修正后，连续三次独立执行 `mvn -B -ntp -Pintegration '-Dv2.coverage.module.skip=true' '-Dtest=S3BlobStorageIT' '-Dsurefire.failIfNoSpecifiedTests=false' test`。每次 `S3BlobStorageIT` 均 3/3，0 failure/error/skipped，12 模块全部 `SUCCESS`、Maven `BUILD SUCCESS`；合计 9/9。原始日志分别为 `audit-evidence/20261205T082920-s3-storage-it-repeat-1.log`（SHA-256 `87326055B131D807D2EE702C02F590FD81FBC099AFCC18B9A731E860377330C5`）、`audit-evidence/20261205T083004-s3-storage-it-repeat-2.log`（`91A7CCCBA095D35D9598C416BFC45E4EF5DAE3F61BFCFEF3D3443FDD1A3409F5`）、`audit-evidence/20261205T083040-s3-storage-it-repeat-3.log`（`99C4807C404F72143526D1E507F48EBF452F15B4A2E7F8454E09038D13027077`）。三轮均未复现 403；因此全量 integration 先前的唯一失败仍未解释，不能把定向 9/9 扩大为全量通过或认定根因已排除。另有两份独立临时 worktree 的 clean 全量 integration 仍在运行，需分别取得自然退出码、完整 Surefire 汇总并核对迁移源码快照后再记最终状态；本轮没有改 S3 生产逻辑。

### 2026-12-06 当前完整工作树全量 integration 收口

在当前完整仓库（非隔离副本）且没有其他 Maven 进程使用本仓库 `target` 时，执行 `cd server-v2; mvn -B -ntp -Pintegration clean test`，于 04:14:37（Asia/Shanghai）自然结束，Maven 退出码 0，12 个 reactor 模块全部 `SUCCESS`，最终 `BUILD SUCCESS`。Bootstrap Surefire 159 suites / 773 tests，0 failure、0 error、0 skipped；JaCoCo bootstrap 模块 coverage check 为 `All coverage checks have been met.` 运行开始和结束时迁移均为 V1..V266、U1..U266；排序后 V/U 文件清单 SHA-256 均为 `93A686FE0B8DD2264A2ED590B65FE606A21C372184686AFC55454A8B743996C7`。完整原始控制台日志为 `audit-evidence/current-tree-full-integration.log`，SHA-256 `7F56C8929CA48A70C6F5EEBC58804128CD8EB2999DAB607BE1DA55B6A5946569`。

该轮覆盖当前跑腿资金授权/敏感读取/收益与提现、发单/接单/报价/评价/骑手申请矩阵、SLA 救援认领、二手来源订单联动、事件通知、媒体退休回收、迁移回滚/重装及其它 V2 集成。Surefire 运行期日志仍包含 Testcontainers/MySQL 生命周期相关 `Connection refused` 与 Hikari 关闭连接警告，测试最终均正常收敛，Maven reactor、JaCoCo 与 Surefire 汇总全部通过。上一节 2026-12-05 的历史全量失败及 S3 三次定向复跑均保留为其各自运行时事实，由本节更新当前完整工作树全量结果。

全量通过未证明真实支付/退款/出款、外部通知送达、目标 RabbitMQ 集群及恢复、真机定位/权限/锁屏恢复、生产对象存储与病毒扫描、告警实际送达、跨节点容量、staging/production 和目标恢复演练。媒体回收集成测试通过也未证明所有业务引用写入与媒体删除租约存在全站事务互斥；仍有普通读取后写入媒体引用的业务路径需要审计并用真实 MySQL 竞争用例验证。该跨模块数据安全缺口未关闭前，不扩展已完成上传未挂单媒体的通用自动清理谓词。S0–S23 保持 `in_progress`。

### 2026-12-06 媒体引用写入与回收认领竞态关闭

新增真实 MySQL 8.4 竞态用例 `MediaRetirementReclaimIT.errandEvidenceAttachmentFencesConcurrentMediaRetirement`，RED 复现旧路径：证据媒体普通读取完成后，回收流程能先退休该媒体，之后证据引用仍能落库。GREEN 将 `JooqErrandEvidenceMedia.requireUsableEvidence` 改为在证据提交事务中 `SELECT ... FOR UPDATE` 锁媒体行。回收认领更新同一行时必须等待，证据提交后再执行引用谓词，最终拒绝退休。该类 22/22、0 failure/error/skipped，12 模块 Maven `BUILD SUCCESS`。

清点全体已发现生产引用写入入口并补齐一致锁序。Forum 内容与评论、二手商品、仲裁举证、骑手资质材料、跑腿证据与交接照片通过媒体访问适配器/媒体证据适配器在同一 UnitOfWork 持行锁；课程资料在 `UnitOfWork` 中先 `assertAttachable` 锁行再插入；二手订单图片快照 `FOR SHARE` 与订单建立事务共用提交；协议发布在 `archiveImages` 中 `FOR UPDATE` 后于同事务写修订引用；活动封面和平台客服二维码在 controller `UnitOfWork` 内锁已批准媒体再保存引用；仲裁旧证据索引 worker 以 UnitOfWork 包裹修复事务，UUID 与 legacy object-key 两种解析都先 `FOR UPDATE`。静态核查未发现 `direct_message.media_id` 当前有生产写入口，回收引用谓词仍保留它来保护历史数据。

联动定向回归：`SecondhandArbitrationChainIT` 3/3、`MediaApplicationTest` 52/52、`ActivityLocationTest` 11/11、`V2AdminOperationControllerTest` 59/59、`V2AdminContactConfigControllerTest` 6/6，全部 0 failure/error/skipped。定向 Maven 命令按仓库设置显式跳过 bootstrap module JaCoCo 阈值，不作为 coverage 通过证据。日志与结论见 `audit-evidence/20261206-media-reference-reclaim-fence.txt` 和相邻三个 `20261206-media-reference-*-targeted.log` 证据文件。

这关闭了已清点生产引用写入路径和媒体删除认领之间的本地竞态缺口，仍保留现有孤儿清理范围。`S0–S23` 不改为整体完成：staging/production、真实资金与通知渠道、目标 RabbitMQ 集群及恢复、真机定位/锁屏恢复、生产对象存储/扫描、告警送达、跨节点容量和恢复演练仍未取得当前证据。本轮发现一条更早启动的 Surefire 子进程仍读取共享 `server-v2/target`，故仅引用已完成独立命令自己的日志与 Surefire 报告，不把共享 target 快照追加进验收结果。

### 2026-12-06 媒体引用写入与回收认领并发栅栏收口

新增真实 MySQL 竞态回归 `MediaRetirementReclaimIT.errandEvidenceAttachmentFencesConcurrentMediaRetirement`。测试通过两个独立事务确定排序：跑腿证据事务先执行媒体资格读取并持有行锁，退休事务随后尝试推进 `media_object`；旧实现 RED 时退休先返回 `true`，媒体已进入回收期，而证据事务之后仍成功插入引用。修复后 `JooqErrandEvidenceMedia.requireUsableEvidence` 在 `UnitOfWork` 事务内使用 `FOR UPDATE`，先完成验证的证据事务持锁至插入提交；退休认领等待后重查引用，返回未退休。完整 `MediaRetirementReclaimIT` 22/22、0 failure/error/skipped，12 模块 reactor `BUILD SUCCESS`，Testcontainers MySQL 8.4；命令显式跳过该定向命令的 bootstrap JaCoCo 模块门槛，不作为 coverage 验收。证据日志 `audit-evidence/20261206-media-reference-retirement-and-projection.log`。

生产引用写入面逐一核对后，补齐同一媒体行锁与提交边界：论坛内容和评论以及二手商品图片由 `JooqMediaAccessAdapter.loadAll` 在写事务内锁定；骑手资质、跑腿阶段证据、交接照片经共享 `JooqErrandEvidenceMedia` 事务锁定；课程资料通过 `assertAttachable` 锁后在 `UnitOfWork` 内插入；二手下单图片快照使用 `FOR SHARE` 并随下单事务提交；协议图片归档使用 `FOR UPDATE` 并随协议发布事务提交；活动封面在活动 API 事务内校验媒体行并写封面；客服二维码在配置保存事务内校验媒体行再保存。二手仲裁媒体索引 worker 现在以 `UnitOfWork` 包裹投影事务，并对 UUID 和旧 object key 两种解析路径都 `FOR UPDATE` 锁住媒体行后写引用。`direct_message.media_id` 当前没有生产写入入口，保留为历史引用面处理。

回归检查：`MediaApplicationTest` 52/52、`ActivityLocationTest` 11/11、`V2AdminOperationControllerTest` 59/59、`V2AdminContactConfigControllerTest` 6/6；相关 `SecondhandArbitrationChainIT` 3/3 与 `MediaRetirementReclaimIT` 22/22，均 0 failure/error/skipped。每个定向 Maven 命令均按仓库要求跳过其 module coverage threshold，不把定向用例宣称为覆盖率证明。日志分别为 `audit-evidence/20261206-media-reference-writer-regressions.log`、`audit-evidence/20261206-media-reference-ui-writer-tests.log` 和 `audit-evidence/20261206-media-reference-retirement-and-projection.log`。`check-docs-index`、`check-v2-migrations`、`git diff --check` 当轮通过。

该修复关闭的是已清点生产引用写入路径与孤儿删除认领之间的本地事务锁竞态。仍未开启“已完成上传但未关联媒体”的自动清理，本切片不改变其策略范围。目标环境资金渠道、通知送达、RabbitMQ 集群/恢复、真机定位与后台恢复、生产对象存储/病毒扫描、告警送达、跨节点容量、staging/production 和恢复演练仍无当前证据；S0–S23 总体仍 `in_progress`。

最新代码复验：独占 `target` 后运行 `mvn -B -ntp -Pintegration -pl feige-bootstrap -am -Dtest=MediaRetirementReclaimIT,SecondhandArbitrationChainIT -Dsurefire.failIfNoSpecifiedTests=false -Dv2.coverage.module.skip=true -Djacoco.skip=true test`，两个真实 MySQL 集成类共 25/25，0 failure/error/skipped，12 模块 `BUILD SUCCESS`。原始日志 `server-v2/audit-evidence/20261206-media-reference-retirement-and-projection-final.log`，SHA-256 `CAF3307C5EE63A3AE5497A811F99C163EE8244A3C87F81AE3138EAE1D46573D4`。此前启动的全量 integration 在无关 `V2DirectMessageActionMatrixIT` 的 TOTP 等待中持续约 54 分钟，因占用共享 `target` 已终止，不能把该不完整运行登记为全量通过。当前定向复验只验证上述媒体切片，JaCoCo 已跳过，不构成全量覆盖率验收。S0–S23 仍为 `in_progress`。

### 2026-12-06 当前 clean Surefire 报告复核

当前 clean Surefire 目录收集到 226 suites / 1,110 tests，0 failure、0 error、0 skipped。`ErrandFundsAuthorizationHttpIT` 41/41，`V2MigrationRehearsalIT` 10/10，`V2SchemaInstallIT` 21/21。JaCoCo integration XML 已生成，当前 V/U 迁移文件各 266 个。Surefire fork 报告在 `System.exit(0)` 后因 shutdown hooks 超过 30 秒被回收，Maven reactor 最终输出与退出码未保留，因此仅记报告集合全绿，不登记全量 Maven `BUILD SUCCESS` 或 JaCoCo check 已通过。详见 `audit-evidence/20261206-current-full-integration-report-review.txt`。计划状态仍为 `in_progress`，staging/production 与资金、通知、目标 RabbitMQ/恢复、真机、生产对象存储/扫描、告警、跨节点容量和目标环境恢复演练仍待外部证据。

当前树前端与静态门禁冷跑补记：前端 test 7/7 Turbo task 成功（API contract 300、API core 57、Mini 3,127、Admin 1,923、UI 58）；type-check/build 9/9 task 成功，Mini 包体门禁通过。全量 Maven Surefire XML 集合 226 suites / 1,110 tests 全绿，但 Maven reactor 最终退出码与 JaCoCo check 控制台结论未捕获。证据文件 `audit-evidence/20261206-current-full-integration-report-review.txt`，前端日志及 SHA-256 记录在同一文件。静态门禁均通过；计划状态保持 `in_progress`，目标环境仍需真实验收证据。

### 2026-12-06 旧隔离 integration 运行收尾状态

2026-12-05 文档记录的两份隔离 clean integration 运行，当前已无活动 Maven 进程，临时 worktree/报告不能还原成两份完整最终结果。该待办关闭为“原运行历史保留、最终状态不可验证”，以当前完整工作树 Surefire 复核作为本地报告集依据；Maven reactor 退出码与 JaCoCo check 仍未捕获，不据此宣告全量 `BUILD SUCCESS`。审计细节见 `audit-evidence/20261206-stale-parallel-integration-runs-review.txt`。

### 2026-12-06 最新集成与发布门禁状态

后续一轮全量 clean integration 捕获 Maven 退出码 1，Bootstrap 159 suites / 774 tests，2 failure、0 error、0 skipped。100 并发注册出现 5 次 Hikari 借连接超时，调节测试专用连接池后两轮各 7/7、注册均为 100/100 HTTP 201。迁移回滚演练的失败涉及构建快照 V/U 各 266 条、工作区源码后增至 268 条，固定 V268 复验 10/10。迁移演练夹具随后统一从 classpath 装载 V/U，并校验两组版本一一配对。失败日志、定向复验、全量跟进与生产清单真实 CIDR 的阻断条件统一记录在[跑腿工程执行文档](../../跑腿工程执行文档-2026-10-13.md)。S0–S23 仍为 `in_progress`。

PC 工作台补充真实 Chromium 冒烟后修复邀约创建成功仍显示前置名单查询错误的问题。订单二手来源行、候选骑手邀约成功回执、邀约待回应状态和 `errand-publish-v1` 页面编辑器模板加载在浏览器中均验证通过，浏览器 2/2；Vitest 52/52、Admin ESLint、type-check 及 Playwright 用例类型检查通过。浏览器 API 使用模拟响应，没有连接 staging。

### 2026-12-07 最新执行状态

末次静态门禁复跑：V2-only 3,822 files、0 hits；schema catalog 275 migrations、0 orphan tables；contract-sync、setting consumers、deadline、metrics contract、low-code style、docs-index 156 files 均通过。V/U 文件在工作树为 275 对连续配对；当前目录无法读取 `.git`/HEAD，`check-v2-migrations` 的 HEAD 链检查退出 1；`check-i18n-keys` 也退出 1，因为 `packages/i18n/src/locales/zh-CN/mini.json` 缺失且检查时 `packages/i18n` 为空。文档更新后的 `git diff --check` 无法执行。没有从历史快照覆盖或重建该目录。完整 staging/production、外部资金/通知、目标 RabbitMQ 集群/恢复、真机、生产对象存储与扫描、告警送达、容量和目标环境恢复演练仍需各自证据。

V274 迁移之前在 classpath 使用过长的 `created_by_migration` 值，MySQL 8.4 实测报 `Data too long for column 'created_by_migration'`。当前迁移名已缩为 `V274__secondhand_subsidy_restore.sql`。`V2MigrationRehearsalIT` 独占 10/10，275 条迁移首装、完整回滚、重装通过，12 模块 `BUILD SUCCESS`。证据为 `audit-evidence/20261207-v275-migration-rehearsal.log`，SHA-256 `6114BF67C759EEBE54DF87FDB25E37177532C634757BB82D92517C9BB3123A47`。

当前全量 `mvn -B -ntp -Pintegration clean test` 的 Surefire 快照为 59 suites、303 tests、0 failures、1 error、0 skipped。错误在 `LedgerSecondhandCampaignSubsidyAccountingIT.disbursesOnlyToTheOrderSchoolSellerWalletWithinTheSubsidyBalance`，重复同键 200 分拨款时账户仅剩 100 分。该类独占复跑 2/2、12 模块 `BUILD SUCCESS`，未复现；没有把它当作根因已关闭。全量原始日志末尾缺少 Maven reactor summary 与 `BUILD SUCCESS/FAILURE`，包装脚本虽记录 `MAVEN_EXIT_CODE=0`，不据此认定全量通过，JaCoCo check 也未得到可核验终态。原始日志 SHA-256 为 `6B0324DC1FD27FBA8DC8C871F8B335986044493763141C5C00300B71A264A046`。

本轮已执行的跑腿核心 integration 报告均通过，包括订单交接与退款、救援与 SLA、来源并发、资金授权、骑手收益、敏感读取、提现关闭/归属，以及 S18/S19/S20 HTTP 回归。其逐类计数和全量边界写在[跑腿工程执行文档](../../跑腿工程执行文档-2026-10-13.md)。S0–S23 仍为 `in_progress`，直到全量/目标环境证据和各项外部验收闭环。
