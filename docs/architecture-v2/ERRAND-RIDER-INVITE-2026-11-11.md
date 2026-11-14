# 跑腿「定向邀约」设计与落地（V175，2026-11-11）

> 一句话：后台可以**点名请**某位骑手接这一张跑腿单，但接单动作永远由骑手本人完成。
> 本功能只写一条「我请了他」的邀约事实，不改订单的 `riderId` / `ACCEPTED`。

## 1. 为什么不叫「指派」

把一张单直接塞给某位骑手，看起来更快，但会把三件本来由骑手与系统共同裁决的事一次性跳过：

- **定位同意**：接单必须携带定位同意的版本与首个有效定位点（V4 破坏性变更，`ErrandAcceptRequest`）；
- **资质与配额**：骑手档案状态、资质等级、当日接单上限都在接单动作里校验；
- **并发裁决**：同一张单多人抢，靠条件更新（CAS）决定唯一胜出者。

后台单方面写入 `riderId`＋`ACCEPTED`，一旦这位骑手没看手机、正在停用期、或当日配额已满，
这张单就压在一个人身上，发布者还在等——比「暂时没人接」更难解释，也没有出口。

所以：**邀约只表达意愿传递，接单仍是骑手的一步。** 骑手点「去接单」走的是原有
`POST /api/v2/errand/orders/{id}/accept`，一个校验都不少。

## 2. 数据模型

迁移：`V175__errand_rider_invite.sql`（回滚 `U175`）。

表 `errand_rider_invite`：

| 列 | 说明 |
| --- | --- |
| `invite_id` | 邀约主键（PublicId） |
| `tenant_id / order_id / rider_id` | 唯一键 `(tenant_id, order_id, rider_id)`：同一单同一骑手只有一行，重复邀约走 upsert |
| `status` | 落库值只有 `PENDING` / `DECLINED` |
| `expires_at` | 有效期终点（缺省 +120 分钟，允许 5–1440） |
| `invited_by / updated_at / created_at` | 发起人与时间 |

索引：`idx_rider_invite_inbox(tenant_id, rider_id, status, expires_at)`（骑手收件箱）、
`idx_rider_invite_order`（订单侧「请过谁」）。表分类已登记 `schema_catalog`。

**过期不落库**：没有 `EXPIRED` 状态、也不跑定时任务。`expired` 由服务端当前时间与 `expires_at`
比较后**读时推导**——漏跑的定时任务会让「过期了还显示待处理」长期存在，而读时推导不会。

## 3. 规则

- 只有「可接单」态可邀约：`PAID` 且订单 `riderId` 为空，否则 `409 ERRAND_INVITE_NOT_ALLOWED`；
- 同一单同一骑手重复邀约**幂等**：刷新 `expires_at`、`invited_by`，并把上次的 `DECLINED` 重置为 `PENDING`；
- 骑手拒绝（`POST .../decline`）只改邀约：订单继续留在接单广场，别人不受影响，后台可换人再请；
  已过期 / 已拒绝 / 订单已被接走 → `409 ERRAND_INVITE_CLOSED`；
- 骑手收件箱只返回 `PENDING`、未过期、**且订单仍无骑手**的行；订单被接走（含本人接走）后自动消失——
  接单事实只写在订单上，邀约表不回写；
- 收件箱不返回手机号与详细地址：那两样仍走下单后的联系方式窗口。

错误码：`ERRAND_INVITE_NOT_ALLOWED(60_020, 409)`、`ERRAND_INVITE_NOT_FOUND(60_021, 404)`
（不区分「没有」与「不是你的」，避免探测他人邀约）、`ERRAND_INVITE_CLOSED(60_022, 409)`。

## 4. 接口与契约

契约 `packages/api-contract/openapi.yaml`（已 `pnpm api:generate` 重生成 `schema.d.ts`）：

| 方法 | 路径 | operationId | 角色 |
| --- | --- | --- | --- |
| POST | `/api/v2/admin/errand/orders/{id}/rider-invites` | `inviteErrandRider` | SCHOOL_ADMIN / PLATFORM_ADMIN |
| GET | `/api/v2/admin/errand/orders/{id}/rider-invites` | `listErrandRiderInvites` | SCHOOL_ADMIN / PLATFORM_ADMIN |
| GET | `/api/v2/errand/rider-invites` | `listMyErrandRiderInvites` | STUDENT |
| POST | `/api/v2/errand/rider-invites/{id}/decline` | `declineErrandRiderInvite` | STUDENT |

