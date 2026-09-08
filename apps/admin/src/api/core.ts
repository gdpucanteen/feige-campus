/**
 * API 请求核心模块 — Admin 端（浏览器环境）
 *
 * 共享逻辑从 @feige/api-core 导入，仅保留 Admin 端特有逻辑:
 *   - Token 管理（sessionStorage 读写）
 *   - Admin 端请求封装（fetch + AbortController）
 *   - Admin 端 401 重试策略（仅 GET 请求）
 */

import { authEvents } from '@/utils/auth-events'
// 共享包: 类型定义、LRU缓存、错误类、Base64编解码、重试策略
import {
  type CommonResult,
  type PageResult,
  ApiError,
  LruCache,
  decodeBase64Utf8,
  isWriteRequest as sharedIsWriteRequest,
  getMaxAttempts,
  isRetryableError,
  getBackoffDelay,
  canRetryOn401,
} from '@feige/api-core'

// 重新导出共享包的类型和类，保持现有 import 路径不变
export type { CommonResult, PageResult }
export { ApiError }

const BASE_URL = import.meta.env.VITE_API_BASE || ''

// 性能优化: 请求超时时间（毫秒）
const REQUEST_TIMEOUT = 15000
// 性能优化: GET请求缓存（5秒内相同请求直接返回缓存结果）
const CACHE_TTL = 5000

// 使用共享包的 LruCache 替代本地实现
const requestCache = new LruCache<string, { data: unknown; timestamp: number }>()

/** P1修复: 写后失效 — POST/PUT/DELETE 请求成功后清空GET缓存，防止读到旧数据 */
function invalidateCacheAfterWrite() {
  requestCache.clear()
}

/**
 * BUG-5修复: 清空模块级 GET 请求缓存并对外暴露。
 * 缓存键不含用户身份，logout/换账号登录时必须清理，
 * 否则 5 秒 TTL 内新账号可读到上一账号的数据快照。
 */
export function clearRequestCache() {
  requestCache.clear()
}

/**
 * 获取当前管理后台选中的 schoolId
 * B5修复: 导出此函数，避免 modules.ts 中重复定义
 * #209修复: 支持从 authStore 获取 userId/schoolId，避免直接读 localStorage
 */
// #209修复: 通过回调函数获取 store 中的 schoolId，避免直接读 localStorage
let schoolIdProvider: (() => number) | null = null

export function setSchoolIdProvider(provider: (() => number) | null) {
  schoolIdProvider = provider
}

export function getCurrentSchoolId(): number {
  // 优先从 authStore 回调获取
  if (schoolIdProvider) {
    const id = schoolIdProvider()
    if (id > 0) return id
  }
  // 降级到 sessionStorage（与 token 生命周期一致）
  return Number(sessionStorage.getItem('admin_school_id')) || Number(localStorage.getItem('admin_school_id')) || 1
}

// ============ Token 管理 ============

// BUG-1修复: 与 auth store 一致的 Base64 + UTF-8 编码（auth.ts 无法从这里导入，避免循环依赖，故本地复制）
function utf8ToBase64(str: string): string {
  try {
    const bytes = new TextEncoder().encode(str)
    let binary = ''
    bytes.forEach(b => { binary += String.fromCharCode(b) })
    return btoa(binary)
  } catch { return str }
}

// C6修复: accessToken 从 sessionStorage 读取（关闭标签即失效）
let adminToken: string | null = sessionStorage.getItem('admin_token') || localStorage.getItem('admin_token')
let isRefreshing = false
let refreshPromise: Promise<string | null> | null = null
const waitQueue: Array<(token: string | null) => void> = []

export function setToken(token: string | null) {
  adminToken = token
  if (token) {
    // C6修复: accessToken 存入 sessionStorage，降低 XSS 窃取风险
    sessionStorage.setItem('admin_token', token)
    localStorage.removeItem('admin_token')
  } else {
    sessionStorage.removeItem('admin_token')
    localStorage.removeItem('admin_token')
  }
}

export function getToken(): string | null {
  return adminToken
}

