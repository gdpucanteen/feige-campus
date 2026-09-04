# P0 Contract and Security Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans or superpowers:subagent-driven-development to implement this plan task-by-task.

**Goal:** 清零当前阻断发布的编译、API 契约、跨校越权、PII、2FA、RAG 和用户态缓存问题。

**Architecture:** 以认证上下文为唯一 schoolId 来源；以 OpenAPI/共享类型为唯一契约；以最小 VO 和白名单 DTO 取代实体直出。先建立失败测试和静态门禁，再逐域修复。

**Tech Stack:** Java 21/Spring Boot 3.5/MyBatis-Plus；Vue3/Taro/TypeScript；JUnit 5/Vitest/Playwright；Flyway。

## Global Constraints

- 只在 `C:\Users\Admin\Desktop\feige-campus` 内工作。
- 不删除或覆盖其他协作变更。
- 生产基线固定 Java 21、Node 22 LTS、pnpm 10、MySQL 8.4、Redis 7.4。
- 不新增旧字段或旧端点兼容分支。

### Task 1: 建立可重复的 P0 门禁基线

**Files:**
- Create: `scripts/p0-gate.mjs`
- Modify: `package.json`
- Modify: `server/pom.xml`
- Test: `scripts/p0-gate.spec.mjs`

**Steps:**

- [ ] 写失败测试：断言脚本在 route sync 非 0、mini bug 非 0 或 Maven 编译失败时退出码非 0，并打印每个门禁名称。
- [ ] 运行 `node --test scripts/p0-gate.spec.mjs`，确认新脚本尚不存在而失败。
- [ ] 实现脚本：依次运行 route sync、API types、mini bug、`mvn -pl feige-web -am -DskipTests compile`，收集退出码并在任一失败时退出 1。
- [ ] 在根 `package.json` 增加 `p0:gate` 命令；不得把失败结果吞掉。
- [ ] 运行 `node --test scripts/p0-gate.spec.mjs` 与 `pnpm p0:gate`，记录当前红灯基线。

### Task 2: 修复后端编译错误

**Files:**
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/AnalyticsController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/ExchangeController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/admin/AdminBadgeController.java`
- Test: corresponding controller tests under `server/feige-web/src/test/java`

**Steps:**

- [ ] 为 Map 类型转换、ExchangeItem 字段、Badge icon 行为分别写失败单测。
- [ ] 运行对应 Maven 测试确认失败。
- [ ] 使用显式 DTO/VO 映射和实体实际字段修复，不使用 raw cast。
- [ ] 运行 `mvn -pl feige-web -am -DskipTests compile`，预期 exit 0。

### Task 3: 统一认证租户上下文

**Files:**
- Create: `server/feige-common/src/main/java/com/feige/common/security/TenantContext.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/security/JwtAuthenticationFilter.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/ActivityController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/ClockInController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/ExamineQuestionController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/CommonApiController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/PartyController.java`
- Test: cross-school authorization tests for each controller

**Steps:**

- [ ] 写双学校测试：JWT school=1 请求 school=2 的列表、详情、创建、报名、配置和搜索必须返回 403；无 school claim 返回 401/403。
- [ ] 运行测试确认当前至少一条越权用例失败。
- [ ] 实现 TenantContext，并在请求 finally 清理；Controller 删除客户端 schoolId 作为权限依据。
- [ ] 对 SUPER_ADMIN 增加显式跨租户权限检查和审计事件。
- [ ] 运行全部跨校测试并检查 route sync 无新增端点。

### Task 4: 收紧 RAG、PageBuilder 和 2FA 权限

**Files:**
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/RagController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/PageBuilderController.java`
- Modify: `server/feige-web/src/main/java/com/feige/web/controller/AuthController.java`
- Create/Modify: corresponding security tests

**Steps:**

- [ ] 写测试：普通用户读取 dataset、草稿模板、执行 cleanup、setup2FA 必须被拒绝；管理员只能操作本校。
- [ ] 运行测试确认失败。
- [ ] 增加资源级 `@PreAuthorize`/服务层校验、pending token、备份码哈希与 TTL；cleanup 按租户过滤并软删除。
- [ ] 运行 `mvn -pl feige-web -am test` 的安全测试集。

