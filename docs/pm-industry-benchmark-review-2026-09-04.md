# 肥哥校园 PM 行业对标审查（2026-09-04）

> 审查口径：以当前仓库源码、Controller、Service、管理端 Vue 页面、小程序页面和 API 模块为事实来源。README、交接文档和测试 mock 只作为线索，不作为“已上线能力”证据。

## 1. 结论

肥哥校园已经不是单一论坛，而是“校园内容社区 + 校园服务交易 + 教务工具 + 运营后台 + 页面编辑器”的综合平台。当前产品广度接近成熟 MVP/早期商业化版本，核心短板不是继续增加页面，而是把每条关键链路做成可验证、可追踪、可回滚的闭环。

当前 PM 成熟度建议：**功能广度 8/10，核心闭环 6/10，信任与风控 6/10，运营能力 6/10，数据能力 4/10，端到端体验 6/10**。这不是发布分数；真实供应商、数据库、中间件和真机验收仍需单独完成。

## 2. 真实功能地图

| 业务域 | 当前代码中确实存在的能力 | 前端入口 | PM 结论 |
|---|---|---|---|
| 身份与校园身份 | 微信/手机号登录、RSA 密码登录、JWT 刷新、管理员 TOTP、学校切换、学生认证、用户资料、关注/粉丝、等级/VIP/勋章 | 小程序 `pages/login`、`pages/mine`、`pages/edit-profile`；后台 `views/login`、`views/users` | 基础身份体系完整；需要把“学校身份”升级为权限、推荐和风控的统一主键 |
| 内容社区 | 发帖、图片/视频、匿名、板块、话题、详情、评论/楼中楼、点赞、收藏、转发、投票、悬赏、举报、敏感词、热帖、搜索、作者主页 | 小程序首页、发布、详情、搜索、板块、投票；后台内容/评论/审核/板块/举报 | 使用频率最高的主链路；推荐、治理、创作者成长和内容质量仍不成闭环 |
| 社交与通知 | 私聊、聊天列表、WebSocket、提醒、免打扰、系统通知、内容互动提醒 | 小程序 `pages/chat`、`chat-list`、`message`、`notification`；后台提醒/监控 | 有实时能力但缺少消息可靠投递、已读一致性、举报拉黑和会话治理指标 |
| 活动与组局 | 活动创建、公开列表、详情、报名、参与者、状态、组局发布/搜索/加入/退出/管理 | 小程序活动/party 分包；后台 `business/activity.vue`、`party.vue`、`signup.vue` | 具备校园活动基础闭环；需要容量、候补、签到、提醒、复盘和组织者工具 |
| 跑腿与任务单 | 发布任务、接单、指派、完成、取消、申诉、骑手申请/审核/封禁、收入、提现 | 小程序 `package_errand`；后台 `errand.vue`、`rider.vue`、`task-order.vue`、`wallet.vue` | 交易风险最高的域；需要履约证据、超时规则、仲裁 SLA 和资金对账 |
| 二手交易 | 发布商品、列表/详情、收藏、私聊、报价、订单、支付、托管、收货、退款、仲裁、信用 | 小程序 `package_trade`；后台 `secondhand.vue`、支付/钱包 | 已有交易骨架；距离可规模化市场还缺 KYC、物流证据、自动结算和反欺诈 |
| 支付与钱包 | 充值、VIP、打赏、二手支付、跑腿收入、提现、退款、微信/TianQue 通道、回调、补偿、账本 | 小程序充值/支付/交易页；后台支付/钱包/支付配置 | 已有金额与幂等加固；必须用真实 sandbox 完成 provider 级验收后才能承诺资金安全 |
| 积分与激励 | 签到、打卡、积分流水、积分兑换、抽奖、七日互动、奖励、排行榜、勋章 | 小程序签到/兑换/抽奖/奖励；后台对应业务页 | 激励组件多但规则解释、预算、反作弊、过期和 ROI 不够透明 |
| 教务工具 | 账号加密、课程导入、课表、成绩、考试/题目、课程评价、课程提醒 | 小程序 `package_schedule`；后台课程/考试/评价 | 工具价值明确；需要稳定适配器、冲突检测、离线缓存和数据授权生命周期 |
| 评分体系 | 评分对象分类、对象列表/详情、评分、点赞/点踩、评价聚合、分享海报 | 小程序 `package_rating`；后台 `rating.vue` | 适合课程/校园服务；需要防刷、申诉、可信样本和评分解释 |
| AI/RAG | AI token、AI 搜索、流式对话、Coze、RAG 文档/数据集、内容审核 | 小程序 AI 分包；后台 AI/RAG 页面 | 技术入口存在；需要引用溯源、预算、敏感数据隔离和人工升级 |
| 运营内容 | 公告、广告、多广告、福利、二维码、运营配置、维护页、隐私政策 | 小程序多入口；后台公告、广告、配置、装修 | 运营素材多；需要发布审批、版本、灰度、频控和效果归因 |
| 页面编辑器 | schema、组件注册、拖拽、属性面板、预览、草稿、发布、富文本、链接选择 | 后台 `page-builder/*`；小程序 dynamic renderer 50+ blocks | 这是核心差异化能力；必须消灭静态 mock、断链和发布不可回滚问题 |
| 后台治理 | 用户、角色、学校、认证、内容审核、举报、敏感词、徽章、活动、交易、支付、监控、日志 | Admin 全部 `views/*` | 页面覆盖面广；RBAC、双人审批、审计和批量操作仍需产品化 |
| 数据与平台 | Dashboard、趋势、板块分布、埋点、Redis、ES、RabbitMQ、Docker/K8s、Nginx、备份 | 后台 dashboard/analysis/monitor；部署目录 | 有技术组件但数据产品尚未形成“指标定义—看板—行动—复盘”闭环 |

## 3. 逐域 PM 审查与行业领先优化

### 3.1 身份、学校与信任

**当前能力**：登录、刷新、TOTP、学校切换、认证、角色、VIP 和用户资料均有代码入口。JWT school claim、学校加密配置和缓存隔离已得到加强。

**主要缺口**：学校是多个接口的隐式参数；用户身份、学生认证、骑手 KYC、交易信用没有统一的信任等级。注销、换校、设备变更后的会话和风险策略仍需要产品规则，而不只是技术清理缓存。

**行业领先方案**：

- 建立 `Identity Profile`：账号、学校、认证状态、设备、风险等级、隐私同意版本统一建模。
- 登录后显示“当前学校”和数据边界；换校采用二次确认，明确哪些内容、订单、课表会保留或隐藏。
- 高风险动作启用 step-up authentication：提现、改手机号、管理员配置、批量审核必须 TOTP/设备确认。
- 建立账号中心：活跃设备、登录历史、强制下线、隐私导出、注销冷静期、申诉入口。
- KPI：认证通过率 >95%，误拦截率 <1%，账号接管事件 0，学校边界越权 0，注销请求 7 天内完成。

### 3.2 内容社区与创作者生态

**当前能力**：发帖、媒体、匿名、板块、话题、评论、互动、投票、举报、审核、热帖和搜索链路齐全。

**主要缺口**：当前更像“功能集合”，缺少首页信息架构、推荐解释、创作者反馈和内容治理闭环。帖子状态、举报处理、敏感词、AI 审核和人工复核需要统一事件模型。

**行业领先方案**：

- 首页采用“关注/校园/热榜/最新”分层，并支持按学校、板块和内容类型过滤。
- 推荐系统从规则起步：新鲜度、互动质量、负反馈、作者多样性、学校边界均可解释；严禁只按点赞排序。
- 创作者工作台：草稿、定时发布、数据、违规原因、申诉、内容修改建议和成长任务。
- 举报处理中心采用队列、优先级、SLA、证据快照、处置动作和申诉状态；内容删除必须可审计。
- 媒体上传增加压缩、敏感图片检测、转码状态、断点重试、CDN 命中率和失败重试。
- KPI：首屏内容成功率 >99.5%，举报首响 <2 小时，误杀率 <1%，D7 留存提升 20%，内容发布失败率 <1%。

