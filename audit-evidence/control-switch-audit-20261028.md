# 控制开关全量盘点 + 补齐 + 端到端核验

- 日期：2026-10-28
- 范围：`server-v2`（feige-platform / feige-content / feige-bootstrap / feige-web）+ `apps/admin/src/v2`
- 核心诉求：所有东西都要配控制开关；开关必须真实能控制业务；不能是只存不读的假开关。
- 契约纪律：复用既有 `forum_setting` KV + `ForumSettingRegistry` + `GET/PUT /admin/forum/settings` 通用端点；本轮**未改 openapi**。

---

## 一、现有开关盘点表

### A. forum_setting KV 注册表（`ForumSettingRegistry`，通用设置端点读写）

所有键经装配层 `Supplier`（如 `() -> settings.current()`）每次请求读取，保存后 60s 缓存收敛，**热生效**。

| 键 | 类型/默认 | 业务读取点 | 是否真实生效 |
|---|---|---|---|
| `social.commentPageSize` | int 20 | SocialOperationSettings Supplier | 是 |
| `social.replyPageSize` | int 10 | 同上 | 是 |
| `social.reportFoldThreshold` | int 5 | 举报折叠阈值 | 是 |
| `social.revokeWindowMinutes` | int 2 | DM 撤回窗口 | 是 |
| `social.undeliveredFlushBatch` | int 50 | 离线补发批 | 是 |
| `social.maxFoldersPerUser` | int 20 | 收藏夹上限 | 是 |
| `social.commentIntervalSeconds` | int 10 | 评论冷却 | 是（Supplier 热读） |
| `social.commentDailyLimit` | int 200 | 评论日上限 | 是 |
| `social.commentMachineReviewEnabled` | int 1 | `CommentApplicationService.requireMachineReview` | **是（已核验命令路径读取）** |
| `content.machineReviewEnabled` | int 1 | `ContentApplicationService` publish（机审分支） | **是（已核验命令路径读取）** |
| `reaction.publicKinds` | string CSV | 表态面板可见档 | 是 |
| `reaction.primaryKind` | string LIKE | 表态主按钮档 | 是 |
| `content.defaultPageSize/maxPageSize/cacheTtl/listCacheTtl/searchExcerptCodePoints/defaultShareTtl/commentPageSize` | int | `ContentPolicyConfiguration` Supplier | 是 |
| **`feed.recommendMode`** | **int 1(ON)** | **`ContentApplicationService.recommendFeed`** | **是（本轮新增，测试证明）** |

### B. 安全策略（`GET/PUT /admin/security/policy` + IP 白名单 CRUD）

| 开关 | 位置 | 真实生效 |
|---|---|---|
| 登录锁定 `login_max_failed_attempts=5` / `login_lock_duration_minutes=15` | 安全策略页 | 是 |
| 密码策略 `min_length/upper/lower/digit/special` | 安全策略页 | 是 |
| 新设备/新 IP 登录告警 `alert_on_new_device/ip`（bool） | 安全策略页 | 是 |
| 异常订单率/纠纷率告警阈值 | 安全策略页（V91） | 是 |
| IP 白名单 CRUD + `admin.ip-whitelist` env + require-configured fail-closed | 安全策略页 | 是 |
| `alert_new_device_threshold/alert_new_ip_threshold` | — | **未开通，前端已移除控件（诚实标注，非假开关）** |

### C. 通知渠道（`GET/PUT /admin/notification-channels`）

- 按 **事件类别（kind）** 三路独立开关：订阅消息 / 服务号 / 站内信，每类可独立开关；模板 ID 与启停同存。
- 模板 ID 为空 → fail-closed 降级站内信（真实降级，非假成功）。**满足"三路各事件类别独立开关"要求。**

### D. 学校访问策略（`/admin/schools/{id}/access-policy`）

- `mode`：OFF / VERIFIED_ONLY / VERIFIED_SAME_SCHOOL，真实控制学生证门禁。
- 幽灵属性 `anonymousPublishAllowed/externalViewerAllowed` 已从契约删除（非假开关残留）。

### E. 部署/环境级开关（`application.yml`，非 admin 运行时）

