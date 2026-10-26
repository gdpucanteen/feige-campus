# 二手闲置 PM 审查 B：交易闭环 + IM 沟通 + 评价体系（对标闲鱼/转转）

- 审查日期：2026-10-25
- 审查范围：`apps/mini-program/src/v2/pages-trade/secondhand-order/index.vue`、`pages/chat/index.vue`、`pages/dm-list/index.vue`、`pages/user-profile/index.vue`、`services/api/trade.ts`、`server-v2` 二手订单域
- 对标：闲鱼（我想要/议价/担保交易/确认收货/自动确认/互评）、转转
- 边界：评价 API 层不动（另一 agent 在对齐好评率 API），只做 UI 展示与流程完善；后端新字段/接口可补 OpenAPI 契约

---

## 一、交易闭环

| # | 检查项 | 状态 | 现状 / 文件位置 | 差距说明 |
|---|--------|------|----------------|----------|
| 1.1 | 担保交易（平台托管） | ✅ 已有 | `secondhand-order/index.vue:499` 价格旁 `escrow-trade` 担保标识；`:609-612` 下单页担保说明；`:656-660` 订单详情"服务保障"卡；后端 `TradeEscrowState` 托管/放款状态机 | 资金由平台托管，买家确认收货后卖家 complete 才放款。标识已在详情/下单/详情三处呈现 |
| 1.2 | 下单→付款 | ✅ 已有 | `createSecondhandOrder` (`trade.ts:241`) → `paySecondhandOrder` (`:251`)；底部栏 `handleCreateOrder`/`handlePay` | AWAITING_PAYMENT → PAID 闭环完整，支付意图 503 fail-closed |
| 1.3 | 发货（卖家） | ✅ 已有 | `handleShip` (`:2320` 附近)；DELIVERY_MODES = CAMPUS_PICKUP / EXPRESS / IN_PERSON；EXPRESS 必填运单号 | 三种交付方式完整 |
| 1.4 | 确认收货（买家） | ✅ 已有 | `confirmSecondhandOrder` (`:271`)；SHIPPED 态底栏"确认收货"按钮 (`:793-797`) | 买家主动确认 |
| 1.5 | 超时自动确认 | 🟡 部分 | 后端 `SecondhandOrder.autoConfirmDeadline()` (`SecondhandOrder.java:410`) + `AUTO_CONFIRM` 超时任务（发货后 10 天自动确认→COMPLETED→放款）；但 **契约 `SecondhandOrder` schema 未暴露 `autoConfirmDeadlineAt` 字段**（`openapi.yaml:11341-11370`），前端无法显示"还剩 X 天自动确认"倒计时 | 后端能力已就绪，契约视图缺字段。需补后端视图字段 + OpenAPI + 前端倒计时提示 |
| 1.6 | 买家取消（未支付） | ✅ 已有 | `cancelSecondhandOrder` (`:287`)；AWAITING_PAYMENT 底栏"取消订单" (`:781-785`) | 未支付取消释放库存 |
| 1.7 | 退款申请 | ✅ 已有 | `requestSecondhandRefund` (`:275`)；REFUND_REASONS 六值（`:970-977`）；订单详情退款表单 (`:669-686`) | 理由 + 补充说明 |
| 1.8 | 卖家拒绝/退货登记 | ✅ 已有 | `returnSecondhandGoods` (`:301`)；`canReturnGoods` 底栏"标记退货已收到" (`:805-809`) | 全额退款放行条件完整 |
| 1.9 | 超时关单（未支付） | 🟡 部分 | 后端有超时关单（注释 `:856` "未支付订单的退出路径是等待超时关单（服务端责任）"），但前端无支付倒计时（PaymentOrder.expiresAt 有，`:666`） | 支付意图过期时间已显示；订单级超时关单靠服务端，前端如实提示即可（已有 hint "未支付订单自动关闭"） |
| 1.10 | 砍价/议价入口 | 🔴 缺失 | 有"我想要" toggle（`wantListing` `:341`，纯计数+收藏心，不通知卖家、不建会话）；有"聊一聊"按钮（`contactListingSeller` `:1714`，直接开 DM）；有商品留言区。**但没有闲鱼式"我想要"主 CTA**——当前"我想要"只是小 pill，且点击后只是 toggle 心，不引导议价 | 闲鱼"我想要"是底部主按钮，点击直接开聊。当前底部栏只有"立即购买"，议价只能找到右上角"聊"字。需把"我想要"提升为底部主按钮，点击直接开 DM 带商品卡片 |
| 1.11 | 面交流程（地点/时间） | 🟡 部分 | `tradeLocation`（卖家声明交易地点，`:509`）；`pickupAddress`（买家自取地点，下单时填，`:601`）；IN_PERSON/CAMPUS_PICKUP 交付方式。**但没有约定时间字段**——只能在 DM 里口头约 | 地点有事实；时间靠 DM。不强制加后端字段，DM 引导即可 |
| 1.12 | 纠纷/仲裁 | ✅ 已有 | `openSecondhandArbitration` (`:305`)；CLAIM_TYPES 四值（`:962-967`）；`submitSecondhandArbitrationEvidence` 举证（`:317`）；仲裁状态/案号/证据墙完整 | 与跑腿 dispute 对齐 |

