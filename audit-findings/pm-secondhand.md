# 二手闲置模块产品审查报告（对标闲鱼/转转）

> 审查人：产品（二手交易方向）｜日期：2026-09-09｜范围：小程序 package_trade/secondhand 全部页面、管理端 secondhand.vue、后端 SecondhandController / AdminSecondhandController / SecondHandChatController / SecondhandServiceImpl / Payment(SECONDHAND) / 公共组件与设计体系。
> 结论速览：**交易资金链路（下单-担保-退款-仲裁）后端完成度高于一线水准，但"人-货连接"层（聊天/议价/卖家名片/推荐）和"信息丰富度"（多图/视频/划线价/标签）严重落后于闲鱼**。共 38 项差距：P0×10、P1×16、P2×12。存在 1 个上线即坏的 P0 级缺陷（多图发布后全端裂图）。

---

## 一、现状地图（逐项核对）

标注：✅已具备 ｜ 🟡部分具备 ｜ ❌缺失

### 【发布】publish.vue
| 能力 | 状态 | 现状与问题 |
|---|---|---|
| 类目选择树 | 🟡 | 单级 picker（`publish.vue:34-39`），后端 6 个类目硬编码在 Controller（`SecondhandController.java:181-190`），无类目表、无二级类目。降级默认分类也硬编码在前端（`publish.vue:128-138`） |
| 多图上传 | 🟡 | 支持 9 图选择（`publish.vue:167-179`），但 **无拖拽排序、无"设为封面"**；且多图以 `JSON.stringify(urls)` 塞进单字段 orderImg（`publish.vue:205-208`），而列表/详情/订单页全部把 orderImg 当单 URL 直接 `<image :src>`，**多图商品全端裂图**（见 P0-1） |
| 视频上传 | ❌ | 无 chooseVideo/视频上传；后端无视频字段 |
| 成色选择 | ✅ | conditionLevel 0-3 芯片选择（`publish.vue:43-53`） |
| 价格+原价划线 | ❌ | 无 originalPrice 字段（`PublishRequest`，`SecondhandController.java:292-307` 无此项） |
| 可小刀（议价标签） | ❌ | 无 negotiable 字段；后端聊天议价（offer）已有但商品上无标识 |
| 包邮/自提/配送方式 | ❌(前端) | 后端 P3 接口已备：自提点 `GET /pickup-points`、跑腿配送 `POST /{id}/delivery`（`SecondhandController.java:345-377`），前端发布页/详情页零接入 |
| 校区/位置 | 🟡 | schoolId 由 JWT 注入（`SecondhandController.java:87-94`），实体有 schoolAreaName（`Secondhand.java:31`），但发布页无"位置/宿舍区"选择 UI；鱼塘接口（fishtanks）闲置 |
| 发布引导与错误提示 | 🟡 | 基础 toast 校验（`publish.vue:210-227`）；**catch 统一提示"发布失败"，后端违禁品/敏感词的具体原因被吞**（`publish.vue:241-243` vs `SecondhandServiceImpl.java:141-149`）；项目有 FormValidator 组件未使用 |
| 草稿 | ❌ | 无本地草稿/云端草稿 |

### 【列表】index.vue
| 能力 | 状态 | 现状与问题 |
|---|---|---|
| 双列瀑布流 | 🟡 | 伪瀑布流：奇偶分列（`index.vue:150-151`）+ 图片固定高 280rpx（`index.vue:278`），非真实高度错落；未用 `mode="widthFix"` |
| 分类 tab | ✅ | 分类 chips 横滚（`index.vue:11-18`） |
| 筛选器 | 🟡 | 有价格区间 + 排序循环 toggle（最新/价格↑/价格↓，`index.vue:19-30,140-144`）；**缺成色筛选、缺"最热"排序**；排序交互是循环点击而非筛选面板，发现成本高 |
| 同城/本校优先 | 🟡 | 强制本校过滤（`SecondhandController.java:54-59`）；无宿舍区/鱼塘维度（后端 `getFishtanks` 闲置） |
| 收藏角标 | ❌ | 卡片无收藏数/想要数等社交证明字段 |
| 下拉刷新/触底加载 | ✅ | `index.vue:55-56` |
| 空态/骨架屏 | 🟡 | 有简单空态（`index.vue:89-93`）但未用 EmptyState 组件；Skeleton 组件存在（`components/Skeleton.vue`）但本页未接入，首屏白屏 |

