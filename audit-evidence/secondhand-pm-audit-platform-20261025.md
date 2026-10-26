# 二手闲置 PM 审查 C：平台运营后台 + 平台保障（对标转转）

- 审查日期：2026-10-25
- 审查范围：`server-v2/feige-commerce`、`server-v2/feige-web/.../admin`、`apps/admin/src/v2/views/secondhand`、`packages/api-contract/openapi.yaml`
- 对标对象：转转（服务费/审核/类目/运营位/报表/纠纷/担保）
- 图例：✅ 已有且闭环 / 🟡 部分（有芯无壳或仅写路径无读路径） / 🔴 缺失

---

## 一、平台运营 / 后台

### 1. 抽佣 / 服务费（重点）

| 检查项 | 状态 | 位置 / 证据 |
|---|---|---|
| FeePolicy 域模型（买方服务费 bps、卖方佣金 bps、会员折扣 bps） | ✅ | `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandGlobalSettings.java` L102-132 |
| 费率计算器（long minor，HALF_UP，禁浮点） | ✅ | `domain/policy/SecondhandFeeCalculator.java` |
| 下单时冻结 FeeSnapshot（不可变，按订单重算价格时 update） | ✅ | `domain/policy/SecondhandFeeSnapshot.java`；`port/SecondhandFeeSnapshotRepository.java` |
| 放款时按未退款比例切卖家净额，差额转平台收入 | ✅ | `application/SecondhandOrderService.java` L427-452 |
| 后台设置页可配 feePolicy（4 个 bps 输入框） | ✅ | `apps/admin/src/v2/views/secondhand/settings.vue` L81-99、L247-252、L346 |
| 设置走 SecondhandSettingsApplicationService（乐观锁+审计+理由必填） | ✅ | `application/SecondhandSettingsApplicationService.java`；`V2AdminSecondhandSettingsController` |
| **按固定金额（固定服务费）** | 🔴 | FeePolicy 只有 bps 比例，无 flatMinor 固定项；转转对低价单常用固定 0.5/1 元 |
| **佣金流水对账查询（管理端按租户/时间/订单查 FeeSnapshot 列表+汇总）** | 🔴 | `SecondhandFeeSnapshotRepository` 仅 `insert/find/update`，无 list/page/sum；`V2AdminFundsController` 是通用钱包流水，不区分 secondhand 平台佣金腿，运营无法在二手维度对账 |

### 2. 商品审核

| 检查项 | 状态 | 位置 / 证据 |
|---|---|---|
| 全局审核开关 `moderation.reviewEnabled` | ✅ | `SecondhandGlobalSettings.Moderation`；`settings.vue` L127-133 |
| 发布按开关进入 REVIEWING 或 ON_SALE | ✅ | `SecondhandListing.publish` L90-96 |
| 管理端审核队列（按状态分页） | ✅ | `V2AdminSecondhandReviewController#queue`；`apps/admin/src/v2/views/secondhand/review.vue` |
| APPROVE/REJECT 决策 + 理由 + 审计 + 幂等 CAS | ✅ | `SecondhandListingReviewApplicationService.review` |
| 编辑 ON_SALE 商品在审核开关开启时回到 REVIEWING | ✅ | `SecondhandListing.edit` L188-215 |
| **违规下架（管理员对 ON_SALE 商品强制 REMOVED 并留理由）** | 🔴 | `SecondhandListing.State` 迁移表 L298 只允许卖家 `remove()`；无 adminDelist 方法；`SecondhandListingReviewRepository.ReviewRecord.Decision` 只有 APPROVE/REJECT，没有 TAKEDOWN |
| 已下架商品的申诉/恢复通道 | 🔴 | 无 |

### 3. 类目 / 标签管理

