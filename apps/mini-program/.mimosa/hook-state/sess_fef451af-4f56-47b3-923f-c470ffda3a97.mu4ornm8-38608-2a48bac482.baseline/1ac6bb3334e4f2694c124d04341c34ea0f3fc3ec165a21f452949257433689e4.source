/**
 * API 请求核心模块 — 小程序端（Taro 环境）
 *
 * 共享逻辑从 @feige/api-core 导入，仅保留小程序端特有逻辑:
 *   - Taro.request 封装（含上传超时、并发控制）
 *   - 小程序端 401 重试策略（仅 GET 请求）
 *   - 按接口类型设置不同缓存 TTL
 *   - 请求去重（同时多个相同请求合并）
 *
 * MP-001~006 修复:
 *  - MP-001: 构建时强制校验 TARO_APP_API 环境变量
 *  - MP-002: 缓存动态 import 结果到模块级变量
 *  - MP-003: 按接口类型设置不同缓存 TTL
 *  - MP-004: 文件上传请求单独设置 timeout: 60000
 *  - MP-005: 缓存改为 LRU 淘汰策略（使用共享包）
 *  - MP-006: 网络错误自动重试 2 次 + 指数退避（使用共享包）
 */
import Taro from '@tarojs/taro'
import { getAuthProvider, onCacheClear } from './auth-di'
// 共享包: 类型定义、LRU缓存、错误类、重试策略
import {
  type CommonResult,
  type PageResult,
  type CacheEntry,
  ApiError,
  LruCache,
  isRetryableError,
  isWriteRequest as sharedIsWriteRequest,
  getMaxAttempts,
  getBackoffDelay,
  buildParams,
  canRetryOn401,
  sleep,
} from '@feige/api-core'

// 重新导出共享包的类型和类，保持现有 import 路径不变
export type { CommonResult, PageResult }
export { ApiError }

// ============ MP-001: 构建时强制校验 TARO_APP_API ============
// 生产环境必须通过 config/prod.ts defineConstants 注入 TARO_APP_API
// 开发环境通过 config/dev.ts 注入
// 修复Bug#58: 默认端口从8080改为8082，与后端server.port配置一致
const _rawBaseUrl = process.env.TARO_APP_API
if (!_rawBaseUrl) {
  // MP-001: 环境变量未设置时，开发环境使用本地回退，生产环境直接报错
  if (process.env.NODE_ENV === 'production') {
    // 生产环境不允许降级 — 直接抛出以阻止构建部署
    throw new Error(
      '[API] MP-001: TARO_APP_API 环境变量未设置，生产环境拒绝降级为 localhost。' +
      '请在 config/prod.ts 的 defineConstants 中配置 process.env.TARO_APP_API。'
    )
  }
  console.warn('[API] MP-001: TARO_APP_API 未设置，开发环境降级为 http://localhost:8082')
}
export const BASE_URL = _rawBaseUrl || 'http://localhost:8082'

// ============ MP-003: 按接口类型设置不同缓存 TTL ============
// 不同接口的缓存过期时间（毫秒），-1 表示不缓存
const DEFAULT_CACHE_TTL = 10000 // 默认 10 秒
const PLATE_CACHE_TTL = 300_000  // 板块列表: 5 分钟（低频变更）
const COMMENT_CACHE_TTL = 0     // 评论列表: 不缓存（实时性要求高）
const USER_CACHE_TTL = 30_000   // 用户信息: 30 秒
const CONFIG_CACHE_TTL = 60_000 // 配置类: 60 秒

/** 根据请求 URL 推断缓存 TTL */
function getCacheTtl(url: string): number {
  if (url.includes('/plate') || url.includes('/plates')) return PLATE_CACHE_TTL
  if (url.includes('/comment')) return COMMENT_CACHE_TTL
  if (url.includes('/user') && !url.includes('/users')) return USER_CACHE_TTL
  if (url.includes('/config') || url.includes('/bbs-config')) return CONFIG_CACHE_TTL
  return DEFAULT_CACHE_TTL
}

/** 用户态响应包含余额、未读数或互动状态，不能在账号之间共享。 */
function isUserScopedEndpoint(url: string): boolean {
  return /\/(?:user\/me|wallet|remind|common\/unread-count|subscribed|checkLike|checkCollect|admire\/check)(?:\/|$)/i.test(url)
    || /\/(?:activity\/owner\/me|activity\/my|activity\/[^/]+\/(?:signed-up|participants))(?:\/|$)/i.test(url)
    || /\/(?:operation\/course\/list|secondhand\/(?:my|purchased)|secondhand-chat\/unread|errand\/my|party\/my-(?:joins|posts)|clock-in\/my-records|content\/my-(?:collects|likes)|content\/topics\/my-subscriptions|plate\/my-plates|chat\/messages)(?:\/|$)/i.test(url)
    || /\/content\/[^/]+\/(?:check-collect|moderator-check)(?:\/|$)/i.test(url)
    // BUG-2修复: 支付/互动状态类 GET 是易变查询，缓存 10s 会让轮询与状态检查读到陈旧快照
    || /\/payment\//i.test(url)
    || /\/(?:clock-in\/check-today|lottery\/checkParticipated|score\/balance|ai\/token)(?:\/|$)/i.test(url)
    || /\/(?:auxiliary\/)?block\/check/i.test(url)
    || /\/secondhand\/[^/]+\/(?:favorite|reviewed)(?:\/|$)/i.test(url)
}