### 3.3 私聊、实时通知与社交关系

**当前能力**：Chat Controller、WebSocket handler、消息列表、提醒和免打扰均存在。

**主要缺口**：实时通道和数据库消息的一致性、离线补偿、消息去重、拉黑/举报、敏感词和多端已读仍需端到端定义。

**行业领先方案**：

- 消息采用 `messageId + conversationId + sequence`，服务端持久化后再推送；客户端按 sequence 补洞。
- WebSocket 断线重连使用指数退避和最后序号同步，禁止只依赖“连接成功”状态。
- 会话级拉黑、举报、陌生人消息请求、敏感内容拦截和管理员留痕必须统一。
- 通知中心分为互动、交易、系统、教务、营销，允许按类别关闭，并支持深链校验。
- KPI：消息送达率 >99.9%，重复消息率 <0.01%，断线恢复 <5 秒，未读数最终一致 <10 秒。

### 3.4 活动、报名与组局

**当前能力**：活动列表/详情/报名/参与者、活动状态、组局列表/搜索/加入/退出/管理已接入前后端。

**主要缺口**：缺少候补队列、报名条件、容量并发、签到核销、活动提醒、组织者协作、取消赔付和活动复盘。活动与学校边界必须由服务端统一决定。

**行业领先方案**：

- 活动状态机：草稿 → 待审核 → 已发布 → 报名中 → 已满/候补 → 进行中 → 已结束 → 已归档/已取消。
- 报名采用幂等键和容量 CAS；满员进入候补，取消后按顺序自动递补并通知。
- 组织者工具：报名字段、二维码签到、批量导出、公告、协作者、现场异常登记。
- 报名页显示时间、地点、名额、费用、隐私用途、取消规则和联系人；结束活动不可报名。
- KPI：报名成功率 >99%，容量超卖 0，签到率可测，活动取消通知覆盖率 100%，组织者处理时长下降 50%。

### 3.5 跑腿与任务履约

**当前能力**：任务发布、接单、指派、完成、取消、申诉、骑手审核/封禁、收入和提现存在，服务层已加入 CAS、状态和金额校验。

**主要缺口**：履约证据和异常处理不足；任务超时、改价、追加费用、骑手爽约、收货争议、保险和仲裁规则尚未产品化。

**行业领先方案**：

- 明确定义订单状态机和可执行动作，所有转移记录操作者、时间、原因和证据。
- 发布时生成结构化地点、时间窗、物品类型、重量和风险标签；敏感任务进入人工审核。
- 履约证据中心支持接单、到达、取件、送达的时间/定位/图片/签名证据，隐私最小化保存。
- 超时自动提醒、自动取消或赔付；争议进入 SLA 队列，支持双方证据和仲裁模板。
- 骑手侧提供收益明细、冻结/可提现余额、违规申诉和培训认证。
- KPI：按时完成率 >95%，争议率 <0.5%，错误打款 0，提现 T+1 成功率 >99%，仲裁首响 <2 小时。

### 3.6 二手交易与信任托管

**当前能力**：商品、私聊、报价、订单、支付、托管、收货、退款、仲裁、后台资金和状态管理已经形成骨架。

**主要缺口**：缺少卖家身份与商品风险分级、物流/面交证据、自动收货倒计时、逆向物流、争议责任判定和反欺诈策略。

**行业领先方案**：

- 商品发布增加类目属性、成色、瑕疵、序列号脱敏、禁售词和图片一致性校验。
- 订单状态机：待支付 → 托管中 → 待发货 → 运输中 → 待收货 → 已完成 → 退款/仲裁；每一步有超时策略。
- 面交生成一次性核销码；物流绑定运单事件；收货倒计时和自动放款规则透明展示。
- 对高价值、异常价格、频繁改价、同设备多账号和异常退款建立风险评分与人工复核。
- KPI：欺诈损失率 <0.3%，争议率 <1%，托管账实相符 100%，退款按 SLA 完成率 >95%。

### 3.7 支付、退款、提现与财务对账

**当前能力**：充值、VIP、打赏、交易支付、退款、提现、Provider callback、RabbitMQ 消费、幂等标记、金额/币种/订单绑定校验已经存在。

**主要缺口**：当前主要是代码级防护，仍缺真实 provider sandbox、商户日对账、差错工单、资金冻结解释和完整双录账本。外部回调与本地状态机的最终一致性必须通过真实环境验证。

**行业领先方案**：

- 订单、支付尝试、退款、转账、账本分离建模；每笔钱都有唯一业务幂等键和不可变流水。
- 引入 outbox/inbox：业务事务写本地事件，可靠投递；回调只允许合法状态单向推进。
- 每日自动对账 provider、支付表、钱包流水、业务订单，差异生成不可删除工单并告警。
- 提现采用风控分层、人工复核阈值、冻结余额、批次/明细号、失败补偿和重试上限。
- 所有金额使用 decimal，货币、税费、手续费、退款原因和舍入规则对用户可见。
- KPI：重复入账 0，回调幂等 100%，对账差异 0，退款 T+1 完成率 >95%，支付 P95 <800ms。

### 3.8 签到、积分、兑换、抽奖和勋章

**当前能力**：签到/打卡、积分流水、兑换、抽奖、七日互动、奖励、排行榜、勋章和后台配置均有入口。

**主要缺口**：激励规则多而分散，用户不清楚如何获得/消耗/过期；缺少预算台账、反作弊、活动实验和成本收益分析。

**行业领先方案**：

- 建立统一规则中心：事件、奖励、上限、冷却、过期、撤销和审计均配置化。
- 用户侧展示积分账本、预计到账、冻结、过期提醒、兑换失败原因和规则版本。
- 抽奖采用可验证批次、奖池预算、概率公示、库存 CAS、未成年限制和结果审计。
- 反作弊关注设备、IP、行为速度、账号关系和异常群体，不以单一字段封禁。
- KPI：激励成本/活跃用户、兑换成功率 >99%、异常奖励追回率 100%、D7 留存提升可归因。

### 3.9 课程、课表、成绩与考试

**当前能力**：教务账号加密、课程导入、课表、成绩、题目/考试、课程评价和提醒页面已存在。

**主要缺口**：教务系统适配容易受学校差异影响；后台课程管理、用户个人课程和全校课程的边界必须明确。课表冲突、临时调课、成绩授权和离线可用性不足。

**行业领先方案**：

- 以学校为适配器，每个适配器有版本、健康检查、字段映射和降级提示；禁止把某校字段写死到通用域模型。
- 课表支持周视图、冲突检测、调课变更、考试日历、ICS 导出和本地离线缓存。
- 教务凭证使用最小权限、加密轮换、主动删除和访问审计；成绩默认不上传到公共内容域。
- 课程评价提供样本量、时间范围、异常评分提示和申诉入口。
- KPI：课表同步成功率 >99%，冲突识别准确率 >99%，教务凭证泄露 0，适配新学校周期 <2 周。

### 3.10 评分与口碑

**当前能力**：对象分类、对象列表/详情、评分、点赞/点踩、聚合和分享海报均有组件和页面。

**主要缺口**：评分可信度、样本量、时间衰减、刷分检测和商家/教师申诉还不够强；前端响应结构必须持续与 `{list,total}` 等真实契约对齐。

**行业领先方案**：