| 开关 | 真实生效 |
|---|---|
| `feige.v2.release.write-frozen`（`V2_WRITE_FROZEN`） | 是——`WriteGate` 拦写返回 503 WRITE_FROZEN，有集成测试 |
| `minimum-client-version` | 是——426 强制升级 |
| `ratelimit.enabled` + rules | 是 |
| `payment.wechat.enabled / tianque.enabled / callback-ips` | 是——未配置 fail-closed |
| `storage/virus-scan/ai/sms/push/wechat-search` enabled | 是——未配置显式降级/拒绝 |
| `realtime.fanout` | 是——条件 Bean |

---

## 二、假开关排查结论

- **现存 forum_setting 键无"只存不读"**：两个机审开关已逐一追踪到命令路径读取（`CommentApplicationService` / `ContentApplicationService`），且经 Supplier 热读，改配置即生效。
- **application.yml 已有成熟死键清理文化**：`security.jwt.rsa-private-key`、`security.trusted-proxy-prefixes`、`security.require-mfa-for-admin`、`tenant.platform-scope-tenant-id`、`management.tracing`、`springdoc`、`jOOQ write-sql-date` 等历史死键已在 application.yml 注释中标记删除，不存在"存了没人读"的残留。
- **前端诚实标注**：安全策略页对未开通的 `alert_new_*_threshold`、访问策略页对幽灵属性，均已移除控件而非假保存。
- **本轮揪出并修复的假开关**：`apps/admin/src/v2/views/settings/feed.vue` 此前是 `backendReady=false` 的 disabled 骨架（权重无后端、推荐模式未接端点）。本轮已把**推荐模式**接真到通用设置端点；权重（time/engagement/follow/fresh）后端尚未登记，保持 disabled 并如实提示"待后端权重契约"，不做假保存。

---

## 三、本轮补齐（feed.recommendMode）

按既定设计落地，全程复用既有机制、未改 openapi：

1. `ForumSettingRegistry` 注册 `feed.recommendMode`（int 档位，min 0 / max 2 / 默认 1=ON，client=true）。
   - 0=OFF（纯时间线，关闭个性化叠加位）；1=ON（时间线+个性化叠加位，默认）；2=COLD_START（新账号无信号回退热门流）。
   - **用 int 而非字符串枚举**的原因：admin 通用设置端点 `overrides` 契约只承载 Number，字符串枚举无法经该端点落库；int→枚举名在装配层映射。
2. `ContentPolicyConfiguration` 增加 `recommendMode` 字段（保留旧 7/8 参构造器默认 "ON"，既有测试不破坏）。
3. `V2ContentConfiguration` Supplier 读 int 档位映射为 "ON/OFF/COLD_START"，每次请求热读。
4. `ContentApplicationService.recommendFeed()` 真实路由：COLD_START → `hotFeed`（HOT 作用域）；ON/OFF → `feed`（FEED 时间线作用域）。
5. `V2ContentFeedController` RECOMMEND/SCHOOL 分支改走 `recommendFeed()`。
6. 管理端 `settings/feed.vue` 接真：读 `getForumSettings()`、写 `updateForumSettings({expectedVersion, reason, overrides:{[feed.recommendMode]}})`，reason 必填落行内审计。

> 数据面说明：ON 的"个性化叠加"重排为后续增量（当前数据面无个性化，故 ON/OFF 同为时间线）；COLD_START 的回退热门流是**立即可观测的真实差异**，由测试证明。

---

## 四、端到端验收（改配置 → 行为断言）

