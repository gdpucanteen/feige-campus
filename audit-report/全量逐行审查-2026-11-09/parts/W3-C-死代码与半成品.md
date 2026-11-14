# W3-C 全仓库死代码与半成品清单

> 审查范围：V2 全仓库（server-v2 / apps/mini-program / apps/admin / packages / scripts / docker-v2 / k8s-v2 / docs）；基准 HEAD cc65c494c + 工作树；只读，未改任何文件。
> 口径：死代码 = 写了但全仓 0 调用/0 注册/0 入口；半成品 = 写了但未闭环（开关/事件/接口未接前端或真渠道）。每条附 grep/注册证据。

## 0. 摘要

- 死代码条数：**12**（后端 4 + 共享包 2 族 + 后台 3 族 + 根脚本 3；小程序 0）
- 半成品条数：**8**（后端 4 + 小程序 3 + 后台 1）
- V1 待删项：可直接删 **1**（本地未跟踪空壳 `docker/`），需人工确认 **5**（已归档 V1 文档 ×4 + retired ci.yml）
- 旧结论推翻：**1**（W1-12 称 `scripts/v2/check-ui-tokens.mjs` 无 CI 调用/无 selftest——实际 ci-v2.yml:124,126 已接，且 `--selftest` 在 :30/:113/:139 实现）

---

## 1. 后端死代码（server-v2）

| # | 路径 | 类型 | 证据（命令原文 + 命中数） | 清理建议 | 风险 |
|---|------|------|--------------------------|----------|------|
| B-1 | `server-v2/feige-platform/src/main/java/com/feige/v2/platform/search/SearchApplicationService.java:269-271` `private void sanitized(...)` | 死代码（私有方法零调用） | `Get-ChildItem server-v2 -Recurse -Filter *.java \| Select-String -Pattern '\.sanitized\(\|void sanitized\(\|private.*sanitized\('` → 仅定义处 1 命中，0 外部调用 | 删除该方法 | 0（私有方法，删了不影响 API） |
| B-2 | `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java:104` `private static final Field<BigDecimal> F_FEE = field(name("fee_minor"), BigDecimal.class)` | 死代码（字段零引用） | `Get-ChildItem server-v2 -Recurse -Filter *.java \| Select-String -Pattern 'F_FEE'` → 仅 :104 定义 1 命中；buildSubjects 用内联 `field(name("fee_minor"), Long.class)`（:247） | 删除该字段 | 0 |
| B-3 | `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqNotificationMuteQueryAdapter.java:42` 形参 `long tenantId` | 死代码（未使用形参） | 行 42 签名收 `tenantId`，WHERE 仅按 `account_id` 过滤（:45-50）；W1-07bp2 F-BP2-05 已核 | 删形参或加谓词；account_id 全局唯一故无安全问题，建议删形参避免误导 | 低（调用方需同步改签名） |
| B-4 | `scripts/security-gate.sh`（仓库根 scripts/，非 v2/） | 死代码（V1 旧入口，fail-closed） | `Get-ChildItem .github\workflows,scripts -File \| Select-String -Pattern 'security-gate'` → 仅 `check-primitive-null.mjs` 三处注释提及，无任何实际调用；AGENTS.md 自述"旧入口已 fail-closed" | 删除（V1 遗产，规则已被 scripts/v2/ 各门禁替代） | 0（fail-closed，调用即退出） |

> 备注：`WalletApplicationService:703-704` / `SettlementApplicationService:330-332` 的注释记录 `riskUnfreezeAccount` / `reverseSettlement` 已删除——是**有意删除并留痕**，代码无残留，不算死代码（B1 报告已核）。
> `Unconfigured*` / `Unavailable*` 拒绝式桩（AI/病毒扫描/对象存储/搜索写索引/通知渠道）是设计上的 fail-closed 占位，装配层按开关替换真实现，**不算死代码**（W1-07 已核）。
> `@ConditionalOnProperty` 全部 5 处（wechat/tianque payment enabled）均为真实渠道开关，条件可成立，**无永假装配**。

## 2. 后端半成品（写了未闭环）