- 展示平均分同时展示样本量、时间范围、分布和可信度；小样本使用贝叶斯/置信区间修正。
- 评分只有在真实消费/选课/参与事件后开放，限制重复评分并允许编辑历史评价。
- 异常检测结合设备、速度、关系图和文本相似度；冻结评分而不是静默删除。
- 被评价方只能申诉事实错误，不能删除负面评价；申诉结果和证据留痕。
- KPI：有效评分占比 >98%，异常评分识别率持续监测，评分投诉 48 小时内闭环。

### 3.11 AI 与 RAG

**当前能力**：AI token、AI 搜索、流式对话、Coze、RAG 数据集和文档上传、内容审核均有 Controller/Service/页面。

**主要缺口**：模型答案可信度、引用、学校/角色隔离、token 成本、敏感信息、人工升级和数据删除链路还不完整。

**行业领先方案**：

- 每个答案提供来源、更新时间、检索范围和“不确定”标签；无来源时明确说明。
- dataset 按学校、角色、业务域隔离，上传/删除/重建索引均审计；文档使用版本和生命周期。
- 建立 token 预算、限流、超时、熔断、模型降级和按用户/学校/功能的成本归因。
- 对隐私、考试答案、医疗/法律等高风险问题使用策略拦截并转人工或官方渠道。
- KPI：有引用答案占比 >95%，幻觉反馈率持续下降，单用户月成本可控，敏感数据外泄 0。

### 3.12 公告、广告与运营配置

**当前能力**：公告、广告、多广告、福利、二维码、配置、维护页和隐私政策有管理入口与小程序页面。

**主要缺口**：公告状态、草稿、发布、下架、定时、学校范围、广告频控和效果归因需要统一运营模型。

**行业领先方案**：

- 运营内容状态机：草稿 → 审核中 → 已发布 → 定时 → 已下线 → 已归档；发布前预览目标学校和终端。
- 广告支持人群、频次、预算、投放时段、素材版本、点击/转化和自动停投规则。
- 配置变更采用版本、审批、灰度、回滚和变更 diff；敏感配置禁止明文展示。
- 公告和广告都必须有学校租户边界，公共内容只能显式标记为全局。
- KPI：发布成功率 >99.9%，运营误发布 0，广告频控命中率可解释，配置回滚 <2 分钟。

### 3.13 PageBuilder 与动态组件平台

**当前能力**：管理端有 schema、组件注册、拖拽排序、属性面板、预览、保存、发布、富文本和链接选择；小程序有 50+ 动态 renderer。

**主要缺口**：动态业务组件与真实 API 的契约、错误可见性、权限、路由、版本回滚和发布同步仍是最大产品风险。历史审查已经发现组件参数、详情路由、响应形状、公告/活动状态和部分静态 mock 断链。

**行业领先方案**：

- 每个 block 必须声明 `schemaVersion、dataSource、requiredPermission、emptyState、errorState、analyticsEvents`。
- 发布流程固定为草稿 → 校验失败/通过 → 预览 → 审批 → 灰度 → 全量 → 可回滚；发布包保存 schema、资源和依赖版本。
- 编辑器显示数据源健康、字段映射、学校范围、缓存 TTL 和最后同步时间；接口失败不能伪装成“暂无数据”。
- 组件 registry 自动生成前端类型、链接白名单和端到端契约测试；禁止静态业务 mock 进入生产 renderer。
- 发布前自动检查：未知 block、未注册路由、无权限接口、必填字段、危险 HTML、图片域名、包体积和可访问性。
- KPI：组件契约通过率 100%，发布可回滚 <2 分钟，渲染错误可观测率 100%，关键 block E2E 通过率 100%。

#### 3.13.1 编辑器专项 PM 审查：当前可用性边界

**已核实的编辑能力**：`editor.vue`、`usePageEditor.ts`、`PropsPanel.vue`、`ListEditor` 和 registry 已提供拖拽排序、复制/删除/隐藏、属性编辑、模板、撤销/重做、自动保存、手动保存、预览和发布入口；组件注册表与小程序 renderer map 也已覆盖基础、媒体、布局和业务 block。

**P0 产品风险**：

- 编辑器画布使用 `block-renderers.vue` 的后台预览实现，而小程序使用独立的 50+ renderer；两套实现的单位、默认值、交互和数据源并非同一运行时。编辑器里显示“可用”不能证明小程序真实可用。
- 后台 renderer 中仍有明显演示数据路径，例如钱包余额、商品、二手、组局、活动报名、课程表和排行使用固定文案/固定数字；这会让运营误判页面已接入真实业务。
- `handleSave`/`ensureSaved` 只持久化 `JSON.stringify(blocks)`，未在客户端或服务端强制校验 `schemaVersion`、未知 block、必填字段、数据源、权限、路由白名单、资源域名和包体积。当前 `PageSchema.version` 还是可选字段。
- 发布按钮直接调用发布接口；没有审批人、变更 diff、灰度目标、发布批次、预发布环境、回滚版本选择和发布后健康检查。`goBack` 也没有统一的未保存离开拦截。
- 自动保存失败只写 `console.warn`，没有失败状态、重试队列、冲突检测、操作者提示或服务端版本号；多人同时编辑可能出现最后写入覆盖。
- 页面背景色等页面级设置与 block schema 分离，无法完整纳入版本 diff、导入导出和回滚包；复制/模板应用没有资源依赖清单。

**行业领先改造**：

1. 建立单一 schema 契约：`PageSchema` 必须包含 `schemaVersion、pageId、schoolScope、blocks、dataSources、requiredPermissions、assets、analyticsEvents`；保存和发布都执行同一份 JSON Schema 校验，错误定位到 block 与字段。
2. 让 Admin 预览直接复用共享 renderer 适配层；后台只注入 mock provider，并在画布上明确标识“预览数据”，禁止固定金额、固定订单和固定用户数据伪装成线上结果。
3. 为每个 block 建立状态面板：数据源健康、最近同步、缓存 TTL、权限、空态、错误态、重试动作和降级策略；发布前生成组件契约报告。
4. 发布流程改为草稿 → 校验 → 预览快照 → 双人审批 → 灰度学校/人群 → 全量 → 健康检查 → 可回滚；每个发布包保存 schema、资源 hash、依赖版本、操作者和 traceId。
5. 引入乐观锁 `version/etag`、编辑会话心跳和冲突合并；自动保存失败必须进入可见的“待重试”状态，离开页面前必须阻止丢失编辑。
6. 建立模板与资产治理：模板有 owner、适用端、学校范围、版本、弃用时间和迁移脚本；图片/视频/富文本通过统一资产库、压缩、审核和 CDN 域名白名单。

**编辑器验收门槛**：

| 场景 | 当前判定 | 领先标准 |
|---|---|---|
| 新增/复制/排序/隐藏 | 已有 UI 与单元测试 | 操作、撤销、刷新恢复、键盘操作和审计记录全部一致 |
| 属性编辑 | 已支持多种控件 | 非法值即时阻止；字段错误定位；默认值与小程序一致 |
| 预览 | 可预览但含演示数据 | 真实 API 契约或明确 mock 标识；关键动作可模拟成功/失败/权限不足 |
| 保存 | 有自动保存和手动保存 | 版本冲突可检测；失败可重试；离开页面不丢数据 |
| 发布 | 有发布接口 | 审批、灰度、健康检查、回滚和发布后通知完整闭环 |
| 多校运营 | 服务端有学校过滤 | 编辑器显示租户范围，不能将学校 A 的数据源发布到学校 B |

#### 3.13.2 小程序专项 PM 审查：动态页与分包运行链路

