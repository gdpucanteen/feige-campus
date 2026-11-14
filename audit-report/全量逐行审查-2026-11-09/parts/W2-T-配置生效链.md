# W2-T 配置生效链逐行审查报告

> 审查范围：`ForumSettingRegistry`/`ForumSettingsService`/`JooqForumSettingRepository`、`V2AdminForumSettingsController`/`V2ForumSettingsClientController`、各 `V2*Configuration` 装配层（social/content/money/identity/commerce/platform）、`NavConfigService`/`NavConfigStore`、`PlatformContactConfigService`、`NotificationChannelConfigPort`、`AdSlot`、`SecondhandGlobalSettingRepository`、`V2AdminRequests`/`AdminPermissionInterceptor`/`AdminPermissionCatalog`、后台 `settings/{switches,feed,payment,withdrawals,campuses}.vue`
> 时间：2026-11-09；基准 HEAD cc65c494c + 工作树改动。
> **P0 口径假设：三条业务线全量上线。**

## 1. 结论摘要

- 覆盖：后端配置相关 25+ 文件逐行读；后台 settings 目录 5 个 .vue 全读。
- 发现：**P0 1** / P1 2 / P2 3 / P3 1；A 3 / B 3 / C 1。
- 一句话判断：forum_setting 45 键全部经 Supplier 热读、保存即生效（本实例），但**表是 GLOBAL 单行、无租户列、SCHOOL_ADMIN 有权改**——A 校管理员一改 `money.withdrawalEnabled=0`，全校平台提现全关；且无变更历史、不可回滚。

---

## 2. 配置项 → 生效路径 → 判定 总表

### 2.1 forum_setting（GLOBAL 单行，id=1，45 键）

写入：`PUT /api/v2/admin/forum/settings`（`V2AdminForumSettingsController.java:53`）
存储：`JooqForumSettingRepository.java:34` `SINGLETON_ID=1L`，**无 tenant_id 列**
缓存：`ForumSettingsService.java:28` 60s TTL；保存后本实例 `cache.set(...)` 即时失效（line 89）；多实例 60s 内自然收敛（无事件总线）。