| # | 路径 | 类型 | 证据 | 清理建议 | 风险 |
|---|------|------|------|----------|------|
| H-1 | `apps/mini-program/src/v2/pages-trade/wallet-withdraw/index.vue` 全页 + 后端出款轨道 | 半成品（前端页 + fail-closed 503） | `app.config.ts:88-89` 原文：`// 提现申请（2026-10-28）：余额卡入口；当前出款轨道未接通，服务端 fail-closed 503` | 接微信商家转账真渠道后闭环；未接前保留 503 文案 | 中（用户可点进但永远失败，需 UI 显式标注"暂未开放"） |
| H-2 | `feige-identity` TenantMembership / `feige-commerce` SecondhandMembershipEntitlement + 小程序 `pages-trade/membership/index` | 半成品（租户会员选择与权益记录有，无真实扣费/续费） | `Get-ChildItem server-v2 -Recurse -Filter *.java \| ? FullName -match 'membership\|subscription\|billing'` → 14 文件，但全部是"权益记录/状态"，无 billing 收银台；小程序 membership 页存在但后端无真实支付回调 | PM 决策：要么接会员支付闭环，要么在小程序页隐藏"购买"按钮只展示当前权益 | 中 |
| H-3 | `FavoriteApplicationService` 注释 :200-201 "PUBLIC 收藏夹分享页"路由未实现 | 半成品（路由设计留口未实现） | B3 报告：当前所有收藏夹只给本人读，`readableBy` 方法已删除 | 要么补公开分享路由，要么删注释中的设计口 | 低 |
| H-4 | `SensitiveWordService.WordRow.revision` 乐观锁字段 | 半成品（字段存在但客户端拿不到 expectedRevision） | B3 报告：列表/详情不暴露 revision，客户端无法调用 setEnabled | 契约 DTO 加 expectedRevision 或删乐观锁 | 低 |

## 3. 共享包死代码（packages/）

| # | 路径 | 类型 | 证据 | 清理建议 | 风险 |
|---|------|------|------|----------|------|
| P-1 | `packages/ui/src/Skeleton.vue`、`LoadingButton.vue`、`EmptyState.vue` | 死代码（组件 0 生产 import） | `Get-ChildItem apps\admin\src,apps\mini-program\src -Recurse -Include *.vue,*.ts \| Select-String -Pattern "from '@feige/ui'"` → 仅 2 命中：`apps/admin/src/App.vue:13`（ErrorBoundary）、`apps/admin/src/layout/index.vue:223`（LanguageSwitcher）。Skeleton/LoadingButton/EmptyState 仅在 `packages/ui/src/*.spec.ts` 自引 | 删三个组件 + 对应 types + index.ts 导出；或在新页面接入 | 低（删前确认 specs 同步删） |
| P-2 | `packages/api-core/src/index.ts` 除 `LruCache` 外全部导出 | 死代码（14 个导出 0 生产 import） | 同上命令 grep `from '@feige/api-core'` → 仅 2 命中：`apps/admin/src/v2/api/client.ts:20`、`apps/mini-program/src/v2/services/api/client.ts:19`，均只 `import { LruCache }`。CommonResult/PageResult/ApiError/encodeBase64Utf8/decodeBase64Utf8/RequestConfig/isRetryableError/isWriteRequest/getMaxAttempts/sleep/getBackoffDelay/buildParams/buildUrlParams/CacheEntry/canRetryOn401 全部仅 self spec | 各 client.ts 自带一套实现导致重复——建议要么把 client.ts 切到用本包，要么删本包只留 LruCache | 中（重复实现，非纯死代码） |

## 4. 小程序死代码与半成品（apps/mini-program/src/v2/）