**已核实的运行能力**：`pages/dynamic/index.vue` 负责拉取已发布 schema、解析 block、加载 post-list、处理倒计时、标签状态、加载中/空态/失败重试；`rendererMap.ts` 使用异步组件映射并提供 `UnknownBlock`；`app.config.ts` 已配置主包、7 个分包、分包预加载和 Skyline 渲染器。

**P0 产品风险**：

- 动态页只对 schema 做 `JSON.parse`，没有版本迁移、字段默认值补全、未知字段告警或 block 级隔离。一个异常 block 可能导致整页不可用，未知 block 目前只显示“未知组件”，没有运营告警和替代内容。
- 父页面只批量加载 `post-list`；`errand-list`、`activity-signup-list`、`exchange-grid`、`rating-card`、`secondhand-list`、`party-list`、`wallet-card`、`schedule-table` 等 renderer 各自 `onMounted` 请求 API。多个同类 block 会产生重复请求，形成 N+1、重复 loading 和缓存不一致。
- 多个 renderer 在请求失败时把数据置为空列表，用户看到的是“暂无活动/暂无商品/暂无订单”，无法区分真实空数据、权限不足、网络失败和服务端故障；错误事件也没有统一上报。
- `props` 仍大量使用 `Record<string, unknown>`、局部接口和 `any` 兼容，registry 的属性定义没有自动生成前端类型；后台可配置字段与小程序实际消费字段存在漂移风险。
- 业务 block 的点击链路、登录态、学校范围和权限不统一。例如报名组件直接从本地 `userInfo` 读取昵称并提交空手机号；部分跳转由固定路径拼接，无法由发布前路由检查保证存在。
- 动态页只使用 `pageKey` 获取发布内容，未明确返回 schema 版本、发布日期、灰度命中、缓存年龄和发布批次；无法解释用户为何看到旧页面，也无法快速回滚单一 block。
- 分包预加载以首页一次性预加载跑腿和交易为主，但没有基于真实访问漏斗、网络类型、包体积和失败率动态调优；预加载失败后的按需加载体验没有统一指标。
- 真机能力边界仍未完成证据闭环：位置、相册、视频、支付、WebSocket、分享、webview、隐私授权、暗色模式和 Skyline 渲染差异需要设备级验证，不能以 Vitest 代替。

**行业领先改造**：

1. 在服务端返回 `PageSchemaEnvelope`：包含 `schemaVersion、releaseId、schoolScope、expiresAt、staleWhileRevalidate、requiredPermissions、degradedBlocks`；小程序按版本迁移后再渲染。
2. 建立页面级数据协调器：按 `dataSource + query + schoolId + auth fingerprint` 去重请求、共享缓存、统一 loading/error/retry，renderer 只负责展示和动作。
3. 每个 block 实现四态模型：loading、success、empty、error；错误态必须显示可理解的文案、重试入口和事件编号，禁止用空数组静默掩盖 403/404/5xx。
4. 由 schema registry 生成 Admin props 类型、小程序 props 类型、路由白名单、权限清单和契约测试；发布前阻断未注册 block、缺少 renderer、未知字段和不存在的页面路径。
5. 所有写操作统一走领域 command：报名、兑换、签到、钱包和交易必须校验登录态、学校、幂等键和服务端状态；组件只展示服务端返回的最终状态。
6. 为动态页增加可观测性：首屏耗时、每 block 请求耗时、错误码、重试次数、未知 block、缓存命中率、分包下载耗时和发布版本都进入统一事件模型。
7. 以访问数据重做分包策略：首屏只保留高频核心依赖，其余按用户意图预加载；对弱网、低端机、包下载失败和版本回滚设置降级页和离线缓存。
8. 建立真机验收矩阵：至少覆盖 iOS/Android 主流微信版本、弱网、未登录/已登录、不同学校、深色模式、无障碍字号和低内存场景。

**小程序 block 级验收矩阵**：

| Block 类别 | 真实数据要求 | 必测交互 | 失败时必须呈现 | 领先 KPI |
|---|---|---|---|---|
| 内容/公告/搜索 | 服务端列表、学校范围、缓存时间 | 进入详情、搜索、刷新 | 无权限/网络错误/重试 | 首屏成功率 >99.5%，P95 <2s |
| 活动/组局 | 状态、容量、报名状态、截止时间 | 报名、取消、详情、分享 | 已满/已结束/重复报名 | 超卖 0，报名幂等 100% |
| 跑腿/二手 | 订单状态、金额、卖家/骑手身份 | 下单、支付、收货、申诉 | 风控拦截、支付失败、争议入口 | 关键动作错误可见率 100% |
| 钱包/积分/兑换 | 账本余额、冻结额、库存、流水号 | 提现、兑换、查看明细 | 余额不足、库存不足、审核中 | 金额展示与账本一致 100% |
| 课表/评分 | 用户授权数据、时间版本、样本量 | 周切换、冲突查看、评分投诉 | 凭证过期、数据过期、无样本 | 凭证泄露 0、冲突识别 >99% |
| AI/分享/广告 | 权限、来源、预算、频控 | 流式问答、分享、点击 | 无来源、超预算、频控命中 | 引用答案 >95%，成本可归因 |

**小程序体验验收清单**：启动、登录、切换学校、首页动态页、内容发布、活动报名、二手支付、跑腿接单、钱包提现、课表同步、AI 问答、消息 WebSocket、分享回流、隐私授权、位置授权、媒体上传、弱网重试和版本升级必须分别记录成功率、耗时、错误码和可恢复性。任何一项只能依靠页面截图或 mock 通过，都不能标记为“已上线”。

### 3.14 管理后台与治理工作台

**当前能力**：用户、角色、学校、认证、内容、评论、举报、敏感词、徽章、活动、跑腿、二手、支付、VIP、广告、公告、配置和监控页面齐全。

**主要缺口**：部分页面曾经使用公共接口、错误 API 或仅提示成功；后台“有页面”不等于“有可用治理能力”。RBAC 资源粒度、双人审批、批量操作、审计和操作回放需要统一。

**行业领先方案**：

- RBAC 从角色升级为资源/动作/学校范围三元组，支持临时授权和到期回收。
- 资金、封禁、批量删除、敏感词发布、页面发布、学校配置等高风险动作启用双人审批。
- 所有列表支持筛选、保存视图、批量动作、导出脱敏、失败重试和操作结果明细。
- 审计记录操作者、租户、请求、前后值、原因、审批人、traceId 和证据快照，禁止修改/删除。
- KPI：权限越权 0，关键操作审计覆盖率 100%，后台任务失败可重试率 100%，人工处理时长下降 50%。

### 3.15 数据、指标与增长

**当前能力**：Dashboard 统计、趋势、板块分布、Analytics 埋点和监控页面存在。

**主要缺口**：指标定义、事件 schema、漏斗、留存、分群、实验和收入/成本归因尚未形成统一数据产品。只写 Redis list 或 Map 字符串不能支撑经营分析。

**行业领先方案**：

- 统一事件：`eventId、eventName、actorId、schoolId、occurredAt、properties、consentVersion、traceId`。
- 建立指标字典：DAU/WAU、D1/D7、发帖→互动→关注、报名到场、支付成功、退款率、争议率、提现成功率。
- 所有看板显示口径、时间范围、数据延迟、样本和更新时间；支持按学校、版本、渠道和人群切片。
- 建立实验平台：推荐排序、活动提醒、激励规则和编辑器模板均可 A/B 测试，并记录护栏指标。
- KPI：核心事件完整率 >99%，看板延迟 <15 分钟，漏斗口径争议 0，实验结论可复现。

### 3.16 平台可靠性、合规与迁移治理

**当前能力**：Java 21/Spring Boot 3.5、Taro/Vue3、MySQL/Redis/ES/RabbitMQ、Docker/K8s、Flyway、Nginx、备份和安全门禁均已配置。

