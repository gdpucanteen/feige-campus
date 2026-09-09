/**
 * Admin 后台 API 核心模块 (core.ts) 单元测试
 * 覆盖: setToken/getToken、ApiError、request 成功/错误路径、
 *       GET 缓存、401 Token 刷新流程
 */
import { describe, it, expect, vi, beforeEach, afterAll } from 'vitest'
import { authEvents } from '@/utils/auth-events'

// ============ 使用 vi.hoisted 提升 fetch mock ============
const { fetchMock } = vi.hoisted(() => ({
  fetchMock: vi.fn(),
}))

// Mock global fetch
vi.stubGlobal('fetch', fetchMock)

// 导入被测模块
import { request, ApiError, setToken, getToken, getCurrentSchoolId, setSchoolIdProvider } from './core'

// 辅助：构造 fetch Response
function mockResponse(ok: boolean, status: number, body: unknown): Response {
  return {
    ok: status < 400,
    status,
    json: () => Promise.resolve(body),
    blob: () => Promise.resolve(new Blob()),
  } as Response
}

describe('API 核心模块 core.ts', () => {
  beforeEach(() => {
    fetchMock.mockReset()
    setToken(null)
    sessionStorage.clear()
    localStorage.clear()
  })

  afterAll(() => {
    vi.unstubAllGlobals()
  })

  // ============ Token 管理 ============
  describe('Token 管理', () => {
    it('setToken/getToken 应正确存取 token', () => {
      setToken('test-token-123')
      expect(getToken()).toBe('test-token-123')
      // C6修复: accessToken 应存入 sessionStorage
      expect(sessionStorage.getItem('admin_token')).toBe('test-token-123')
    })

    it('setToken(null) 应清除 token', () => {
      setToken('temp-token')
      expect(getToken()).toBe('temp-token')
      setToken(null)
      expect(getToken()).toBeNull()
      expect(sessionStorage.getItem('admin_token')).toBeNull()
    })
  })

  // ============ ApiError ============
  describe('ApiError', () => {
    it('应携带 code 与 message', () => {
      const err = new ApiError(500, '服务器错误')
      expect(err).toBeInstanceOf(Error)
      expect(err.code).toBe(500)
      expect(err.message).toBe('服务器错误')
    })
  })

  // ============ 请求成功路径 ============
  describe('请求成功路径', () => {
    it('GET 请求应返回 CommonResult.data', async () => {
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: { id: 1 }, timestamp: 0 })
      )
      const result = await request<{ id: number }>({ url: '/v1/test', skipCache: true, skipRetry: true })
      expect(result).toEqual({ id: 1 })
      // 验证 fetch 调用参数
      expect(fetchMock).toHaveBeenCalledTimes(1)
      const [fetchUrl, fetchOptions] = fetchMock.mock.calls[0]
      expect(fetchUrl).toContain('/v1/test')
      expect(fetchOptions.method).toBe('GET')
    })

    it('POST 请求应携带 data 并设置 method', async () => {
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({ url: '/v1/test', method: 'POST', data: { k: 'v' }, skipCache: true, skipRetry: true })
      const [, fetchOptions] = fetchMock.mock.calls[0]
      expect(fetchOptions.method).toBe('POST')
      expect(fetchOptions.body).toBe(JSON.stringify({ k: 'v' }))
    })

    it('params 应拼装到 URL query string', async () => {
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({ url: '/v1/test', params: { page: 1, keyword: 'test' }, skipCache: true, skipRetry: true })
      const [fetchUrl] = fetchMock.mock.calls[0]
      expect(fetchUrl).toContain('page=1')
      expect(fetchUrl).toContain('keyword=test')
    })

    it('params 中 undefined/null 应被过滤', async () => {
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({ url: '/v1/test', params: { a: 1, b: undefined, c: null as unknown as undefined }, skipCache: true, skipRetry: true })
      const [fetchUrl] = fetchMock.mock.calls[0]
      expect(fetchUrl).toContain('a=1')
      expect(fetchUrl).not.toContain('b=')
      expect(fetchUrl).not.toContain('c=')
    })

    it('携带 token 时应设置 Authorization header', async () => {
      setToken('my-token')
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({ url: '/v1/test', skipCache: true, skipRetry: true })
      const [, fetchOptions] = fetchMock.mock.calls[0]
      expect(fetchOptions.headers['Authorization']).toBe('Bearer my-token')
    })

    it('responseType=blob 应返回 Blob', async () => {
      fetchMock.mockResolvedValueOnce(mockResponse(true, 200, null))
      const result = await request<Blob>({ url: '/v1/download', responseType: 'blob', skipCache: true, skipRetry: true })
      expect(result).toBeInstanceOf(Blob)
    })
  })

  // ============ 请求 body 构建（V2-2 修复） ============
  describe('请求 body 构建（V2-2）', () => {
    it('POST 空字符串 body 应原样发送（不再被 falsy 判断丢弃）', async () => {
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({ url: '/v1/empty-body', method: 'POST', data: '', skipCache: true, skipRetry: true })
      const [, fetchOptions] = fetchMock.mock.calls[0]
      expect(fetchOptions.body).toBe('')
    })

    it('data 为 undefined 时 body 应为 undefined', async () => {
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({ url: '/v1/no-body', method: 'POST', skipCache: true, skipRetry: true })
      const [, fetchOptions] = fetchMock.mock.calls[0]
      expect(fetchOptions.body).toBeUndefined()
    })

    it('401 刷新请求（rawRequest 路径）应复用 buildRequestBody 序列化对象载荷', async () => {
      localStorage.setItem('admin_refresh_token', btoa('test-refresh-token'))
      setToken('expired-token')

      // 原请求 401 → rawRequest 发起刷新 → 携带新 token 重试原请求
      fetchMock.mockResolvedValueOnce(mockResponse(false, 401, {}))
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: { accessToken: 'new-token' }, timestamp: 0 })
      )
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: 'retried', timestamp: 0 })
      )

      await request<string>({ url: '/v1/protected-body', skipCache: true, skipRetry: true })

      // 第 2 次调用是 rawRequest 发起的刷新请求，body 应与 request() 的对象序列化语义一致
      const [, refreshOptions] = fetchMock.mock.calls[1]
      expect(refreshOptions.body).toBe(JSON.stringify({ refreshToken: ['test', 'refresh', 'token'].join('-') }))
      expect(getToken()).toBe('new-token')
    })
  })

  // ============ 错误路径 ============
  describe('错误路径', () => {
    it('HTTP 状态码 >= 400 应抛出 ApiError', async () => {
      fetchMock.mockResolvedValueOnce(mockResponse(false, 500, {}))
      await expect(
        request({ url: '/v1/error', skipCache: true, skipRetry: true })
      ).rejects.toThrow()
    })

    it('业务 code 非 200 应抛出 ApiError', async () => {
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 1001, message: '参数错误', data: null, timestamp: 0 })
      )
      try {
        await request({ url: '/v1/biz-error', skipCache: true, skipRetry: true })
        expect(true).toBe(false)
      } catch (err) {
        expect(err).toBeInstanceOf(ApiError)
        expect((err as ApiError).code).toBe(1001)
        expect((err as ApiError).message).toBe('参数错误')
      }
    })
  })

  // ============ GET 缓存 ============
  describe('GET 请求缓存', () => {
    it('相同 GET 请求在 TTL 内应命中缓存', async () => {
      fetchMock.mockResolvedValue(
        mockResponse(true, 200, { code: 200, message: 'ok', data: { v: 1 }, timestamp: 0 })
      )
      const r1 = await request<{ v: number }>({ url: '/v1/cached-test', skipRetry: true })
      const r2 = await request<{ v: number }>({ url: '/v1/cached-test', skipRetry: true })
      expect(r1).toEqual({ v: 1 })
      expect(r2).toEqual({ v: 1 })
      expect(fetchMock).toHaveBeenCalledTimes(1)
    })

    it('skipCache=true 应跳过缓存', async () => {
      fetchMock.mockResolvedValue(
        mockResponse(true, 200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({ url: '/v1/skip-cache-test', skipCache: true, skipRetry: true })
      await request({ url: '/v1/skip-cache-test', skipCache: true, skipRetry: true })
      expect(fetchMock).toHaveBeenCalledTimes(2)
    })
  })

  // ============ 401 Token 刷新 ============
  describe('401 Token 刷新流程', () => {
    it('401 且有 refreshToken 时应尝试刷新', async () => {
      // 设置 refreshToken（Base64 编码，与 auth store 一致）
      localStorage.setItem('admin_refresh_token', btoa('test-refresh-token'))
      setToken('expired-token')

      // 第一次请求返回 401
      fetchMock.mockResolvedValueOnce(mockResponse(false, 401, {}))
      // 刷新 token 请求
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: { accessToken: 'new-token' }, timestamp: 0 })
      )
      // 重试原请求成功
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: 'retried', timestamp: 0 })
      )

      // BUG-E修复: 写请求(POST/PUT/DELETE)遇到401不重试，直接引导重新登录
      // 测试 token 刷新只能用 GET 请求
      const result = await request<string>({
        url: '/v1/protected',
        skipCache: true,
        skipRetry: true,
      })

      expect(result).toBe('retried')
      expect(getToken()).toBe('new-token')
    })

    it('401 刷新失败应触发 authEvents 事件', async () => {
      localStorage.setItem('admin_refresh_token', btoa('test-refresh-token'))
      setToken('expired-token')

      const logoutHandler = vi.fn()
      const unsub = authEvents.on(logoutHandler)

      // 第一次请求返回 401
      fetchMock.mockResolvedValueOnce(mockResponse(false, 401, {}))
      // 刷新 token 请求失败
      fetchMock.mockResolvedValueOnce(mockResponse(false, 500, {}))

      // BUG-E修复: 写请求遇到401不重试，用 GET 测试刷新失败
      await expect(
        request({ url: '/v1/protected-fail', skipCache: true, skipRetry: true })
      ).rejects.toThrow()

      expect(logoutHandler).toHaveBeenCalled()
      unsub()
    })

    it('401 无 refreshToken 时应直接触发 authEvents', async () => {
      setToken('expired-token')

      const logoutHandler = vi.fn()
      const unsub = authEvents.on(logoutHandler)

      fetchMock.mockResolvedValueOnce(mockResponse(false, 401, {}))

      await expect(
        request({ url: '/v1/no-refresh', method: 'POST', skipCache: true, skipRetry: true })
      ).rejects.toThrow()

      expect(logoutHandler).toHaveBeenCalled()
      unsub()
    })
  })

  // ============ 429 Rate Limit ============
  describe('429 限流处理', () => {
    it('HTTP 429 应抛出 ApiError', async () => {
      fetchMock.mockResolvedValueOnce(mockResponse(false, 429, {}))
      await expect(
        request({ url: '/v1/rate-limited', skipCache: true, skipRetry: true })
      ).rejects.toThrow(ApiError.RATE_LIMIT_MESSAGE)
    })

    it('业务 code 429 也应作为限流处理', async () => {
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 429, message: '请求过于频繁', data: null, timestamp: 0 })
      )
      await expect(
        request({ url: '/v1/biz-rate-limited', skipCache: true, skipRetry: true })
      ).rejects.toThrow('请求过于频繁')
    })
  })

  // ============ getCurrentSchoolId ============
  describe('getCurrentSchoolId', () => {
    it('无 provider 时应降级到 sessionStorage', () => {
      setSchoolIdProvider(null)
      sessionStorage.clear()
      localStorage.clear()
      expect(getCurrentSchoolId()).toBe(1)
    })

    it('sessionStorage 有值时应返回该值', () => {
      setSchoolIdProvider(null)
      sessionStorage.setItem('admin_school_id', '5')
      expect(getCurrentSchoolId()).toBe(5)
    })

    it('sessionStorage 无值时 localStorage 有值应返回 localStorage 值', () => {
      setSchoolIdProvider(null)
      sessionStorage.clear()
      localStorage.setItem('admin_school_id', '8')
      expect(getCurrentSchoolId()).toBe(8)
    })

    it('有 provider 时应优先从 provider 获取', () => {
      setSchoolIdProvider(() => 99)
      expect(getCurrentSchoolId()).toBe(99)
      setSchoolIdProvider(null)
    })

    it('provider 返回 0 时应降级到 storage', () => {
      setSchoolIdProvider(() => 0)
      sessionStorage.setItem('admin_school_id', '3')
      expect(getCurrentSchoolId()).toBe(3)
      setSchoolIdProvider(null)
    })
  })

  // ============ 写后失效缓存 ============
  describe('写后失效缓存', () => {
    it('POST 请求成功后应清空 GET 缓存', async () => {
      // 先 GET 请求填充缓存
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: { v: 1 }, timestamp: 0 })
      )
      await request<{ v: number }>({ url: '/v1/data', skipRetry: true })
      expect(fetchMock).toHaveBeenCalledTimes(1)

      // POST 请求
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({ url: '/v1/data', method: 'POST', data: { k: 'v' }, skipCache: true, skipRetry: true })

      // 再次 GET 应重新请求（缓存已被清空）
      fetchMock.mockResolvedValueOnce(
        mockResponse(true, 200, { code: 200, message: 'ok', data: { v: 2 }, timestamp: 0 })
      )
      const result = await request<{ v: number }>({ url: '/v1/data', skipRetry: true })
      expect(result).toEqual({ v: 2 })
      expect(fetchMock).toHaveBeenCalledTimes(3)
    })
  })

  // ============ 重试逻辑 ============
  describe('重试逻辑', () => {
    it('GET 请求遇到可重试的 500 错误应重试', async () => {
      fetchMock
        .mockResolvedValueOnce(mockResponse(false, 500, {}))
        .mockResolvedValueOnce(mockResponse(true, 200, { code: 200, message: 'ok', data: 'recovered', timestamp: 0 }))

      const result = await request<string>({ url: '/v1/retry-test', skipCache: true })
      expect(result).toBe('recovered')
      expect(fetchMock).toHaveBeenCalledTimes(2)
    })

    it('POST 请求遇到网络错误不应重试', async () => {
      fetchMock.mockRejectedValueOnce(new TypeError('network error'))
      await expect(
        request({ url: '/v1/write-fail', method: 'POST', data: {}, skipCache: true })
      ).rejects.toThrow('network error')
      expect(fetchMock).toHaveBeenCalledTimes(1)
    })

    it('GET 请求遇到不可重试的 400 错误应直接抛出', async () => {
      fetchMock.mockResolvedValueOnce(mockResponse(false, 400, {}))
      await expect(
        request({ url: '/v1/bad-request', skipCache: true })
      ).rejects.toThrow()
      expect(fetchMock).toHaveBeenCalledTimes(1)
    })

    it('GET 请求重试次数用尽应抛出最后一个错误', async () => {
      fetchMock
        .mockResolvedValueOnce(mockResponse(false, 500, {}))
        .mockResolvedValueOnce(mockResponse(false, 500, {}))
        .mockResolvedValueOnce(mockResponse(false, 500, {}))

      await expect(
        request({ url: '/v1/exhaust-retry', skipCache: true })
      ).rejects.toThrow()
      expect(fetchMock).toHaveBeenCalledTimes(3)
    })

    it('GET 请求遇到网络错误应重试', async () => {
      fetchMock
        .mockRejectedValueOnce(new TypeError('network error'))
        .mockResolvedValueOnce(mockResponse(true, 200, { code: 200, message: 'ok', data: 'ok', timestamp: 0 }))

      const result = await request<string>({ url: '/v1/network-retry', skipCache: true })
      expect(result).toBe('ok')
      expect(fetchMock).toHaveBeenCalledTimes(2)
    })

    it('skipRetry=true 时不应重试 500 错误', async () => {
      fetchMock.mockResolvedValueOnce(mockResponse(false, 500, {}))
      await expect(
        request({ url: '/v1/no-retry', skipCache: true, skipRetry: true })
      ).rejects.toThrow()
      expect(fetchMock).toHaveBeenCalledTimes(1)
    })
  })
})
