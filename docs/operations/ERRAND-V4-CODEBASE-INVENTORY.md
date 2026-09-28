# Errand V4 代码盘点与变更地图（Task 0.1）

> 盘点时点：2026-09-29；分支 `codex/errand-v4-fulfillment`（基线 fea94e63）。
> 证据：`audit-evidence/errand-v4/T0.1-rg-inventory.txt`（`rg -n "errand|Errand|/api/v2/errand" packages/api-contract server-v2 apps/mini-program/src/v2 apps/admin/src/v2`，1423 行）。
> 迁移目录最高版本执行时复核为 **V36**，本计划使用 **V37/U37**。

## 1. 接口与调用者（每个接口只出现一次）

### 1.1 公开跑腿 API（`/api/v2/errand/**`）

| 端点 | Controller | 用例 | 请求体 | 小程序调用点 | 契约 operationId |
|---|---|---|---|---|---|
| GET `/api/v2/errand/orders` | `V2ErrandOrderController.listErrandOrders`（feige-web，L109） | `ErrandApplicationService.listMine` | —（state 过滤被显式 503 拒绝） | `trade.ts listErrandOrders` → `errand-order/index.vue` | `listErrandOrders` |
| GET `/api/v2/errand/orders/open` | `listOpenOrders`（L133） | `openPool` | — | `trade.ts listOpenErrandOrders` | `listOpenErrandOrders` |
| POST `/{id}/accept` | `acceptErrandOrder`（L152） | `acceptOwnOrder`（服务端算配额） | **无**（V4 需加定位同意+首点） | `acceptErrandOrder` | `acceptErrandOrder` |
| POST `/{id}/pickup` | `pickupErrandOrder`（L166） | `markPickedUp` | `{pickupCode, weightKg?}`（pickupCode 现在只作非空引用，不落库） | `pickupErrandOrder`（取件码输入） | `pickupErrandOrder` |
| POST `/{id}/deliver` | `deliverErrandOrder`（L184） | `markDelivered` | `{proofMediaIds(1..9), note?}`（拼接成引用串，**不落库**） | `deliverErrandOrder`（先上传媒体） | `deliverErrandOrder` |
| POST `/{id}/complete` | `completeErrandOrder`（L200） | `complete`（固化收益+投结算命令） | **无** | `completeErrandOrder`（发布者"完成订单"按钮） | `completeErrandOrder` |
| POST `/{id}/cancel` | `cancelErrandOrder`（L210） | `cancel` | `{reason(enum), note?}` | `cancelErrandOrder`（发布者二次确认） | `cancelErrandOrder` |
| GET/PUT `/api/v2/errand/riders/me` | `V2ErrandRiderController`（feige-web/rest/commerce） | `RiderApplicationService` | RiderProfileUpdateRequest | `getMyRiderProfile/updateMyRiderProfile` | `getMyRiderProfile` 等 |
| GET/PUT `/api/v2/errand/riders/me/eligibility` | 同上 | `myEligibility/submitMyRiderEligibility` | acceptedTermsVersion | `getMyRiderEligibility/submitMyRiderEligibility` | 同名 |

### 1.2 管理后台既有跑腿面

| 端点 | 位置 | 说明 |
|---|---|---|
| POST `/api/v2/admin/orders/{id}/actions`（ERRAND 分支） | `V2AdminOrderController`（L119-138） | FORCE_COMPLETE/违约回退/退款审核等，走 `ErrandApplicationService`，approvalId 必填，`AdminAuditService` 审计 |
| GET `/api/v2/admin/orders`（bizType=ERRAND） | admin orders 列表 | admin 无独立跑腿页；`apps/admin/src/v2/api/admin.ts` 无 errand 函数（0 命中），状态词在 `views/shared/format.ts ORDER_STATE_TEXT/TAG/DOMAIN` |

**后台没有跑腿工作台、救援队列、配置中心、用户档案页——全部为 V4 新增。**

### 1.3 订单创建入口

`ErrandApplicationService.placeOrder`/`PlaceErrandOrder` 存在但**无生产调用方**（仅测试 IT 使用）；OpenAPI 无 create 端点、无 ErrandOrderCreateRequest schema；小程序页面自述"没有发布跑腿订单端点"。V4 范围（本计划 Global Constraints 与 §1.2）不要求新增创建端点；策略快照在 V4 通过 V37 回填存量订单 + 新订单由 placeOrder 冻结（调用方仍为测试/后续产品化）。

## 2. 数据与任务盘点

### 2.1 表（建表迁移）