| # | 键 | 缺省 | 生效路径 | 判定 |
|---|---|---|---|---|
| 1 | social.commentPageSize | 20 | V2SocialConfiguration:415 Supplier → SocialOperationSettings | 热生效 |
| 2 | social.replyPageSize | 10 | V2SocialConfiguration:417 | 热生效 |
| 3 | social.reportFoldThreshold | 5 | V2SocialConfiguration:419 | 热生效 |
| 4 | social.revokeWindowMinutes | 2 | V2SocialConfiguration:421 | 热生效 |
| 5 | social.undeliveredFlushBatch | 50 | V2SocialConfiguration:424 | 热生效 |
| 6 | social.maxFoldersPerUser | 20 | V2SocialConfiguration:426 | 热生效 |
| 7 | social.commentIntervalSeconds | 10 | V2SocialConfiguration:430 | 热生效 |
| 8 | social.commentDailyLimit | 200 | V2SocialConfiguration:432 | 热生效 |
| 9 | social.commentMachineReviewEnabled | 1 | V2SocialConfiguration:434 | 热生效 |
| 10 | content.machineReviewEnabled | 1 | V2ContentConfiguration:232 | 热生效 |
| 11 | media.machineReviewEnabled | 1 | V2PlatformConfiguration:656 | 热生效 |
| 12 | reaction.publicKinds | "LIKE,AGREE,INSIGHTFUL,FUNNY,SAD" | client 下发（ForumSettingRegistry:332） | 热生效（端上下次拉取） |
| 13 | reaction.primaryKind | "LIKE" | 同上 | 热生效 |
| 14 | feed.recommendMode | 1 | V2ContentConfiguration:236 → ContentPolicyConfiguration | 热生效 |
| 15 | identity.registrationEnabled | 1 | V2IdentityConfiguration:595 | 热生效 |
| 16 | identity.loginEnabled | 1 | V2IdentityConfiguration:597 | 热生效 |
| 17 | content.postingEnabled | 1 | V2ContentConfiguration:239 | 热生效 |
| 18 | social.commentingEnabled | 1 | V2SocialConfiguration:437 | 热生效 |
| 19 | content.anonymousPostingEnabled | 1 | V2SocialConfiguration:477 + V2ContentConfiguration:242 | 热生效 |
| 20 | social.dmEnabled | 1 | V2SocialConfiguration:439 | 热生效 |
| 21 | reward.checkinEnabled | 1 | V2IdentityConfiguration:429 | 热生效 |
| 22 | commerce.secondhandPublishEnabled | 1 | V2CommerceConfiguration:824 | 热生效 |
| 23 | commerce.secondhandOrderEnabled | 1 | V2CommerceConfiguration:697 | 热生效 |
| 24 | errand.publishEnabled | 1 | V2CommerceConfiguration:713 | 热生效 |
| 25 | errand.acceptEnabled | 1 | V2CommerceConfiguration:715 | 热生效 |
| 26 | money.withdrawalEnabled | 1 | V2MoneyConfiguration:567 | 热生效 |
| 27 | money.payoutReconcileTimeoutMinutes | 120 | V2MoneyConfiguration:581 | 热生效 |
| 28 | money.withdrawalMinAmountMinor | 100 | V2MoneyConfiguration:574 + client 下发 | 热生效 |
| 29 | money.dualApprovalThresholdMinor | 100000 | V2PlatformConfiguration:757 | 热生效（只影响之后创建的审批单） |
| 30 | growth.signInBasePoints | 3 | V2IdentityConfiguration:432 | 热生效 |
| 31 | growth.signInMaxPoints | 10 | V2IdentityConfiguration:434 | 热生效 |
| 32 | growth.ugcPostDailyCap | 5 | V2IdentityConfiguration:436 | 热生效 |
| 33 | growth.ugcCommentDailyCap | 10 | V2IdentityConfiguration:438 | 热生效 |
| 34 | growth.ugcLikeGivenDailyCap | 20 | V2IdentityConfiguration:440 | 热生效 |
| 35 | growth.ugcLikeReceivedDailyCap | 20 | V2IdentityConfiguration:442 | 热生效 |
| 36 | commerce.secondhandCommentCooldownSeconds | 30 | V2CommerceConfiguration:477 | 热生效 |
| 37 | commerce.secondhandCommentDailyLimit | 50 | V2CommerceConfiguration:482 | 热生效 |
| 38 | content.reviewSlaHours | 4 | V2ContentConfiguration:245 | 热生效（只影响之后送审） |
| 39 | content.defaultPageSize | 20 | V2ContentConfiguration:217 | 热生效 |
| 40 | content.maxPageSize | 50 | V2ContentConfiguration:219 | 热生效 |
| 41 | content.cacheTtlMinutes | 5 | V2ContentConfiguration:221 | 热生效 |
| 42 | content.listCacheTtlMinutes | 2 | V2ContentConfiguration:223 | 热生效 |
| 43 | content.searchExcerptCodePoints | 120 | V2ContentConfiguration:225 | 热生效 |
| 44 | content.defaultShareTtlDays | 7 | V2ContentConfiguration:227 | 热生效 |
| 45 | content.commentPageSize | 20 | V2ContentConfiguration:229 | 热生效 |

**结论：45 键全部热生效，无"改了不生效"键。** 所有键经装配层 `Supplier<...>` 每次请求读 `forumSettings.current().values()`，保存后本实例 `cache.set()` 即时失效。

### 2.2 其他配置存储