Schema：`AdminErrandRiderInviteRequest{riderId, ttlMinutes?, reason?}`、
`AdminErrandRiderInviteRow{inviteId, riderId, state, expired, expiresAt, updatedAt}`、
`AdminErrandRiderInvites{items}`、`RiderInvitePage{items}`、
`RiderInviteRow{inviteId, orderId, orderNo, feeAmountMinor, currency, serviceWindowStart?, serviceWindowEnd?,
pickupPoint?, deliverToPoint?, distanceMeters, expiresAt}`、`RiderInviteDeclined{inviteId, state}`。

权限：后台两条落在 `/api/v2/admin/errand/**` → 细闸 `AdminPermissionInterceptor` 规则 `errand.orders`；
写操作强制 `Idempotency-Key`。

审计：`AdminAuditService.SensitiveAction.ERRAND_RIDER_INVITE`，**不要求第二人审批**——不动钱、不改订单状态，
理由缺省「后台定向邀约骑手接单」。

**邀约触达（2026-11-11 追加，owner 拍板"要"）**：走仓库既有的**单事件单出口**，不再由交易域直写通知行：

1. 邀约行 `upsert` 成功后，`ErrandRiderInviteService` 发一条领域事件
   `ERRAND_RIDER_INVITED`（`errand.riderInvited`，`Category.TRADE`，聚合根 `errand_rider_invite`），
   负载带 `orderId / riderId / inviteId / orderNo / ttlMinutes`。事件写 outbox，失败不回滚邀约。
2. `TradeOrderNotificationHandler.onErrandRiderInvited` 消费它，调
   `NotificationApplicationService.notifyRecipient` 落**一份**通知事实（`kind=ERRAND_RIDER_INVITE`，
   `route=/v2/pages-trade/rider-invites/index`），并同时扇出三路渠道：**WEBSOCKET（App 内实时推送/红点）**、
   微信订阅消息、服务号模板（微信两路按 `notification_channel_config` 的模板 ID 决定，未配置即 fail-closed
   降级为站内 + WS，不伪装送达）。
3. `V176` 给 `notification_channel_config` 种一行 `ERRAND_RIDER_INVITE` 默认配置（模板 ID 留空 = 未配置，
   路由兜底指向骑手待办页），运维日后要开微信推送只需填模板 ID，不用再改代码。

两条口径要记住：

- **通知是旁路**：先落邀约再发事件，通知链路失败（去重命中 / 渠道故障 / 消费重试中）不回滚邀约——
  骑手仍能在「定向邀约」待办里看到，只少这一次提醒；
- **同一单同一骑手只提醒一次**：事实唯一键是
  `system:ERRAND_RIDER_INVITED:errand_order:<orderId>`（`actor` 传 null 记系统动作，换哪个管理员来邀都是同一把键），
  后台连点两下、或者"昨天拒了今天再请"都不会二次提醒——这是 owner 2026-11-11 明确选择的"不用了"，
  靠待办列表刷新有效期来体现"重新请了"。

**有效期可自选（2026-11-11 追加，owner 拍板"时间我可以自己设置"）**：契约 `ttlMinutes`（5–1440）已有，
两端都给它做了"人话档位"：30 分钟 / 1 / 2 / 6 / 12 / 24 小时；**缺省 2 小时不显式传参**，直接走服务端缺省，
避免默认值在契约与页面两处漂移。

出参值域闸：`AdminErrandRiderInviteRow.state` 已登记 `AdminStateVocabulary.EMITTED`
（常量 `INVITE_STATE = [PENDING, DECLINED]`），构造点过 `requireEmitted`（域外 500，不把陌生值原样发到页面）。

## 5. 后端落点

- `feige-bootstrap/.../db/migration/V175__errand_rider_invite.sql`（+ `rollback/U175`）；
  `V176__errand_rider_invite_notify_config.sql`（+ `rollback/U176`，邀约通知的渠道配置行）
- `feige-commerce/.../domain/errand/ErrandRiderInvite.java`：领域记录（`State{PENDING, DECLINED}`、
  `expiredAt/actionableAt/reissuedAt/declinedAt`）