### 【详情】detail.vue
| 能力 | 状态 | 现状与问题 |
|---|---|---|
| 图片轮播+计数器 | ❌ | 单图固定 500rpx 高（`detail.vue:7-10`），无 swiper、无计数器、previewImage 只有一张（`detail.vue:196-200`） |
| 价格区 | 🟡 | 仅现价（`detail.vue:13`）；无划线原价、无议价标签、无小数促型排版 |
| 成色/发布时间/浏览量/想要人数 | 🟡 | 成色✅浏览量✅（`detail.vue:26-41`）；**无发布时间、无想要人数** |
| 卖家卡片 | ❌ | 无头像/昵称/信用/在售数/"进店"横条；信用数据孤零零三段文字（`detail.vue:48-55`） |
| 留言评论区 | 🟡 | 仅成交后双方互评（`detail.vue:57-66`）；无交易前"留言/提问"区（闲鱼核心转化件） |
| 相似推荐 | ❌ | 详情页无推荐位（后端 `/recommend` 可直接复用） |
| 举报/拉黑 | 🟡 | 举报✅带原因 ActionSheet（`detail.vue:236-258`）；**拉黑后端有（`POST /block/{targetId}`）前端无任何入口** |

### 【交易】
| 能力 | 状态 | 现状与问题 |
|---|---|---|
| 我想要（私聊带商品卡片） | ❌(前端) | **`secondhandChatApi` 在 API 层完整定义（`services/api/secondhand.ts:215-240`）但零个页面使用**；"联系卖家"只是 toast 弹出联系方式（`detail.vue:202-210`）。后端 sendItemCard 已有（`SecondHandChatController.java:99-109`） |
| 讲价/出价 | ❌(前端) | 后端 `POST /offer` + `PUT /offer/accept/{chatId}`（`SecondHandChatController.java:72-97`）完整，前端无 UI |
| 立即购买下单 | ✅ | detail→payment→createOrder→paymentForSecondHand→requestPayment→queryStatus 轮询（`payment.vue:107-169`），幂等下单+CAS（`SecondhandServiceImpl.java:422-463`） |
| 担保交易流程透明化 | 🟡 | 有静态提示文案；**订单页无担保状态时间线**；7 天自动确认收货（`SecondhandServiceImpl.java:556-604`）对买家无倒计时提醒——闲鱼/转转的标准件 |
| 发货填运单号 | ❌ | 实体无运单字段，卖家无"发货"动作；买家无"待发货"态（当前支付完成直接变"待收货"，实物交易语义断裂） |
| 物流跟踪 | ❌ | 无 |
| 确认收货 | ✅ | `my-orders.vue:199-213` → `PUT /{id}/confirm` |
| 双向评价 | 🟡 | 后端双向一次性评价+CAS 防刷完整（`SecondhandServiceImpl.java:951-998`）；**前端仅买家侧入口**（`my-orders.vue:227-240`），卖家侧无评价买家入口；星级用 ActionSheet emoji 行选择（`my-orders.vue:228-230`），无星级组件、无评价标签 |

### 【售后】
| 能力 | 状态 | 现状与问题 |
|---|---|---|
| 退款类型 | 🟡 | 仅"托管中全额退款"一种状态机（escrowState 0→3→2，`SecondhandServiceImpl.java:693-795`）；无仅退款/退货退款区分、无退货物流 |
| 凭证上传 | ❌ | `RefundRequestDTO` 仅 reason 字符串（`SecondhandController.java:532-536`） |
| 仲裁/客服介入 | 🟡 | 管理端仲裁工作台完整（`secondhand.vue:148-170` + `AdminSecondhandController.java:214-243`，escrowState=4 仲裁中）；**但 3→4 的"买家/卖家申请介入"接口不存在，C 端无入口**——纠纷只能等卖家处理或 3 天自动退款 |
| 进度可视化 | ❌ | 退款进度仅文字标签（`my-orders.vue:37`），无时间线/步骤条 |