| # | 路径 | 类型 | 证据 | 清理建议 | 风险 |
|---|------|------|------|----------|------|
| M-1 | `apps/mini-program/src/v2/pages/editor-preview-v3/index.vue` | 半成品（无应用内 navigateTo 入口，仅 H5 alias） | `scan-pages.ps1` 扫 386 个 src 文件：`v2/pages/editor-preview-v3/index` total=1（仅 app.config.ts:40 自注册），external_callers=0。入口靠低代码编辑器 iframe/customRoutes | 保留（编辑器 H5 预览宿主，删了画布打不开）；在 README 标注"非用户入口" | 0（设计如此） |
| M-2 | `apps/mini-program/src/v2/pages-trade/offers/index.config.ts:3` `enablePullDownRefresh: true` | 半成品（开了下拉刷新但无 onPullDownRefresh 处理函数） | `Select-String offers/index.* -Pattern 'onPullDownRefresh\|enablePullDownRefresh'` → 仅 `index.config.ts:3 enablePullDownRefresh:true` 1 命中，0 处理函数 | 加 onPullDownRefresh 或删 config 行 | 低 |
| M-3 | `apps/mini-program/src/v2/pages-trade/favorites/index.vue:258` COURSE 收藏无跳转出口 | 半成品（已知未接通） | 行 258 原文：`COURSE 等其他类型暂无消费出口，保持点击无动作（不假装跳转）` | 课程详情页已存在（pages-trade/course/index），补 navigateTo 即可闭环 | 低 |

> 其余 51 个页面全部在 `app.config.ts` 注册且有 ≥1 个外部 navigateTo 入口（scan-pages.ps1 输出见工作底稿），无孤儿页。

## 5. 后台死代码与半成品（apps/admin/src/v2/）

| # | 路径 | 类型 | 证据 | 清理建议 | 风险 |
|---|------|------|------|----------|------|
| A-1 | `apps/admin/src/stores/app.ts:16,101-103` `unreadCount` / `setUnreadCount` | 死代码（V1 铃铛残留） | `Get-ChildItem apps\admin\src -Recurse -Include *.vue,*.ts \| Select-String unreadCount` → 生产引用仅 `v2/api/platformNotifications.ts:55`（注释）和 `v2/views/notifications/index.vue:127`（局部 ref，非 store）；store 的 unreadCount 仅 `stores/app.spec.ts` 自测 | 删 store 里 unreadCount/setUnreadCount 及 :107/:111 导出 | 低 |
| A-2 | `apps/admin/src/stores/app.ts:69-75` `destroyTheme` | 死代码（导出悬空） | grep `destroyTheme` → 生产仅 `layout/index.vue:441` 注释"不在卸载时调用 destroyTheme"；唯一调用方是 `stores/app.spec.ts:139` | 删 destroyTheme 及 :115 导出 | 低 |
| A-3 | `apps/admin/src/utils/frontend-helpers.ts:79-224` 10 个防御函数 | 死代码（写了未接入的护栏） | 逐函数 grep `useSubmitting/useDebounce/validatePhone/validateEmail/validateImageFile/validateVideoFile/sanitizeForm/escapeHtml/safeCall/confirmDelete` → external=0（仅自身 + frontend-helpers.spec.ts） | 二选一：① 在各表单页接入；② 删函数与 spec。**不要留着假装已护栏** | 中（弱网/防连点/二次确认实际未生效，见 F5-P3-002） |
| A-4 | `apps/admin/src/v2/views/operation/ad-slots.vue` + `ad-slots.spec.ts` | 半成品（故意隐藏的广告位） | `router/index.ts:121-127` 路由注释掉；`layout/menu.ts:59` 菜单注释掉；`v2/api/admin.ts:1924-1938` API 客户端仍在 | 保留（产品未拍板广告位，恢复时复用）；在文件头注释"半成品，路由/菜单已注释" | 0 |

> 其余 60+ 视图全部挂到 `router/index.ts` lazy import；6 个子组件（PasswordStrengthMeter/ColorPicker/FallbackCanvas/FallbackNode/FontControls/SizeInput）均被父组件 import。

## 6. 脚本死代码（仓库根 scripts/）

| # | 路径 | 类型 | 证据 | 清理建议 | 风险 |
|---|------|------|------|----------|------|
| S-1 | `scripts/check-pii-masking.mjs` | 死代码（git 跟踪但 0 调用） | `Get-ChildItem .github\workflows,package.json,scripts -Recurse \| Select-String check-pii-masking` → 0 命中（自身除外） | 删或接入 CI；AGENTS.md 已列 PII 规则，对应门禁应在 ci-v2.yml | 低 |
| S-2 | `scripts/check-test-anti-patterns.mjs` | 死代码（git 跟踪但 0 调用） | 同上 grep → 0 命中 | 删或接入 CI | 低 |
| S-3 | `scripts/audit-test-quality.mjs` | 死代码（git 跟踪但 0 调用） | 同上 grep → 0 命中 | 删或接入 CI | 低 |