**主要缺口**：真实中间件、真实支付供应商、数据库 dry-run/rollback、真机和生产构建仍需外部证据；Node/pnpm 运行基线、历史迁移兼容性和 ESLint warning backlog 需要收敛。

**行业领先方案**：

- 固定 CI 工具链：Node 22 LTS、pnpm 10、Java 21、锁文件冻结安装；构建机与开发机禁止使用不同 Node 大版本替代证据。
- Flyway 每个版本提供前置检查、执行耗时、锁影响、回滚/前滚方案和旧数据校验；生产迁移必须有备份和演练记录。
- SLO：API 可用性 99.9%、关键支付/订单 99.99%；定义 RPO ≤5 分钟、RTO ≤30 分钟并定期演练。
- 依赖服务全部提供健康、超时、熔断、降级和告警；ES 非核心时不得阻塞主交易链路。
- 供应商凭据、学校教务凭据和 PII 最小化保存；定义访问审计、保留期限、导出、删除和泄露响应流程。
- KPI：P95/P99、错误预算、恢复演练成功率 100%，备份恢复可验证，严重漏洞修复 SLA <7 天。

## 4. 跨端和编辑器验收矩阵

| 核心旅程 | 管理端应有 | 小程序应有 | 服务端必须保证 | 验收标准 |
|---|---|---|---|---|
| 发帖 | 内容审核、失败重试、状态查询 | 编辑、媒体上传、草稿、发布结果 | 内容/学校/权限校验，幂等 | 图片/视频各一条真实链路 E2E，失败可恢复 |
| 活动报名 | 活动配置、容量、参与者、签到 | 列表、详情、报名、取消、提醒 | 学校边界、状态、容量 CAS、重复报名幂等 | 并发 100 次报名不超卖，结束活动不可报名 |
| 二手交易 | 商品、订单、托管、仲裁、对账 | 商品、聊天、下单、支付、收货、退款 | 金额由服务端计算，托管和状态机 | 重复支付/退款/回调不重复记账 |
| 跑腿履约 | 订单、骑手、申诉、提现 | 发布、接单、轨迹、完成、申诉 | 状态 CAS、证据、结算、补偿 | 超时/取消/争议每条都有明确结果 |
| 页面发布 | schema 校验、预览、审批、灰度、回滚 | renderer、错误态、权限态、版本 | 版本、学校范围、发布原子性 | 任意 block 可回滚到上一版本 |
| AI 问答 | 数据集、成本、审核、反馈 | 流式问答、引用、反馈、人工升级 | 权限、限流、预算、审计 | 无来源答案明确降级，不泄露跨校数据 |

## 5. 90 天优先级路线

### P0：0-30 天，先保证可信闭环

1. 完成支付 provider sandbox：支付成功、退款成功、提现成功重复回调、异常重试、对账差异。
2. 完成 MySQL V1-V28 全新迁移、旧库迁移、备份恢复和 V28 rollback 演练。
3. 为 PageBuilder 组件生成契约清单，删除生产 renderer 静态 mock，补齐错误态、权限态和版本回滚。
4. 为活动、二手、跑腿统一状态机和学校边界，补并发、超时、取消、争议和幂等 E2E。
5. CI 固定 Node 22/pnpm 10，完成 Admin Playwright 和小程序构建/真机 smoke。

### P1：31-60 天，建立增长和治理能力

1. 上线内容治理队列、申诉、创作者工作台和推荐解释。
2. 上线交易信任中心：KYC、证据、信用、风控评分、仲裁 SLA、财务对账。
3. 上线活动组织者工作台、候补、签到、提醒和复盘。
4. 上线统一事件模型、指标字典、留存/漏斗/收入看板和实验框架。
5. 后台 RBAC 资源化、双人审批、审计导出和批量任务中心。

### P2：61-90 天，形成差异化壁垒

1. PageBuilder 组件市场、模板版本、灰度、租户级主题和自动兼容检查。
2. AI/RAG 引用溯源、知识时效、成本预算、模型路由和人工升级。
3. 教务适配器平台、离线课表、冲突检测、ICS 和多校快速接入。
4. 激励规则中心、反作弊图谱和奖励 ROI 实验。
5. WCAG 2.2 AA、隐私中心、数据导出/删除、未成年人保护和灾备演练常态化。

## 6. PM 需要拒绝的伪完成信号

- 页面存在不等于功能存在：必须证明真实 API、权限、空态、错误态、重试和审计。
- 单元测试通过不等于支付/迁移/中间件通过：这些必须有真实 sandbox 或部署环境证据。
- README 写了“支持”不等于用户可用：必须有用户旅程 E2E 和运营指标。
- 返回 200 不等于成功：业务状态、账本、通知和前端显示必须一致。
- 静默显示“暂无数据”不等于安全降级：接口 403/404/5xx 必须可观测、可解释、可恢复。

## 7. 领导层验收清单

- [ ] 每个 P0 旅程有负责人、SLO、风险 owner、回滚负责人和上线日期。
- [ ] 所有资金动作可用订单号、批次号、流水号和 traceId 从用户界面追到数据库和 provider。
- [ ] 所有学校范围由服务端身份推导，客户端 schoolId 只作为展示或筛选提示。
- [ ] 所有动态 block 能回答“数据从哪里来、谁能看、失败怎么办、如何回滚”。
- [ ] 所有指标有口径、数据延迟、负责人和异常告警。
- [ ] 所有外部依赖都有 sandbox/故障演练记录，所有迁移都有恢复演练记录。

**最终判断**：肥哥校园的领先机会在于“可信校园身份 + 高质量内容治理 + 可托管的校园交易 + 可配置的多校运营”。下一阶段应优先把关键链路的可信度做深，再扩大功能数量；这样才能从“功能很多的校园项目”升级为“可规模化运营的校园平台”。

## 附录 A：逐页面审查目录

### A.1 统一实现级别

为避免“有页面 = 已完成”的误判，本报告对每个页面采用以下级别：

| 级别 | 含义 | 是否可称为上线功能 |
|---|---|---|
| L0 | 文件/路由存在，但未证明可用 | 否 |
| L1 | 页面可打开，有基础 UI 和本地状态 | 否 |
| L2 | 已接入真实 API，具备基本成功路径 | 仅可称内部联调 |
| L3 | 有权限、空态、错误态、重试、幂等和埋点 | 接近可上线 |
| L4 | 通过跨端 E2E、真实依赖/沙箱、真机和回滚演练 | 才可称生产上线 |

### A.2 管理端 62 个 Vue 视图文件清单与 PM 重点