---

## 二、IM 沟通（买卖衔接）

| # | 检查项 | 状态 | 现状 / 文件位置 | 差距说明 |
|---|--------|------|----------------|----------|
| 2.1 | 联系卖家→直接打开私聊 | ✅ 已有 | `contactListingSeller` (`:1714`)：`createDmConversation({peerUserId, source:'LISTING', listingId})` → 跳 `/v2/pages/chat/index?id=...&listingId=...&listingTitle=...` | source=LISTING 携带 listingId，服务端绑定商品会话 |
| 2.2 | 聊天里携带商品卡片 | 🟡 部分 | `chat/index.vue:31-35` listingContext 条：**只显示标题**（`listingContext.title`），无价格、无封面缩略图、无"去购买"按钮。点击条目 `openListing()` (`:549`) 跳商品详情 | 卡片过简。闲鱼商品卡片是"封面+标题+价格+我想要/立即购买"。需补：封面缩略图、价格、"去购买"主按钮 |
| 2.3 | 商品卡片点击回详情 | ✅ 已有 | `openListing` (`chat/index.vue:549`) 跳 `/v2/pages-trade/secondhand-order/index?listingId=...` | 但注意：secondhand-order 页接 listingId 参数会直接进入商品详情视图（view==='listing'），可达下单/购买 |
| 2.4 | 聊天里看价格/一键购买 | 🔴 缺失 | listingContext 条无价格、无购买按钮。需通过 `getListing` 拉取商品价格/封面，或从入口参数传递 | 在聊天页加载 listing 详情（getListing），渲染带封面+价格+购买CTA的卡片 |
| 2.5 | "我想要"生成会话提示给卖家 | 🔴 缺失 | `wantListing` 纯计数 toggle，不建会话、不发通知、不触达卖家 | 卖家不知道谁想要。短期不改后端通知（避免越界）；前端把"我想要"点击行为改为"toggle want + 直接打开 DM"（卖家在 DM 里自然收到咨询），与闲鱼行为对齐 |
| 2.6 | IM 发起的购买自动关联订单 | 🟡 部分 | 聊天页"去购买"跳商品详情页，由详情页 createSecondhandOrder 创建订单。订单详情页有"联系对方"按钮（`contactOrderPeer` `:1702`，source=ORDER）反向关联 | 方向：IM→商品详情→下单（可达）；订单→IM（已有）。IM 内不直接下单（符合闲鱼：聊天里点商品卡片回详情再买） |
| 2.7 | DM 列表商品会话标签 | ✅ 已有 | `dm-list/index.vue:106-108`：会话带 `listingId` 时显示"商品咨询"标签 | 标签已有 |

---

## 三、信用评价（对标闲鱼）