### 【信用】
| 能力 | 状态 | 现状与问题 |
|---|---|---|
| 信用分/好评率 | 🟡 | getSellerCredit 返回 totalDeals/goodRate/avgRating（`SecondhandServiceImpl.java:1042-1070`），详情页展示（`detail.vue:48-55`）；无信用分模型、无芝麻分式视觉锚点 |
| 实名标识 | ❌ | 无 |
| 交易次数 | ✅ | totalDeals |
| 卖家主页（进店） | ❌ | 无卖家商品聚合页 |

### 【我的】my-center.vue / my-orders.vue
| 能力 | 状态 | 现状与问题 |
|---|---|---|
| 分 tab 管理 | 🟡 | 卖家三 tab（在售/已售/已购，`my-center.vue:88-92`）+ 买家订单四 tab（`my-orders.vue:97-102`）；**无收藏 tab**（favorites 接口已有，前端无页面）、**无浏览历史**（后端只有 Redis 浏览计数，无历史列表） |
| 一键重新发布 | 🟡 | 一键转卖 8 折预填（`my-center.vue:173-182` + `SecondhandServiceImpl.java:1109-1135`）；无"下架商品重新上架/复制重发" |
| 擦亮 | 🟡 | bump 24h 冷却完整（`SecondhandServiceImpl.java:1316-1353`）；**入口只在商品详情页（`detail.vue:76-78`），我的商品列表无入口** |
| 降价 | ❌ | 无卖家主动改价接口/入口（仅议价接受可改价 `acceptOfferAndUpdatePrice`） |
| 卖家订单操作 | ❌ | my-center 列表无"下架/删除/发货/同意退款/拒绝退款/评价买家"任何操作按钮——卖家全流程只能去详情页碰运气 |

### 【消息】
| 能力 | 状态 | 现状与问题 |
|---|---|---|
| 会话内商品卡片 | ❌(前端) | 后端 sendItemCard 有；消息页（`pages/message/index.vue`）与聊天页（`pages/chat/index.vue`）均为社交聊天，二手消息未接入任何会话 UI |
| 快捷议价按钮 | ❌(前端) | 后端 offer 有，无 UI |
| 未读角标 | 🟡 | 社交消息 tab 有未读（`message/index.vue:8-12`）；二手聊天 unread 接口有（`SecondHandChatController.java:63-68`）未接 |

### 【合规】
| 能力 | 状态 | 现状与问题 |
|---|---|---|
| 违禁品提示 | 🟡 | 发布页静态文案（`publish.vue:71-73`）+ 后端 25 项违禁词拦截（`SecondhandServiceImpl.java:216-231`）；**前端 toast"发布失败"不透出具体违规词**，用户不知道为什么被拒 |
| 敏感词拦截 | ✅(后端) | 站外引流/线下转账话术拦截（`SecondhandServiceImpl.java:237-251`）；同样存在前端不透出原因的问题 |

### 【管理端】secondhand.vue
已有：全状态列表/上下架/删除/运营看板(GMV/担保中/纠纷率)/仲裁工作台/在途资金监控，完成度较高。
缺失：举报工单列表与处理流（举报已写入 Inform 表 `SecondhandServiceImpl.java:1076-1094`，管理端二手页无举报 tab）、表格无商品图预览、无买卖双方信息列、仲裁页无双方沟通记录查看。

---

## 二、差距清单（分级 + 可执行改法）

工作量：S≤1天 ｜ M≤3天 ｜ L>3天（单人）

### P0 — 上线必备（10 条）

**P0-1 多图发布后全端裂图（缺陷级）** `前端｜S`
- 问题：`publish.vue:205-208` 多图存 `JSON.stringify(urls)`；`index.vue:60,75`、`detail.vue:8`、`my-orders.vue:21`、`my-center.vue:40` 直接 `:src="orderImg"`。
- 改法：新建 `utils/secondhand-image.ts`：`parseOrderImg(orderImg): string[]`（兼容单 URL / JSON 数组 / 空值），五个页面统一引用；列表卡取第一张，详情页改造为 swiper（同 P0-2）。
- 契约不变，纯前端修复。

**P0-2 详情页图片轮播** `前端｜S`
- `detail.vue:7-10` 改为 `<swiper>` + `display-multiple-items` 计数器「1/9」+ `Taro.previewImage(urls)` 全屏预览。依赖 P0-1 的解析函数。