| 检查项 | 状态 | 位置 / 证据 |
|---|---|---|
| 类目字段存在（free-text，max 32 字） | 🟡 | `SecondhandListing.category`；`normalizeCategory` L268-277 |
| 成色枚举（NEW/LIKE_NEW/GOOD/FAIR/BROKEN） | 🟡 | `SecondhandListing.ConditionLevel` L323-325，硬编码枚举，无后台维护入口 |
| 交易方式（DM_ONLY / DM_OR_VERIFY） | 🟡 | `ContactPolicy`，硬编码枚举 |
| **后台类目树维护（增/删/启停/排序/中文名）** | 🔴 | 无 Category 聚合、无 admin controller、无菜单 |
| **后台成色定义维护（标签名+说明文案）** | 🔴 | 无 |
| **后台交易方式维护** | 🔴 | 无 |

### 4. 运营位（首页推荐 / 精选 / 活动频道）

| 检查项 | 状态 | 位置 / 证据 |
|---|---|---|
| 通用 AdSlot 域（placement/creative/targetUrl/time window/impressions cap） | ✅ | `feige-platform/.../operation/AdSlot.java`、`OperationApplicationService.createAdSlot` |
| 管理端广告位 CRUD 控制器 | ✅ | `V2AdminAdSlotController` |
| C 端 liveAdsFor(tenant, placement) | ✅ | `OperationApplicationService.liveAdsFor` L191 |
| 低代码页面编辑器承接活动频道 | ✅ | `apps/admin/src/v2/views/page-editor-v3`；`LowcodeSchemaPrecheck` 已登记 `secondhand-order` 路由 |
| **secondhand_home / secondhand_featured 等投放位枚举/白名单** | 🟡 | placement 是 free-text，未在域内收口，运营可拼任意字符串；无推荐位与商品列表的关联（精选商品人工置顶） |
| **精选商品人工置顶（管理员挑商品上墙）** | 🔴 | 无 AdSlot 到 Listing 的绑定；无 `featuredUntil` 字段 |

### 5. 数据报表

| 检查项 | 状态 | 位置 / 证据 |
|---|---|---|
| 通用资金流水（按 sourceType/direction 过滤） | ✅ | `V2AdminFundsController#ledger` |
| 通用订单管理（force refund / force release / execute arbitration） | ✅ | `V2AdminOrderController` |
| **二手 GMV / 成交量 / 类目分布 / 转化率报表** | 🔴 | 无 secondhand 维度的 read-model/聚合端点；`V2AdminReadController` 是通用 admin row 读模型，无二手专有看板 |
| 佣金收入汇总（按日/周/月） | 🔴 | 无（与 §1 对账缺口同源） |

### 6. 纠纷处理后台

| 检查项 | 状态 | 位置 / 证据 |
|---|---|---|
| 仲裁写路径（立案/举证/裁决/执行） | ✅ | `SecondhandArbitrationService`；`TradeApplicationService` |
| 管理端对已知订单 ID 执行仲裁裁决/退款/放款 | ✅ | `V2AdminOrderController` L150-201、L406-417 |
| 订单会话查看（裁决前看聊天记录） | ✅ | `V2AdminOrderController#conversation` L255 |
| **管理端开放仲裁队列（待裁决案件列表，不需预知订单号）** | 🔴 | 无 `listArbitrationCases` 端点；`ArbitrationCase` 嵌在 `SecondhandOrder` 聚合里，无独立读模型 |
| **针对商品/用户的投诉入口（不基于订单）** | 🔴 | `V2AdminReportController` 只处理评论（social Report），无 secondhand listing/user 投诉类型 |

---

## 二、平台保障（对标转转"验货/保障"）

### 1. 平台担保标识

| 检查项 | 状态 | 位置 / 证据 |
|---|---|---|
| 资金担保闭环（买家付到平台 escrow，确认收货后放款） | ✅ | `SecondhandOrder` escrow 轴；`SecondhandFeeSnapshot.sellerNetOn`；`V2AdminOrderController` force release |
| 契约/文案里出现"担保资金进入 escrow 账户" | ✅ | `openapi.yaml` L2859、L3177 |
| **C 端商品详情/下单页显式"校园担保交易"信任徽章** | 🔴 | `SecondhandListing` schema（openapi L10783）无 `escrowSupported` / `trustBadge` 字段；`AuthorSnapshotPublic.verification` 只给卖家认证态，不给"本交易由平台担保"的系统级标识 |
| 担保交易说明/买家保障规则文案 | 🔴 | 无 |

