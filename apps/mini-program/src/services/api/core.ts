/**
 * API 请求核心模块 — Vue3 版本
 * 使用 Taro.request，支持双Token刷新
 * 性能优化: GET请求缓存 + 请求超时优化 + 请求去重
 *
 * MP-001~006 修复:
 *  - MP-001: 构建时强制校验 TARO_APP_API 环境变量
 *  - MP-002: 缓存动态 import 结果到模块级变量
 *  - MP-003: 按接口类型设置不同缓存 TTL
 *  - MP-004: 文件上传请求单独设置 timeout: 60000
 *  - MP-005: 缓存改为 LRU 淘汰策略
 *  - MP-006: 网络错误自动重试 2 次 + 指数退避
 */
import Taro from '@tarojs/taro'
import { getAuthProvider, onCacheClear } from './auth-di'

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

// ============ MP-005: 缓存改为 LRU 淘汰策略 ============
const MAX_CACHE_SIZE = 50

class LruCache<K, V> {
  private map = new Map<K, V>()

  get(key: K): V | undefined {
    // F2修复: 使用 has() 检查键是否存在，避免 falsy 值（0/""/false）被误判为未命中
    if (this.map.has(key)) {
      const val = this.map.get(key)!
      // LRU: 命中后移到末尾（最新使用）
      this.map.delete(key)
      this.map.set(key, val)
      return val
    }
    return undefined
  }

  set(key: K, val: V): void {
    // 如果已存在先删除再插入，保证 LRU 顺序
    if (this.map.has(key)) this.map.delete(key)
    this.map.set(key, val)
    // 超出容量时淘汰最久未使用（Map 迭代顺序为插入顺序）
    while (this.map.size > MAX_CACHE_SIZE) {
      const firstKey = this.map.keys().next().value
      if (firstKey !== undefined) this.map.delete(firstKey)
      else break
    }
  }

  delete(key: K): boolean {
    return this.map.delete(key)
  }

  clear(): void {
    this.map.clear()
  }

  get size(): number {
    return this.map.size
  }

  entries(): IterableIterator<[K, V]> {
    return this.map.entries()
  }
}

interface CacheEntry {
  data: unknown
  timestamp: number
  ttl: number
}

const requestCache = new LruCache<string, CacheEntry>()

// 性能优化: 请求去重（同时多个相同请求合并为一个）
const pendingRequests = new Map<string, Promise<unknown>>()

// P3-12修复: 通过 auth-di 替代 Taro.eventCenter 事件中心和动态 import
onCacheClear(() => {
  requestCache.clear()
  pendingRequests.clear()
})

export interface CommonResult<T = unknown> {
  code: number
  message: string
  data: T
  timestamp: number
}

export interface PageResult<T> {
  list: T[]
  total: number
  page: number
  pageSize: number
  hasMore: boolean
}

export class ApiError extends Error {
  constructor(public code: number, message: string) { super(message) }
}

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
// auth store 的状态通过 getAuthProvider() 获取，无需动态 import

// Token 管理（延迟导入 store 避免循环依赖）
let isRefreshing = false
// 修复: 并发 401 请求队列，等 refresh 完成后统一重试
const refreshWaitQueue: Array<(token: string | null) => void> = []

// ============ MP-004: 上传请求单独设置超时 ============
const DEFAULT_TIMEOUT = 10000
const UPLOAD_TIMEOUT = 60000

/** 构建query string */
function buildParams(params?: Record<string, string | number | boolean | undefined>): string {
  if (!params) return ''
  const pairs: string[] = []
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== null) pairs.push(`${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`)
  })
  return pairs.length ? `?${pairs.join('&')}` : ''
}

// ============ MP-006: 网络错误自动重试 ============
const MAX_RETRY = 2
const BASE_BACKOFF_MS = 500

function isRetryableError(statusCode: number): boolean {
  // 5xx 服务端错误和超时(0)可重试，4xx 客户端错误不重试
  return statusCode === 0 || (statusCode >= 500 && statusCode < 600)
}

