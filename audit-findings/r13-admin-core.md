# R13 — Admin 前端核心层审查报告（apps/admin/src，除 views 外）

审查范围：`apps/admin/src` 下全部非 views 的 `.ts/.vue/.tsx` 文件（api/、components/、composables/、layout/、router/、stores/、utils/、types/、test/、main.ts、App.vue、根目录 spec 与声明文件），共 47 个文件全部逐行读完。交叉验证对象：`packages/api-core`、`packages/i18n`、后端 `AuthController/UserServiceImpl/JwtUtils/CourseImportController/RagController`、`application.yml`（access-expire=1800s，refresh-expire=604800s）。

以下仅收录经调用方/后端契约复核确认的真实缺陷；已排查并排除的疑点见文末。

---

### BUG-1 [P1] Token 刷新成功后丢弃轮换的新 refreshToken，静默刷新链路只能成功一次，之后必被强制登出
- 文件/行号：`apps/admin/src/api/core.ts:90-115`（核心在 103-104 行）；关联 `apps/admin/src/stores/auth.ts:127,159`
- 现有代码：
  ```ts
  const res = await rawRequest<{ accessToken: string }>('/v1/auth/refresh', 'POST', { refreshToken: decodedToken })
  setToken(res.accessToken)
  return res.accessToken
  ```
- 问题（机制+触发条件+后果）：
  - 后端 `UserServiceImpl.refreshToken()`（server/feige-service/.../UserServiceImpl.java:318-347）实现了 **Refresh Token 轮换**：每次刷新生成 `newRefreshToken` 并覆盖写 Redis（`REFRESH_TOKEN_KEY+userId`），旧 refreshToken 立即失效（校验逻辑为 `!refreshToken.equals(cached)` 即拒绝）。响应体 `RefreshResponse(accessToken, refreshToken)` 同时返回新 refreshToken。
  - 登录时 auth.ts:127 将 refreshToken 经 Base64 编码存入 `localStorage.admin_refresh_token`，作为刷新凭据来源（core.ts:92）。
  - 前端 `refreshAccessToken()` 只取 `res.accessToken`，**轮换出的新 refreshToken 被直接丢弃**，localStorage 中仍是已被后端作废的旧 token（全仓 grep 确认除 login 写入、logout 删除外无其他写入点）。
  - 触发条件：access token TTL 仅 30 分钟（application.yml `access-expire: 1800`）。会话跨过 30 分钟 → 第一次 401 → 静默刷新成功（旧 refreshToken 已作废但 localStorage 未更新）→ 再跨 30 分钟第二次 401 → 用作废 token 刷新 → 后端 `REFRESH_TOKEN_INVALID` → core.ts:112 `authEvents.emit` → authStore 强制登出。即**任何连续工作超过 1 小时的管理端会话必然被登出**；refreshToken 7 天的持久化设计完全失效。
  - 附带：authStore 的 `refreshToken` ref 同步未更新，与 storage 状态不一致。
- 修复：
  ```ts
  // core.ts 顶部补充与 auth.ts 相同的编码函数（或从共享包导出）
  function utf8ToBase64(str: string): string {
    try {
      const bytes = new TextEncoder().encode(str)
      let binary = ''
      bytes.forEach(b => { binary += String.fromCharCode(b) })
      return btoa(binary)
    } catch { return str }
  }

  const res = await rawRequest<{ accessToken: string; refreshToken?: string }>('/v1/auth/refresh', 'POST', { refreshToken: decodedToken })
  setToken(res.accessToken)
  // 关键：持久化轮换出的新 refreshToken，否则下次刷新必失败
  if (res.refreshToken) {
    localStorage.setItem('admin_refresh_token', utf8ToBase64(res.refreshToken))
  }
  return res.accessToken
  ```
  更彻底的做法：core.ts 刷新成功后通过 `authEvents` 新增 `token_refreshed` 事件，由 authStore 监听并统一更新 `refreshToken` ref + localStorage，保持单一写入方。

---

### BUG-2 [P2] usePagination.refresh() 与进行中的 loadMore 存在竞态：清空列表被在途响应污染、页码错乱导致重复/缺失数据
- 文件/行号：`apps/admin/src/composables/useRequest.ts:151-177`
- 现有代码：
  ```ts
  async function refresh(): Promise<void> {
    page.value = 1
    list.value = []
    hasMore.value = true
    await loadMore()          // ← loadMore 开头: if (loading.value || !hasMore.value) return
  }
  async function loadMore(): Promise<void> {
    if (loading.value || !hasMore.value) return
    loading.value = true
    try {
      const result = await fn({ page: page.value, pageSize: pageSize.value })
      list.value.push(...result.list)
      total.value = result.total
      hasMore.value = result.hasMore ?? (list.value.length < result.total)
      page.value++
    } ...
  ```