/**
 * Build a stable, non-reversible cache scope for the current login session.
 * The access token is intentionally never stored verbatim in cache keys so
 * diagnostics cannot accidentally expose credentials.
 */
function getAuthScopeKey(accessToken: string | null): string {
  if (!accessToken) return 'anonymous'
  let hash = 2166136261
  for (let i = 0; i < accessToken.length; i += 1) {
    hash ^= accessToken.charCodeAt(i)
    hash = Math.imul(hash, 16777619)
  }
  return `u${(hash >>> 0).toString(16)}`
}

// ============ MP-005: 使用共享包的 LruCache ============
const requestCache = new LruCache<string, CacheEntry>()

// 性能优化: 请求去重（同时多个相同请求合并为一个）
const pendingRequests = new Map<string, Promise<unknown>>()

// P3-12修复: 通过 auth-di 替代 Taro.eventCenter 事件中心和动态 import
onCacheClear(() => {
  requestCache.clear()
  pendingRequests.clear()
})

// 请求队列
const requestQueue: Array<() => void> = []
let activeCount = 0
const MAX_CONCURRENT = 8

function enqueue(): Promise<void> {
  if (activeCount < MAX_CONCURRENT) { activeCount++; return Promise.resolve() }
  return new Promise((resolve) => { requestQueue.push(() => { activeCount++; resolve() }) })
}
function dequeue() { activeCount--; const next = requestQueue.shift(); if (next) next() }

// ============ P3-12修复: 通过 auth-di 获取认证状态（替代动态 import） ============
// MP-API-01修复: 不再使用动态 import + 模块级缓存，改用 auth-di 依赖注入模式
// 避免了 HMR 时缓存的 Store 过期问题，auth-di 每次调用都获取最新的 auth provider

// Token 管理（延迟导入 store 避免循环依赖）
let isRefreshing = false
// 修复: 并发 401 请求队列，等 refresh 完成后统一重试
const refreshWaitQueue: Array<(token: string | null) => void> = []
// V2-2修复: 排队等待刷新的超时兜底 = 刷新请求显式 timeout(12s) + 3s 余量。
// 关键前提: 刷新请求必须显式传 timeout（下方 REFRESH_REQUEST_TIMEOUT），
// 否则微信 wx.request 默认 60s — 弱网下刷新 15s~60s 返回时，排队者会先被
// sleep 兜底误判为"登录已过期"（该路径不触发 logout，属假过期误报）。
const REFRESH_REQUEST_TIMEOUT = 12000
const REFRESH_WAIT_TIMEOUT = REFRESH_REQUEST_TIMEOUT + 3000

// ============ MP-004: 上传请求单独设置超时 ============
const DEFAULT_TIMEOUT = 10000
const UPLOAD_TIMEOUT = 60000

