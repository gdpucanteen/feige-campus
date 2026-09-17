# R17 小程序核心层审查报告（services / stores / utils / composables）

- 审查范围：`apps/mini-program/src` 下 `services/`（35 个 .ts）、`stores/`（2 个 .ts）、`utils/`（3 个 .ts）、`composables/`（24 个 .ts），共 64 个源文件，全部逐行通读。
- 交叉核对：`@feige/api-core`（packages/api-core/src/index.ts）、`config/dev.ts`、`config/prod.ts`（defineConstants 注入 TARO_APP_API）、后端 `PaymentController` / `EduSystemController` / `EduSystemServiceImpl`、调用方页面（`pages/chat/index.vue`、`package_trade/pages/secondhand/payment.vue`、`package_schedule/pages/edu-system/index.vue`、`pages/index/index.vue`、`app.ts` 等）。

---

### BUG-1 [P1] 401 刷新队列（refreshWaitQueue）存在两处永久挂起路径，可耗尽并发槽冻结全部请求
- 文件/行号：`apps/mini-program/src/services/api/core.ts:224-241`（排队等待）、`244-283`（发起刷新）、`packages/api-core/src/index.ts`（无超时机制）
- 现有代码片段：
  ```ts
  if (isRefreshing) {
    const newToken = await new Promise<string | null>((resolve) => {
      refreshWaitQueue.push(resolve)   // 226-228：无超时、无兜底 resolve
    })
    ...
  }
  isRefreshing = true                  // 244
  try {
    const refreshRes = await Taro.request({ url: `${BASE_URL}/v1/auth/refresh`, ... })  // 246
    if (...成功) {
      while (refreshWaitQueue.length > 0) { resolve(newToken) }  // 260-263：先清空队列
      const retryRes = await Taro.request({ url: fullUrl, ... }) // 265：发起者自己的重试，isRefreshing 仍为 true
      ...
    }
    ...
  } finally { isRefreshing = false }    // 281-283
  ```
- 问题（机制 + 触发条件 + 后果）：
  1. 成功路径窗口：刷新成功后第 260-263 行先把队列清空，随后第 265 行发起者自己的重试请求在 `try` 内执行，此时 `isRefreshing` 仍为 `true`。若这个重试窗口（最长 timeout=10s）内有**另一个新请求收到 401**，它走入 224 分支把 resolver 压入 `refreshWaitQueue` 后永久 `await`——队列已空且不会再有人调用 `resolve`，该 Promise 永不 settle。access token 属周期性过期，多请求页面（首页并发拉列表）下该窗口被命中是常态。
  2. 刷新请求网络异常路径：第 246 行 `Taro.request` 若 reject（超时/断网），异常直接冲出 `try`，第 274-277 行的 `resolve(null)` 清队列逻辑被跳过，`finally` 只复位 `isRefreshing`——此时已在队列中等待的并发 401 请求同样永久挂起。
  3. 后果叠加：每个挂起的请求同时占用 `enqueue()`（第 115-119 行，MAX_CONCURRENT=8）的一个并发槽且永不释放（`dequeue()` 在永不执行的 `finally` 中）。反复触发 8 次后，`enqueue()` 永远排队，**小程序全部网络请求冻结，直到杀进程重启**。
- 修复：把"清队列 + logout"放进 `catch`/`finally`，并在 `isRefreshing = false` 之后再发起自己的重试；等待侧加超时兜底。示例：
  ```ts
  isRefreshing = true
  let refreshError: Error | null = null
  let newToken: string | null = null
  try {
    const refreshRes = await Taro.request({ ... })
    if (refreshRes.statusCode === 200 && refreshRes.data?.data?.accessToken) {
      newToken = refreshRes.data.data.accessToken
      auth.setAccessToken(newToken)
      if (refreshRes.data.data.refreshToken) auth.setRefreshToken(refreshRes.data.data.refreshToken)
    } else refreshError = new ApiError(401, '登录已过期，请重新登录')
  } catch (e) { refreshError = e as Error }   // 网络异常也落盘
  finally {
    isRefreshing = false
    while (refreshWaitQueue.length > 0) refreshWaitQueue.shift()!(newToken) // 无论成败先放行全部等待者
  }
  if (refreshError || !newToken) { auth.logout(); Taro.reLaunch({ url: '/pages/login/index' }); throw refreshError ?? new ApiError(401, '登录已过期') }
  header['Authorization'] = `Bearer ${newToken}`
  // ...再执行本请求的重试
  ```
  另建议 226 行的等待改为 `Promise.race([queuePromise, sleep(15000).then(() => null)])` 兜底。