| 模块 | 真实页面 | 顶级优化重点 |
|---|---|---|
| 登录与系统 | `login/index.vue`、`error/404.vue`、`layout/index.vue` | SSO/MFA、租户切换、权限路由、会话过期恢复、无障碍和审计 |
| 仪表盘与数据 | `dashboard/index.vue`、`data/analysis.vue`、`data/monitor.vue` | 指标字典、数据延迟、口径、异常告警、切片和可复现导出 |
| 内容治理 | `content/index.vue`、`content/comments.vue`、`content/plates.vue`、`content/reports.vue`、`content/review.vue`、`content/sensitive-words.vue` | 队列优先级、SLA、证据快照、双人审批、批量处理、申诉和操作回放 |
| 用户与身份 | `users/index.vue`、`users/roles.vue`、`users/verification-review.vue`、`user/badges.vue` | 资源/动作/学校范围 RBAC、临时授权、认证复核、PII 脱敏和审计 |
| 活动与组局 | `business/activity.vue`、`business/party.vue`、`business/signup.vue` | 容量 CAS、候补、签到核销、取消赔付、组织者协作和复盘 |
| 跑腿履约 | `business/errand.vue`、`business/rider.vue`、`business/task-order.vue`、`business/wallet.vue` | 履约证据、超时 SLA、仲裁、骑手风控、冻结余额、提现和对账 |
| 二手与支付 | `business/secondhand.vue`、`business/payment.vue`、`business/vip.vue` | 托管状态机、退款/争议、服务商回调、双录账本、风险复核 |
| 激励与增长 | `business/clock-in.vue`、`business/lottery.vue`、`business/reward.vue`、`business/score.vue`、`business/seven-day.vue`、`business/invite-lottery.vue` | 规则中心、预算、反作弊、奖励追回、实验和 ROI 归因 |
| 教务与评分 | `business/course.vue`、`business/exam.vue`、`business/rating.vue`、`business/infocard.vue` | 适配器版本、数据授权、冲突检测、样本量、评分申诉和隐私 |
| 运营配置 | `business/ad-manage.vue`、`mini-program/decoration.vue`、`mini-program/pay-config.vue`、`mini-program/settings.vue`、`settings/announcements.vue`、`settings/config.vue`、`settings/logs.vue`、`settings/operation-config.vue`、`settings/schools.vue`、`share-config/index.vue` | 草稿/审核/灰度/回滚、配置 diff、敏感值遮蔽、学校范围和发布审计 |
| PageBuilder | `page-builder/list.vue`、`page-builder/editor.vue`、`page-builder/block-renderers.vue`、`page-builder/components/*`、`page-builder/registry/*`、`page-builder/renderers/*`、`page-builder/*-picker.vue` | 统一 schema、真实数据预览、契约生成、发布审批、灰度和回滚 |

**管理端逐页验收要求**：每个页面必须在测试记录中注明真实 API、权限角色、学校范围、成功/空/错/无权四态、批量操作、审计字段、导出脱敏、重试策略和对应 E2E。只完成表格渲染或按钮点击不得标记为 L3/L4。

### A.3 小程序 82 个页面清单与 PM 重点

| 分包/主包 | 页面清单 | 顶级优化重点 |
|---|---|---|
| 主包内容与身份 | `pages/index/index`、`content-detail/index`、`publish/index`、`choose-plate/index`、`message/index`、`login/index`、`mine/index`、`dynamic/index`、`vote/index`、`user-home/index`、`edit-profile/index`、`my-posts/index`、`my-fans/index`、`my-follow/index`、`settings/index`、`chat/index`、`chat-list/index`、`search/index`、`notification/index`、`error/index` | 首屏性能、登录恢复、学校边界、媒体断点续传、内容治理、WebSocket 补洞和通知一致性 |
| `package_errand` | `errand-list/index`、`errand-detail/index`、`errand-publish/index`、`my-orders/index`、`my-center/index` | 定位授权、接单竞争、履约证据、超时/取消/申诉、金额和提现状态 |
| `package_trade` 二手 | `secondhand/index`、`secondhand/detail`、`secondhand/publish`、`secondhand/my-center`、`secondhand/my-orders`、`secondhand/payment` | 商品审核、报价、托管、支付、收货、退款、仲裁、聊天和风控 |
| `package_trade` 组局 | `party-list/index`、`party-detail/index`、`party/publish/index`、`party/manage/index`、`party/my-joins/index`、`party/my-posts/index`、`party/search/index` | 容量、候补、状态、提醒、分享回流、组织者管理和取消规则 |
| `package_ai` | `ai-chat/index` | 流式断线恢复、引用、敏感数据隔离、token 预算、反馈和人工升级 |
| `package_schedule` | `schedule/index`、`add/index`、`settings/index`、`edu-system/index`、`time-schedule/index`、`reviews/index`、`review-detail/index`、`review-add/index` | 教务凭证生命周期、适配器版本、离线课表、冲突检测、评分授权 |
| `package_rating` | `category-list/index`、`object-list/index`、`object-detail/index`、`share-poster/index` | 样本可信度、异常评分、投诉、分享数据脱敏和结果解释 |
| `package_cross` | `square/index`、`school-list/index`、`publish/index`、`detail/index`、`comments/index` | 跨校内容边界、学校切换确认、路由参数校验和跨端一致性 |
| `package_misc` | `lottery/index`、`reward/index`、`admire/index`、`report/index`、`about/index`、`recharge/index`、`verify/index`、`answer-verify/index`、`hot-posts/index`、`adv-detail/index`、`multi-adv/index`、`webview/index`、`change-school/index`、`group-code/index`、`welfare/index`、`rules/index`、`maintenance/index`、`plate-list/index`、`clock-in/index`、`clock-in-records/index`、`exchange-center/index`、`exchange-records/index`、`activity-list/index`、`sign-up/index` | 激励反作弊、支付、隐私、广告频控、WebView 白名单、活动报名、兑换库存和维护降级 |

**小程序逐页验收要求**：每个页面必须记录首屏耗时、包下载耗时、网络类型、登录态、学校、错误码、重试结果和埋点；至少在 iOS/Android 主流微信版本完成 L4 真机 smoke。页面可打开但无法在弱网、过期 token、空数据和权限拒绝时恢复，最高只能评为 L1。

## 附录 B：动态组件逐项审查目录

### B.1 58 个 renderer 的完整注册清单

`TextBlock`、`TitleBlock`、`ButtonBlock`、`RichTextBlock`、`ImageBlock`、`CarouselBlock`、`VideoBlock`、`ImageGroupBlock`、`GridBlock`、`DividerBlock`、`SpacerBlock`、`TabsBlock`、`CardBlock`、`FlexBlock`、`NoticeBlock`、`SearchBarBlock`、`PostListBlock`、`ProductCardBlock`、`UserCardBlock`、`CountdownBlock`、`CouponBlock`、`RankingBlock`、`ActivityCardBlock`、`FloatButtonBlock`、`HtmlBlock`、`AdBannerBlock`、`StepGuideBlock`、`DataStatsBlock`、`WeatherBlock`、`ProgressBarBlock`、`ProgressRingBlock`、`StatCardBlock`、`IconListBlock`、`ContactCardBlock`、`TagCloudBlock`、`GradientHeaderBlock`、`QrcodeDisplayBlock`、`ErrandListBlock`、`LotteryWheelBlock`、`ClockInCalendarBlock`、`RatingCardBlock`、`RewardListBlock`、`ExchangeGridBlock`、`WalletCardBlock`、`SignCalendarBlock`、`SevenDayEntryBlock`、`VipCardBlock`、`InvitePosterBlock`、`ScheduleTableBlock`、`PlateGridBlock`、`ChatEntryBlock`、`AiChatEntryBlock`、`RiderRankingBlock`、`SecondhandListBlock`、`PartyListBlock`、`ActivitySignupListBlock`、`LayoutRenderer`、`UnknownBlock`。

### B.2 每个 block 的强制审查字段

| 维度 | 必须回答的问题 | 未满足时的判定 |
|---|---|---|
| 数据契约 | API 响应字段、分页、时间/金额单位、版本是什么？ | L1，阻断发布 |
| 权限与租户 | 未登录、不同学校、不同角色分别显示什么？ | P0 风险 |
| 生命周期 | 加载、成功、空、错误、重试、卸载和缓存如何处理？ | 不能称生产可用 |
| 交互与路由 | 点击、返回、分享、重复提交、过期状态如何处理？ | 只能内部联调 |
| 性能 | 请求是否去重，图片/视频是否压缩，是否影响首屏和分包？ | 需要性能预算 |
| 安全 | 富文本、URL、电话、二维码、媒体域名和敏感字段如何校验？ | 阻断发布 |
| 可观测性 | blockId、releaseId、schoolId、耗时、错误码和重试是否上报？ | 无法运营 |
| 回滚 | block 或整页如何回滚到上一 release？ | 不得全量发布 |