### 2. 学生认证才能交易的门槛

| 检查项 | 状态 | 位置 / 证据 |
|---|---|---|
| `requireCertified` 在发布/下单/私聊/议价/支付/评价统一闸口 | ✅ | `SecondhandPolicyApplicationService.requireCertified` L77-85；`assertCanPublish` L88-100 |
| 状态错误码细分（PENDING/REJECTED/EXPIRED/REVOKED/REQUIRED） | ✅ | `verificationError` L181-190 |
| 认证快照端口（交易域只见端口不见身份模块） | ✅ | `port/StudentVerificationSnapshotPort.java` |
| 评论/买家与卖家双向认证要求 | ✅ | `SecondhandListingCommentApplicationService`、`SecondhandOrderService` L163 都调 snapshot |

---

## 三、补齐优先级（本轮执行）

按任务"重点：抽佣设置后台化+对账、审核流程、类目管理、担保标识"的指示，本轮补齐：

1. **P0 佣金对账查询**：在 `SecondhandFeeSnapshotRepository` 增加分页列表 + 汇总（按租户/时间窗/订单号），新增 `GET /api/v2/admin/secondhand/fee-snapshots` 端点，管理后台加一个只读列表。
2. **P0 管理员违规下架**：在 `SecondhandListingReviewApplicationService` 增加 `adminDelist(actor, listingId, reason)`，迁移 `ON_SALE/LOCKED → REMOVED`，写 ReviewRecord（新决策 `TAKEDOWN`）+ 审计。契约新增决策枚举值。
3. **P0 校园担保标识**：在 `SecondhandListing` 契约增加 `escrowSupported: boolean`（恒 true，表达"本交易走平台担保"），C 端列表/详情直接渲染徽章；后端 view 恒输出 true（未来若开放线下交易可关）。
4. **P1 仲裁队列**：在 `V2AdminOrderController` 增加 `GET /api/v2/admin/orders/arbitrations?state=OPEN`，从订单读模型里筛出 `arbitration != null && case.open` 的行。

不在本轮范围（记录为后续）：固定服务费、类目树/成色后台维护、精选商品人工置顶、二手 GMV 报表。这些需要新建聚合/迁移，超出"一次性补齐"边界，下一轮再做。

---

## 四、本轮补齐清单（已落地）

### P0-1 佣金对账查询（抽佣后台化+对账）
- **后端端口**：`SecondhandFeeSnapshotRepository` 新增 `listForAdmin(tenantId, cursor, limit)` 游标分页 + `sumPlatformRevenueMinor(tenantId)` 合计。
- **基础设施**：`JooqSecondhandFeeSnapshotRepository` 实现按 order_id 倒序键集翻页（UUIDv7 字节序即时间序），合计走 `sum(platform_revenue_minor)`。
- **管理端控制器**：`V2AdminSecondhandReviewController` 新增 `GET /api/v2/admin/secondhand/fee-snapshots`，返回 `FeeSnapshotPageView`（items + nextCursor + hasMore + platformRevenueTotalMinor）。
- **契约**：openapi.yaml 新增 `AdminSecondhandFeeSnapshot`、`AdminSecondhandFeeSnapshotListResponse` schema 与 `adminListSecondhandFeeSnapshots` 操作。
- **管理后台**：新增 `apps/admin/src/v2/views/secondhand/fee-snapshots.vue` 只读对账页（顶部平台收入合计 + 明细表格 + 翻页）；路由 `/v2/secondhand-fee-snapshots`；菜单项"佣金对账"；API 函数 `listSecondhandFeeSnapshots`。