- 问题（机制+触发条件+后果）：无请求序号守卫、无 AbortController 取消（对比 `components/CrudTable.vue:104-124` 已正确实现 `requestSeq` 守卫）。时序：loadMore(第N页) 在途 → 调用 refresh() → `list=[]、page=1`，内部 loadMore 因 `loading=true` 直接 return → 在途第 N 页响应返回 → `list.push(N页数据)`、`page=1→2`。后果两种：① 刷新后列表短暂/长期只显示第 N 页数据且页码错位；② 后续 loadMore 请求第 2 页造成与第 N 页重复或中间页缺失；若 refresh 在 `loading=true` 时被用户反复触发，列表持续为空白。`CrudTable` 同场景已用 requestSeq 修复，此 composable 属同类遗漏。
- 影响面说明：当前 `usePagination` 在 src 内暂无视图调用（grep 全仓仅 spec 引用），属已发布但未接线的公共 API，故定 P2；一旦接入列表页即复现。
- 修复：引入与 CrudTable 相同的请求序号守卫，并在 refresh 中不依赖 loading 门禁：
  ```ts
  let seq = 0
  async function loadMore(): Promise<void> {
    if (loading.value || !hasMore.value) return
    const cur = ++seq
    loading.value = true
    try {
      const result = await fn({ page: page.value, pageSize: pageSize.value })
      if (cur !== seq) return
      ...
    } finally { if (cur === seq) loading.value = false }
  }
  async function refresh(): Promise<void> {
    const cur = ++seq            // 使在途 loadMore 的结果作废
    page.value = 1
    list.value = []
    hasMore.value = true
    loading.value = true
    try {
      const result = await fn({ page: 1, pageSize: pageSize.value })
      if (cur !== seq) return
      list.value = result.list
      total.value = result.total
      hasMore.value = result.hasMore ?? (list.value.length < result.total)
      page.value = 2
    } finally { if (cur === seq) loading.value = false }
  }
  ```

---

### BUG-3 [P2] request() 对 string 类型 body 二次 JSON.stringify：courseImportApi.importJson 必然后端解析失败；ragApi.uploadDocument 上传文档内容被引号包裹损坏
- 文件/行号：`apps/admin/src/api/core.ts:210`（机制）；`apps/admin/src/api/modules.ts:572-573`（importJson）、`apps/admin/src/api/modules.ts:305-306`（uploadDocument）
- 现有代码：
  ```ts
  body: config.data ? (isFormData ? config.data as BodyInit : JSON.stringify(config.data)) : undefined
  // modules.ts
  importJson: (json: string) => request<unknown[]>({ url: '/v1/course/import/json', method: 'POST', data: json }),
  uploadDocument: (datasetId, documentName, content) => request<void>({ url: '/v1/rag/document/upload', method: 'POST', params: {...}, data: content }),
  ```
- 问题（机制+触发条件+后果）：`data` 为字符串时 `JSON.stringify('...')` 会生成带引号的 JSON 字符串字面量并附 `Content-Type: application/json`。后端两接口均为 `@RequestBody String`（Spring 的 StringHttpMessageConverter 按**原始 body** 注入，不做 JSON 反序列化）：
  - `CourseImportController /v1/course/import/json`（server/feige-web/.../CourseImportController.java:48-64）拿到 `"[\{...\}]"`（带外层引号）后直接 `objectMapper.readValue(json, List<Map>)` → 根节点是字符串字面量而非数组 → `MismatchedInputException` → **JSON 导入课表功能 100% 失败**。
  - `RagController /v1/rag/document/upload`（server/feige-web/.../RagController.java:396-411）拿到带引号+换行被转义的 `content` 并上传至 Coze → **知识库文档内容被静默损坏**（首尾引号、内部 `\n` 字面转义）。
- 影响面说明：admin src 内两方法暂无视图调用方（grep 确认），属已暴露的 API 契约缺陷，定 P2；一旦页面接入即按上述方式损坏数据/失败。
- 修复：core.ts 区分字符串 body，原样发送：
  ```ts
  const body = config.data === undefined ? undefined
    : isFormData ? config.data as BodyInit
    : typeof config.data === 'string' ? config.data      // 字符串原样发送，不再 stringify
    : JSON.stringify(config.data)
  ```
  若个别调用方反而需要 JSON 字符串字面量语义（当前无），应在该调用方显式传 `JSON.stringify(x)`，由调用方决定编码。