- `feige-commerce/.../port/ErrandRiderInviteRepository.java`：端口 + `InboxRow`（含 orderNo/费用/服务窗口/取送点/距离）
- `feige-commerce/.../application/ErrandRiderInviteService.java`：`invite / inbox / decline / listByOrder`，TTL 夹取；
  落邀约后发 `errand.riderInvited` 事件（旁路，失败不回滚）
- `feige-infrastructure/.../db/commerce/JooqErrandRiderInviteRepository.java`：`onDuplicateKeyUpdate` 只更新
  `status / expires_at / invited_by / updated_at`；收件箱 `join errand_order` 且 `ORDER_RIDER.isNull()`
- `feige-contracts/.../event/EventKind.java`：新增 `ERRAND_RIDER_INVITED`（`errand.riderInvited`，TRADE）
- `feige-bootstrap/.../event/TradeOrderNotificationHandler.java`：`onErrandRiderInvited`（`kind=ERRAND_RIDER_INVITE`、
  `action=ERRAND_RIDER_INVITED`、actor=null 记系统、`route=/v2/pages-trade/rider-invites/index`）
- `feige-bootstrap/.../config/V2EventBusinessHandlerConfiguration.java`：登记 `errand.riderInvited → onErrandRiderInvited`
- `feige-web/.../rest/admin/V2AdminErrandInviteController.java`：后台邀约 / 查询 + 审计
- `feige-web/.../rest/commerce/V2ErrandRiderInviteController.java`：骑手收件箱 / 拒绝
- `feige-bootstrap/.../config/V2CommerceConfiguration.java`：两个 bean（服务类不带 `@Service`），
  `errandRiderInviteService` 注入 `DomainEventPublisher`

## 6. 客户端落点

**小程序（后台侧）**：`pages-trade/admin-orders` 订单详情抽屉内新增「定向邀约骑手」区——只在订单 `PAID` 且无骑手时出现；
「选一位骑手」拉起骑手选择层（`GET /admin/errand/riders?state=ACTIVE`，本校可接单骑手），面板顶部是一排有效期档位
（30 分钟 / 1 / 2 / 6 / 12 / 24 小时）；「已请名单」展示该单请过谁与状态（待回应 / 已拒绝 / 已过期），
详情打开时与订单聚合并行加载、失败不挡详情。

**小程序（骑手侧）**：新页 `pages-trade/rider-invites`（已在 `app.config.ts` 注册）——卡片显示跑腿费、服务时段、取送点、
距离、有效期；两个动作「去接单」（跳 `/v2/pages-trade/errand-order/index?id=<orderId>`，接单流程完全复用）与
「这次不接」（`POST /errand/rider-invites/{id}/decline`，成功后本行移除）。入口在「我的」页（`mini.profile.riderInvites`）。

**PC 管理后台**：`apps/admin` 跑腿工作台 `views/errand/index.vue` 订单详情抽屉新增「定向邀约骑手」段——骑手下拉 +
有效期下拉 + 「请他接单」，下面是「已请名单」表（骑手 / 状态 / 有效期至 / 更新时间）。同样只在 `PAID` 且无骑手时出现；
API 层 `api/admin.ts` 增 `inviteErrandRider / listErrandRiderInvites` 与 `ADMIN_PATHS.errandOrderRiderInvites`。

**API 层（小程序）**：`services/api/admin.ts` 增 `adminListErrandRiders / adminInviteErrandRider / adminListErrandRiderInvites` 与类型；
`services/api/trade.ts` 增 `listMyErrandRiderInvites / declineErrandRiderInvite` 与 `TRADE_PATHS.errandRiderInvites*`。

**文案**：`packages/i18n/src/locales/{zh-CN,zh-TW,en-US,ja-JP}/mini.json` 新增 `mini.riderInvites.*`、
`mini.adminOrders.invite.*`（含 `ttlLabel` 与 6 个 `ttl.*` 档位、骑手状态/资质等级标签）、`mini.profile.riderInvites`；
`admin.json` 新增 `admin.v2.errand.invite.*`（含 6 个 `ttl<分钟>` 档位），四语言叶子键全量一致。

## 7. 验证（2026-11-11 本机）

