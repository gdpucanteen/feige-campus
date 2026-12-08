/**
 * @feige/api-core — 跨端共享的 API 请求核心包
 *
 * 提取自 apps/admin/src/api/core.ts 和 apps/mini-program/src/services/api/core.ts
 * 中完全重复的代码，包括:
 *   - LruCache 泛型实现
 *   - CommonResult / PageResult 类型定义
 *   - ApiError 错误类
 *   - Base64+UTF-8 安全编解码（替代废弃的 escape/unescape）
 *   - 401 重试安全策略（写请求不重试，防止重复操作）
 *
 * 两端（Admin 浏览器环境 / Mini-program Taro 环境）通过各自的 adapter
 * 接入此包，共享同一套缓存、重试、类型逻辑。
 */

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
  pageNum?: number
}

export class ApiError extends Error {
  static readonly RATE_LIMIT_CODE = 429
  static readonly RATE_LIMIT_MESSAGE = '请求过于频繁，请稍后再试'

  constructor(public code: number, message: string) {
    super(message)
  }
}

// ============ LRU 缓存 ============

const MAX_CACHE_SIZE = 50

export class LruCache<K, V> {
  private map = new Map<K, V>()

  get(key: K): V | undefined {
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

// ============ Base64 + UTF-8 安全编解码 ============
// BUG-C修复: 替代已废弃的 escape()/unescape() 函数

export function encodeBase64Utf8(str: string): string {
  try {
    const bytes = new TextEncoder().encode(str)
    let binary = ''
    bytes.forEach(b => { binary += String.fromCharCode(b) })
    return btoa(binary)
  } catch { return str }
}

export function decodeBase64Utf8(b64: string): string | null {
  try {
    const binary = atob(b64)
    const bytes = new Uint8Array(binary.length)
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i)
    return new TextDecoder().decode(bytes)
  } catch { return null }
}

// ============ 请求配置接口 ============

export interface RequestConfig {
  url: string
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE'
  data?: Record<string, unknown> | string | FormData | object
  params?: Record<string, string | number | boolean | undefined>
  header?: Record<string, string>
  responseType?: 'json' | 'blob'
  skipCache?: boolean
  skipRetry?: boolean
  timeout?: number
}

// ============ 重试策略 ============

const MAX_RETRY = 2
const BASE_BACKOFF_MS = 500

export function isRetryableError(statusCode: number): boolean {
  return statusCode === 0 || (statusCode >= 500 && statusCode < 600)
}

export function isWriteRequest(method: string): boolean {
  return method !== 'GET'
}

export function getMaxAttempts(method: string, skipRetry?: boolean): number {
  const isWrite = isWriteRequest(method)
  return (skipRetry || isWrite) ? 1 : MAX_RETRY + 1
}

export async function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

export function getBackoffDelay(attempt: number): number {
  return BASE_BACKOFF_MS * Math.pow(2, attempt)
}

// ============ URL 构建 ============

export function buildParams(params?: Record<string, string | number | boolean | undefined>): string {
  if (!params) return ''
  const pairs: string[] = []
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== null) pairs.push(`${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`)
  })
  return pairs.length ? `?${pairs.join('&')}` : ''
}

export function buildUrlParams(params?: Record<string, string | number | boolean | undefined>): string {
  if (!params) return ''
  const query = new URLSearchParams()
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== null) query.set(k, String(v))
  })
  const qs = query.toString()
  return qs ? `?${qs}` : ''
}

// ============ 缓存条目 ============

export interface CacheEntry {
  data: unknown
  timestamp: number
  ttl: number
}

// ============ 401 重试安全策略 ============

/**
 * BUG-E修复: 判断当前请求在 401 后是否可以安全重试
 * 写请求（POST/PUT/DELETE）遇到 401 不应重试，因为可能已在服务端创建了数据。
 */
export function canRetryOn401(method: string, url: string): boolean {
  // 写请求不重试
  if (isWriteRequest(method)) return false
  // 认证相关接口不重试
  if (url.includes('/v2/auth/')) return false
  return true
}

// ============ 我的页菜单跨端契约 ============
export * from './profile-menu'