**P0-3 "我想要"私聊链路（本模块最大转化缺口）** `前端为主｜M`
- 后端已备：`POST /v1/secondhand-chat/send`、`POST /v1/secondhand-chat/item-card`、`GET /v1/secondhand-chat/list?chatterId=`。
- 改法：① detail 底部"联系卖家"改为"我想要"，点击调 `sendItemCard(receiverId=publisherId, itemId)` 后跳转二手聊天页；② 新建 `package_trade/pages/secondhand/chat.vue`（消息气泡 + 顶部商品卡片条 + 底部"快捷议价/立即购买"），轮询或复用现有 WebSocket；③ detail 的 `handleContact` 删除 toast 展示联系方式的逻辑（引导站内沟通，留联系方式作为兜底）。
- 接口契约（已有）：见第四节 #1。

**P0-4 卖家履约操作台** `前端｜M`
- 问题：卖家在 my-center 只能看不能操作。
- 改法：my-center 卡片按状态渲染操作组：在售→[擦亮][降价][下架]；已预订/待发货→[填写运单号占位→P2][同意/拒绝退款]；已售出待买家评价→[评价买家]；全部→[删除]（`updateStatus`/`approveRefund`/`rejectRefund`/`submitReview(role='seller')`/`bump` 接口全部已有）。退款待处理订单加角标提醒。

**P0-5 发布失败原因透出** `前端｜S`
- `publish.vue:241-243` catch 改为读取后端 error message（request 层已有 ApiError 则透传 `err.message`，否则兜底"发布失败"）；提交前对违禁词做本地预检（复用后端词表副本生成提示），把"提交后被打回"改为"输入时即时提示"。

**P0-6 收藏数据 30 天过期丢失** `后端｜M`
- 问题：收藏仅存 Redis 且 TTL 30 天（`SecondhandServiceImpl.java:903` `Duration.ofDays(30)`），用户收藏列表一个月后静默清空。
- 改法：新建 `trade_favorite` 表（id, user_id, item_id, create_time, deleted, UNIQUE(user_id,item_id)）；toggleFavorite/isFavorited/pageUserFavorites 改查表；Redis 只做计数缓存。保留接口路径不变。

**P0-7 担保流程透明化（订单时间线）** `前端｜M（后端数据已有）`
- 改法：订单详情（detail/my-orders 复用组件）增加"担保进度条"：`已付款→待收货→确认收货→货款给卖家`，数据源 `escrowState` + `startTime/finishTime/confirmTime`（实体字段齐全，`Secondhand.java:105-118`）；"待收货"态显示"第 N 天 / 7 天后自动确认"；"退款申请中"显示"卖家 3 天内不处理将自动退款"（对应 `autoApproveRefund` 3 天规则）。

**P0-8 退款凭证上传 + 退款类型** `后端 M + 前端 S`
- 改法：`RefundRequestDTO` 增加 `type`（1=仅退款 2=退货退款，现阶段仅 type=1 生效）与 `evidenceUrls`（JSON 数组，复用 ossApi 上传）；实体新增 refund_evidence 列或暂存 appealReason 旁新列；管理端仲裁页展示凭证。
- 接口契约见第四节 #2。

**P0-9 客服介入入口（escrowState 3→4）** `后端 S + 前端 S`
- 问题：状态 4（仲裁中）与管理端仲裁台存在，但无进入仲裁的接口。
- 改法：新增 `PUT /v1/secondhand/{id}/refund/arbitrate`，校验请求方为交易双方且 escrowState=3，CAS 3→4 并记录 reason；订阅消息通知对方。前端退款申请中状态卡加"申请客服介入"按钮。
- 契约见第四节 #3。

**P0-10 首页/搜索/消息入口打通** `前端｜S`
- 现状：搜索页（`pages/search/index.vue`）不含二手商品（grep 零命中）、消息页不含二手聊天、首页无二手推荐位（仅 mine 页两个入口 `mine/index.vue:307-308`）。
- 改法：搜索页增加"二手"垂直 tab 调 `GET /v1/secondhand/search`（ES 已备，`SecondhandController.java:443-455`）；消息页加"二手私信"分组调 `GET /v1/secondhand-chat/list` + unread 角标。