### BUG-2 [P1] 支付结果轮询被 GET 缓存与请求去重击穿：paySearchStatus 10s 内永远返回首次的"未支付"
- 文件/行号：`apps/mini-program/src/services/api/payment.ts:92-93`、`apps/mini-program/src/services/api/core.ts:60-73`（getCacheTtl）、`76-81`（isUserScopedEndpoint）、调用方 `apps/mini-program/src/package_trade/pages/secondhand/payment.vue:139`
- 现有代码片段：
  ```ts
  // payment.ts
  queryStatus: (orderNum: string) =>
    request<PaymentOrderVO>({ url: '/v1/payment/paySearchStatus', params: { orderNum } }),
  // payment.vue（支付成功后轮询 3 次、间隔 1.5s，确认微信异步回调结果）
  const status = await paymentApi.queryStatus(payRes.payNumber) as { payState?: number }
  ```
- 问题：`queryStatus` 未传 `skipCache: true`。`getCacheTtl('/v1/payment/paySearchStatus')` 命中 `DEFAULT_CACHE_TTL = 10000`（不含 /plate、/comment、/user、/config 子串），且 `isUserScopedEndpoint` 的正则（`user/me|wallet|remind|common/unread-count|...`）不包含 `/payment/`。于是第 1 次轮询（t≈1.5s）的响应被写入 `requestCache`，第 2、3 次轮询（t≈3s、4.5s）直接命中 10s TTL 的缓存返回**同一个未支付快照**——精心设计的 3 次轮询实际只生效 1 次，微信回调哪怕即时到达，用户也会看到"支付处理中，请稍后查看订单"；10 秒内重新进入支付页查询同一订单同样读到陈旧状态。同一机制的次生面：`/v1/clock-in/check-today`、`/v1/secondhand/{id}/favorite|reviewed`、`/v1/secondhand/block/check/{id}`、`/v1/lottery/checkParticipated`、`/v1/score/balance`、`/v1/ai/token` 等用户态 GET 也未被 `isUserScopedEndpoint` 覆盖，会缓存 10~30s。
- 修复：
  ```ts
  queryStatus: (orderNum: string) =>
    request<PaymentOrderVO>({ url: '/v1/payment/paySearchStatus', params: { orderNum }, skipCache: true }),
  ```
  并将 `/payment/`、`clock-in/check-today`、`secondhand/.*/(favorite|reviewed)`、`block/check`、`checkParticipated`、`score/balance`、`ai/token` 补入 `core.ts` 的 `isUserScopedEndpoint` 正则。

### BUG-3 [P1] 教务系统课表导入前端发送明文密码，后端强制 RSA 解密 → 小程序端该功能 100% 失败
- 文件/行号：`apps/mini-program/src/package_schedule/pages/edu-system/index.vue:108-113`（发送明文）；后端契约 `server/feige-web/src/main/java/com/feige/web/controller/EduSystemController.java:57-71`；本项目为此准备的加密工具 `apps/mini-program/src/utils/rsa.ts` **无任何文件导入**（全仓 grep 仅有文档注释引用）
- 现有代码片段：
  ```ts
  // edu-system/index.vue — 直接发原始密码
  const courses = await eduSystemApi.loginImport({
    username: loginForm.username,
    password: loginForm.password,   // 明文
    ...
  })
  // 后端 EduSystemController（P2-1 修复注释：前端 RSA 加密密码后传输，后端先解密再使用）
  try { plainPassword = rsaUtils.decrypt(req.getPassword()); }
  catch (Exception e) { return CommonResult.fail(ErrorCode.BAD_REQUEST, "密码解密失败，请刷新页面重试"); }
  ```
- 问题：后端 `/v1/edu-system/login-import` 对密码无条件执行 `rsaUtils.decrypt`，非 RSA 密文（2048 位密钥应约 344 字符 Base64）必然抛异常并返回"密码解密失败"。小程序端从未调用 `authApi.getPublicKey()` + RSA 加密（`utils/rsa.ts` 成为孤岛模块，其注释所述"从 login/index.vue 和 edu-system/index.vue 提取"并未完成 edu-system 侧接线），用户输入正确的教务系统账号密码也只会收到"密码解密失败"提示，**课表导入核心功能完全不可用**。`rsa.ts` 的微信端降级路径（返回 Base64 明文）即使被接上也过不了解密校验。
- 修复：在 `handleLogin` 中先取公钥再加密后提交：
  ```ts
  import { rsaEncrypt, getPublicKey } from '@/utils/rsa'   // 需先为 rsa.ts 补小程序端实现（如 wx 用户 jsencrypt/后端代理加密），H5 走 crypto.subtle
  const publicKey = await getPublicKey()
  const courses = await eduSystemApi.loginImport({
    username: loginForm.username,
    password: await rsaEncrypt(loginForm.password, publicKey),
    ...
  })
  ```
  （微信端无 Web Crypto，需按 rsa.ts 注释方案落地：引入纯 JS RSA 库或后端提供加密代理接口，降级明文方案与后端解密契约不兼容，不可用。）