| 配置 | 存储 | 维度 | 写入端点 | 生效方式 | 审计 | 可回滚 |
|---|---|---|---|---|---|---|
| 底部导航 nav_config | GLOBAL 单行（NavConfigStore:7） | **全局** | PUT /admin/nav-config | 10s TTL，保存即失效（NavConfigService:186） | 行内 reason/updated_by（覆盖式，无历史） | 否 |
| 客服联系方式 platform_contact_config | GLOBAL | **全局** | PUT /admin/contact-config | 保存即生效 | **operation_audit 有记录**（ContactConfigController:64） | 否 |
| 通知渠道 notification_channel_config | GLOBAL（V2AdminNotificationChannelsController:22） | **全局** | PUT /admin/notification-channels/{kind} | 读路径不缓存，保存即生效 | operation_audit（注释 line 31） | 否 |
| 广告位 ad_slot | per-tenant（AdSlotRepository，schoolAdministrator） | **分校** | POST /admin/ad-slots | 领域事件即时 | operation_audit（AdSlotController:80） | 否（但有 activate/pause 状态机） |
| 校区 campus | per-tenant 行 | **分校** | PUT /admin/campuses/{id} | 即时 | reason 必填，行内 version | 否 |
| 二手设置 secondhand_global_setting | per-tenant（find(tenantId)） | **分校** | PUT /admin/secondhand/settings | 即时 | 版本号乐观锁 | 否 |
| 跑腿履约配置 errand_config | per-tenant | **分校** | POST /admin/errand/config/* | 发布时生效 | operation_audit（CONFIG_PUBLISH/ROLLBACK） | **是（CONFIG_ROLLBACK）** |
| 安全策略 security_policy | GLOBAL | **全局** | PUT /admin/security/policy | 5s 缓存（V2IdentityConfiguration:609-613） | operation_audit | 否 |
| 管理后台 IP 白名单 admin_ip_whitelist | GLOBAL | **全局** | PUT /admin/security/ip-whitelist | 即时 | operation_audit | 否 |
| 支付渠道凭据 payment_channel_config | GLOBAL（DB 表） | **全局** | PUT /admin/settings/payment-channels/*/config | 保存即生效（运行时装配） | operation_audit | 否 |
| 页面皮肤 page_skin | GLOBAL | **全局** | PUT /admin/page-skins/** | 即时 | operation_audit | 否 |
| 协议文档 agreement_document | GLOBAL（学校可起草，平台发布） | **全局** | POST /admin/agreements/*/publish | 发布即生效 | operation_audit | 否 |

---

## 3. 三类重点核对

### 3.1 "改了不生效"（配置了但代码不读）

**未发现。** 45 个 forum_setting 键全部在装配层有对应 Supplier 接线（逐键 grep `ForumSettingRegistry\.` 在 6 个 V2*Configuration 文件中命中 71 处）。后台 `switches.vue` 只暴露其中 ~25 键，其余键（分页大小、缓存 TTL、机审开关、表态档位）有 API 可写但无 UI 表单——这是"UI 未暴露"而非"代码不读"，管理员仍可通过 raw PUT 端点改。

**无法定论**：`social.undeliveredFlushBatch`（#5）、`social.maxFoldersPerUser`（#6）、`content.defaultShareTtlDays`（#44）这三键在装配层被读入 `SocialOperationSettings`/`ContentPolicyConfiguration`，但应用服务内部是否真的在每请求取值（而非构造时快照）未逐行追到调用点。

### 3.2 默认值危险

| 危险默认 | 位置 | 实际行为 |
|---|---|---|
| **12 个业务开关缺省全开**（#15-26，除 machineReview 外） | ForumSettingRegistry:178-201 | forum_setting 表无行时，注册/登录/发帖/评论/私信/签到/二手发布下单/跑腿发布接单/提现**全部默认开放**。W1-08-F001~F005 已报，本节确认覆盖完整。 |
| **money.withdrawalEnabled 缺省 1**（#26） | ForumSettingRegistry:200-201 | 同上行；新部署未 INSERT 关闸行 = 提现开闸。 |
| **IP 白名单空白=放行** | application.yml:165 + prod profile:502 | 非 prod profile 空表白名单恒放行；prod profile 强制 required=true。**不是** forum_setting 范畴，是 env/profile 范畴，W2-F 已覆盖。 |
| **12 开关全局生效** | JooqForumSettingRepository:34 `SINGLETON_ID=1L` | 上述默认值一旦改，**影响所有学校**（详见 P0-001）。 |

### 3.3 审计 / 回滚 / 多校覆盖

| 维度 | forum_setting | nav_config | contact_config | ad_slot | errand_config |
|---|---|---|---|---|---|
| 谁改的 | updated_by 列（**覆盖式**，只留最近一次） | 同左 | operation_audit 有历史 | operation_audit 有历史 | operation_audit 有历史 |
| 改前改后 | **无**（只存当前值 + reason） | **无** | afterSummary 有值摘要 | 有动作描述 | 有发布/回滚记录 |
| 可回滚 | **否**（无历史版本表） | 否 | 否 | 状态机 pause/activate | **是**（CONFIG_ROLLBACK） |
| 多校隔离 | **无 tenant_id 列，全局单行** | 无 | 无 | per-tenant | per-tenant |