### P1 — 竞争力（16 条）

| # | 差距 | 端 | 具体改法 | 量 |
|---|---|---|---|---|
| P1-1 | 议价 UI | 前端 | 聊天页底部"出价"按钮→金额输入→`POST /offer`；卖家收到 offer 消息气泡带[接受][拒绝]，接受调 `PUT /offer/accept/{chatId}?newPrice&itemId`；出价消息 messageType=2 渲染为价格卡片 | M |
| P1-2 | 原价划线+议价标签 | 前后端 | `PublishRequest`/实体加 `originalPrice`、`negotiable`(0/1)；发布页价格行加"原价"输入+“可小刀”开关；列表卡/详情价格区渲染划线价与「可小刀」黄色标签；`SecondhandVO`/`SecondhandOrderResult` 同步字段 | M |
| P1-3 | 列表成色筛选+最热排序 | 前后端 | `GET /v1/secondhand` 加 `conditionLevel` 参数（Service wrapper.eq）；sort 枚举加 `hot`（按 readNum desc，`pageSecondhandWithPrice` 加分支）；前端排序 toggle 改为筛选面板（最新/最热/价格↑/价格↓ + 成色 chips） | S |
| P1-4 | 卖家名片卡+"进店" | 前后端 | 新接口 `GET /v1/secondhand/seller/{sellerId}/profile`（返回头像/昵称/信用摘要/在售数）+ `GET /v1/secondhand/seller/{sellerId}/items`（复用 pageUserSecondhand 逻辑但公开只查 orderState=0）；detail 页价格下方渲染卖家横条（头像+昵称+“信用优秀”+在售 N 件+进店箭头） | M |
| P1-5 | 详情页相似推荐 | 前端 | detail 底部加"看了又看"两列横滚，复用 `secondhandApi.recommend`，传同 orderKind（后端 recommend 加可选 orderKind 参数） | S |
| P1-6 | 拉黑入口 | 前端 | detail 举报 ActionSheet 加"拉黑卖家"项→`POST /block/{targetId}`；聊天页右上菜单同款 | S |
| P1-7 | 智能定价建议接入发布页 | 前端 | 发布页选完分类后调已有 `GET /price-suggestion?orderKind=`，价格输入框下方灰字"同类已成交 ¥x ~ ¥y，中位 ¥z" | S |
| P1-8 | 降价改价 | 后端 S + 前端 S | 新接口 `PUT /v1/secondhand/{id}/price`（校验 publisherId + orderState=0，CAS 更新，记录降价幅度供列表"已降N元"标签）；my-center 在售卡加"降价"按钮 | S |
| P1-9 | 类目树 | 前后端 | 建 `trade_category` 表（id,name,icon,parent_id,sort），迁移脚本灌入现有 6 类并补二级类目；`GET /v1/secondhand/categories/tree` 替换硬编码；发布页改二级联动 picker；旧 orderKind 字符串兼容 | M |
| P1-10 | 鱼塘/宿舍区筛选 | 前端 | 列表顶部加"全校/我的宿舍区"切换，调已有 `GET /fishtanks` + `GET /fishtanks/{id}/items`（后端已备，`SecondhandServiceImpl.java:1425-1486` 注意宿舍鱼塘反查是 TODO，需后端补 areaName 映射——见第四节 #9） | M |
| P1-11 | 视频上传 | 前后端 | 实体加 `videoUrl`；发布页 chooseVideo≤30s 压缩上传 OSS；详情页视频首帧+播放按钮，点击全屏；列表不打视频标 | L |
| P1-12 | 浏览历史 | 前后端 | 详情页浏览时写 `trade_view_history`(user_id,item_id,view_time，覆盖更新)；新接口 `GET /v1/secondhand/history?page&size`；my-center 加"浏览历史"入口 | M |
| P1-13 | 草稿箱 | 前端 | 发布页 onUnmounted/提交失败时 Taro.setStorage 存草稿（含图片本地路径），再次进入提示"恢复草稿"；my-center 加草稿入口 | S |
| P1-14 | 卖家评价买家入口+星级组件 | 前端 | 新建 `RateStars.vue`（5 星点击 + 预设标签：发货快/描述相符/好沟通）；my-orders 与 my-center(已售 tab) 已完成订单检查 `hasReviewed` 未评则显示"评价"按钮，卖家侧传 role='seller' | S |
| P1-15 | 骨架屏/EmptyState 统一接入 | 前端 | index/detail/my-orders/my-center 首屏接 `Skeleton.vue`（新增 type='goods-card' 双列卡片骨架）；空态替换为 `EmptyState.vue`（icon=text=actionText="去发布"） | S |
| P1-16 | 真实瀑布流 | 前端 | 卡片图 `mode="widthFix"` + onLoad 记录高度，左右列按累计高度分配（替换奇偶分列 `index.vue:150-151`） | S |

