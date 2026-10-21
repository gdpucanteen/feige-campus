# R-15 第三刀证据：登录/刷新/登出写 session + 页面只读迁移

- 日期：2026-10-22
- 执行：frontend-contract（Lead 指派）
- 任务：`task-39`（R-15 第三刀）
- 前置：第二刀证据 `audit-evidence/20261022-r15-pinia-second-slice/README.md`

## 1. 写 session 的路径（token 持久化仍只走既有封装）

新增 **token 生命周期事件**（`src/v2/services/api/client.ts`）：
- `onTokensLifecycle(listener)` / `emitTokensLifecycle('saved' | 'cleared')`；
- 事件只在**既有 token store 封装内部**发：`createTaroTokenStore().saveTokens/clear` 与
  `createMemoryTokenStore` 同口径；
- 写入的 key 仍只有既有三个：`v2_access_token` / `v2_refresh_token` / `v2_token_expires_at`，
  **不新增第二套 token storage**（spec 断言 set/remove key 全部命中这三者）。

接入点：
1. **登录成功**：`auth/index.vue` 三个登录分支（账密 `handleLogin`、微信静默 `silentWechatLogin`、
   微信手机号授权）在 `tokenStore.saveTokens(tokens)` 后 `sessionStore.syncFromStorage()`；
   `loadSession` 发现本地令牌失效清 token（L800）与登出 `handleLogout`（L924）后 `sessionStore.reset()`。
2. **401 单飞刷新成功**：刷新链仍用同一 Taro token store 的 `saveTokens(rotated)` → 发 `saved`
   事件；`app.ts` 订阅 `onTokensLifecycle` → `syncSessionWithTokensEvent` → session 同步指纹/登录态。
   **client 的重试/刷新逻辑语义未改**，只加事件通知。
3. **登出/会话死亡**：`tokenStore.clear()`（auth 页、settings 页、client 刷新裁决）→ `cleared`
   事件 + 页面显式 `sessionStore.reset()`，双保险；app.ts 订阅覆盖所有 clear 路径。
- session 只读既有 token（`currentAccessToken`），事件映射函数 `syncSessionWithTokensEvent` 已
  固化在 `stores/session.ts`，app.ts 与页面共用同一入口。

## 2. 页面只读迁移（3 个）

| 页面 | 只读消费点 | 行为差异 |
|---|---|---|
| `pages/dm-list` | 切回 tab 静默刷新前 `syncFromStorage()`，未登录直接 return（不发注定 401 的静默刷新；首屏 load 不变） | 未登录少一次静默请求，可见状态不变 |
| `pages/user-profile` | `loadSelf()` 优先读 `sessionStore.viewer?.id`，无缓存时保持原 `me()` 逻辑 | 无缓存时完全不变；未来 auth 写入 viewer 后省一次 me() |
| `pages/settings` | `onMounted` 只读同步登录态；退出登录入口按 `sessionStore.authenticated` 渲染；退出后 `reset()` | 未登录不再显示退出入口（登录态渲染），数据获取不动 |

均不写 storage、不改请求参数；`session.spec.ts` 已钉住"同步/查看器/生命周期映射不写 storage"。

## 3. 新增/修改 spec

- 新增 `src/v2/services/api/tokens-lifecycle.spec.ts`（4 tests）：saveTokens→saved、clear→cleared、
  取消订阅、只写既有三个 token key、memory store 同口径、监听器抛错不阻塞 token 写入。
- `src/v2/stores/session.spec.ts` +2 tests：`syncSessionWithTokensEvent('saved')` 同步登录态、
  `('cleared')` reset；生命周期同步不写 storage。
- 仅测试适配：`wechat.spec.ts` 的 client mock 补 `currentAccessToken/onTokensLifecycle`；
  `app.spec.ts`/`app.h5.spec.ts`/`app-failure-surface.spec.ts` 的 client mock 补 `onTokensLifecycle`。

## 4. 验证（2026-10-22）

```bash
pnpm --filter @feige/mini-program exec vitest run   # 103 files / 1475 tests 全绿（基线 102/1469，+1 文件/+6 tests）
pnpm --filter @feige/mini-program exec vue-tsc --noEmit   # exit 0
pnpm --filter @feige/i18n test                       # 8 项全 ✅
node scripts/check-frontend-bugs.mjs                 # 0 errors / 0 hints（BUG-4 ui=151 基线未变）
```

## 5. 剩余（下一批）

1. `session.viewer` 的填充：登录返回只有 tokens（无 profile），需 auth 登录成功后拉一次 `me()` 或
   由 feed/profile 主态回填 `markViewer`（当前 user-profile 走 me() 兜底，行为不变）；
2. 未迁页面：`favorites`/`chat`/其余列表页的只读消费（每页独立 spec，禁止页面 ref 与 store 双写）；
3. `draftStore` 第二消费方等发布预览页出现再接；
4. 长期：store 持久化策略（当前全部内存态 + 既有 storage 单点）与跨端 localStorage 兼容性复核。
