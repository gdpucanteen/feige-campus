/**
 * API 请求核心模块 — Vue3 版本
 * 使用 Taro.request，支持双Token刷新
 * 性能优化: GET请求缓存 + 请求超时优化 + 请求去重
 */
import Taro from '@tarojs/taro'

// 生产环境必须通过 config/prod.ts defineConstants 注入 TARO_APP_API
// 开发环境通过 config/dev.ts 注入
// M13修复: 添加明确默认值和警告
// 修复Bug#58: 默认端口从8080改为8082，与后端server.port配置一致
export const BASE_URL = process.env.TARO_APP_API || 'http://localhost:8082'
if (!process.env.TARO_APP_API && process.env.NODE_ENV === 'production') {
  console.error('[API] 警告: TARO_APP_API 环境变量未设置，正在使用默认值。请在 config/prod.ts 中配置。')
}

// 性能优化: GET请求缓存（10秒内相同请求返回缓存）
const CACHE_TTL = 10000
const requestCache = new Map<string, { data: unknown; timestamp: number }>()

// 性能优化: 请求去重（同时多个相同请求合并为一个）
const pendingRequests = new Map<string, Promise<unknown>>()

// 修复: 登出时清除缓存，防止跨用户数据泄漏
Taro.eventCenter.on('auth:logout', () => {
  requestCache.clear()
  pendingRequests.clear()
})

// 修复Bug#29: 新用户登录时也清除缓存，防止上一个用户的缓存数据泄漏给新用户
Taro.eventCenter.on('auth:login', () => {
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

// Token 管理（延迟导入 store 避免循环依赖）
let isRefreshing = false
// 修复: 并发 401 请求队列，等 refresh 完成后统一重试
const refreshWaitQueue: Array<(token: string | null) => void> = []

/** 构建query string */
function buildParams(params?: Record<string, string | number | boolean | undefined>): string {
  if (!params) return ''
  const pairs: string[] = []
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== null) pairs.push(`${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`)
  })
  return pairs.length ? `?${pairs.join('&')}` : ''
}

export async function request<T = unknown>(config: {
  url: string
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE'
  data?: Record<string, unknown> | string
  params?: Record<string, string | number | boolean | undefined>
  header?: Record<string, string>
  skipCache?: boolean  // 性能优化: 跳过缓存
}): Promise<T> {
  const method = config.method || 'GET'
  const qs = buildParams(config.params)
  const fullUrl = `${BASE_URL}${config.url}${qs}`

  // 性能优化: GET请求缓存检查
  // 修复: 缓存 key 纳入 schoolId，防止跨校数据串读
  const { useAuthStore: _authStore } = await import('@/stores/auth')
  const _auth = _authStore()
  const schoolIdKey = _auth.schoolId || 0
  if (method === 'GET' && !config.skipCache) {
    const cacheKey = `${fullUrl}:s${schoolIdKey}`
    const cached = requestCache.get(cacheKey)
    if (cached && Date.now() - cached.timestamp < CACHE_TTL) {
      return cached.data as T
    }
    // 请求去重
    const pending = pendingRequests.get(cacheKey)
    if (pending) {
      return pending as Promise<T>
    }
  }

  await enqueue()
  try {
    const { useAuthStore } = await import('@/stores/auth')
    const auth = useAuthStore()
    const header: Record<string, string> = { 'Content-Type': 'application/json', ...config.header }
    if (auth.accessToken) header['Authorization'] = `Bearer ${auth.accessToken}`
    // i18n: 发送用户语言偏好给后端
    try {
      const lang = Taro.getStorageSync('lang')
      if (lang) header['Accept-Language'] = lang
    } catch {
      // 非 Taro 环境忽略
    }

    const doRequest = async (): Promise<T> => {
      const res = await Taro.request({
        url: fullUrl,
        method,
        data: config.data,
        header,
        timeout: 10000,
      })

      if (res.statusCode === 401 && auth.refreshToken) {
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
              data: config.data, header, timeout: 10000,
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
          const refreshRes = await Taro.request<{ data: { accessToken: string } }>({
            url: `${BASE_URL}/v1/auth/refresh`, method: 'POST',
            data: { refreshToken: auth.refreshToken }, header: { 'Content-Type': 'application/json' },
          })
          if (refreshRes.statusCode === 200 && refreshRes.data?.data?.accessToken) {
            const newToken = refreshRes.data.data.accessToken
            auth.setAccessToken(newToken)
            header['Authorization'] = `Bearer ${newToken}`

            // 通知所有排队请求
            while (refreshWaitQueue.length > 0) {
              const resolve = refreshWaitQueue.shift()!
              resolve(newToken)
            }

            const retryRes = await Taro.request({
              url: fullUrl, method,
              data: config.data, header, timeout: 10000,
            })
            const result = retryRes.data as CommonResult<T>
            if (result.code !== 200) throw new ApiError(result.code, result.message)
            return result.data
          }
        } finally {
          isRefreshing = false
        }
        // 刷新失败，通知所有排队请求
        while (refreshWaitQueue.length > 0) {
          const resolve = refreshWaitQueue.shift()!
          resolve(null)
        }
        auth.logout()
        Taro.reLaunch({ url: '/pages/login/index' })
        throw new ApiError(401, '登录已过期，请重新登录')
      }

      if (res.statusCode >= 400) throw new ApiError(res.statusCode, `网络错误: ${res.statusCode}`)
      const result = res.data as CommonResult<T>
      if (result.code !== 200) throw new ApiError(result.code, result.message)

      // 性能优化: 缓存GET请求结果
      // 修复: 缓存 key 纳入 schoolId
      if (method === 'GET' && !config.skipCache) {
        const cacheKey = `${fullUrl}:s${schoolIdKey}`
        requestCache.set(cacheKey, { data: result.data, timestamp: Date.now() })
        // 清理过期缓存
        if (requestCache.size > 30) {
          const now = Date.now()
          for (const [key, val] of requestCache.entries()) {
            if (now - val.timestamp > CACHE_TTL * 3) requestCache.delete(key)
          }
        }
      }

      return result.data
    }

    // 请求去重：同时发起的相同GET请求合并
    if (method === 'GET' && !config.skipCache) {
      const cacheKey = `${fullUrl}:s${schoolIdKey}`
      const promise = doRequest().finally(() => pendingRequests.delete(cacheKey))
      pendingRequests.set(cacheKey, promise)
      return promise as Promise<T>
    }

    return doRequest()
  } finally { dequeue() }
}