### P2 — 锦上添花（12 条）

| # | 差距 | 端 | 改法 | 量 |
|---|---|---|---|---|
| P2-1 | 发货+运单号+物流跟踪 | 前后端 | 实体加 express_no/express_company；`PUT /{id}/express`（卖家填单）；接入快递鸟/快递100查询接口；买家"待收货"卡显示运单+跟踪 | L |
| P2-2 | 自提/跑腿配送接入 | 前后端 | 下单确认页加"自提/配送"选择，调已有 pickup-points/delivery 接口；跑腿域联动创建任务单（当前实现仅 Redis 占位，`SecondhandServiceImpl.java:1492-1523` 需真实对接 errand 域） | M |
| P2-3 | 信用分体系+实名标识 | 前后端 | 信用分 = f(成交单量, 好评率, 纠纷率, 注册时长) 定时任务算分落 user 表；卖家卡展示分数徽章；接入实名认证状态字段 | L |
| P2-4 | 评价标签统计 | 前后端 | 评价时选标签存 JSON；卖家信用接口返回标签计数（"描述相符 12"） | M |
| P2-5 | 运营 Banner 配置化 | 后端 S + 前端 S | banner 从 BbsConfig 读取（当前前端写死文案 `index.vue:160-172`） | S |
| P2-6 | 留言/提问区（成交前） | 前后端 | 商品留言表+接口，detail 底部"留言"区；等同于闲鱼"侃盘" | M |
| P2-7 | 管理端举报工单 tab | 前端 M + 后端 S | 管理端二手页加"举报处理"tab，读 Inform(is_content=2) 列表+[下架商品][忽略]操作 | M |
| P2-8 | 消息未读角标全局化 | 前端 | tabBar/首页消息 icon 接二手 unread 数（接口已有） | S |
| P2-9 | 一键复制重发/批量擦亮 | 前端 | my-center 列表长按菜单 | S |
| P2-10 | 商品分享海报 | 前端 | Canvas 生成带商品图+价格二维码海报 | M |
| P2-11 | 列表"想要数"社交证明 | 后端 S + 前端 S | want_count 落库（随 P0-3 发送 itemCard/进入聊天时 +1），卡片角标展示 | S |
| P2-12 | 深色模式适配 trade 页 | 前端 | 见 UI 专项 | M |

---

## 三、UI/UX 专项（对标闲鱼视觉语言）

现状问题：**trade 全部页面颜色/圆角/字号硬编码**（`#4f46e5`、`#ff4d4f`、`#f5f5f5` 散落在 index/detail/publish/payment 各 scss），完全没用上项目已有的 token 体系（`app.scss` 的 `--accent/--danger/--radius-lg/--space-md/--shadow-md` 与暗色模式变量）。暗色模式下这些页面会保持白底破相。

### 3.1 设计令牌先行（成本最低收益最大）
1. 全量替换硬编码：主按钮/激活态 `#4f46e5→var(--accent)`，页面底 `#f5f5f5→var(--bg-primary)`，卡片 `#fff→var(--bg-card)`，正文 `#333/#666/#999→var(--text-primary/secondary/tertiary)`，圆角 `16rpx→var(--radius-lg)`、`12rpx→var(--radius-md)`，间距统一 `var(--space-*)`。文件：index.scss、detail.scss、publish.scss 及四个页面内联 style 块。
2. 新增两个模块级 token（在 app.scss 追加）：`--price: #FF4400`（价格专用红，区别于 danger 语义红）、`--price-stroke: #bfbfbf`（划线价）。闲鱼的价格红是心智资产，直接借用。

