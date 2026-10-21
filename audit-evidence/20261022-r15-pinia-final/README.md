# R-15 收尾证据：chat 迁移 + session.viewer 回填 + 全仓复查 + 结案

- 日期：2026-10-22
- 执行：frontend-contract（Lead 指派）
- 任务：`task-41`（R-15 最后一步）
- 前置：R-15 第一/二/三刀证据（`audit-evidence/20261022-r15-pinia-first-slice|second-slice|third-slice/`）

## 1. chat 页面迁移（唯一剩余直接读登录态的页面）

`v2/pages/chat/index.vue`：
- `startRealtime()` 不再用 `currentAccessToken()` 单独决定登录态：
  `sessionStore.syncFromStorage()` → `sessionStore.authenticated ? currentAccessToken() : null`；
- **WS 子协议握手仍用既有 `currentAccessToken()` 读取原始 token**（浏览器/小程序
  `connectSocket` 不能自定义握手头，必须把 token 放 `Sec-WebSocket-Protocol`）——
  这是数据流要求，不是登录态判断；REST/WS 数据流与行为未改；
- spec（`chat/index.spec.ts`）在既有实时通道用例补断言：无令牌 → session 未认证且不建 WS
  （fallback 轮询）；有令牌 → session 已认证且 `protocols: ['tok-1']` 握手不变。

## 2. session.viewer 回填（同一 me()，无额外请求）

`v2/pages/auth/index.vue` 的 `loadSession()`：
- 原来就调用 `me()`（登录成功三分支都会走这里）→ 直接：
  `sessionStore.markViewer({ id: profile.userId, tenantId: profile.tenantId, nickname: profile.nickname })`；
- **不新增第二个 profile 请求**（复用既有 me 结果），登录成功 / 带令牌进页都回填；
- `me()` 失败只影响页面态：tokens 已落库、登录流程不阻断、viewer 保持 null；
- 登出/令牌失效路径沿用第三刀 `sessionStore.reset()`（清 viewer/tenantCacheKey）。
- 另：auth 页 onMounted 的登录态判断由 `tokenStore.getAccessToken()` 改为
  `sessionStore.syncFromStorage()/authenticated`（不再由页面直读 token）。

spec（`auth/index.spec.ts`，+2 tests）：
- 登录成功 → `session.viewer.id === 'u-1'`、`tenantCacheKey === 'tenant:t-1'`；
- 登录成功但 `me()` 失败 → 令牌仍落库、viewer 为 null（登录不被阻断）；
- 登出 → viewer 清空、既有 token 封装清 `v2_access_token`。
（`beforeEach` 重置 session 单例，避免跨用例泄漏。）

## 3. 全仓复查（除 `client.ts` 内部与 `wechat.spec.ts`）

扫描 `currentAccessToken|getStorageSync('v2_access_token')|getAccessToken()|isLoggedIn|loggedIn|isAuthenticated`：

| 位置 | 结论 |
|---|---|
| `pages/chat/index.vue` | 已迁移：登录态读 store；token 仅 WS 握手数据流使用 |
| `pages/auth/index.vue` | 已迁移：onMounted 登录态读 store；tokenStore 只用于登录写/清（数据路径） |
| `stores/session.ts` | store 自身（唯一读 token 生成指纹） |
| `lowcode/render/transports.ts` | **登记无需迁移**：non-Vue 同步谓词（渲染层懒加载/可测试边界），直接读既有 token key，与 session store 同源，无第二套来源；已在代码注释与本节登记 |
| `lowcode/action/action-executor.ts` | 接口声明/调用 `platform.isAuthenticated()`（依赖抽象，真实实现即 transports） |
| `services/api/refresh-lease.ts` | 刷新租约内部 token 读取（client 刷新策略的一部分，非页面登录态） |
| `pages-trade/security、settings` 等 tokenStore | 仅登录/登出/改密后的 token 清理写路径，不是登录态判断 |
| 其它 | `school-switch` 的 `notLoggedIn` 是 i18n key 名，非直接读取 |

**结论：无页面/共享 Vue 组件仍在 session store 之外直接判断登录态**；剩余 token 读取均为
client/store 内部、WS 握手数据流、或已登记理由的非 Vue 低代码谓词。

## 4. 验证（2026-10-22）

```bash
pnpm --filter @feige/mini-program exec vitest run   # 103 files / 1477 tests 全绿（基线 103/1475，+2 tests）
pnpm --filter @feige/mini-program exec vue-tsc --noEmit   # exit 0
pnpm --filter @feige/i18n test                       # 8 项全 ✅
node scripts/check-frontend-bugs.mjs                 # 0 errors / 0 hints（BUG-4 ui=151 基线未变）
```

## 5. R-15 结案建议

- 三刀 + 收尾已覆盖：Pinia 引入、locale/session/draft 三个最小 store、locale 单页接入、
  draft 发布页接入、session 登录/刷新/登出写路径、7 个页面/组件只读消费。
- 门禁闭环：session/locale/draft spec + token 生命周期 spec + i18n 8 项 + check:bugs + 全量 vitest。
- **建议 R-15 结案**。可选 backlog（不阻塞）：
  1. `draftStore` 第二消费方：等"发布预览页"出现再接（editor-preview-v3 是低代码 Schema 预览，与草稿无关）；
  2. `lowcode/render/transports.ts` 的登录态谓词：低代码渲染层若后续引入响应式上下文，可改为注入 session；
  3. `session.viewer` 缓存失效策略（角色变更/多账号切换时由 401/登出 reset 已覆盖，跨设备无缓存）。