### B.3 当前 block 风险分组

| 风险组 | 组件 | 当前主要问题 | 领先验收 |
|---|---|---|---|
| 高风险交易 | `WalletCardBlock`、`ErrandListBlock`、`SecondhandListBlock`、`ActivitySignupListBlock`、`ExchangeGridBlock` | 金额/库存/报名/订单状态必须与服务端最终状态一致；失败不能显示空列表 | 沙箱/并发/重复提交/回调/对账 E2E |
| 高风险身份数据 | `ScheduleTableBlock`、`RatingCardBlock`、`UserCardBlock`、`ChatEntryBlock` | 学校范围、凭证、隐私和未读状态需统一 | 权限矩阵、数据脱敏、过期恢复 |
| 内容与运营 | `PostListBlock`、`NoticeBlock`、`AdBannerBlock`、`ProductCardBlock`、`PartyListBlock` | 推荐、广告、活动和商品不能用静态示例冒充真实数据 | 数据源健康、频控、归因、错误态 |
| 纯展示 | `TextBlock`、`TitleBlock`、`ImageBlock`、`CarouselBlock`、`VideoBlock`、`GridBlock`、`CardBlock`、`FlexBlock`、`DividerBlock`、`SpacerBlock`、`TabsBlock`、`RichTextBlock` | Admin 与小程序单位、默认值、HTML/URL 行为需一致 | 快照 diff、可访问性、跨端视觉回归 |
| 激励与 AI | `LotteryWheelBlock`、`RewardListBlock`、`SignCalendarBlock`、`ClockInCalendarBlock`、`VipCardBlock`、`AiChatEntryBlock`、`InvitePosterBlock` | 奖励、token、二维码和分享必须可追踪、可撤销、可限流 | 反作弊、预算、引用、隐私和人工升级 |

## 附录 C：API 与后端能力映射

### C.1 小程序 API 模块（34 个非测试文件）

`activity`、`admire`、`ai`、`auth`、`auth-di`、`auxiliary`、`chat`、`clockIn`、`comment`、`common`、`content`、`core`、`eduSystem`、`errand`、`exchange`、`index`、`inform`、`lottery`、`operation`、`oss`、`pageBuilder`、`party`、`payment`、`rating`、`remind`、`reward`、`score`、`search`、`secondhand`、`sensitiveWord`、`taskOrder`、`user`、`userLevel`、`wallet`。

### C.1.1 管理端 API exports（45 组）

管理端实际导出的 API 组包括：`authApi`、`adminApi`、`contentApi`、`commentApi`、`plateApi`、`errandApi`、`partyApi`、`chatApi`、`remindApi`、`secondhandApi`、`secondhandChatApi`、`searchApi`、`paymentApi`、`ossApi`、`aiApi`、`ragApi`、`scoreApi`、`lotteryApi`、`ratingApi`、`rewardApi`、`taskOrderApi`、`admireApi`、`informApi`、`auxiliaryApi`、`operationApi`、`commonApi`、`pageBuilderApi`、`bbsConfigApi`、`announcementApi`、`payConfigApi`、`configApi`、`riderApi`、`walletApi`、`courseImportApi`、`logApi`、`socialFeatureApi`、`activityApi`、`exchangeApi`、`clockInApi`、`examineApi`、`blockApi`、`infocardApi`、`advertisementApi`、`vipApi`、`miniAppApi`。

### C.2 后端 Controller（46 个）

`ActivityController`、`AdminController`、`AdmireController`、`AIController`、`AnalyticsController`、`AnnouncementController`、`AuthController`、`AuxiliaryController`、`ChatController`、`ClockInController`、`CommentController`、`CommonApiController`、`ContentController`、`ContentEnhancedController`、`CourseImportController`、`EduSystemController`、`ErrandController`、`ErrandRiderController`、`ExamineQuestionController`、`ExchangeController`、`InformController`、`LotteryController`、`MiniAppController`、`OperationController`、`OssController`、`PageBuilderController`、`PartyController`、`PayConfigController`、`PaymentController`、`PlateController`、`RagController`、`RatingController`、`RemindController`、`RewardController`、`ScoreRecordController`、`SearchController`、`SecondHandChatController`、`SecondhandController`、`SensitiveWordController`、`SignController`、`SocialFeatureController`、`TaskOrderController`、`UserController`、`UserLevelController`、`WalletController`、`WeChatController`。

### C.3 每条接口的 PM 验收卡

接口不能只记录 URL 和 HTTP 方法，还必须有以下字段：调用页面/block、登录要求、学校来源、角色权限、请求幂等键、状态机、金额/时间单位、成功响应、空响应、403/404/409/429/5xx、重试策略、审计事件、SLO、数据保留期和 E2E 证据。任何接口缺少其中一项，都应在发布清单中标记为待补齐，而不是默认为“已支持”。

## 附录 E：本轮新增源码缺陷与契约冲突清单

本附录只记录本轮从源码中重新核实、此前主清单未充分展开的缺陷。严重级别按真实用户影响和资金/租户风险划分：P0 表示会造成资金错误、跨租户访问或核心流程不可用；P1 表示重要流程在常见路径失败或数据状态不一致；P2 表示局部功能、可观测性或维护性风险。行号以当前工作区源码为准。