### 3.2 列表页（对齐闲鱼首页信息密度）
- 卡片结构改为闲鱼式五层：图（widthFix 自然高，圆角 8rpx 只上两角）→ 标题两行 clamp 26rpx → 价格行（`--price` 32rpx 粗体 + 划线原价 22rpx + 「可小刀」标签 20rpx 黄底 `rgba(255,214,2,0.25)`）→ 元信息行（成色 chip + 校区/宿舍区 + 想要数）→ 底部灰字（发布者昵称 + 发布时间"3小时前"相对化）。
- 分类 chips 保留，但排序/价格/成色合并为一个"筛选"入口点开半屏弹层（P1-3），-toolbar 从三行压缩到两行，给内容让出高度。
- FAB 改为闲鱼式"＋ 卖闲置"胶囊按钮（宽 176rpx 高 80rpx，文字+icon，`var(--accent)` 底），比裸 ➕ 圆球转化描述更好。

### 3.3 详情页（对齐闲鱼详情心智路径）
自上而下：swiper 图集（高 750rpx 满宽、右下「1/6」计数器黑透明胶囊）→ 价格卡（价格 56rpx `--price` + 划线原价 + 议价标签；下方一行灰字：成色·发布时间·浏览 N·想要 N）→ 标题+描述 → 卖家横条卡（头像 64rpx 圆 + 昵称 + 信用徽章「好评率 98% · 成交 23 单」+ 右侧"进店 ›"，点击进卖家主页 P1-4）→ 交易保障条（🔒平台担保 · 7天自动确认 · 校区见面/自提）→ 交易评价 → 留言区(P2-6) → 看了又看。
底部操作栏固定四件套：收藏(❤带数字)｜我想要(主按钮描边样式，点击进聊天 P0-3)｜立即购买(实心 `var(--accent)`)；卖家视角切换为：擦亮(显示剩余冷却)｜降价｜编辑/下架(⋯更多菜单收纳：分享/举报/拉黑)。

### 3.4 发布页（闲鱼"一键发布"式动线）
- 顶部大发布区：图片九宫格支持长按拖拽排序 + 首图角标"封面"（P0-1/P1），图片<3 张时提示"3 张以上成交率更高"。
- 标题/描述合并为一个卡片（闲鱼式"先写标题再补描述"），输入违禁词即时红字提示（P0-5）。
- 价格卡片：现价 + 原价(选填) + 「可小刀」开关，选完分类后拉智能定价建议灰字展示（P1-7）。
- 底部常驻「发布」按钮 `var(--accent)`，替代现在的滚动内按钮。

### 3.5 订单/消息
- 订单卡增加顶部状态色条与进度点（P0-7），操作按钮右对齐最多 2 个（"更多"收纳），按钮规范：主操作实心 `var(--accent)`、次操作描边、危险操作红描边。
- 聊天页气泡 `--radius-lg`，出价消息渲染为价格卡样式（图+价+接受/拒绝按钮），商品卡片消息渲染为 mini 商品条（图 80rpx + 标题一行 + 价格），点击跳详情。

---

## 四、后端缺失能力汇总（供后端 agent 直接实现）

> 统一规范：路径前缀 `/v1/secondhand`，返回 `CommonResult<T>`，写操作 `@RateLimit(key="user")`，状态变更一律 CAS（eq 旧值 → set 新值）。字段命名沿用现有驼峰。

1. **卖家主页/在售列表**
   - `GET /v1/secondhand/seller/{sellerId}/profile` → `{ userId, nickname, avatar, creditTotal, goodRate, avgRating, onSaleCount, registeredDays }`（聚合 user 表 + getSellerCredit 现有逻辑）
   - `GET /v1/secondhand/seller/{sellerId}/items?page&size` → `PageResult<Secondhand>`（仅 orderState=0，隔离 deleted）

2. **退款增强**（扩展 `RefundRequestDTO`）
   - 字段：`type: Integer(1仅退款/2退货退款)`、`evidenceUrls: List<String>`（≤6 张 OSS url）
   - `PUT /v1/secondhand/{id}/refund/arbitrate` body `{ reason }` → 交易双方且 escrowState=3，CAS 3→4，写 appealReason，通知对方 → `Void`