### BUG-4 [P2] useChatWebSocket：disconnect 与进行中的 connectSocket 握手竞态，产生关闭不了的"幽灵连接"
- 文件/行号：`apps/mini-program/src/composables/useChatWebSocket.ts:124-190`（connect）、`193-209`（disconnect）；调用方 `apps/mini-program/src/pages/chat/index.vue`（`useDidShow → wsConnect()` / `useDidHide → wsDisconnect()`，每次进出聊天页都成对触发）
- 现有代码片段：
  ```ts
  connectionState.value = 'connecting'
  try {
    socketTask = await Taro.connectSocket({ url: wsUrl, header: {...}, ... })  // 139：异步握手期间可被 disconnect打断
    if (socketTask) {
      socketTask.onOpen(() => { connectionState.value = 'connected'; ...; startHeartbeat() })  // 153-157：不检查 manualClose
  ```
- 问题：`disconnect()` 执行时若 `connect()` 正 `await Taro.connectSocket`（弱网下握手可达数秒），disconnect 只能把仍为 `null` 的 `socketTask` 置空并设 `manualClose = true`；随后 await 返回，新 task 被赋值并注册 `onOpen` → 连接建立、心跳启动。`manualClose` 只在 `handleDisconnect`（onClose/onError 之后）被检查，**没有任何路径去 close 这条已建立的连接**，页面已 hide/unmount 而 WS 仍存活，`onMessage` 持续回调已卸载页面的闭包（内存泄漏 + 连接泄漏）。微信小程序并发 socket 上限 5 条，弱网下反复快速进出聊天页可累积占用，最终 `connectSocket` 持续 fail。
- 修复：引入代际计数，握手完成后校验：
  ```ts
  let connectGen = 0
  const connect = async () => {
    const gen = ++connectGen
    ...
    const task = await Taro.connectSocket({...})
    if (gen !== connectGen || manualClose) { try { task.close({}) } catch {} ; return }
    socketTask = task
    socketTask.onOpen(() => { if (gen !== connectGen || manualClose) { try { socketTask?.close({}) } catch {}; return } ... })
  }
  const disconnect = () => { connectGen++; ... }
  ```

### BUG-5 [P2] usePagination（useRequest.ts 内导出版）refresh 与 in-flight loadMore 竞态：列表清空后不再加载 / 旧页数据拼进新列表
- 文件/行号：`apps/mini-program/src/composables/useRequest.ts:125-150`（refresh/loadMore）；同类问题 `apps/mini-program/src/composables/usePagination.ts:54-69`（loadMore 无竞态防护，loadFirst 有 requestId 防护但 loadMore 没有）
- 现有代码片段：
  ```ts
  async function refresh(): Promise<void> {
    page.value = 1; list.value = []; hasMore.value = true
    await loadMore()              // loadMore 入口: if (loading.value || !hasMore.value) return
  }
  ```
- 问题：翻页请求（page=2）进行中（loading=true）用户下拉触发 `refresh()`：列表被清空后调用 `loadMore()`，因 `loading.value === true` **直接 return，页面停留在空列表**；随后旧 page=2 的响应到达，把旧列表的数据 `push` 进已清空的新列表，且 `page.value++` 污染页码，后续 loadMore 从错误页码继续。`composables/usePagination.ts` 的 `loadMore` 同样缺 requestId 防护：`loadFirst` 期间 in-flight 的 loadMore 返回后执行 `list.value = [...list.value, ...res.list]`，把旧筛选条件的第 2 页拼进新列表。
- 备注：两个分页 composable 当前均无页面调用（仅 spec 引用），属于导出 API 的潜伏缺陷，一旦被采用即触发。
- 修复：`useRequest.ts` 的 refresh 应绕过 loading 守卫直接以 page=1 发起（抽出内部 `doLoad(page)` 不检查 loading），或为 loadMore 引入与 `usePagination.ts` loadFirst 相同的 requestId 防护；`usePagination.ts` 的 loadMore 需在 await 后校验 `page.value === nextPage - 1 && requestId 未过期` 再拼数据。