async function refreshAccessToken(): Promise<string | null> {
  // P2: 通过函数读取 refreshToken，避免直接读 localStorage
  const refreshToken = localStorage.getItem('admin_refresh_token')
  if (!refreshToken) return null
  try {
    // FE-API-01修复: 解码 Base64 编码的 refreshToken（与 authStore 中的 encodeToken 对应）
    // BUG-C修复: 使用共享包的 decodeBase64Utf8 替代手动 atob+TextDecoder
    // 解码失败时返回 null 而非使用原始 token，避免无效 token 被发送到后端
    const decodedToken = decodeBase64Utf8(refreshToken)
    if (!decodedToken) {
      console.warn('refreshToken 解码失败，无法刷新')
      return null
    }
    const res = await rawRequest<{ accessToken: string; refreshToken?: string }>('/v1/auth/refresh', 'POST', { refreshToken: decodedToken })
    setToken(res.accessToken)
    // BUG-1修复: 后端实现 refreshToken 轮换（UserServiceImpl.refreshToken 生成 newRefreshToken 并作废旧值），
    // 必须持久化轮换出的新 refreshToken，否则下次刷新必失败（会话超 1 小时后被强制登出）
    if (res.refreshToken) {
      localStorage.setItem('admin_refresh_token', utf8ToBase64(res.refreshToken))
    }
    return res.accessToken
  } catch (err) {
    // 修复 C7: Token刷新失败时给出提示而非静默登出
    console.error('Token刷新失败:', err)
    setToken(null)
    // P2: 不再直接操作 localStorage 清理用户数据，改为 dispatch 事件
    // authStore 会监听此事件并执行完整的 logout 清理
    authEvents.emit({ reason: 'token_refresh_failed' })
    return null
  }
}

async function ensureValidToken(): Promise<string | null> {
  if (adminToken) return adminToken
  if (isRefreshing && refreshPromise) {
    return new Promise<string | null>((resolve) => {
      waitQueue.push(resolve)
    })
  }
  isRefreshing = true
  refreshPromise = refreshAccessToken()
  const token = await refreshPromise
  isRefreshing = false
  refreshPromise = null
  while (waitQueue.length > 0) {
    const resolve = waitQueue.shift()!
    resolve(token)
  }
  return token
}

// ============ 请求核心 ============

/**
 * BUG-3修复: 构建请求 body。
 * string 类型的 body 必须原样发送（如 courseImportApi.importJson 的原始 JSON、
 * ragApi.uploadDocument 的文档正文，后端均为 @RequestBody String 按 raw body 注入），
 * 二次 JSON.stringify 会产生带引号的 JSON 字符串字面量，导致后端解析失败/内容损坏。
 * 语义对齐 axios: 由调用方决定字符串编码，仅对对象做 JSON 序列化。
 * V2-2修复: 空字符串 body 原样返回（发送空 body），不再因 falsy 判断被静默丢弃——
 * 丢弃后请求仍带 Content-Type: application/json 而无 body，后端 @RequestBody String 会 400。
 */
function buildRequestBody(data: unknown, isFormData: boolean): BodyInit | undefined {
  if (data === undefined || data === null) return undefined
  if (isFormData) return data as BodyInit
  if (typeof data === 'string') return data
  return JSON.stringify(data)
}

async function rawRequest<T>(url: string, method: string, data?: unknown): Promise<T> {
  const fullUrl = `${BASE_URL}${url}`
  const isFormData = data instanceof FormData
  const header: Record<string, string> = {}
  if (!isFormData) {
    header['Content-Type'] = 'application/json'
  }
  if (adminToken) header['Authorization'] = `Bearer ${adminToken}`
  header['Accept-Language'] = localStorage.getItem('lang') || 'zh-CN'

  const controller = new AbortController()
  const timeoutId = setTimeout(() => controller.abort(), REQUEST_TIMEOUT)
  const res = await fetch(fullUrl, {
    method,
    headers: header,
    // V2-2修复: rawRequest 统一复用 buildRequestBody，与 request() 保持同一套 body 构建语义
    body: buildRequestBody(data, isFormData),
    signal: controller.signal,
  }).finally(() => clearTimeout(timeoutId))

  if (res.status >= 400) {
    throw new ApiError(res.status, `网络错误: ${res.status}`)
  }
  const result = (await res.json()) as CommonResult<T>
  if (result.code !== 200) {
    throw new ApiError(result.code, result.message)
  }
  return result.data
}