### Task 5: PII VO 与支付回调校验

**Files:**
- Create: `server/feige-web/src/main/java/com/feige/web/vo/RiderPublicVO.java`
- Modify: `ErrandRiderController.java`
- Modify: `PaymentServiceImpl.java`
- Modify: payment callback DTO/parser and tests

**Steps:**

- [ ] 写测试：普通用户永远看不到 idCard/studentId/qualificationImg/balance；伪造金额/币种/AppID/商户号回调不得履约。
- [ ] 运行测试确认当前失败。
- [ ] 用最小 VO 映射；支付回调比较分、币种、商户、AppID、SUCCESS 状态后再 CAS 履约。
- [ ] 运行支付和 PII 测试，检查日志不包含密钥和证件。

### Task 6: 修复小程序缓存与认证存储门禁

**Files:**
- Modify: `apps/mini-program/src/services/api/core.ts`
- Modify: `apps/mini-program/src/composables/useNetworkStatus.ts`
- Modify: `apps/mini-program/src/composables/useShareCenter.ts`
- Modify: `apps/mini-program/src/composables/useThemeTokens.ts`
- Modify: `apps/mini-program/src/package_rating/pages/share-poster/index.vue`
- Modify: `apps/mini-program/src/services/api/auth-di.ts`
- Modify: `apps/mini-program/src/stores/auth.ts`
- Test: corresponding Vitest specs

**Steps:**

- [ ] 写双账号缓存测试：用户 A 读取余额/未读/点赞后，用户 B 不得命中 A 的响应；写注销测试验证缓存清空。
- [ ] 运行 Vitest 确认失败。
- [ ] 鉴权 GET 默认不缓存，或把稳定 userId 纳入 key；所有 token 读取改为 auth store；`substr` 改 `slice`；FormData 使用 `typeof FormData !== 'undefined'` 防护。
- [ ] 运行 `node scripts/check-mini-program-bugs.mjs`，预期错误为 0。

### Task 7: 修复 P0 前端动态组件和媒体上传断链

**Files:**
- Modify: `apps/mini-program/src/package_cross/pages/publish/index.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/RewardListBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/ScheduleTableBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/RiderRankingBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/SevenDayEntryBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/RatingCardBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/ActivitySignupListBlock.vue`
- Modify: `apps/mini-program/src/pages/dynamic/renderers/SecondhandListBlock.vue`
- Test: renderer contract/E2E specs

**Steps:**

- [ ] 为每个 block 写 API 200、403、404、空态和点击路由测试；媒体上传写 image/video endpoint 测试。
- [ ] 运行测试确认当前断链失败。
- [ ] 对不存在的后端能力删除入口或新增真实只读 endpoint；统一 `id/objectId/activityId`；按 mediaType 调用 `/v1/upload/image|video`；错误态必须可见并埋点。
- [ ] 运行 route sync、renderer tests 和小程序 type-check。

### Task 8: 删除/替换管理端假 CRUD

**Files:**
- Modify: `apps/admin/src/views/settings/announcements.vue`
- Modify: `apps/admin/src/views/settings/schools.vue`
- Modify: `apps/admin/src/views/users/roles.vue`
- Modify: `apps/admin/src/views/business/course.vue`
- Modify: `apps/admin/src/views/business/clock-in.vue`
- Modify: `apps/admin/src/views/business/signup.vue`
- Modify: `apps/admin/src/views/business/seven-day.vue`
- Test: corresponding view specs

**Steps:**

- [ ] 为每个页面写真实 API 调用断言和字段映射测试。
- [ ] 运行测试确认至少公告/角色/活动创建失败。
- [ ] 切换到 admin 专用 API；删除 disabled 假按钮或实现完整 CRUD；七日页面无真实接口时下线菜单而不是展示假统计。
- [ ] 运行 admin lint/type-check/Vitest。

## 完成门禁

- [ ] `pnpm p0:gate` exit 0。
- [ ] `mvn -pl feige-web -am test` exit 0。
- [ ] admin/mini lint、type-check、Vitest、关键 Playwright/E2E exit 0。
- [ ] route sync、API types、mini bug、PII/cross-school security scans 全为 0。