| 项 | 命令 | 结果 |
| --- | --- | --- |
| 后端编译 | `mvn -B -ntp -DskipTests -pl feige-web -am compile` | BUILD SUCCESS（含事件发布与处理器登记） |
| 后端通知用例 | `mvn -B -ntp "-Dtest=NotificationEventHandlersTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Djacoco.skip=true" test -pl feige-bootstrap -am` | **Tests run: 23, Failures: 0, Errors: 0**（新增邀约 2 条：正常触达断言 **WS 渠道真收到**、`notificationId` 与事实一致、route 直达待办页；缺 `riderId` 进死信） |
| 后端邀约服务用例 | `mvn -B -ntp "-Dtest=ErrandRiderInviteServiceTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Djacoco.skip=true" test -pl feige-commerce -am` | **Tests run: 8, Failures: 0, Errors: 0**（先 upsert 后 publish、负载五键与 TTL 缺省 120、360/9999→1440 夹取、有骑手拒绝且不发事件、重邀作废拒绝且同行复用；拒绝分支 4 条：成功只改邀约不动订单、已过期 409、订单被接走 409、别人的邀约 404） |
| 后端 commerce 全量 | `mvn -B -ntp test -pl feige-commerce -am "-Djacoco.skip=true"` | **521 条全过**（删掉 `JooqCommerceNotifier` 里 `errand.rider.invite` 文案键后无回归） |
| 契约闸 | `node scripts/v2/check-contract-sync.mjs` | 通过（4 路由已绑定调用点、`state` 已接出参值域闸） |
| 迁移闸 | `node scripts/v2/check-v2-migrations.mjs` | 通过（工作树 V1..V177 连续、回滚一对一；本任务只用到 V175/V176，V177 属并行批次） |
| 表分类闸 | `node scripts/v2/check-schema-catalog.mjs` | 通过（孤儿表 0/0） |
| 文案闸 | `node scripts/v2/i18n-check.cjs` | 通过（12 模块 × 4 语言全量一致） |
| 小程序测试 | `npx vitest run` | 2181 条 / 全过（2026-11-11 复跑；含定向邀约与有效期自选用例，并行批次新增用例也全绿） |
| 小程序类型 | `npx vue-tsc --noEmit -p tsconfig.json` | 0 error |
| PC 后台测试 | `npx vitest run src/v2/views/errand/index.spec.ts` | 26 条全过（含邀约 2 条） |
| PC 后台全量 | `npx vitest run` | 1453 条 / 1450 过 / 3 红；3 红全在 `views/page-editor-v3`（`propFieldDescs` 语言键缺失，属并行会话在改的注册表批次，本任务未触碰） |
| PC 后台类型 | `npx vue-tsc --noEmit` | 0 error |

未验证（明确记录，不冒充已验）：

- 未在真机 / staging 跑过「后台邀约 → 骑手端出现（含 WS 推送/红点）→ 接单成功 / 拒绝」全链路（需要种子数据与两名账号）；
  逐条验收步骤已写进 [MINI-ADMIN-PERF-VERIFY-CHECKLIST.md](./MINI-ADMIN-PERF-VERIFY-CHECKLIST.md) 第 9 节（I1–I10），执行人照表跑即可；
- 未验证多租户边界实测（单测与契约层已限 `ActiveTenant`，但跨校实测未做）；
- **微信两路推送未实测**：`V176` 只种了空模板 ID 的配置行，订阅消息/服务号要运维在微信公众平台申请模板并回填
  `subscribe_template_id / official_template_id` 才会真正外发；未配置时按既有约定 fail-closed 降级为站内 + WS；
- WS 红点只验证到"事实落库 + 渠道选择"这一层（处理器单测），**未连真 Redis + 小程序前台实测弹红点**；
  部署开关：`WS_NOTIFY_ENABLED` 在 `docker-v2`（compose + `.env.example`）已改为缺省 **true**
  （发布侧与每副本订阅侧已同开关成对装配，"没人订阅"的历史止血前提不成立）；`application.yml` 代码缺省仍是
  false，k8s 覆盖未显式设置，那边要实时红点需在环境里显式置 true。开关关着时只有站内信事实与未读数（REST 拉取），
  不静默假装推送成功；
- 邀约**重发不二次提醒**（actor 记 system、键按订单固定，见 §4）：若产品上要求"每次重发都提醒"，需给通知加按邀约维度的去重维度。