| 编号 | 级别 | 证据 | 根因与实际影响 | 修复与回归验收 |
|---|---|---|---|---|
| E-01 | P0 | `server/feige-web/src/main/java/com/feige/web/controller/ActivityController.java:130-153,217-253`; `apps/mini-program/src/services/api/activity.ts:96-129` | 活动 owner/list/admin-list/participants/my 接口直接返回 MyBatis `Page`，前端类型与页面统一按 `PageResult.list` 读取。真实响应字段是 `records`，不是 `list`，因此活动中心、动态活动 block、管理端报名表在真实后端下会显示空数据。 | 所有活动接口统一返回 `PageResult`，或前端统一兼容并迁移到一个 envelope；增加 HTTP 契约测试，断言真实 JSON 含 `list/total/page/pageSize/hasMore`，并覆盖 >20 条分页。 |
| E-02 | P0 | `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/SignUpServiceImpl.java:34,68-72`; `apps/mini-program/src/package_misc/pages/activity-list/index.vue:75-87,104`; `apps/mini-program/src/package_misc/pages/sign-up/index.vue:41,71`; `apps/mini-program/src/pages/dynamic/renderers/ActivitySignupListBlock.vue:20,55,77` | 活动创建和报名服务把 `state=0` 定义为可报名；独立列表把 0 显示为“待开始”、open tab 查询 1；报名页只在 1 显示表单；动态 block 又以 0 查询并显示报名按钮。新建活动会出现“后端允许报名、详情页没有表单、open tab 查不到”的互相矛盾状态。 | 建立共享 `ActivityState` 枚举和状态机，服务端/管理端/小程序/renderer 共用同一字典；明确 `DRAFT/OPEN/CLOSED/CANCELLED`，禁止魔法数字；增加创建→列表→详情→报名→截止的跨端 E2E。 |
| E-03 | P0 | `server/feige-web/src/main/java/com/feige/web/controller/ActivityController.java:177-204`; `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/SignUpServiceImpl.java:68-104` | sign-up/cancel/check-in 只按 activityId 和 JWT userId 操作，未校验当前用户 schoolId 与活动 schoolId。攻击者知道其他学校活动 ID 即可报名、取消或签到，破坏租户隔离。 | 在 service 层强制比较认证上下文 schoolId；管理员跨校操作走显式权限和审计；增加双学校 IDOR 测试，确保 GET/POST/DELETE 全部返回 403。 |
| E-04 | P1 | `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ClockInServiceImpl.java:175-200`; `apps/mini-program/src/package_misc/pages/clock-in/index.vue:107-143` | 付费打卡接口返回 `{needPay, payInfo, dayIndex, orderNum}`，页面却把返回值当作扁平 `paySign/timeStamp/package`，永远进入“支付参数异常”，无法拉起微信支付。 | 统一 `ClockInPayResult` DTO；页面读取 `res.payInfo` 并校验订单号，支付成功后等待回调/轮询最终状态；覆盖免费、付费、取消支付、回调延迟四条真机用例。 |
| E-05 | P0 | `apps/mini-program/src/pages/dynamic/renderers/ClockInCalendarBlock.vue:23,80-99`; `apps/mini-program/src/services/api/clockIn.ts:13-35,57` | renderer 读取 `activityId`、`title`，但 API 返回 `id`、`activityName`；仅在 `state===0` 显示按钮，而服务端 1 才是进行中；`myRecords` 返回数组，renderer 却读取 `.list`。即使接口成功，动态 block 也不显示可用操作且日历记录为空。 | 复用共享 ClockIn DTO 和状态枚举；数组响应直接赋值；记录仅按 `state=1` 标记；增加 renderer fixture + API contract test，覆盖字段、按钮、记录渲染。 |
| E-06 | P0 | `server/feige-web/src/main/java/com/feige/web/controller/ClockInController.java:81-119`; `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ClockInServiceImpl.java:116-120,285-317` | 打卡详情、pay、check-today、my-records 只验证 activityId 存在，没有将活动 schoolId 与当前用户学校绑定；跨校用户可创建付费打卡记录或读取他校记录。 | 所有打卡读写入口统一走 `getActivityForSchool(activityId, currentSchool)`；后台接口独立授权；双租户读写矩阵测试必须纳入 CI。 |
| E-07 | P0 | `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java:124-151,213-225,1064-1088` | 二手商品每次创建支付都生成新 orderNum，并无条件覆盖商品唯一 `orderPayNumber`。用户重复点击或支付重试时，旧支付回调按旧订单号找不到商品，资金已支付但担保订单不履约。 | 以商品+买家建立幂等支付会话；`orderPayNumber` 只能 CAS 写入空值或复用同一 pending PayRecord；回调按 PayRecord.relatedId 兜底；增加重复点击、旧回调、并发下单和资金对账测试。 |
| E-08 | P0 | `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/LotteryServiceImpl.java:105-108,245-260`; `server/feige-web/src/main/java/com/feige/web/controller/LotteryController.java:71-90` | 抽奖参与、详情和奖品查询未校验当前用户 schoolId；仅凭 lotteryId/contentId 可跨校参与或读取其他学校运营数据。 | 在 service 层按 JWT schoolId 过滤并校验；全局管理员使用显式 `crossSchool` 权限；增加跨校参与、详情、奖品查询的 403 测试。 |
| E-09 | P1 | `apps/mini-program/src/services/api/core.ts:76-84,160-166,303-333`; `apps/mini-program/src/services/api/clockIn.ts:53-57`; `apps/mini-program/src/services/api/lottery.ts:39`; `apps/mini-program/src/services/api/score.ts:6-8`; `apps/mini-program/src/services/api/secondhand.ts:204-208` | 小程序用户态缓存排除规则遗漏 `clock-in/check-today`、`lottery/checkParticipated`、`score/balance/records`、`secondhand/income` 等接口。相同设备切换同校账号时，可能看到上一账号的签到、抽奖、积分或收入数据。 | 用户态 GET 默认禁用缓存，或统一把稳定 userId 纳入 key；补充遗漏 endpoint 的表驱动测试，并做登录→注销→登录双账号缓存隔离 E2E。 |
| E-10 | P1 | `server/feige-web/src/main/java/com/feige/web/controller/UserController.java:199-214`; `apps/mini-program/src/services/api/user.ts:15-22`; `apps/mini-program/src/pages/my-follow/index.vue:103-110` | 关注/粉丝接口返回 `CommonResult<Page<User>>`，小程序按 `PageResult.list` 读取。真实返回使用 `records`，关注和粉丝页会稳定显示空列表或无法翻页。 | 改为统一 PageResult envelope；前端删除散落的强制类型断言；增加 0/1/20/21 条记录的接口和页面分页测试。 |
| E-11 | P1 | `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ClockInServiceImpl.java:243-278,386-425` | 奖励发放先把 `rewardStatus` 从 0 改为 1，再调用钱包；若钱包已成功但随后记录更新/网络异常，重试队列会再次发放同一奖励，钱包流水没有按 recordId 的幂等约束。 | 以奖励流水 `CLOCK_IN_REWARD:{recordId}` 做唯一幂等键，采用“记账与状态机”原子方案；模拟钱包成功后 DB 更新失败，重试必须不重复入账。 |
| E-12 | P1 | `server/feige-web/src/main/java/com/feige/web/controller/PageBuilderController.java:119-156` | PageBuilder 的 JSON 解析失败时，`sanitizeJsonString` 降级为正则替换并原样保存 malformed schema；发布没有 schema/version/数据源/路由校验，生产 renderer 只能得到空白页或未知 block。 | 保存前必须 JSON parse + schema version 校验，解析失败返回 400；发布前执行 block registry、数据源、权限、资源域名和路由校验；增加坏 JSON、未知 block、旧版本迁移和回滚测试。 |
| E-13 | P1 | `apps/mini-program/src/pages/dynamic/renderers/ActivitySignupListBlock.vue:62-66`; `server/feige-web/src/main/java/com/feige/web/controller/ActivityController.java:278-289` | 动态 block 的“一键报名”提交空手机号，服务端 `SignUpRequest.phone` 没有格式或必填校验，形成缺少联系方式的脏报名数据；独立报名页却强制手机号格式，两个入口规则不一致。 | 统一报名 DTO 的手机号策略（必填或明确匿名规则），服务端做格式/脱敏/长度校验；动态 block 必须跳转表单或先采集信息，禁止直接提交空手机号。 |

### E.1 本轮评分调整

新增证据不会把系统评分提高，反而说明此前 92/100 仍偏乐观：在 E-01/E-02/E-04/E-05/E-07 等 P0/P1 未完成前，建议将“可发布就绪分”暂定为 **86/100**。功能广度仍约 8/10，但跨端契约、租户隔离和资金闭环不足以支持 90+ 的生产承诺。只有完成修复并通过真实依赖环境的集成、真机、支付回调、双账号/双学校和回滚演练，才可重新评分。

## 附录 D：行业领先完成定义（Definition of Done）

一个功能只有同时满足以下条件，才可以在产品发布会上标记为“完成”：

1. 用户旅程从入口到结果闭环，包含成功、空、失败、重试、取消、过期和权限拒绝。
2. Admin、小程序、API、数据库、消息、账本和通知对同一业务状态有一致定义。
3. 所有学校范围由服务端身份推导，客户端参数不能扩大可见范围。
4. 所有写操作具备幂等键、状态机、审计和可回滚策略。
5. 关键金额、库存、容量、积分和 token 有账本或可重算来源。
6. 关键页面有性能预算、可访问性检查、弱网策略和真机证据。
7. 动态 block 有 schema 版本、数据源、权限、错误态、埋点和 releaseId。
8. 运营人员能够查看结果、解释异常、重试失败任务，并在两分钟内回滚。

**附录结论**：当前仓库已经具备较完整的页面和组件资产，但“资产数量”不能替代“L4 生产能力”。真正达到行业领先，需要把上述 62 个管理端 Vue 视图、82 个小程序页面、58 个动态 renderer、34 组 API 和 46 个 Controller 全部纳入同一套契约、观测、验收和回滚体系。