3. **卖家改价（降价）**
   - `PUT /v1/secondhand/{id}/price` body `{ orderCost: BigDecimal }` → 校验 publisherId+orderState=0 且新价<现价（或任意价），CAS 更新，返回 `Void`；建议同步写 price_log 供"已降N元"标签

4. **我想要 / 想要人数**
   - `POST /v1/secondhand/{id}/want` → want_count +1（Redis 计数 + 定时落库，同浏览量模式），返回 `{ wantCount }`
   - `GET /v1/secondhand/{id}` 返回体增加 `wantCount` 字段

5. **相似推荐**
   - `GET /v1/secondhand/{id}/similar?size=6` → `List<Secondhand>`（同 orderKind、排除自身、orderState=0、按 updateTime desc；复用 getRecommendations 加 orderKind 参数）

6. **浏览历史**
   - 表 `trade_view_history(user_id, item_id, view_time, PK(user_id,item_id))`；detail 接口内 UPSERT
   - `GET /v1/secondhand/history?page&size` → `PageResult<Secondhand>`（按 view_time desc）

7. **收藏落库**（改造现有 3 个接口实现，路径不变）
   - 表 `trade_favorite(id, user_id, item_id, create_time, deleted, UNIQUE uk_user_item)`
   - `toggleFavorite/isFavorited/pageUserFavorites` 改查表；Redis 仅保留 favcount 计数

8. **类目树**
   - 表 `trade_category(id, name, icon, parent_id, sort, state)`；`GET /v1/secondhand/categories/tree` → `List<{ id, name, icon, children: [{id,name,icon}] }>`；发布/列表 orderKind 过渡期兼容字符串

9. **鱼塘修复**
   - `getFishtankItems` 宿舍鱼塘当前退化为全校（`SecondhandServiceImpl.java:1474-1483` TODO）；建立 fishtankId→areaName 映射（Redis hash 或配置表）后 wrapper.eq(schoolAreaName)

10. **列表能力补齐**（改 `pageSecondhandWithPrice`）
    - 入参加 `conditionLevel: Integer`（eq）；sort 增加 `hot`（orderByDesc(readNum)）

11. **发布字段扩展**（扩展 `PublishRequest` + Secondhand 实体 + ES 索引同步）
    - `originalPrice: BigDecimal`、`negotiable: Integer(0/1)`、`videoUrl: String`、`schoolAreaName: String`（发布页选择宿舍区）

12. **担保进度数据**（无需新接口，确认返回体包含）
    - detail/purchased 返回体已含 escrowState/startTime/finishTime/confirmTime（`Secondhand.java:105-118`），前端直接消费；若走 VO 层需补这 4 字段

---

## 五、摘要

- **P0 共 10 条**，其中 1 条为缺陷级（多图裂图 P0-1），3 条为"后端能力已有但前端零接入"（聊天/议价/智能定价），2 条为资金体验硬伤（收藏 30 天过期、担保流程黑盒）。
- **最大 5 个差距**：
  1. **IM 转化链路断裂**——二手聊天 API 完整定义却无任何页面使用，"我想要→私聊→议价→改价成交"这条闲鱼核心成交漏斗完全断路（P0-3/P1-1）。
  2. **多图裂图缺陷**——发布支持 9 图但全端把 JSON 字符串当 URL 渲染（P0-1/P0-2）。
  3. **卖家无履约操作台**——同意/拒绝退款、评价买家、擦亮、降价全部没有卖家入口，纠纷只能被动等 3 天自动退款（P0-4/P1-8）。
  4. **信息丰富度不足**——无轮播/划线价/议价标签/视频/发布时间/想要数，商品卡片社交证明为零，转化率天花板低（P1-2/P1-11/P2-11）。
  5. **信任体系薄弱**——收藏 30 天静默丢失、无卖家主页、无实名标识、退款无凭证无仲裁入口（P0-6/P0-8/P0-9/P1-4）。
- 积极面：资金安全链路（CAS 状态机、担保托管、原路退款、补偿表、超时自动确认/退款、管理端仲裁）后端完成度很高，P0 大多为前端补面与少量后端补口，**预计 2 周（2 人）可清完 P0，再 2 周清完 P1**。