| # | 检查项 | 状态 | 现状 / 文件位置 | 差距说明 |
|---|--------|------|----------------|----------|
| 3.1 | 成交后互相评价 | ✅ 已有 | `rateSecondhandOrder` (`trade.ts:259`)；BUYER/SELLER 双侧；订单 COMPLETED 后可评（`isRateableOrder` `:1395`） | 双侧互评闭环 |
| 3.2 | 好评/差评/中评 | 🟡 部分 | 当前评价是 4 维 0-100 分制（score/communication/itemAccuracy/handoff，`SecondhandTransactionRating` schema `openapi.yaml:12382`），不是闲鱼好评/中评/差评三档 | **评价 API 层不动**（另一 agent 在对齐好评率）。UI 层不改评价维度，仅展示 |
| 3.3 | 追评 | 🔴 缺失 | schema 无追评字段/端点 | **评价 API 层不动**，不补 |
| 3.4 | 好评率展示：个人主页 | ✅ 已有 | `user-profile/index.vue:27-30`：`getUserRating` 展示好评率（rate% + 总数），无评价显示"暂无评价" | 已对接 `/api/v2/users/{id}/rating` |
| 3.5 | 好评率展示：商品详情卖家卡 | 🟡 部分 | `secondhand-order/index.vue:519` `sellerSummaryTextOf()` (`:1226`)：显示"成交 X 件 · 评分 Y"，数据来自 `getSellerSummary`（旧 ratingAverage）。**未对接新好评率 `/users/{id}/rating`**（另一 agent 在对齐） | UI 层复用现有 sellerSummary 展示；好评率 API 对接由另一 agent 负责，不越界 |
| 3.6 | 好评率展示：商品列表卡 | 🔴 缺失 | 发现瀑布流商品卡（`:166-169`）只显示卖家头像+昵称，无好评率/成交数 | 列表卡空间有限，暂不加分（闲鱼列表卡也不显示），详情页已有即可 |
| 3.7 | 实名/学生认证标识 | ✅ 已有 | 商品详情卖家卡 `sellerVerified()` (`:1555`)：`verification===VERIFIED` 显示"已认证学生"徽标（`:517`）；user-profile `:20` 蓝色认证勾 | 校园特色已外显 |

---

## 四、补齐计划（按优先级）

### P0 — 议价/我想要入口（闲鱼核心交互）
1. **商品详情底部栏**：在"立即购买"旁增加"我想要/聊一聊"主按钮（当前只有"立即购买"，联系卖家是右上角小"聊"字）。点击行为：toggle want（保留计数）+ 直接打开与卖家的 DM（携带商品卡片）。对齐闲鱼"我想要"→开聊。
2. **商品详情互动行**：现有"想要❤ + 收藏"pill 保留，但底部主 CTA 强化议价引导。

### P0 — 聊天商品卡片增强
3. **聊天页 listingContext 条**：从"只有标题"升级为"封面缩略图 + 标题 + 价格 + 去购买按钮"。通过入口参数带 priceAmountMinor/coverMediaId（避免额外请求），或聊天页 onMounted 时 `getListing(listingId)` 拉取。
4. **"去购买"按钮**：点击跳商品详情页下单视图（复用 openListing 路径）。

### P1 — 超时自动确认倒计时
5. **后端**：`SecondhandOrderView` 增加 `autoConfirmDeadlineAt` 字段（发货后自动确认截止时刻；SHIPPED 态返回，其余缺席）。
6. **OpenAPI**：`SecondhandOrder` schema 增加 `autoConfirmDeadlineAt` 可选字段。
7. **前端**：SHIPPED 状态订单详情显示"还剩 X 天自动确认收货"提示（基于 shippedAt + 契约字段）。

### P2 — 面交引导（轻量）
8. 订单详情 IN_PERSON/CAMPUS_PICKUP 态显示"请与卖家在约定地点当面验货后确认收货"提示（文案已有 `awaiting-in-person-trade`）。

### 明确不补（边界外）
- 好评率 API 对接（另一 agent 负责）
- 好评/中评/差评三档改造（评价 API 层）
- 追评（评价 API 层）
- "我想要"后端通知卖家（需后端新通知端点，非本轮范围；用"点击我想要→直接开 DM"前端行为替代）

---