export async function request<T = unknown>(config: {
  url: string
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE'
  data?: Record<string, unknown> | string | FormData
  params?: Record<string, string | number | boolean | undefined>
  responseType?: 'json' | 'blob'
  skipCache?: boolean
  skipRetry?: boolean
}): Promise<T> {
  let url = `${BASE_URL}${config.url}`

  if (config.params) {
    const query = new URLSearchParams()
    Object.entries(config.params).forEach(([k, v]) => {
      if (v !== undefined && v !== null) query.set(k, String(v))
    })
    const qs = query.toString()
    if (qs) url += `?${qs}`
  }

  const method = config.method || 'GET'
  const cacheKey = `${method}:${url}:s${getCurrentSchoolId()}`
  if (method === 'GET' && !config.skipCache) {
    const cached = requestCache.get(cacheKey)
    if (cached && Date.now() - cached.timestamp < CACHE_TTL) {
      return cached.data as T
    }
  }

  const isFormData = config.data instanceof FormData
  const header: Record<string, string> = {}
  if (!isFormData) {
    header['Content-Type'] = 'application/json'
  }
  if (adminToken) header['Authorization'] = `Bearer ${adminToken}`
  header['Accept-Language'] = localStorage.getItem('lang') || 'zh-CN'

  const fetchWithTimeout = (): Promise<Response> => {
    const controller = new AbortController()
    const timeoutId = setTimeout(() => controller.abort(), REQUEST_TIMEOUT)
    return fetch(url, {
      method,
      headers: header,
      body: buildRequestBody(config.data, isFormData),
      signal: controller.signal,
    }).finally(() => clearTimeout(timeoutId))
  }

  let lastError: Error | null = null
  // P0修复: 写请求(POST/PUT/DELETE)不重试，避免重复建单/发布/支付
  // 使用共享包的重试策略函数
  const isWrite = sharedIsWriteRequest(method)
  const maxAttempts = getMaxAttempts(method, config.skipRetry)
  for (let attempt = 0; attempt < maxAttempts; attempt++) {
    try {
      const res = await fetchWithTimeout()

      if (res.status === 401) {
        // BUG-E修复: 使用共享包的 canRetryOn401 判断是否安全重试
        // 写请求(POST/PUT/DELETE)遇到401不重试，直接引导重新登录。
        // 原因: 写请求可能已在服务端创建了数据(如创建订单/发帖)，重试会导致重复操作。
        // 安全原则: 写请求遇到401 → Token过期 → 用户重新登录后重新操作
        if (!canRetryOn401(method, config.url)) {
          setToken(null)
          authEvents.emit({ reason: 'unauthorized' })
          throw new ApiError(401, '登录已过期，请重新登录后重试操作')
        }
        // GET 请求可以安全重试（幂等），刷新Token后重试一次
        setToken(null)
        const newToken = await ensureValidToken()
        if (newToken) {
          // P0修复: 401重试也走 fetchWithTimeout，避免无限挂起
          header['Authorization'] = `Bearer ${newToken}`
          const retryController = new AbortController()
          const retryTimeoutId = setTimeout(() => retryController.abort(), REQUEST_TIMEOUT)
          const retryRes = await fetch(url, {
            method,
            headers: { ...header, Authorization: `Bearer ${newToken}` },
            body: buildRequestBody(config.data, isFormData),
            signal: retryController.signal,
          }).finally(() => clearTimeout(retryTimeoutId))
          if (retryRes.status === 401) {
            setToken(null)
            authEvents.emit({ reason: 'unauthorized' })
            throw new ApiError(401, '登录已过期')
          }
          const retryResult = (await retryRes.json()) as CommonResult<T>
          if (retryResult.code !== 200) {
            throw new ApiError(retryResult.code, retryResult.message)
          }
          return retryResult.data
        }
        setToken(null)
        authEvents.emit({ reason: 'unauthorized' })
        throw new ApiError(401, '登录已过期')
      }
      // #175修复: 429 RateLimit 错误码处理
      if (res.status === 429) {
        throw new ApiError(ApiError.RATE_LIMIT_CODE, ApiError.RATE_LIMIT_MESSAGE)
      }
      if (res.status >= 400) {
        throw new ApiError(res.status, `网络错误: ${res.status}`)
      }

      if (config.responseType === 'blob') {
        return res.blob() as unknown as Promise<T>
      }

      const result = (await res.json()) as CommonResult<T>
      if (result.code !== 200) {
        // #175修复: 后端返回 429 也作为限流处理
        if (result.code === ApiError.RATE_LIMIT_CODE) {
          throw new ApiError(ApiError.RATE_LIMIT_CODE, result.message || ApiError.RATE_LIMIT_MESSAGE)
        }
        throw new ApiError(result.code, result.message)
      }

      // P1修复: 写请求成功后清空GET缓存，防止增删改后刷新读到旧数据
      if (isWrite) {
        invalidateCacheAfterWrite()
      }

      if (method === 'GET' && !config.skipCache) {
        requestCache.set(cacheKey, { data: result.data, timestamp: Date.now() })
      }

      return result.data
    } catch (err) {
      // 修复: 不可重试的错误（4xx 客户端错误、认证失败等）直接抛出，不重试
      // 可重试的错误（5xx 服务端错误、网络超时等）继续重试
      // 使用共享包的 isRetryableError 函数
      if (err instanceof ApiError) {
        if (!isRetryableError(err.code) || config.skipRetry || isWrite) throw err
        lastError = err
      } else if (isWrite) {
        // P0修复: 写请求的网络错误也不重试
        throw err as Error
      } else {
        lastError = err as Error
      }
      if (attempt < maxAttempts - 1) {
        // 使用共享包的指数退避策略
        await new Promise(r => setTimeout(r, getBackoffDelay(attempt)))
        continue
      }
    }
  }
  throw lastError || new ApiError(500, '网络请求失败')
}