| 表 | 迁移 | 关键列 | 说明 |
|---|---|---|---|
| `errand_order` | V1 L411（+V14 状态机持久化、V21 paid_at、V25 rider_income 可空、V27 pending_refund_ticket） | `order_state VARCHAR(24)` 存领域枚举名；`service_type`（聚合未承载，写常量 OTHER）；`pickup_code VARBINARY`（密文，**当前无写入口**）；`accept_deadline_at/due_at`；三轴 state 列 | V37 需状态值迁移+新列 |
| `errand_rider_profile` | V1 L436 | qualification_level/allowed_zone/时段 | 骑手资质 |
| `errand_rider_document` | V18 L68 | 入驻材料 | |
| `logistics_event` | V1 L454 | append-only，**当前无写入口** | |
| `media_object` | V1 L173 | owner 归属（非订单）、moderation_state、sha256、retention_until | 证据校验要在此之上加订单归属 |
| `outbox_event`/`dead_letter_event`/inbox | V5 | lease/retry/DEAD | durable outbox 已有 |
| `trade_order_move` | 审计（JooqStateMoveAudit） | 五轴 from/to + operator + approvalRef | 完成方式可由此回溯 |
| `notification` | — | kind=模板键原样，参数 AES-GCM | 渲染在 platform |
| `account` | V1 L33 | `phone_ciphertext`（AAD=`account:<id>:phone`）+ `phone_hmac_index` | 明文唯一生产读点 `JooqNotificationPreferenceGateway.phoneNumberForSms` |

### 2.2 迁移最高版本

`V36__feedback_reply_and_submission_idempotency.sql`（rollback `U36`）。**下一个：V37/U37**（执行时已复核）。

### 2.3 后台定时任务

`OutboxDispatcher`（500ms 轮询）→ `OutboxPublisher`（lease/退避/死信）。超时类任务走扫描模式：`ErrandApplicationService.dueTimeouts/applyTimeout`（TimeoutKind 4 种），由 bootstrap dispatcher 驱动。**无 errand 专用 job/lease 表**；自动完结沿用扫描+CAS 口径，阻断原因落订单行。

## 3. 风险清单（Task 0.1 Step 3）

| # | 风险 | 影响 | V4 处置 |
|---|---|---|---|
| R1 | 现有 complete **无 body**（契约 x-protocol-rules L66 明示） | V4 改为收货码完成，旧调用方（mini 页按钮）必须同步删除 | 契约直改 + 调用方迁移 + 契约测试更新（§2.3 直接重构） |
| R2 | `proofMediaIds` 只拼成引用串、**不落库**；pickup 的 pickupCode 同样不落库 | "证据"目前完全不可追溯 | 新 `errand_evidence` 表 + 归属/策略校验 |
| R3 | 存量订单无策略快照、无收货码 | 历史订单行为差异 | V37 回填快照（迁移默认值）；存量 DELIVERED 单无收货码 → 只能走自动完结/管理员完结，收货码完成要求快照有码（码在送达时生成——存量 DELIVERED 单送达发生在迁移前，`receipt_code` 行缺失 → 收货码完成返回稳定错误，走管理员救援） |
| R4 | 旧客户端可能发送空字段/旧字段（pickupCode、无 body complete） | 422/409 噪音 | 契约废弃字段直接删除，DTO 不再绑定；旧客户端调 /complete 无 body → 422 REQUIRED_BODY（稳定错误码） |
| R5 | 媒体 URL 过期（签名 TTL 10 分钟） | 前端不能持久化 URL | 证据响应只给 mediaId，查看时实时签发 |
| R6 | 消息重复/页面重复点击 | 双完成/双退款 | 幂等键（client 已内建）+ CAS + 完成事实唯一约束 |
| R7 | 状态词汇 6 处散布（mini STATE_LABELS、admin ORDER_STATE_TEXT/TAG/DOMAIN、契约 ErrandOrderState+AdminOrderState、local-filter-gating 断言） | 漏改即脏 UI | 变更地图 §5 全部列出，逐一迁移 |
| R8 | 契约三方门禁（check-contract-sync.mjs 路由/请求/响应/枚举四刀 + contract.spec ROUTE_TABLE 127 条 + generated-sync 逐行比对） | 新端点必须前端调用或登记豁免 | 每个新端点同步实现调用方；无法同步的登记豁免 |
| R9 | `ErrandOrderState` 领域枚举改名波及 jOOQ 生成代码（build 时再生成）与 DB 存量行 | 迁移顺序敏感 | V37 先迁移数据值，Java 枚举同轮改名（同仓发布，无滚动兼容负担——staging 单副本） |
| R10 | EXPIRED 不在 V4 词表 | 超时/违约流折叠为 CANCELLED+close kind 事实 | V37 数据迁移 EXPIRED→CANCELLED + 新列 `close_kind` |
| R11 | 手机号在 `account` 表加密，identity 无读取服务 | 联系窗口需要新端口 | 新 `ContactDirectoryPort`（infrastructure 用同一 AesGcmCipher/AAD） |
| R12 | 契约 `AdminOrderState` 是两台机器并集 | 跑腿枚举改名必须同步改并集 | 契约+admin format.ts 同步 |