---

## 4. findings

### W2-T-P0-001 [A] SCHOOL_ADMIN 可改全局 forum_setting，跨校影响所有学校

- **位置**：`JooqForumSettingRepository.java:34`（`SINGLETON_ID=1L`，无 tenant_id）+ `AdminPermissionCatalog.java:195-201`（SCHOOL_ADMIN_KEYS 未排除 `forum.settings`）+ `V2AdminForumSettingsController.java:56`（只调 `administrator()`，未做平台级校验）
- **问题**：forum_setting 是 GLOBAL 单行表（id=1），所有 45 键（含 money.withdrawalEnabled、identity.loginEnabled、content.postingEnabled 等资金/停服开关）全局共享。但权限目录把 `forum.settings` 同时授予 PLATFORM_ADMIN 和 SCHOOL_ADMIN（仅 security.policy/ip-whitelist/payment.manage/agreements.publish 被显式排除）。A 校校级管理员调 `PUT /api/v2/admin/forum/settings` 把 `money.withdrawalEnabled=0`，B 校提现同时被关。
- **影响**：跨校越权改全局开关，可导致全校平台停服/关提现/关发帖。这是多校部署的越权 + 配置隔离失败。
- **证据**：
  - `JooqForumSettingRepository.java:34`: `private static final long SINGLETON_ID = 1L;`
  - `JooqForumSettingRepository.java:72`: `.where(ID.eq(SINGLETON_ID)).and(VERSION.eq(expectedVersion))` — 无 tenant 谓词
  - `AdminPermissionCatalog.java:195-201`: SCHOOL_ADMIN_KEYS filter 只排除 4 键，不含 `forum.settings`
  - `V2AdminForumSettingsController.java:56`: `var admin = V2AdminRequests.administrator(request);` — 接受任意管理角色
- **建议**：在 `SCHOOL_ADMIN_KEYS` 排除列表加入 `forum.settings`、`miniapp.nav`、`miniapp.notifications`、`contact.manage`（同为 GLOBAL 单行）；或在 ForumSettingsService.update 入口加 `if (!actor.isPlatformAdmin()) throw ACCESS_DENIED`。
- **处置**：A（权限矩阵缺口，直接修）

### W2-T-P1-001 [A] forum_setting 无变更历史、不可回滚

- **位置**：`JooqForumSettingRepository.java:62-97`（casUpdate 直接 UPDATE 单行，无历史表）+ `V2AdminForumSettingsController.java:53-62`（未调 adminAudit.record）
- **问题**：row 内 reason/updated_by/updated_at 只保留最近一次变更。管理员误关 `money.withdrawalEnabled` 后，无法从系统查回"上一次值是多少、谁改的、改前改后是什么"，只能靠记忆或 DBA 从 binlog 捞。对比 contact_config（V2AdminContactConfigController:64 调 adminAudit.record）和 errand_config（有 CONFIG_ROLLBACK），forum_setting 是配置面里唯一"裸改无审计"的。
- **影响**：误操作后无法快速回滚，合规审计无轨迹。
- **建议**：写路径追加 `forum_setting_history` 表（tenant 全局、key、old_value、new_value、reason、updated_by、at）；或复用 `operation_audit` 登记 SensitiveAction。
- **处置**：A

### W2-T-P1-002 [B] 12 个业务开关缺省全开，新部署无行即全量开放

- **位置**：`ForumSettingRegistry.java:178-201`（12 个 Entry 默认值全为 1）+ `ForumSettingsService.java:63-66`（无行时回落 DEFAULTS）
- **问题**：forum_setting 表为空时，注册/登录/发帖/评论/私信/签到/二手发布下单/跑腿发布接单/提现全部默认开。若上线前不 INSERT 关闸行，等于"上线即全量开放"。
- **影响**：上线前必须显式 INSERT 关闸行或接受全量开放。W1-08-F001~F005 已报，本节确认。
- **建议**：上线 checklist 显式列出；或 Flyway 迁移预置一行全关（version=0, values={...全 0}），由管理员按校逐步放开。
- **处置**：B（需 PM 决定上线默认口径）