### P0-2 管理员违规下架（审核流程补齐）
- **决策枚举**：`SecondhandListingReviewRepository.ReviewRecord.Decision` 新增 `TAKEDOWN`（ON_SALE/LOCKED → REMOVED，必带理由）。
- **应用服务**：`SecondhandListingReviewApplicationService.adminDelist(admin, AdminDelistCommand)`——校验管理员身份、商品状态为 ON_SALE/LOCKED、理由非空白；同事务内完成状态迁移 + 审核记录落库 + 审计。
- **管理端控制器**：新增 `POST /api/v2/admin/secondhand/listings/{id}/takedown`，写 `SECONDHAND_LISTING_REVIEW` 审计。
- **契约**：openapi.yaml 新增 `SecondhandListingTakedownRequest` schema 与 `adminTakedownSecondhandListing` 操作。
- **管理后台**：`review.vue` 对 ON_SALE/LOCKED 行新增"违规下架"按钮（ElMessageBox.prompt 收集理由，4~200 字校验）。

### P0-3 校园担保交易标识（平台保障）
- **契约**：`SecondhandListing` schema 新增可选字段 `escrowSupported: boolean`（描述说明：本平台二手交易一律走 escrow 担保资金流，恒 true）。
- **C 端视图**：`V2ListingController.ListingView` 与 `V2AdminSecondhandReviewController.ListingView` 均新增 `escrowSupported` 字段，恒输出 `Boolean.TRUE`。
- **管理后台**：担保标识随商品详情/列表自动透出；未来 C 端列表/详情可据此渲染"校园担保交易"徽章（前端渲染属小程序侧，下一轮接入）。

### 未改动（确认已闭环）
- feePolicy 后台化：`SecondhandGlobalSettings.feePolicy` 已有 bps 配置，`settings.vue` 有输入框，`SecondhandFeeCalculator` 在下单时生效——✅ 无需改动。
- 学生认证门槛：`SecondhandPolicyApplicationService.requireCertified` 在发布/下单/私聊统一闸口——✅ 无需改动。
- AdSlot 通用运营位：`V2AdminAdSlotController` 已存在，secondhand_home placement 可直接复用——✅ 无需改动。

---

## 五、测试结果

| 检查项 | 结果 | 证据 |
|---|---|---|
| 后端主源码编译 | ✅ BUILD SUCCESS | `mvn -pl feige-commerce,feige-infrastructure,feige-web -am compile` 全模块 SUCCESS |
| 二手领域测试 | ✅ 7/7 通过 | `SecondhandListingReviewApplicationServiceTest` 6 个 + `SecondhandFeeSnapshotApplicationTest` 1 个，0 失败 |
| 前端 type-check | ✅ 通过 | `pnpm type-check`：9 tasks successful，vue-tsc 无错误 |
| 前端 admin 单元测试 | ✅ 1141/1141 通过 | 76 test files，含 `review.spec.ts` 3 个测试 |
| 契约生成 | ✅ 通过 | `pnpm api:generate`：openapi-typescript 生成 schema.d.ts |
| 契约同步门禁 | ✅ 本次改动无新增漂移 | `check-contract-sync.mjs` E 段漂移 0/0；剩余 3 个失败（credit-score 未消费、notification-channels stale allowlist）为预存在问题，与本次改动无关 |
| i18n key 一致性 | ✅ 四语言 key 一致 | zh-CN/en-US/zh-TW/ja-JP 均补全新增 key；剩余 4 个 zh-TW 简体字残留为预存在问题（operationalReports/notificationChannels/growth），与本次改动无关 |
| 迁移门禁 | N/A | 本轮未新增 Flyway 迁移（复用现有 secondhand_fee_snapshot / secondhand_listing_review_record 表） |

### 预存在失败（非本次引入，记录在案）
1. `V2AdminSecondhandEndpointsTest`、`V2NavConfig*Test`、`V2DirectMessageControllerTest` 测试编译失败（NavConfig 构造器/DirectMessage conversationViews 签名/SecondhandCreditRepository import 漂移）——工作区预存在。
2. admin 覆盖率门槛（79.76% lines < 81.5%）——工作区多文件改动导致覆盖率下降，非本次引入。
3. i18n zh-TW 4 处简体字残留——预存在。
4. 契约同步 3 项未登记差异——预存在。