## 4. 测试布局

- 单测：`feige-commerce/src/test`（CommerceFakes 全套 fake；服务级测试如 ErrandSettlementIdempotencyTest 用 placed()/paid()/accept()/deliver() helper）。
- 集成：`feige-bootstrap/src/test/.../commerce/ErrandLifecycleChainIT.java`（@Tag("integration")+Testcontainers MySQL，手装 jOOQ/服务，非 Spring 上下文）；默认 surefire 排除 integration 组，`-Pintegration` 激活。
- 契约：`packages/api-contract/tests/contract.spec.ts`（手抄 ROUTE_TABLE 必须与 YAML 一致）+ `generated-sync.spec.ts`（生成物逐行比对）。
- 门禁：check-contract-sync.mjs（三方对账）、check-v2-migrations.mjs（V/U 配对）、check-schema-catalog.mjs（新表必须登记 catalog）、check-metric-emission/metrics-contract（指标双向棘轮）。

## 5. 文件变更地图（V4 执行将触碰的文件）

**后端领域/应用**
- 改：`ErrandOrderState.java`（V4 词表）、`ErrandOrder.java`（迁移方法+快照+完成事实入参）、`ErrandApplicationService.java`（accept 带同意+首点、pickup/deliver 带证据、收货码完成、异议、自动完结资格评估）
- 增：`ErrandFulfillmentTransitionPolicy.java`、`ErrandEvidence.java`、`ErrandEvidenceService.java`、`ErrandLocationService.java`、`ErrandLocationConsent.java`、`ErrandReceiptCodeService.java`、`ErrandCompletionFact.java`、`ErrandFulfillmentConfigService.java`（配置中心）
- 增端口：`ErrandEvidenceRepository`、`ErrandLocationRepository`、`ErrandReceiptCodeRepository`、`ErrandCompletionFactRepository`、`ErrandDisputeRepository`、`ContactDirectoryPort`
- 改：`EventKind`（新增 errand.v4 事件）、`ErrorCode`（60xxx 追加）

**基础设施**
- 改：`JooqErrandOrderRepository.java`（新谓词/新列映射）
- 增：上述端口的 jOOQ 适配器 + `JooqContactDirectory`（复用 AesGcmCipher）

**Web**
- 改：`V2ErrandOrderController.java`（V4 DTO/响应）
- 增：`V2ErrandFulfillmentController.java`（location/receipt-code/dispute/contact）、`V2AdminErrandController.java`（工作台/救援/配置/档案/敏感联系）
- 改：`V2AdminOrderController.java` ERRAND 分支语义对齐 V4

**迁移**
- 增：`V37__errand_v4_fulfillment.sql` + `rollback/U37__errand_v4_fulfillment.sql`（+schema_catalog 登记）

**契约**
- 改：`packages/api-contract/openapi.yaml`、重新生成 `generated/typescript/schema.d.ts`、`tests/contract.spec.ts` ROUTE_TABLE

**小程序**：`pages/errand-order/index.vue`+spec、`services/api/trade.ts`（+定位/证据/收货码/异议封装）
**后台**：`api/admin.ts`、`views/errand/{index,detail,settings}.vue`+spec、`router/index.ts`、`routes-smoke.spec.ts` V2_API_NAMES、`views/shared/format.ts` 状态词、`capability.ts`

## 6. 兼容性决策（§2.3 规则落纸）

| 决策 | 选择 |
|---|---|
| complete 无 body → 收货码完成 | **直改契约**：`/complete` 废弃删除，新增 `/receipt-code`；mini 完成按钮改为收货码输入（同一变更内迁移）；契约测试同步 |
| pickup 的 pickupCode | **删除**：取货凭证改为阶段照片（快照策略）；旧字段不保留 |
| deliver 的 proofMediaIds | **语义升级**为 `evidence.mediaIds`（阶段化），旧平铺字段删除 |
| EXPIRED 状态 | 折叠 `CANCELLED` + `close_kind` 事实（契约本就折叠展示） |
| 存量 COMPLETED 完成方式 | V37 以 `trade_order_move` 审计回溯 actor：party→COMPLETED_MANUAL、admin→COMPLETED_ADMIN、system/缺失→COMPLETED_AUTO + 完成事实标记 `backfilled=true`（缺口可查，不伪装原始事实） |
| state 列表过滤（现 503） | V4 状态为单值词表 → 提供谓词支持，解除 503 |
| AdminOrderState 并集 | 同步更新（跑腿新词表替换旧 4 值） |
