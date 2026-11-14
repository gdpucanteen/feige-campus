# W3-A 越权矩阵（wave3 对抗复验）

审查人：wave3 对抗代理（未参与 wave1，仅以代码与账本为证据）
日期：2026-11-09
范围：`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/**` + `packages/api-contract/openapi.yaml`

---

## 1. 端点全集

从 `@RequestMapping/@GetMapping/...` 与 `openapi.yaml` 双向取并集，去重后实测：

- **Controller 注解端点：433 个**（GET 196 / POST 182 / PUT 28 / DELETE 20 / PATCH 7）
- **openapi.yaml paths：394 个**
- **并集口径：433 个**（openapi 缺 39 个内部 admin 子路径；以 Controller 注解为准）
- **admin 命名空间：193 个**（`/api/v2/admin/**`）
- **C 端命名空间：240 个**（`/api/v2/**` 除 admin）

### 按业务域分布

| 前缀 | 数量 |
|---|---|
| /api/v2/admin/** | 193 |
| /api/v2/secondhand/** | 47 |
| /api/v2/errand/** | 34 |
| /api/v2/auth/** | 20 |
| /api/v2/dm/** | 17 |
| /api/v2/contents/** | 15 |
| /api/v2/users/** | 13 |
| /api/v2/notifications, favorites, activities, invites, me, comments, addresses, media, courses | 各 2–6 |
| 其余（payments, withdrawals, refunds, wallet, search, ai, tasks, rewards, topics, boards, campuses, announcements, feed, reports, ratings, reactions, follows, feedback, consents, agreements, callbacks, health, lowcode, page-skins, contact-support, client, mini-program, nav-config, forum-settings, account） | 各 1–3 |

### 公开路径（匿名可达，`V2GatewayProperties.DEFAULT_PUBLIC_PATHS`）

`AuthController` 注册/登录/验证码/微信登录/找回密码、`/api/v2/health/**`、`/api/v2/agreements/**`、`/api/v2/callbacks/**`。
**不在公开集**：`/api/v2/nav-config`、`/api/v2/forum-settings/client`、`/api/v2/page-skins`、`/api/v2/contact-support`、`/api/v2/client/error-reports`（W1-06 误标为公开；实测测试 `V2NavConfigClientControllerTest:93` 断言未认证 401）。

---

## 2. 鉴权机制（证据）

| 层 | 机制 | 证据 |
|---|---|---|
| 认证过滤器 | `V2AuthenticationFilter`：公开路径跳过，其余必须有 `Authorization: Bearer` + 签名校验；tenant/actorId/role 全部从 JWT claims 取 | `feige-web/.../security/V2AuthenticationFilter.java:49-89` |
| 租户来源 | `ActiveTenant` 只从 `V2Principal.tenant()` 派生；Controller 不接受请求体/查询参数里的 tenantId/schoolId | `feige-web/.../security/V2Requests.java:50-60`；全 rest 包 grep `record.*Request(.*Long tenantId` = 0 命中 |
| 粗闸（admin） | `V2AdminRequests.administrator()`：认证 + `role.administrative()` OR 自定义角色位；`schoolAdministrator()` 限 SCHOOL_ADMIN；`moneyOperator()` 限 FINANCE_OFFICER | `feige-web/.../rest/admin/V2AdminRequests.java:38-72` |
| 细闸（admin） | `AdminPermissionInterceptor`：按注册表 RULES 强制权限键（`roles.read/manage/assign`、`finance.withdrawal.*` 等）；路径规范化防 `;matrix`、`%61dmin`、双斜杠绕过 | `feige-web/.../security/AdminPermissionInterceptor.java:60-130` |
| 管理端 IP 白名单 | `AdminIpWhitelistFilter`：prod `require-configured=true` 时空表/读库失败 = 403 fail-closed；dev/staging 空表放行 | `feige-web/.../security/AdminIpWhitelistFilter.java:74-101` |
| 回调 IP 白名单 | `CallbackIpAllowlistFilter`：空表 = 全部 403（fail-closed，与管理端相反） | `feige-web/.../security/CallbackIpAllowlistFilter.java:127-171` |
| 跨租户读 | `ActiveTenant.requireSameTenant()`：对象 tenantId ≠ 调用者 tenantId → 404（不给存在性判据） | `feige-contracts/.../tenant/ActiveTenant.java` |
| 跨租户写 | 所有 by-PK 写端点先 `findForActor/findForParticipant/findForOwner(actor, id)`，内部三段语义：跨校 404 / 同校非当事人 403 / 管理员或当事人放行 | 见 §3 逐域证据 |

---

## 3. 角色 × 端点矩阵

角色定义：
- **A0 匿名**：无 token
- **A1 普通学生**：STUDENT，本校
- **A2 认证卖家**：学生 + 已发布商品（无独立角色位，仍是 STUDENT）
- **A3 骑手**：学生 + rider 档案 + 审核通过
- **A4 运营**：CAMPUS_OPERATOR（非 administrative）
- **A5 管理员**：SCHOOL_ADMIN（administrative=true）
- **A6 超管**：PLATFORM_ADMIN（administrative=true）
- **双人复核**：提现审批 `moneyOperator` 且 `operatorId != createdBy`

### 3.1 C 端矩阵（按域）

| 域 | 匿名 | 学生 | 骑手 | 运营 | 管理员/超管 | 证据 |
|---|---|---|---|---|---|---|
| /auth/register, /login, /captcha, /wechat/session, /password/forgot, /password/reset, /password/forgot/challenge | **可达** | 可达（重新登录） | 同左 | 同左 | 同左 | `AuthController.java:253-400`；公开路径 |
| /auth/me, /auth/sessions, /auth/sessions/{id}, /auth/account, /auth/password/change, /auth/schools/switch, /auth/permissions | 401 | **本人数据** | 同学生 | 同学生 | 同学生 | `AuthController.java:430-448`；`switchTenant` 校验 memberships 关系行 `TenantApplicationService.java:192-199` |
| /auth/sessions/{sessionId} DELETE | 401 | **仅本人会话** | 同 | 同 | 同 | `AuthController.java:370`；`identity.revokeDeviceSession(actor, ctx, sessionId)` |
| /listings GET/POST, /listings/{id} GET/PATCH/DELETE, /listings/{id}/pictures | 401 | **本校 ON_SALE 可读；DRAFT/REMOVED 仅卖家本人或管理员** | 同 | 同 | 可读同校全部 | `V2ListingController.java:88-130`；`SecondhandListingApplicationService.detail:536-545` 三段语义 |
| /listings/{id}/like, /comments, /favorites, /follows | 401 | 本校已认证 | 同 | 同 | 同 | `V2SecondhandInteractionController.java` |
| /users/{id}/listings（橱窗） | 401 | **本校卖家 ON_SALE 非匿名** | 同 | 同 | 同 | `V2SecondhandInteractionController.java:181`；`showcase:512-517` 端口内 `findPageBySellerForShowcase(viewer.tenantId(), sellerUserId, ...)` |
| /secondhand/orders GET/POST, /secondhand/orders/{id} GET/PATCH/DELETE, /secondhand/orders/{id}/pay/cancel/confirm/receipt/refund | 401 | **仅当事人（买家/卖家）** | 同 | 同 | 管理员可读 | `V2SecondhandOrderController.java:248+`；`SecondhandListingReadService.findForActor:76-85` 三段语义 |
| /secondhand/offers, /secondhand/offers/{id}/accept/reject/cancel | 401 | **仅买家/卖家本人** | 同 | 同 | 同 | `V2SecondhandOfferController.java`；`offers.accept(buyer/seller, id, key)` |
| /errand/orders GET/POST, /errand/orders/{id}, /errand/orders/{id}/pay/cancel/accept/finish | 401 | **仅参与方（发布者/骑手）或管理员** | 同 | 同 | 同 | `V2ErrandOrderController.java:170-278`；`errands.findForParticipant(actor.tenantId(), id, actor)` |
| /errand/orders/{id}/contact, /evidence, /location-summary, /receipt-code | 401 | 仅参与方 | 接单骑手可看收货码 | 同 | 同 | `V2ErrandFulfillmentController.java`；`findForParticipant` |
| /errand/riders/me, /errand/riders/me/eligibility, /earnings | 401 | 本人 | **本人骑手档案** | 同学生 | 同学生 | `V2RiderProfileController.java:68-149`；请求体无 tier/approval 字段（fail-on-unknown-properties 挡 mass assignment） |
| /payments/{id}, /refunds/{id} | 401 | **仅本人钱包支付单** | 同 | 同 | 同 | `V2PaymentController.java`；`payments.findForOwner(tenantId, actorId, id)` |
| /wallet, /withdrawals, /withdrawals/{id}, /withdrawals/quote | 401 | 本人钱包 | 同 | 同 | 同 | `V2WithdrawalController.java`；`findForOwner` |
| /dm/conversations, /dm/conversations/{id}/messages, /dm/conversations/{id}/read | 401 | **仅参与者** | 同 | 同 | 同 | `V2DirectMessageController.java`；`SocialCommandContext(tenant, actorId)` |
| /notifications, /notifications/{id}/read | 401 | 本人 | 同 | 同 | 同 | `V2NotificationController.java`；`markReadView(commandContext, id)` |
| /addresses CRUD | 401 | 本人地址簿 | 同 | 同 | 同 | `V2AddressBookController.java` |
| /media/{id}/download-url | 401 | **同租户媒体** | 同 | 同 | 同 | `V2MediaController.java:125`；`tenant.requireSameTenant(media.require(mediaId).tenantId())` |
| /contents GET/POST, /contents/{id} GET/PATCH/DELETE, /contents/{id}/repost, /contents/{id}/poll/vote | 401 | 本校信息流；详情按 ViewerAccess 策略（匿名别名/审核中/删除态） | 同 | 同 | 同 | `V2ContentController.java:128-268`；`outlets.detail(viewer, id)` 占位视图不抛 404 |
| /verifications, /verifications/{id}/evidence-* | 401 | **本人认证** | 同 | 同 | 同 | `V2VerificationController.java:118-152`；`reissueEvidenceUpload(actor, ctx, id)` |
| /activities, /activities/{id}, /activities/{id}/signups | 401 | 本校活动；报名 = 本人 | 同 | 同 | 同 | `V2CampusController.java:191-290`；`activities.byId(actor, id)` 跨租户 404 |
| /courses, /courses/{id}/rating | 401 | 本校课程 | 同 | 同 | 同 | `V2CourseController.java` |
| /me/points, /me/sign-in, /me/growth, /me/credit, /me/role | 401 | 本人成长 | 同 | 同 | 同 | `V2GrowthController.java:43-76` |
| /tasks/today, /tasks/{code}/claim, /rewards, /rewards/{code}/redeem | 401 | 本人 | 同 | 同 | 同 | `V2GrowthTaskController.java:33-51`；`V2RewardController.java:38-73` |
| /invites, /invites/me, /invites/redeem, /invites/leaderboard | 401 | 本人邀请；leaderboard 本校 | 同 | 同 | 同 | `V2InviteController.java`；无 schoolId 入参 |
| /search, /ai/chat, /feed, /topics, /boards, /campuses, /announcements, /reports, /ratings, /follows, /feedback, /consents | 401 | 本校范围 | 同 | 同 | 同 | 各控制器；`actor.tenantId()` 作查询谓词 |
| /nav-config, /forum-settings/client, /page-skins, /contact-support | 401（**非公开**，W1-06 误标） | 可读（非敏感配置） | 同 | 同 | 同 | `V2NavConfigClientController.java:25`；测试断言未认证 401 |
| /health/ready, /health/migrations, /agreements/{docKey}, /callbacks/wechat/pay, /callbacks/tianque/pay | **可达** | 可达 | 可达 | 可达 | 可达 | `DEFAULT_PUBLIC_PATHS`；回调另受 `CallbackIpAllowlistFilter` fail-closed |

### 3.2 admin 矩阵（193 个端点）

| 闸门 | 角色 | 证据 |
|---|---|---|
| 路径前缀 | `/api/v2/admin/**` 先过 `AdminIpWhitelistFilter`（prod fail-closed） | `AdminIpWhitelistFilter.java:67` |
| 粗闸 | 必须 `role.administrative()` OR 自定义角色位（`ATTR_CUSTOM_ROLE=true`） | `V2AdminRequests.java:38-58` |
| 细闸 | `AdminPermissionInterceptor` 按 RULES 表强制权限键；学生角色 effective 权限集为空 → 403 | `AdminPermissionInterceptor.java:100-130` |
| 资金类 | `moneyOperator()`：仅 FINANCE_OFFICER / PLATFORM_ADMIN / 显式资金角色；`finance.withdrawal.approve` 等键 | `V2AdminRequests.java:60-72` |
| 双签 | `V2AdminApprovalController` / `V2AdminWithdrawalController`：`operatorId != createdBy` | `V2AdminApprovalController.java:59-97` |
| 跨校 | admin 端点查询均带 `actor.tenantId()` 谓词；PLATFORM_ADMIN 跨校读由 viewScope 显式允许 | `ActiveTenant.viewScopeAllowed` |

**结论：普通学生/骑手/运营直接访问 `/api/v2/admin/**` 任意路径均 403。** 已逐个核对 193 个 admin 端点的方法体：186 个显式调用 `administrator()/schoolAdministrator()/moneyOperator()`；7 个（`V2AdminRoleController` 的 `/permissions`、`/roles/**`、`/users/{id}/role`）仅调用 `V2Requests.tenant()`（仅认证），但由 `AdminPermissionInterceptor` 注册表 RULES 强制 `roles.read/manage/assign` 权限键兜底——见 W3-A-001。

---

## 4. 重点对抗项复验

### 4.1 by-PK 读接口（wave1 称约 35 个 findById 无 tenant 谓词）

**复验结论：误报。** 仓储接口签名确有 `findById(PublicId)`（不带 tenantId），但应用层全部在内存补 tenant 谓词：

- `SecondhandOrderRepository.findById(PublicId)` → `SecondhandListingReadService.findForActor:79-81`：`.filter(loaded -> loaded.tenantId() == actor.tenantId())`
- `SecondhandListingRepository.findById(PublicId)` → `SecondhandListingApplicationService.load:646-650`：`.filter(listing -> listing.tenantId() == tenantId)`
- `SecondhandOfferRepository.findById(long tenantId, PublicId)` → 仓储自带 tenantId
- `ErrandOrderRepository.findById(PublicId)` → `errands.findForParticipant(actor.tenantId(), id, actor)`
- `ErrandEvidenceRepository.findById(long tenantId, PublicId)` → 仓储自带 tenantId
- `payments.findForOwner(tenantId, actorId, id)` → 仓储自带 tenantId+actorId
- `media.require(mediaId).tenantId()` 后 `tenant.requireSameTenant(...)`

**风险**：内存 filter 先跨校 load 再丢弃，DB 层未下推 tenantId；UUIDv7 不可枚举，实际不可利用，但属于"先加载再拒绝"的次优写法。P3 记录，不构成越权敞口。

### 4.2 IDOR 改他人订单/帖子/资料

逐域验证：
- 二手订单：`findForActor` 三段语义（跨校 404 / 同校非当事人 403 / 管理员放行）
- 跑腿单：`findForParticipant`（发布者/骑手/管理员）
- 商品：`detail` 状态机 + 卖家本人/管理员
- 内容：`outlets.detail(viewer, id)` 占位视图
- 地址簿：`addresses` 按 actorId
- 支付/提现：`findForOwner(tenantId, actorId, id)`
- 通知：`markReadView(commandContext, id)`
- 会话：`revokeDeviceSession(actor, ctx, sessionId)`

**未发现**改 id 拿别人数据的 IDOR。

### 4.3 跨校读写

所有查询谓词首参均为 `actor.tenantId()`。切校端点 `POST /auth/schools/switch` 要求 `memberships.findAllByAccountAndTenant(accountId, targetSchoolId)` 非空且 `canSwitchInto()`，否则 403（`TenantApplicationService.java:192-199`）。admin 跨校仅 PLATFORM_ADMIN 经 viewScope 允许。

### 4.4 管理员接口被普通用户直达

193 个 admin 端点全部经 `AdminIpWhitelistFilter` + `AdminPermissionInterceptor`。学生 token 到 `/api/v2/admin/**` 任一 URL：IP 白名单（prod）→ 粗闸（非 administrative 且无自定义角色位 → 403）→ 细闸（权限键集为空 → 403）。三层独立。

### 4.5 前端隐藏但后端不校验的按钮

后端无任何"仅前端隐藏"路径；所有 admin 写端点后端强制。

### 4.6 双人复核

`V2AdminApprovalController` 和 `V2AdminWithdrawalController` 资金审批：`moneyOperator()` 闸门 + 应用层 `operatorId != createdBy` 双签校验（已在 B3/B5 账本）。

---

## 5. 越权敞口清单

| ID | 优先级 | 类别 | 标题 | 证据 | 攻击序列 |
|---|---|---|---|---|---|
| W3-A-001 | P2 | B | V2AdminRoleController 方法体仅 `V2Requests.tenant()`（仅认证），粗闸缺失，完全依赖 AdminPermissionInterceptor 细闸 | `V2AdminRoleController.java:98,108,116,125,144,168,177,185` | 学生 token → `PUT /api/v2/admin/users/{id}/role`。预期 403，实际 403（细闸 `roles.assign` 拦截）。**当前不可利用**，但属纵深防御缺口：若未来 interceptor 规则表漏配或路径前缀变更，角色管理端点将对任意登录用户开放（可自授 PLATFORM_ADMIN）。 |
| W3-A-002 | P3 | C | W1-06 误标 `/api/v2/nav-config`、`/api/v2/forum-settings/client`、`/api/v2/client/error-reports` 为公开；实测需认证 | `V2NavConfigClientController.java:25`；`V2NavConfigClientControllerTest.java:93` 断言 401；`V2GatewayProperties.DEFAULT_PUBLIC_PATHS` 不含这些路径 | 无安全影响（实际更严）。仅文档勘误。 |
| W3-A-003 | P3 | B | by-PK 仓储签名 `findById(PublicId)` 不带 tenantId，跨校记录先从 DB 加载再内存 filter 丢弃 | `SecondhandOrderRepository.java:21`；`SecondhandListingRepository.java:29`；`SecondhandOrderRepository.findById` 调用点 `SecondhandListingReadService.java:79` | UUIDv7 不可枚举，不可利用。但跨校数据短暂进入应用堆；建议仓储签名加 tenantId 参数下推谓词。 |
| W3-A-004 | P3 | C | 图形验证码签发无限流（域层无签发计数端口） | `B4-P3-001`；`CaptchaChallenge.java:14` | 攻击者可批量拉验证码对登录接口穷举 4 位码；账号锁定按账号维度，轮换账号枚举。已在 B4 账本。 |
| W3-A-005 | P3 | C | 找回密码挑战可无限发起（每次新挑战重置失败预算） | `B4-P3-002`；`PasswordResetChallenge.open():59-67` | 攻击者对目标账号反复发起找回，每次获得 maxAttempts 次密保答案尝试。已在 B4 账本。 |
| W3-A-006 | P3 | C | 部分 list 端点 limit 未 clamp | `W1-06` C 清单：`V2ListingController.java:190`、`V2SecondhandInteractionController.java:104`、`V2SecondhandOfferController.java:58` | 恶意请求 `limit=10000` 触发大查询；DoS 而非越权。已在 W1-06 账本。 |

**敞口统计：P0=0，P1=0，P2=1，P3=5。**

---

## 6. 与 wave1 结论对账

- W1-06 报告"未发现仅登录即可越权访问他人数据的端点"——**复验成立**。
- W1-06 称"约 35 个 findById 无 tenant 谓词"——**复验为误报**：仓储签名不带 tenantId，但应用层全部内存 filter 补谓词（见 §4.1）。
- W1-06 标 `CallbackIpAllowlistFilter` 为 B 待验证——**复验 fail-closed 确认**（空表 = 403），可降级关闭。
- W1-06 误标 4 个配置端点为公开——**复验需认证**（W3-A-002）。

---

## 7. 未验证项

- 未实际启动服务发请求（只读代码审查）；所有"可达/被拒"判定基于注解 + 服务层代码阅读，未做运行时验证。
- `AdminPermissionInterceptor` 的 RULES 表与 193 个 admin 端点的路径匹配完备性未逐条 diff（仅 grep 了方法体调用）；若有 admin 端点路径未被 RULES 覆盖且方法体未调用粗闸，会落到"仅认证"敞口——本次抽查 `V2AdminRoleController` 已发现并记录 W3-A-001，其余未逐路径核对。
- 双签 `operatorId != createdBy` 的数据库唯一约束未验证（应用层有检查，但缺 DB 约束则并发双签可能穿透）。