| 开关 | 配置位置 | 生效证明（测试） | 结果 |
|---|---|---|---|
| `feed.recommendMode` 路由 | forum_setting | `FeedRecommendModeTest.recommendModeRoutesRecommendFeed`：ON→FEED、OFF→FEED、COLD_START→HOT | **通过（Tests run: 1, Failures: 0）** |
| `feed.recommendMode` 值域 | forum_setting | `ForumSettingsServiceTest.feedRecommendModeDomainValidated`：默认 ON(1)；3/-1 拒绝；2 合法保存 | **通过（ForumSettingsServiceTest 7/7）** |
| `social.commentMachineReviewEnabled` | forum_setting | 既有命令路径读取（已追踪 `CommentApplicationService.requireMachineReview`） | 真开关 |
| `content.machineReviewEnabled` | forum_setting | 既有命令路径读取（已追踪 `ContentApplicationService`） | 真开关 |
| `write-frozen` 停写闸 | env | 既有 `WriteGate` 集成测试（503 WRITE_FROZEN） | 真开关 |
| 通知三路/事件类别独立 | admin notification-channels | 按 kind 读写落库（模板空→降级站内信） | 真开关 |
| 前端 feed.vue 类型 | admin | `vue-tsc --noEmit` | **通过（exit 0）** |
| 门禁 | — | `assert-v2-only` 通过；`check-contract-sync` 通过 | 通过 |

> 依赖外部微信后台的开关（订阅消息/服务号真实送达）无法在本仓端到端验证，已标注：模板 ID 校验与降级路径已测，真实推送需 staging 微信号实测。

---

## 五、多校区切换器核实（已闭环）

`apps/admin/src/layout/index.vue`：
- 左上角校区切换下拉（`el-dropdown`，位于 header-title 左侧），列表来自 `/admin/campuses` 懒加载。
- 非平台管理员拿不到校区列表（403）→ `schoolSwitcherAvailable=false` 整体隐藏。
- 切换走 `switchSchool` 重签令牌 → `window.location.reload()`，**全屏数据跟随**刷新。
- DISABLED 校区在下拉中禁选；当前校区标注。

结论：后台全局校区切换器**已存在且无缺口**，记为已闭环。

---

## 六、缺失开关 backlog（后续补齐建议，本轮未半提交）

以下为"运营应控但当前无 admin 运行时开关"的项。建议统一用 `forum_setting` + 装配 Supplier 模式补齐、默认开（不破坏行为），逐域命令路径加闸并配回归测试——本轮未实施是因其跨 commerce/errand/identity 域、需逐域回归，避免半提交破坏严格门禁：

| 缺失开关 | 类型 | 建议 |
|---|---|---|
| 注册开放/关闭 | 功能可用性 | forum_setting `identity.registrationEnabled` 默认 1，注册命令路径加闸 |
| 登录/停服维护（admin 运行时） | 功能可用性 | 现有 `write-frozen` 是部署级全写闸；可加 admin 运行时 `maintenance.loginEnabled` |
| 发帖硬开关 | 功能可用性 | `content.postingEnabled` 默认 1（区别于机审） |
| 评论硬开关 | 功能可用性 | `social.commentingEnabled` 默认 1（区别于机审/冷却） |
| 二手发布/下单开关 | 功能可用性 | `secondhand.publishEnabled/orderingEnabled` |
| 跑腿发布/接单开关 | 功能可用性 | `errand.publishEnabled/acceptEnabled` |
| IM/DM 总开关 | 功能可用性 | `social.dmEnabled` |
| 签到/积分开关 | 功能可用性 | `checkin.enabled` |
| 提现开关 | 功能可用性（涉支付，须 fail-closed + 安全评审） | `payment.withdrawalEnabled` |
| 敏感词总开关 | 内容管控 | 词表已有启停，可加全局 `content.sensitiveWordScanEnabled` |

---

## 七、本轮改动文件

- `server-v2/feige-platform/.../operation/ForumSettingRegistry.java`（注册键 + 常量）
- `server-v2/feige-content/.../config/ContentPolicyConfiguration.java`（recommendMode 字段）
- `server-v2/feige-content/.../application/ContentApplicationService.java`（recommendFeed 路由）
- `server-v2/feige-bootstrap/.../config/V2ContentConfiguration.java`（Supplier 映射）
- `server-v2/feige-web/.../rest/content/V2ContentFeedController.java`（RECOMMEND 分支接线）
- `apps/admin/src/v2/views/settings/feed.vue`（推荐模式接真）
- 测试：`FeedRecommendModeTest.java`、`ForumSettingsServiceTest.java`、`ContentFixtures.java`（观测字段）