export async function request<T = unknown>(config: {
  url: string
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE'
  data?: object | string
  params?: Record<string, string | number | boolean | undefined>
  header?: Record<string, string>
  skipCache?: boolean  // 性能优化: 跳过缓存
  skipRetry?: boolean  // MP-006: 跳过自动重试
  timeout?: number     // MP-004: 自定义超时
}): Promise<T> {
  const method = config.method || 'GET'
  // 使用共享包的 buildParams 替代本地实现
  const qs = buildParams(config.params)
  const fullUrl = `${BASE_URL}${config.url}${qs}`

  // MP-004: 判断是否为上传请求（FormData 或 /upload 路径）
  const isUpload = (typeof FormData !== 'undefined' && config.data instanceof FormData) || config.url.includes('/upload')
  const timeout = config.timeout ?? (isUpload ? UPLOAD_TIMEOUT : DEFAULT_TIMEOUT)

  // 性能优化: GET请求缓存检查
  // 修复: 缓存 key 纳入 schoolId，防止跨校数据串读
  // MP-002: 使用缓存的 auth store 获取 schoolId
  const auth = getAuthProvider()
  const schoolIdKey = auth.getSchoolId() || 0
  const accessToken = auth.getAccessToken()
  const authScopeKey = getAuthScopeKey(accessToken)
  if (method === 'GET' && !config.skipCache && !isUserScopedEndpoint(config.url)) {
    const cacheTtl = getCacheTtl(config.url)
    // MP-003: TTL 为 0 的接口不缓存
    if (cacheTtl > 0) {
      const cacheKey = `${fullUrl}:s${schoolIdKey}:a${authScopeKey}`
      const cached = requestCache.get(cacheKey)
      if (cached && Date.now() - cached.timestamp < cached.ttl) {
        return cached.data as T
      }
      // 请求去重
      const pending = pendingRequests.get(cacheKey)
      if (pending) {
        return pending as Promise<T>
      }
    }
  }

  await enqueue()
  try {
    // MP-API-02说明: header 虽在循环外构建，但 401 刷新后排队请求会收到新 token 并更新 header (第262行)
    const header: Record<string, string> = { 'Content-Type': 'application/json', ...config.header }
    if (accessToken) header['Authorization'] = `Bearer ${accessToken}`
    // i18n: 发送用户语言偏好给后端
    try {
      const lang = Taro.getStorageSync('lang')
      if (lang) header['Accept-Language'] = lang
    } catch {
      // 非 Taro 环境忽略
    }

    // MP-006: 带重试的请求执行函数
    // P0修复(BUG-E): 写请求(POST/PUT/DELETE)不重试，避免重复发帖/支付/下单
    // 使用共享包的 isWriteRequest 和 getMaxAttempts 函数
    const isWriteRequest = sharedIsWriteRequest(method)
    const doRequestWithRetry = async (): Promise<T> => {
      let lastError: Error | null = null
      const maxAttempts = getMaxAttempts(method, config.skipRetry)

      for (let attempt = 0; attempt < maxAttempts; attempt++) {
        try {
          const res = await Taro.request({
            url: fullUrl,
            method,
            data: config.data,
            header,
            timeout,
          })

          // P1修复: 401/403 分支细化 — 403（封禁/无权限）不尝试刷新，直接抛错
          if (res.statusCode === 403) {
            throw new ApiError(403, '无权限访问')
          }

          if (res.statusCode === 401 && auth.getRefreshToken()) {
            // P0修复(BUG-E): 使用共享包的 canRetryOn401 判断是否安全重试
            // 写请求(POST/PUT/DELETE)遇到401不重试，直接引导重新登录。
            // 原因: 写请求可能已在服务端创建了数据(如创建订单/发帖)，重试会导致重复操作。
            // 安全原则: 写请求遇到401 → Token过期 → 用户重新登录后重新操作
            if (!canRetryOn401(method, config.url)) {
              auth.logout()
              Taro.reLaunch({ url: '/pages/login/index' })
              throw new ApiError(401, '登录已过期，请重新登录后重试操作')
            }
            // 修复: 并发 401 请求通过队列等待刷新完成
            if (isRefreshing) {
              // BUG-1修复: 等待侧加超时兜底 — 刷新方若异常退出（不再有人 resolve 队列），
              // 等待者不能永久挂起（挂起会占用并发槽，MAX_CONCURRENT 耗尽会冻结全部请求）
              const newToken = await Promise.race([
                new Promise<string | null>((resolve) => {
                  refreshWaitQueue.push(resolve)
                }),
                sleep(REFRESH_WAIT_TIMEOUT).then(() => null),
              ])
              if (newToken) {
                header['Authorization'] = `Bearer ${newToken}`
                const retryRes = await Taro.request({
                  url: fullUrl, method,
                  data: config.data, header, timeout,
                })
                if (retryRes.statusCode >= 400) throw new ApiError(retryRes.statusCode, `网络错误: ${retryRes.statusCode}`)
                const result = retryRes.data as CommonResult<T>
                if (result.code !== 200) throw new ApiError(result.code, result.message)
                return result.data
              }
              throw new ApiError(401, '登录已过期，请重新登录')
            }

            // 发起刷新
            // BUG-1修复: 重构为「先落盘结果 → finally 放行队列 → 再做发起者重试」三段式，
            // 消除两处永久挂起路径:
            //   1) 刷新请求网络异常时旧实现直接冲出 try，跳过 resolve(null) 清队列逻辑；
            //   2) 旧实现"先清队列再重试"的窗口内（isRefreshing 仍为 true），新到的 401
            //      会压入已清空的队列且无人 resolve，永久挂起。
            isRefreshing = true
            let newToken: string | null = null
            let refreshError: Error | null = null
            try {
              const refreshRes = await Taro.request<{ data: { accessToken: string; refreshToken?: string } }>({
                url: `${BASE_URL}/v1/auth/refresh`, method: 'POST',
                data: { refreshToken: auth.getRefreshToken() }, header: { 'Content-Type': 'application/json' },
                // V2-2修复: 显式 timeout，与 REFRESH_WAIT_TIMEOUT 兜底语义对齐
                timeout: REFRESH_REQUEST_TIMEOUT,
              })
              if (refreshRes.statusCode === 200 && refreshRes.data?.data?.accessToken) {
                newToken = refreshRes.data.data.accessToken
                auth.setAccessToken(newToken)
                // P1修复: 保存轮换后的新 refreshToken，旧 token 已失效
                if (refreshRes.data.data.refreshToken) {
                  auth.setRefreshToken(refreshRes.data.data.refreshToken)
                }
              } else {
                refreshError = new ApiError(401, '登录已过期，请重新登录')
              }
            } catch (e) {
              // 网络异常（超时/断网）也落盘，保证 finally 中的队列放行逻辑必然执行
              refreshError = e instanceof Error ? e : new Error(String(e))
            } finally {
              isRefreshing = false
              // 无论成败先放行全部等待者（成功给新 token，失败给 null），再执行发起者自己的重试
              while (refreshWaitQueue.length > 0) {
                const resolve = refreshWaitQueue.shift()!
                resolve(newToken)
              }
            }
            if (refreshError || !newToken) {
              // P1修复: 刷新失败一律触发 logout
              auth.logout()
              Taro.reLaunch({ url: '/pages/login/index' })
              throw refreshError ?? new ApiError(401, '登录已过期，请重新登录')
            }
            // isRefreshing 已复位且队列已清空，此处重试窗口内新到的 401 会正常发起新一轮刷新
            header['Authorization'] = `Bearer ${newToken}`
            // BUG-7修复: 与主路径/排队者分支对齐，重试响应先检查 statusCode 再解包，
            // 避免网关 502/非 JSON 体时抛出 ApiError(undefined, undefined)
            const retryRes = await Taro.request({
              url: fullUrl, method,
              data: config.data, header, timeout,
            })
            if (retryRes.statusCode >= 400) throw new ApiError(retryRes.statusCode, `网络错误: ${retryRes.statusCode}`)
            const result = retryRes.data as CommonResult<T>
            if (result.code !== 200) throw new ApiError(result.code, result.message)
            return result.data
          } else if (res.statusCode === 401) {
            // P1修复: 401 但无 refreshToken — 引导用户重新登录
            auth.logout()
            Taro.reLaunch({ url: '/pages/login/index' })
            throw new ApiError(401, '请先登录')
          }

          if (res.statusCode >= 400) throw new ApiError(res.statusCode, `网络错误: ${res.statusCode}`)
          const result = res.data as CommonResult<T>
          if (result.code !== 200) throw new ApiError(result.code, result.message)

          // P1修复: 写后失效 — POST/PUT/DELETE 请求成功后清空GET缓存，防止读到旧数据
          if (isWriteRequest) {
            requestCache.clear()
          }

          // 性能优化: 缓存GET请求结果
          // 修复: 缓存 key 纳入 schoolId
          // MP-003: 按接口类型设置不同 TTL
          if (method === 'GET' && !config.skipCache && !isUserScopedEndpoint(config.url)) {
            const cacheTtl = getCacheTtl(config.url)
            if (cacheTtl > 0) {
              const cacheKey = `${fullUrl}:s${schoolIdKey}:a${authScopeKey}`
              requestCache.set(cacheKey, { data: result.data, timestamp: Date.now(), ttl: cacheTtl })
            }
          }

          return result.data
        } catch (err) {
          // F3修复: 类型安全地处理 catch 中的 unknown 错误
          // MP-006: 仅对可重试错误进行重试（5xx / 超时），4xx 不重试
          // 使用共享包的 isRetryableError 函数
          const errCode = err instanceof ApiError ? err.code : 0
          if (!isRetryableError(errCode) || config.skipRetry || isWriteRequest) {
            throw err
          }
          // F3修复: 安全地将 unknown 转为 Error，避免类型断言不安全
          lastError = err instanceof Error ? err : new Error(String(err))
          if (attempt < maxAttempts - 1) {
            // MP-006: 指数退避 — 使用共享包的 getBackoffDelay 函数
            await sleep(getBackoffDelay(attempt))
            continue
          }
        }
      }
      throw lastError || new ApiError(500, '网络请求失败')
    }

    // 请求去重：同时发起的相同GET请求合并
    if (method === 'GET' && !config.skipCache && !isUserScopedEndpoint(config.url)) {
      const cacheTtl = getCacheTtl(config.url)
      if (cacheTtl > 0) {
        const cacheKey = `${fullUrl}:s${schoolIdKey}:a${authScopeKey}`
        const promise = doRequestWithRetry().finally(() => pendingRequests.delete(cacheKey))
        pendingRequests.set(cacheKey, promise)
        return promise as Promise<T>
      }
    }

    return doRequestWithRetry()
  } finally { dequeue() }
}