---

### BUG-4 [P2] paymentForSecondHand 接收 amount/orderNum 参数但完全不发送：一旦接入即创建无金额的 SECONDHAND 支付单
- 文件/行号：`apps/admin/src/api/modules.ts:254-255`
- 现有代码：
  ```ts
  paymentForSecondHand: (data: { appId: string; amount: number; orderNum: string; secondHandId?: string }) =>
    request<Record<string, unknown>>({ url: '/v1/payment/create', method: 'POST',
      data: { appId: data.appId, bizType: 'SECONDHAND', bizId: data.secondHandId } }),
  ```
- 问题（机制+触发条件+后果）：函数签名声明并接收 `amount`、`orderNum`，但请求体只发送 `appId/bizType/bizId`，金额与订单号被静默丢弃（对比同文件 `paymentByMiniApp` 正确透传了 amount）。对照后端 `/v1/payment/create` 契约，amount 缺失将导致创建 0 金额/参数校验失败的支付单；orderNum 同样丢失使支付无法关联订单。类型签名给调用方"金额已提交"的错误保证，属类型欺骗掩盖的真实缺陷。当前 src 内无调用方（grep 确认，仅 spec 断言了丢弃行为，把 bug 固化进了测试），故定 P2；首个接入方将直接触发资金相关错误。
- 修复：
  ```ts
  paymentForSecondHand: (data: { appId: string; amount: number; orderNum: string; secondHandId?: string }) =>
    request<Record<string, unknown>>({ url: '/v1/payment/create', method: 'POST',
      data: { appId: data.appId, bizType: 'SECONDHAND', bizId: data.secondHandId, amount: data.amount, orderNum: data.orderNum } }),
  ```
  并同步修正 modules-coverage2.spec.ts:128-135 中固化错误行为的断言（若后端契约以 orderNum/bizId 关联则以实际契约为准补齐字段）。

---

### BUG-5 [P2] logout 不清空模块级 GET 请求缓存：同一标签页换账号登录，5 秒 TTL 内可读到上一账号的缓存数据
- 文件/行号：`apps/admin/src/api/core.ts:37,40-42`（requestCache 定义与唯一清理点）、`apps/admin/src/stores/auth.ts:146-166`（logout 未触及缓存）
- 现有代码：
  ```ts
  const requestCache = new LruCache<string, { data: unknown; timestamp: number }>()
  function invalidateCacheAfterWrite() { requestCache.clear() }   // 仅写请求成功后调用
  // logout(): 清 token/role/userId/schoolId... 但无 requestCache.clear()
  ```
- 问题（机制+触发条件+后果）：GET 缓存键为 `${method}:${url}:s${getCurrentSchoolId()}`，不含用户身份，TTL 5 秒。authStore.logout() 清理了全部 storage 与内存 token，但未清理 core.ts 的模块级 requestCache。触发条件：管理员 A 登出（或 401 被登出）→ 管理员 B 在同一标签页登录 → B 在 5 秒内访问与 A 相同的 GET 接口（如 dashboard 统计、用户列表）→ 直接命中 A 会话留下的缓存，看到上一账号的数据快照。属"用户状态缓存失效错误"家族，窗口虽只有 5 秒但为跨账号数据串读。
- 修复：`stores/auth.ts` 的 `logout()` 中调用缓存清理；将清理函数从 core.ts 导出并在 api/index.ts 转发：
  ```ts
  // core.ts
  export function clearRequestCache() { requestCache.clear() }
  // auth.ts logout() 开头
  clearRequestCache()
  ```
  同理建议在 `login()` 成功后也调用一次，防御性清空登录前的任何残留。

---

### BUG-6 [P2] layout 卸载时 destroyTheme 后无任何路径重新 initTheme：登出→再登录后系统暗色模式跟随永久失效
- 文件/行号：`apps/admin/src/layout/index.vue:232-235`、`apps/admin/src/App.vue:45-48`、`apps/admin/src/stores/app.ts:69-75`
- 现有代码：
  ```vue
  // App.vue — 根组件只挂载一次
  onMounted(() => { appStore.initTheme() })
  // layout/index.vue
  onUnmounted(() => {
    if (unsubAuthLogout) unsubAuthLogout()
    appStore.destroyTheme()      // ← 移除 matchMedia 'change' 监听
  })
  ```