## 五、测试与门禁
- `pnpm type-check`
- 相关单测：`secondhand-order/index.spec.ts`、`chat/index.spec.ts`
- 契约门禁：`node scripts/v2/check-contract-sync.mjs`（如 OpenAPI 变更）

---

## 六、补齐实施结果（2026-10-25）

### 已完成的补齐项

| 优先级 | 项目 | 改动文件 | 说明 |
|--------|------|----------|------|
| P0 | 议价/我想要入口 | `pages-trade/secondhand-order/index.vue` | 底部粘性栏新增"聊一聊"次级按钮（`checkout-chat`），与"立即购买"并排，对标闲鱼 [聊一聊] [立即购买]；点击直接 `contactListingSeller` 开 DM 带商品卡片 |
| P0 | 聊天商品卡片升级 | `pages/chat/index.vue` | listingContext 条从"只有标题"升级为"封面缩略图+标题+价格+去购买按钮"；onMounted 时 `getListing(listingId)` 异步补全价格/封面，失败降级为窄条 |
| P0 | 担保标识 | 已有，未改动 | `escrow-trade` 标识已在商品详情/下单页/订单详情三处呈现 |
| P1 | 超时自动确认倒计时 | 后端 `V2SecondhandOrderController.java` + OpenAPI `SecondhandOrder.autoConfirmDeadlineAt` + 前端 `autoConfirmHintOf()` | 后端注入 `CommercePolicy`，`SecondhandOrderView` 新增 `autoConfirmDeadlineAt` 字段（仅发货后返回）；OpenAPI 新增该可选字段；前端 SHIPPED 态显示"还剩 X 天/小时自动确认收货"黄色提示 |
| P2 | 面交引导 | 已有，未改动 | `awaiting-in-person-trade` 状态文案 + CAMPUS_PICKUP/IN_PERSON 交付方式 |

### 不补项（边界外）
- 好评率 API 对接（另一 agent 负责）
- 好评/中评/差评三档改造、追评（评价 API 层不动）
- "我想要"后端通知卖家（用前端"聊一聊"按钮替代，不新增后端通知端点）

### 测试结果

| 检查项 | 结果 |
|--------|------|
| `pnpm api:generate`（OpenAPI → TS 类型） | ✅ 通过 |
| `pnpm type-check`（9 个包全部） | ✅ 通过（9/9 successful） |
| `vitest run` chat/index.spec.ts | ✅ 20 tests passed |
| `vitest run` secondhand-order/index.spec.ts | ✅ 94 tests passed |
| `vitest run` i18n/i18n.spec.ts | ✅ 63 tests passed |
| `mvn compile` feige-web（主源码） | ✅ 通过 |
| `assert-v2-only.mjs` | ✅ 通过（hits=0） |
| `check-contract-sync.mjs` | ⚠️ 3 项失败均为既有问题（credit-score 已下线未登记、notification-channels allowlist 过期），**非本次改动引入**；新增字段漂移 0/0 |
| `mvn test` V2SecondhandOrderControllerTest | ⚠️ 测试编译失败于 `V2DirectMessageControllerTest`（DM 社交模块另一 agent 并行改动签名不匹配），非本次改动；主源码与本控制器单测逻辑已就位 |

### 改动文件清单
- `apps/mini-program/src/v2/pages-trade/secondhand-order/index.vue`（聊一聊按钮、canContactSeller、autoConfirmHintOf、样式）
- `apps/mini-program/src/v2/pages/chat/index.vue`（商品卡片升级、ensureListingContextFacts、priceYuanOfMinor、样式）
- `packages/i18n/src/locales/{zh-CN,zh-TW,en-US,ja-JP}/mini.json`（listingBuy、autoConfirmDays/Hours/Soon）
- `packages/api-contract/openapi.yaml`（SecondhandOrder.autoConfirmDeadlineAt）
- `server-v2/feige-web/.../V2SecondhandOrderController.java`（注入 CommercePolicy、新增 autoConfirmDeadlineAt 字段）
- `server-v2/feige-web/.../V2SecondhandOrderControllerTest.java`（setUp 补 CommercePolicy 实例）