> 注：`check-api-route-sync.mjs` / `check-api-types.mjs` / `check-mini-program-bugs.mjs` 虽未在 package.json 直挂，但被 `scripts/p0-gate.mjs:33,42,51` 串进 DEFAULT_GATES，`pnpm p0:gate` 会跑——**非死代码**。
> `scripts/v2/check-ui-tokens.mjs` 已被 `ci-v2.yml:124,126` 调用且有 `--selftest`（:30/:113/:139）——**W1-12 报告"无 CI 调用/无 selftest"的旧结论被推翻**。

---

## 7. V1 残留清单（用户要的"一条可执行删除清单"）

### 7.1 可直接删除（本地未跟踪，git 不持有）

```powershell
# 磁盘存在但 git ls-files 空（2026-10-04 V1 整体删树后的本地空壳残留，AGENTS.md 已预言）
# 证据：git ls-files docker/ → 0 行；git status --short docker/ → 空（空目录不显示）
Remove-Item -Recurse -Force C:\Users\Admin\Desktop\feige-campus\docker
# 内容：仅 4 层空目录 docker/monitoring/grafana/{dashboards,provisioning}，无文件
```

### 7.2 需人工确认（git 跟踪，删除影响面）

| 路径 | git 跟踪？ | 当前状态 | 建议 |
|------|-----------|----------|------|
| `docs/operations/RELEASE-AND-ROLLBACK.md` | 是 | V1 蓝绿发布手册，全文引用 `scripts/blue-green-deploy.sh`、`k8s/verify-deploy.sh`、`cd.yml`、`cd-k8s.yml`、根 `docker-compose*.yml`（均已删）；docs/README.md 已标"历史归档：旧应用发布手册" | **保留**（docs/README 已明确归档，删了会断 admin-api.md:7/DATABASE-MIGRATIONS.md:7/V2-OPERATIONS.md:528 的相对链接） |
| `docs/operations/DATABASE-MIGRATIONS.md` | 是 | V1 迁移手册，docs/README 已标归档 | **保留**（同上） |
| `docs/operations/KNOWN-ISSUES-AND-OPS.md` | 是 | V1 运维事项，docs/README 已标归档 | **保留**（同上） |
| `docs/admin-api.md` | 是 | V1 管理端接口清单，首行已标"历史归档（V2-only）" | **保留** |
| `.github/workflows/ci.yml` | 是 | V1 CI，`workflow_dispatch` only，run `exit 1` 引导到 ci-v2.yml | **保留**（retired 桩，防止误触发旧流水线；删了无影响但留着也无害） |

### 7.3 已确认不存在（无需删）

- `k8s/` 目录：Test-Path = False
- 根 `docker-compose.yml` / `docker-compose.yaml` / `docker-compose.override.yml`：Test-Path = False
- `scripts/blue-green-*.sh`：Get-ChildItem scripts/ -Filter blue-green* = 空
- `.github/workflows/cd.yml` / `cd-k8s.yml`：workflows 目录只有 cd-v2/ci-v2/ci/e2e/v2-deploy-check/zap-scan

---

## 8. 自检

- B-1 回读 `SearchApplicationService.java` grep `sanitized(` → 仅定义 1 处，成立。
- B-2 回读 `JooqAdminReadGateway.java` grep `F_FEE` → 仅 :104 定义 1 处，成立。
- A-3 逐函数 grep 10 个防御函数 external=0，成立。
- P-1/P-2 grep `from '@feige/ui'` / `from '@feige/api-core'` 全 apps/src，成立。
- M-1 scan-pages.ps1 扫 386 文件，editor-preview-v3 external=0，成立。
- V1 删除清单：`git ls-files docker/` 空、`Test-Path k8s/` False、`Get-ChildItem scripts -Filter blue-green*` 空，均实测。