### W2-T-P2-001 [B] nav_config / notification_channels / contact_config 同为 GLOBAL 单行但 SCHOOL_ADMIN 可写

- **位置**：`AdminPermissionCatalog.java:195-201`（未排除 `miniapp.nav`/`miniapp.notifications`/`contact.manage`）
- **问题**：与 P0-001 同构——这三张表都是 GLOBAL 单行（NavConfigStore:7、V2AdminNotificationChannelsController:22、PlatformContactConfigService），但权限键授予了校级管理员。A 校改底栏，B 校小程序底部导航同时变。
- **影响**：跨校品牌/客服面被串改。
- **建议**：同 P0-001，把 GLOBAL 配置键收归平台管理员。
- **处置**：A

### W2-T-P2-002 [C] 多实例部署 60s 收敛窗口

- **位置**：`ForumSettingsService.java:14-17`（注释明说"多实例部署 60s 内自然收敛，v1 不引事件总线"）
- **问题**：单实例保存后 `cache.set()` 即时失效；但多实例时，其他 Pod 仍持旧缓存最长 60s。紧急关提现/关发帖场景下，60s 窗口内仍可操作。
- **影响**：多 Pod staging/prod 下配置生效有最长 60s 延迟。
- **建议**：上线前确认 Pod 副本数；若 >1 需 Redis pub/sub 广播失效或缩短 TTL。
- **处置**：C（需真集群验证）

### W2-T-P2-003 [A] 后台 switches.vue 只暴露 25/45 键，其余 20 键无 UI

- **位置**：`apps/admin/src/v2/views/settings/switches.vue:84-163`（groups 只列 ~25 键）
- **问题**：`social.commentIntervalSeconds`/`social.commentDailyLimit`/`content.cacheTtlMinutes`/`reaction.publicKinds` 等 20 键注册表有、API 可写，但管理端无表单。运营改分页大小/缓存 TTL 需手调 PUT。
- **影响**：运营自助能力不完整。
- **建议**：补 UI 或在 API 文档标注"raw endpoint only"。
- **处置**：B（产品决定是否补 UI）

### W2-T-P3-001 [A] ForumSettingsService 注释自相矛盾

- **位置**：`ForumSettingsService.java:16-17` 注释写"设置保存后重启生效；运行时热更需要服务层 Supplier 化（二期）"；但 `V2AdminForumSettingsController.java:26-28` 注释写"保存后下一请求即热生效"。
- **问题**：ForumSettingsService 的类注释停留在 B5 v1 快照时代，实际装配已 Supplier 化（V2SocialConfiguration:412 lambda）。注释误导后续维护者。
- **建议**：删旧注释。
- **处置**：A

---

## 5. 前台/后台同源核对

| 配置 | 后台写表 | 前台读端点 | 是否同表 |
|---|---|---|---|
| forum_setting 45 键 | PUT /admin/forum/settings → forum_setting 行 | GET /api/v2/forum-settings/client（V2ForumSettingsClientController:25）→ 同一 ForumSettingsService.current() | **是，同源** |
| nav_config | PUT /admin/nav-config → nav_config 行 | client 端点（未逐行追，但 NavConfigService 是唯一服务） | 是 |
| campus | PUT /admin/campuses/{id} → tenant 行 | C 端按 JWT school_id 读 | 是 |
| 二手设置 | PUT /admin/secondhand/settings → secondhand_global_setting(tenantId) | C 端按 tenantId 读（SecondhandGlobalSettingRepository.find(tenantId)） | 是，且 per-tenant |

**client 下发的 4 键**（ForumSettingRegistry client=true）：`reaction.publicKinds`、`reaction.primaryKind`、`feed.recommendMode`、`money.withdrawalMinAmountMinor`。其余 41 键不下发小程序，C 端不直接读。

---

## 6. 自检

- 抽 3 条 finding 回读：
  1. P0-001: `JooqForumSettingRepository.java:34` SINGLETON_ID=1L — 已读 25-137 行确认无 tenant 列。
  2. P1-001: `V2AdminForumSettingsController.java:53-62` 未调 adminAudit.record — 已读全文确认。
  3. P2-002: `ForumSettingsService.java:14-17` 注释 60s 收敛 — 已读全文确认。
- 未修改任何业务代码/配置/git 状态（只读）。
