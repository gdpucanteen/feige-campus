/**
 * API 请求核心模块 — 类型定义 + Token管理 + 请求封装
 * 从原 api/index.ts 拆分
 */

import { authEvents } from '@/utils/auth-events'

const BASE_URL = import.meta.env.VITE_API_BASE || ''

// 性能优化: 请求超时时间（毫秒）
const REQUEST_TIMEOUT = 15000
// 性能优化: 最大重试次数
const MAX_RETRY = 2
// 性能优化: GET请求缓存（5秒内相同请求直接返回缓存结果）
const CACHE_TTL = 5000
const MAX_CACHE_SIZE = 50

/** LRU 缓存 — 与小程序端 core.ts 保持一致 */
class LruCache<K, V> {
  private map = new Map<K, V>()

  get(key: K): V | undefined {
    // 使用 has() 检查键是否存在，避免 falsy 值被误判为未命中（与小程序端 core.ts 一致）
    if (this.map.has(key)) {
      const val = this.map.get(key)!
      this.map.delete(key)
      this.map.set(key, val)
      return val
    }
    return undefined
  }

  set(key: K, val: V): void {
    if (this.map.has(key)) this.map.delete(key)
    this.map.set(key, val)
    while (this.map.size > MAX_CACHE_SIZE) {
      const firstKey = this.map.keys().next().value
      if (firstKey !== undefined) this.map.delete(firstKey)
      else break
    }
  }

  delete(key: K): boolean {
    return this.map.delete(key)
  }

  /** P1修复: 添加clear方法用于写后失效 */
  clear(): void {
    this.map.clear()
  }

  get size(): number {
    return this.map.size
  }
}

const requestCache = new LruCache<string, { data: unknown; timestamp: number }>()

/** P1修复: 写后失效 — POST/PUT/DELETE 请求成功后清空GET缓存，防止读到旧数据 */
function invalidateCacheAfterWrite() {
  requestCache.clear()
}

/**
 * 获取当前管理后台选中的 schoolId
 * B5修复: 导出此函数，避免 modules.ts 中重复定义
 */
export function getCurrentSchoolId(): number {
  return Number(localStorage.getItem('admin_school_id')) || 1
}

// ============ 类型定义 ============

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
  constructor(public code: number, message: string) {
    super(message)
  }
}

// ============ Token 管理 ============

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
    // 解码 Base64 编码的 refreshToken（与 authStore 中的 encodeToken 对应）
    let decodedToken = refreshToken
    try { decodedToken = decodeURIComponent(escape(atob(refreshToken))) } catch { /* 非编码格式，直接使用 */ }
    const res = await rawRequest<{ accessToken: string }>('/v1/auth/refresh', 'POST', { refreshToken: decodedToken })
    setToken(res.accessToken)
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
    body: data ? (isFormData ? data : JSON.stringify(data)) : undefined,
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
      body: config.data ? (isFormData ? config.data as BodyInit : JSON.stringify(config.data)) : undefined,
      signal: controller.signal,
    }).finally(() => clearTimeout(timeoutId))
  }

  let lastError: Error | null = null
  // P0修复: 写请求(POST/PUT/DELETE)不重试，避免重复建单/发布/支付
  const isWriteRequest = method !== 'GET'
  const maxAttempts = (config.skipRetry || isWriteRequest) ? 1 : MAX_RETRY + 1
  for (let attempt = 0; attempt < maxAttempts; attempt++) {
    try {
      const res = await fetchWithTimeout()

      if (res.status === 401) {
        if (!config.url.includes('/v1/auth/')) {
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
              body: config.data ? (isFormData ? config.data as BodyInit : JSON.stringify(config.data)) : undefined,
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
        }
        setToken(null)
        authEvents.emit({ reason: 'unauthorized' })
        throw new ApiError(401, '登录已过期')
      }
      if (res.status >= 400) {
        throw new ApiError(res.status, `网络错误: ${res.status}`)
      }

      if (config.responseType === 'blob') {
        return res.blob() as unknown as Promise<T>
      }

      const result = (await res.json()) as CommonResult<T>
      if (result.code !== 200) {
        throw new ApiError(result.code, result.message)
      }

      // P1修复: 写请求成功后清空GET缓存，防止增删改后刷新读到旧数据
      if (isWriteRequest) {
        invalidateCacheAfterWrite()
      }

      if (method === 'GET' && !config.skipCache) {
        requestCache.set(cacheKey, { data: result.data, timestamp: Date.now() })
      }

      return result.data
    } catch (err) {
      // 修复: 不可重试的错误（4xx 客户端错误、认证失败等）直接抛出，不重试
      // 可重试的错误（5xx 服务端错误、网络超时等）继续重试
      if (err instanceof ApiError) {
        const isRetryable = err.code === 0 || (err.code >= 500 && err.code < 600)
        if (!isRetryable || config.skipRetry || isWriteRequest) throw err
        lastError = err
      } else if (isWriteRequest) {
        // P0修复: 写请求的网络错误也不重试
        throw err as Error
      } else {
        lastError = err as Error
      }
      if (attempt < maxAttempts - 1) {
        await new Promise(r => setTimeout(r, 500 * (attempt + 1)))
        continue
      }
    }
  }
  throw lastError || new ApiError(500, '网络请求失败')
}