- 问题（机制+触发条件+后果）：`initTheme()`（注册 `prefers-color-scheme: change` 监听）只在根组件 App.vue 的 onMounted 执行一次；`destroyTheme()` 在 Layout 卸载时执行。而登录路由 `/login` 在 Layout 之外——**每次登出/401 跳转登录页都会卸载 Layout 并销毁主题监听**，随后再登录时 Layout 重新挂载但没有任何代码重新调用 `initTheme()`（App.vue 不会重新 mount）。结果：整个后续会话中系统主题切换不再跟随（auto 模式失效），且无报错、难察觉。触发条件：任意一次登出→再登录。后果为功能性退化。
- 修复：把监听器的生命周期与 Layout 解绑——删除 `layout/index.vue` onUnmounted 中的 `appStore.destroyTheme()`（App 级监听随页面存活即可）；或将 `initTheme()` 移入 Layout 的 onMounted（并在 App.vue 中保留兜底），保证每次进入主框架时监听器就绪。

---

## 已排查并排除的疑点（避免误报）

1. **auth.ts:110 用 `atob` 解码 JWT payload（base64url）**：`-`/`_` 字符确会使 atob 抛错，但该 admin access token 的 claims（userId 雪花串、"admin"、schoolId、iat/nbf/exp，JwtUtils.java:119-132）全为 ASCII，经验证典型 payload 0/1000 含 base64url 专有字符，实际不可触发，不列为 bug。
2. **super_admin 与路由 `roles:['admin']` 不匹配**：后端 admin 登录硬编码 role="admin"（AuthController.java:346），refresh 走 `resolveRole` 也只返回 "admin"/"user"（UserServiceImpl.java:663-668），super_admin 分支实际不可达。
3. **路由守卫死循环**：`next('/login')`/`next('/dashboard')` 目标均不再命中拒绝分支，无循环重定向；404 catch-all 存在，无空白路由。
4. **401 处理死循环**：写请求 401 直接抛出；GET 401 刷新后仅手动重试一次，再 401 抛出；`isRetryableError(401)=false` 不进入退避重试；刷新失败由 authEvents→logout 清空 refreshToken 终止链路。core-supplement2.spec 验证并发刷新队列（waitQueue）行为正确。
5. **stores/auth.ts refreshAccessToken() 的"触发登出"语义**：该方法全仓无调用方（死代码），不构成运行时缺陷。
6. **setupNetworkMonitor / useDebounce / useRequest（单请求版）**：未发现当前调用方，其自身实现（监听器不清理、末次写入胜出）影响面为空，不单列。
7. **logApi.list 的 `schoolId || getCurrentSchoolId()`**：0 值回退属参数语义设计，非确证缺陷。
8. **CrudTable**：requestSeq 守卫正确处理慢响应覆盖；size-change 与 current-change 并发由守卫兜底，仅多一次无害请求。
9. **main.ts setSchoolIdProvider 时序**：provider 注册先于任何业务请求（mount 之后才发请求），try/catch 兜底正确。
10. **i18n syncLocaleToBackend**：自带 token 探测 + 5s 超时 + 静默失败，不产生未处理 rejection。
11. **WebSocket 客户端**：admin src 范围内不存在 WS 代码（ChatWebSocketHandler 仅服务端/小程序侧）。
12. **声明文件**（auto-imports.d.ts / components.d.ts / vite-env.d.ts / vendor-modules.d.ts）为生成物，无运行时影响。

---

## 已覆盖文件清单（47 个，全部完整 Read）

**根目录**：App.vue、main.ts、main.spec.ts、main-branches.spec.ts、auto-imports.d.ts、components.d.ts、vite-env.d.ts
**api/**：core.ts、core.spec.ts、core-supplement2.spec.ts、modules.ts、modules.spec.ts、modules-all.spec.ts、modules-coverage2.spec.ts、modules-supplement.spec.ts、modules-supplement2.spec.ts、types.ts、index.ts
**components/**：CrudTable.vue、CrudTable.spec.ts、ImageUpload.vue、components-mount.spec.ts
**composables/**：useRequest.ts、useRequest.spec.ts
**layout/**：index.vue、layout-interactions.spec.ts、layout-views.spec.ts
**router/**：index.ts、index.spec.ts
**stores/**：auth.ts、auth.spec.ts、auth-coverage.spec.ts、app.ts、app.spec.ts、index.ts
**utils/**：auth-events.ts、auth-events.spec.ts、frontend-helpers.ts、frontend-helpers.spec.ts
**types/**：vendor-modules.d.ts
**test/**：mount-helper.ts、mount-helper.spec.ts

（views/ 目录按任务要求排除，未审查；其中 page-builder 等子目录不在本次范围。）

**统计**：共 6 项 — P0 × 0，P1 × 1，P2 × 5。