### BUG-6 [P2] sanitizeHtml 漏掉"引号后无空白"的事件属性写法，H5 端 rich-text 可被注入执行
- 文件/行号：`apps/mini-program/src/utils/sanitize.ts:3`；调用方 `apps/mini-program/src/pages/dynamic/renderers/RichTextBlock.vue:28`、`HtmlBlock.vue:27-29`
- 现有代码片段：
  ```ts
  const EVENT_ATTRS = /\s+on\w+\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/gi
  ```
- 问题：正则强制要求 `on*=` 前至少一个空白字符。输入 `<img src="x"onerror=alert(1)>`（引号闭合后紧跟属性名，无空白）不匹配任何清洗规则（img 不在 DANGEROUS_TAGS，src="x" 非危险协议），`onerror` 属性原样保留。小程序端 `<rich-text>` 不执行脚本所以无感；但 H5 端（本项目启用 `@tarojs/plugin-html`，rich-text 走 innerHTML 路径）浏览器 HTML 解析器对"引号后紧跟属性名"有容错恢复，会解析为独立属性并执行。内容来源为 pageBuilder 下发的 schema（管理端可写），属配置投毒面。三遍循环的嵌套标签清洗无法覆盖此形态。
- 修复：把前导空白要求放宽为可选并在属性上下文中匹配，例如 `/\s*on[a-z]+\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/gi`；更稳妥的做法是在清洗前先做 `html.replace(/(["'])\s*(?=(?:on[a-z]+|href|src)\s*=)/gi, '$1 ')` 类规范化，或改用成熟 sanitizer（DOMPurify 的 H5 构建 / 小程序端白名单标签解析）。

### BUG-7 [P2] core.ts 刷新发起者的 401 重试未检查 statusCode，网关错误时抛出 ApiError(undefined, undefined)
- 文件/行号：`apps/mini-program/src/services/api/core.ts:265-271`
- 现有代码片段：
  ```ts
  const retryRes = await Taro.request({ url: fullUrl, method, data: config.data, header, timeout })
  const result = retryRes.data as CommonResult<T>     // 未检查 retryRes.statusCode
  if (result.code !== 200) throw new ApiError(result.code, result.message)
  ```
- 问题：同一函数中主路径（第 291 行）与排队者分支（第 232-235 行）都先检查 `statusCode >= 400` 再解包，唯独刷新发起者自己的重试分支缺失。当重试遇到网关 502/代理返回非 JSON 体时，`result.code` 为 `undefined` → 抛出 `ApiError(undefined, undefined)`：错误码与文案双双丢失（UI 只能显示兜底文案），且 `isRetryableError(undefined)` 为 false，本应可重试的 5xx 场景不再重试。
- 修复：与 232-235 行对齐：
  ```ts
  if (retryRes.statusCode >= 400) throw new ApiError(retryRes.statusCode, `网络错误: ${retryRes.statusCode}`)
  const result = retryRes.data as CommonResult<T>
  if (result.code !== 200) throw new ApiError(result.code, result.message)
  ```

### BUG-8 [P2] cropShareImage5x4 使用凭空构造、不存在的 canvas-id，5:4 分享图裁切功能静默失效
- 文件/行号：`apps/mini-program/src/composables/useShareCenter.ts:182-216`；生效路径 `ensureShare`（277-281）在每次配置了 `defaultImageUrl` 的分享时都会调用
- 现有代码片段：
  ```ts
  const canvasId = `_share_crop_${Date.now()}`        // 任何页面 WXML 中都不存在对应 <canvas>
  const ctx = Taro.createCanvasContext(canvasId)
  ...
  ctx.draw(false, () => { Taro.canvasToTempFilePath({ canvasId, ..., fail: () => resolve(imageUrl) }) })
  ```
- 问题：微信小程序的 `createCanvasContext(canvasId)` 必须对应当前页面 WXML 中真实存在的 canvas 节点。这里动态拼出的 id 无对应节点，`canvasToTempFilePath` 必然 fail → 走 `resolve(imageUrl)` 回退原图。整个"分享图 5:4 中心裁切兜底"是永远不会生效的死功能（无崩溃、无报错，仅分享卡片比例不符时被微信默认居中截切）。对比 `useShareCard.ts` 在文档中明确要求页面放置 canvas，本函数的注释与调用约定均缺失。
- 修复：要么要求接入页放置隐藏 canvas 并把真实 canvasId 传入 `cropShareImage5x4(imageUrl, canvasId)`；要么改用离屏画布（`wx.createOffscreenCanvas`，基础库 2.16.1+）绘制导出；若暂不实现，应删除该函数避免误导。