async function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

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
  const qs = buildParams(config.params)
  const fullUrl = `${BASE_URL}${config.url}${qs}`

  // MP-004: 判断是否为上传请求（FormData 或 /upload 路径）
  const isUpload = config.data instanceof FormData || config.url.includes('/upload')
  const timeout = config.timeout ?? (isUpload ? UPLOAD_TIMEOUT : DEFAULT_TIMEOUT)

  // 性能优化: GET请求缓存检查
  // 修复: 缓存 key 纳入 schoolId，防止跨校数据串读
  // MP-002: 使用缓存的 auth store 获取 schoolId
  const _auth = getAuthProvider()
  const schoolIdKey = _auth.getSchoolId() || 0
  if (method === 'GET' && !config.skipCache) {
    const cacheTtl = getCacheTtl(config.url)
    // MP-003: TTL 为 0 的接口不缓存
    if (cacheTtl > 0) {
      const cacheKey = `${fullUrl}:s${schoolIdKey}`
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
    const auth = getAuthProvider()
    const header: Record<string, string> = { 'Content-Type': 'application/json', ...config.header }
    if (auth.getAccessToken()) header['Authorization'] = `Bearer ${auth.getAccessToken()}`
    // i18n: 发送用户语言偏好给后端
    try {
      const lang = Taro.getStorageSync('lang')
      if (lang) header['Accept-Language'] = lang
    } catch {
      // 非 Taro 环境忽略
    }

    // MP-006: 带重试的请求执行函数
    const doRequestWithRetry = async (): Promise<T> => {
      let lastError: Error | null = null
      const maxAttempts = config.skipRetry ? 1 : MAX_RETRY + 1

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
            // 修复: 并发 401 请求通过队列等待刷新完成
            if (isRefreshing) {
              // 已有刷新在进行，加入队列等待
              const newToken = await new Promise<string | null>((resolve) => {
                refreshWaitQueue.push(resolve)
              })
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
            isRefreshing = true
            try {
              const refreshRes = await Taro.request<{ data: { accessToken: string; refreshToken?: string } }>({
                url: `${BASE_URL}/v1/auth/refresh`, method: 'POST',
                data: { refreshToken: auth.getRefreshToken() }, header: { 'Content-Type': 'application/json' },
              })
              if (refreshRes.statusCode === 200 && refreshRes.data?.data?.accessToken) {
                const newToken = refreshRes.data.data.accessToken
                auth.setAccessToken(newToken)
                // P1修复: 保存轮换后的新 refreshToken，旧 token 已失效
                if (refreshRes.data.data.refreshToken) {
                  auth.setRefreshToken(refreshRes.data.data.refreshToken)
                }
                header['Authorization'] = `Bearer ${newToken}`

                // 通知所有排队请求
                while (refreshWaitQueue.length > 0) {
                  const resolve = refreshWaitQueue.shift()!
                  resolve(newToken)
                }

                const retryRes = await Taro.request({
                  url: fullUrl, method,
                  data: config.data, header, timeout,
                })
                const result = retryRes.data as CommonResult<T>
                if (result.code !== 200) throw new ApiError(result.code, result.message)
                return result.data
              }
              // P1修复: 细化刷新失败分支 — 刷新失败一律触发 logout
              // 无论 refresh endpoint 返回 401/403（token失效）还是 5xx（服务异常），
              // 用户都无法继续操作，必须重新登录
              while (refreshWaitQueue.length > 0) {
                const resolve = refreshWaitQueue.shift()!
                resolve(null)
              }
              auth.logout()
              Taro.reLaunch({ url: '/pages/login/index' })
              throw new ApiError(401, '登录已过期，请重新登录')
            } finally {
              isRefreshing = false
            }
          } else if (res.statusCode === 401) {
            // P1修复: 401 但无 refreshToken — 引导用户重新登录
            auth.logout()
            Taro.reLaunch({ url: '/pages/login/index' })
            throw new ApiError(401, '请先登录')
          }

          if (res.statusCode >= 400) throw new ApiError(res.statusCode, `网络错误: ${res.statusCode}`)
          const result = res.data as CommonResult<T>
          if (result.code !== 200) throw new ApiError(result.code, result.message)

          // 性能优化: 缓存GET请求结果
          // 修复: 缓存 key 纳入 schoolId
          // MP-003: 按接口类型设置不同 TTL
          if (method === 'GET' && !config.skipCache) {
            const cacheTtl = getCacheTtl(config.url)
            if (cacheTtl > 0) {
              const cacheKey = `${fullUrl}:s${schoolIdKey}`
              requestCache.set(cacheKey, { data: result.data, timestamp: Date.now(), ttl: cacheTtl })
            }
          }

          return result.data
        } catch (err) {
          // F3修复: 类型安全地处理 catch 中的 unknown 错误
          // MP-006: 仅对可重试错误进行重试（5xx / 超时），4xx 不重试
          const errCode = err instanceof ApiError ? err.code : 0
          if (!isRetryableError(errCode) || config.skipRetry) {
            throw err
          }
          // F3修复: 安全地将 unknown 转为 Error，避免类型断言不安全
          lastError = err instanceof Error ? err : new Error(String(err))
          if (attempt < maxAttempts - 1) {
            // MP-006: 指数退避: 500ms, 1000ms, ...
            await sleep(BASE_BACKOFF_MS * Math.pow(2, attempt))
            continue
          }
        }
      }
      throw lastError || new ApiError(500, '网络请求失败')
    }

    // 请求去重：同时发起的相同GET请求合并
    if (method === 'GET' && !config.skipCache) {
      const cacheTtl = getCacheTtl(config.url)
      if (cacheTtl > 0) {
        const cacheKey = `${fullUrl}:s${schoolIdKey}`
        const promise = doRequestWithRetry().finally(() => pendingRequests.delete(cacheKey))
        pendingRequests.set(cacheKey, promise)
        return promise as Promise<T>
      }
    }

    return doRequestWithRetry()
  } finally { dequeue() }
}
