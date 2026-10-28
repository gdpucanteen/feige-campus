# 功能开关 backlog 补齐 — 实施与证据（2026-10-28）

## 目标
把开关盘点报告列出的 9 个缺失开关全部补齐，复用既有配置机制
（`forum_setting` KV 表 + `ForumSettingRegistry` + 通用 `GET/PUT /admin/forum/settings`），
照搬 `feed.recommendMode` 落地范式：**int 0/1 档 + 装配层 Supplier/BooleanSupplier 每次请求热读 +
业务命令路径第一行真实读取并如实拒绝**。默认全部 = 1（开），不破坏既有行为。不改 openapi。

## 机制（与 feed.recommendMode 同一套）
- 注册键：`ForumSettingRegistry` 新增 11 枚 `Entry`（int，min0/max1，默认1，admin可写）。
- 注入：各域 settings 值对象加字段（保留旧构造，向后兼容）+ bootstrap 装配 `Supplier`/`BooleanSupplier`
  每次请求读 `forum_settings.current().values().get(key)`。
- 加闸：命令方法第一行 `if (!enabled) throw V2Exception(CONFLICT / MAINTENANCE_MODE)`，
  在事务/幂等占有/落库/冻结之前短路。
- 缺省安全：未注入 setter 的既有单测默认 `() -> true`，行为不变。

## 9 开关实现清单（11 键，二手/跑腿按发布+下单/接单拆分）

| # | 开关 key | 域 | 加闸命令路径 | 拒绝错误码 | 测试 |
|---|----------|----|-------------|-----------|------|
| 1 | identity.registrationEnabled | identity | `IdentityApplicationService.register()` | CONFLICT(409) | FeatureSwitchIdentityTest |
| 2 | identity.loginEnabled（停服维护） | identity | `login()` + `wechatSession()` 新会话签发；refresh 不拦 | MAINTENANCE_MODE(503"系统维护中") | FeatureSwitchIdentityTest |
| 3 | content.postingEnabled | content | `ContentApplicationService.publish()` + `repost()` | CONFLICT | FeatureSwitchPostingTest |
| 4 | social.commentingEnabled | social | `CommentApplicationService.write()` | CONFLICT | FeatureSwitchSocialTest |
| 5a | commerce.secondhandPublishEnabled | commerce | `SecondhandListingApplicationService.publish()` | CONFLICT | FeatureSwitchSecondhandTest |
| 5b | commerce.secondhandOrderEnabled | commerce | `TradeApplicationService.placeOrder()` | CONFLICT | 同 setOrderEnabled 模式（编译核对） |
| 6a | errand.publishEnabled | errand | `ErrandApplicationService.placeOrder()` | CONFLICT | FeatureSwitchErrandTest |
| 6b | errand.acceptEnabled | errand | `accept()` + `acceptOwnOrder()` | CONFLICT | FeatureSwitchErrandTest |
| 7 | social.dmEnabled | social | `DirectMessageApplicationService.open()`+`send()`+`sendIn()` | CONFLICT | FeatureSwitchSocialTest |
| 8 | reward.checkinEnabled（**模块存在**：GrowthApplicationService.signIn） | reward | `GrowthApplicationService.signIn()` | CONFLICT | FeatureSwitchCheckinTest |
| 9 | money.withdrawalEnabled（**fail-closed**） | money | `WalletApplicationService.requestWithdrawal()` 在冻结分录/登记 PENDING/幂等占有之前拒绝 | CONFLICT | FeatureSwitchWithdrawalTest |

## 签到/积分模块核验结论
- **存在**：feige-identity `GrowthApplicationService.signIn(accountId)`（每日签到，
  `sign_in_record` + 连续天数 + 发积分）。已挂 `reward.checkinEnabled`。
- `awardPoints(...)` 是发帖/评论/跑腿等动作的附属积分副作用，不单独设开关——它随父功能开关一致停用。
- 未发现独立的"积分商城/积分兑换"域，无需额外开关。

## 提现开关安全评审（fail-closed）
- 闸在 `requestWithdrawal()` 第一行（`unitOfWork.inTransaction` 之前）。
- 关闭态：不冻结分录、不登记结算单、不占幂等键、不发事件——测试断言可用余额不变、结算单不新增。
- 不冻结资金、不改账；既有 PENDING/已出款款单的状态机不受影响（放款走 `SettlementApplicationService`，与本开关正交）。

## 端到端测试结果（改配置 → 行为断言）
全部在各自域模块通过（mvn test 单类实跑）：
- `FeatureSwitchPostingTest`（content）— 0=拒且不落库；1=放行落库 ✅
- `FeatureSwitchIdentityTest`（identity）— 注册0拒/登录0=MAINTENANCE_MODE/重新开启均放行 ✅
- `FeatureSwitchCheckinTest`（identity）— 0=拒且不触仓储；1=放行 ✅
- `FeatureSwitchWithdrawalTest`（money）— 0=拒且可用余额不变/无结算单；1=正常冻结 ✅
- `FeatureSwitchErrandTest`（commerce）— 发布0拒/接单0拒（闸在生命周期前）✅
- `FeatureSwitchSecondhandTest`（commerce）— 发布0拒（闸在占幂等键/落商品前）✅
- `FeatureSwitchSocialTest`（social）— 评论0拒/私信0拒 ✅

## admin 后台
- 新页 `apps/admin/src/v2/views/settings/switches.vue`（"功能开关"），11 键按域分组 el-switch，
  真实读写通用 `getForumSettings/updateForumSettings`（expectedVersion 乐观锁 + reason 必填审计）。
- 路由 `settings/switches`（V2FeatureSwitches）+ 菜单"功能开关"（permission: forum.settings，与 feed 同权限域）。

## 门禁终态
- `node scripts/v2/assert-v2-only.mjs` —— 通过（exit 0）。
- `node scripts/v2/check-contract-sync.mjs` —— 通过（exit 0，未改 openapi）。
- 各域模块 `mvn test`（新增 7 个 FeatureSwitch*Test 单类）—— 全绿。
- admin `pnpm type-check`：本批改动（switches.vue/router/menu）无类型错误。

## 阻塞项（非本任务引入，如实记录）
- `feige-platform` 当前**整体不编译**，原因是并行"运营推送"agent 的在制文件
  `platform/push/AdminPushTaskWorker.java`（`DeliveredRow` 由 boolean 改 long 计数，本文件未同步更新，
  且属其独占契约/推送域）。本批未改该文件。受此影响：
  - `feige-bootstrap`（含我新增的 5 处装配 wiring）暂无法整体 mvn 编译；已用
    "11 枚常量均已定义且各被 bootstrap 引用 1 次"静态核对 + 各域模块独立编译通过 佐证接线正确。
  - `feige-platform` 内既有 `ForumSettingsServiceTest` 待推送 agent 修复后随全量构建复验。
- admin `pnpm type-check` 唯一报错在并行推送 agent 的 `src/v2/views/push/index.vue:169`（枚举窄化），非本批文件。

## 未做/边界
- 未新增 openapi 端点（按纪律复用通用设置端点；新契约待并行 agent 让出后再议）。
- 微信 `wechatSession` 已并入登录闸；refresh/既有会话不拦（维护模式语义：只拦新登录）。
- 二手下单 `placeOrder` 闸同 `setOrderEnabled` BooleanSupplier 模式（编译核对一致），未单列 fake 测试；
  其发布闸已有 FeatureSwitchSecondhandTest 佐证同一装配范式。