### BUG-9 [P2] useNetworkStatus：异步注册网络监听与 onUnmounted 注销存在竞态，监听器泄漏
- 文件/行号：`apps/mini-program/src/composables/useNetworkStatus.ts:52-60`（initNetwork）、`112`（setup 即调用）、`114-116`（onUnmounted）
- 现有代码片段：
  ```ts
  const initNetwork = async () => {
    restoreQueue()
    try { const res = await Taro.getNetworkType(); ... } catch {}
    Taro.onNetworkStatusChange(handleNetworkChange)   // await 之后才注册
  }
  initNetwork()
  onUnmounted(() => { Taro.offNetworkStatusChange(handleNetworkChange) })
  ```
- 问题：`initNetwork` 在 `await Taro.getNetworkType()` 之后才注册监听；若组件在该 await 完成前卸载（首页快速进出），`onUnmounted` 先执行 `offNetworkStatusChange`（此刻尚未注册，no-op），随后监听被注册且**永远无人注销**，闭包持有整组 ref 与 offlineQueue 造成泄漏，且每次网络切换都会驱动已卸载组件的 flushOfflineQueue。
- 修复：
  ```ts
  let disposed = false
  const initNetwork = async () => {
    ...
    if (disposed) return
    Taro.onNetworkStatusChange(handleNetworkChange)
    if (disposed) { Taro.offNetworkStatusChange(handleNetworkChange) }
  }
  onUnmounted(() => { disposed = true; Taro.offNetworkStatusChange(handleNetworkChange) })
  ```

---

## 已覆盖文件清单（64 个，全部完整 Read）

**stores（2）**：stores/auth.ts、stores/theme.ts

**services/api（35）**：core.ts、auth-di.ts、index.ts、auth.ts、activity.ts、admire.ts、ai.ts、auxiliary.ts、chat.ts、clockIn.ts、comment.ts、common.ts、content.ts、eduSystem.ts、errand.ts、exchange.ts、inform.ts、lottery.ts、operation.ts、oss.ts、pageBuilder.ts、party.ts、payment.ts、rating.ts、remind.ts、reward.ts、score.ts、search.ts、secondhand.ts、sensitiveWord.ts、social.ts、taskOrder.ts、user.ts、userLevel.ts、wallet.ts

**composables（24）**：token-map.ts、useAnalytics.ts、useAnimation.ts、useCache.ts、useChatWebSocket.ts、useConfirm.ts、useContentModeration.ts、useDebounce.ts、useErrorHandler.ts、useFormValidation.ts、useImageLazy.ts、useImagePreload.ts、useLoading.ts、useNetworkStatus.ts、usePagination.ts、usePrivacy.ts、useRecommend.ts、useRequest.ts、useRequestCancel.ts、useShareCard.ts、useShareCenter.ts、useThemeTokens.ts、useToast.ts、useVirtualList.ts

**utils（3）**：rsa.ts、sanitize.ts、validate.ts

## 复核后排除的疑似点（避免误报）

- `process.env.TARO_APP_API` 的使用（core.ts / useAnalytics / edu-system 页）：经查 `config/dev.ts`、`config/prod.ts` 均通过 defineConstants 注入，表达式在编译期替换，运行时不存在未定义问题。
- `paymentApi.refund` 暴露于客户端：后端 `PaymentController.refund` 有 `validateOrderOwnership`（调用人 == payerId）三重校验，非越权口子。
- core.ts 网络错误重试导致写请求重复提交：`getMaxAttempts`/`isWriteRequest`/`canRetryOn401`（api-core）确认写请求 maxAttempts=1 且 401 不重写，无重复下单路径。
- auth-di 降级 provider 的 `setAccessToken` no-op：`app.ts:15` 在 Pinia 安装后立即 `useAuthStoreInjected()` 注入，正常运行期不会落入降级分支。
- `useImagePreload`（H5 `new Image()`、getCachedUrl 拼接）与 `usePrivacy` 的 clipboard 缺失、`validateAmount` 的 parseFloat 半解析：均确认为**零调用方**的未接线代码，无触发路径，不计入 bug。
- `useDebounce`/`useThrottle`/`useRequestCancel`/`useFormValidation`/`useCache`/`token-map`/`theme.ts`/`auth.ts` store：逐行核对未发现功能性缺陷。
