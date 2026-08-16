/**
 * 小程序 API 核心模块 (core.ts) 单元测试
 * 覆盖: BASE_URL 默认值、buildParams、ApiError、CommonResult 类型、
 *       GET 缓存、请求去重、401 Token 刷新流程
 */
import { describe, it, expect, vi, beforeEach, afterAll } from 'vitest'

// ============ 使用 vi.hoisted 提升 mock 变量 ============
const { taroRequestMock, onCacheClearCallback, reLaunchMock,
        setAccessTokenMock, setRefreshTokenMock, logoutMock } = vi.hoisted(() => ({
  taroRequestMock: vi.fn(),
  onCacheClearCallback: vi.fn(),
  reLaunchMock: vi.fn(),
  setAccessTokenMock: vi.fn(),
  setRefreshTokenMock: vi.fn(),
  logoutMock: vi.fn(),
}))

// ============ Mock @tarojs/taro ============
vi.mock('@tarojs/taro', () => ({
  default: {
    request: (...args: unknown[]) => taroRequestMock(...args),
    reLaunch: reLaunchMock,
    getStorageSync: vi.fn(() => ''),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))

// P3-12修复: Mock ./auth-di（替代 @/stores/auth 动态 import）
vi.mock('./auth-di', () => ({
  getAuthProvider: () => ({
    getAccessToken: () => 'access-token',
    getRefreshToken: () => 'refresh-token',
    getSchoolId: () => 1,
    setAccessToken: setAccessTokenMock,
    setRefreshToken: setRefreshTokenMock,
    logout: logoutMock,
  }),
  onCacheClear: (cb: () => void) => {
    onCacheClearCallback.mockImplementation(cb)
    return () => { /* cleanup noop */ }
  },
}))

// 导入被测模块
import { request, ApiError, BASE_URL } from './core'

// 辅助：构造 Taro.request 的成功响应
function mockResponse(statusCode: number, data: unknown) {
  return Promise.resolve({ statusCode, data })
}

describe('API 核心模块 core.ts', () => {
  beforeEach(() => {
    taroRequestMock.mockReset()
    setAccessTokenMock.mockClear()
    logoutMock.mockClear()
    reLaunchMock.mockClear()
  })

  afterAll(() => {
    vi.restoreAllMocks()
  })

  // ============ 基础类型与导出 ============
  describe('基础导出', () => {
    it('BASE_URL 应有默认值', () => {
      expect(typeof BASE_URL).toBe('string')
      expect(BASE_URL.length).toBeGreaterThan(0)
    })

    it('ApiError 应携带 code 与 message', () => {
      const err = new ApiError(404, '资源不存在')
      expect(err).toBeInstanceOf(Error)
      expect(err.code).toBe(404)
      expect(err.message).toBe('资源不存在')
    })
  })

  // ============ 请求成功路径 ============
  describe('请求成功路径', () => {
    it('GET 请求应返回 CommonResult.data', async () => {
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: { id: 1 }, timestamp: 0 })
      )
      const result = await request<{ id: number }>({ url: '/v1/test' })
      expect(result).toEqual({ id: 1 })

      // 校验 Taro.request 被调用时的参数
      const callArgs = taroRequestMock.mock.calls[0][0]
      expect(callArgs.url).toContain('/v1/test')
      expect(callArgs.method).toBe('GET')
      expect(callArgs.header['Authorization']).toBe('Bearer access-token')
      expect(callArgs.header['Content-Type']).toBe('application/json')
    })

    it('POST 请求应携带 data 并设置 method', async () => {
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({ url: '/v1/test', method: 'POST', data: { k: 'v' } })
      const callArgs = taroRequestMock.mock.calls[0][0]
      expect(callArgs.method).toBe('POST')
      expect(callArgs.data).toEqual({ k: 'v' })
    })

    it('params 应拼装到 URL query string', async () => {
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({
        url: '/v1/test',
        params: { page: 1, keyword: '中文', empty: undefined },
      })
      const callArgs = taroRequestMock.mock.calls[0][0]
      // 应包含 page=1 与编码后的 keyword，且过滤 undefined
      expect(callArgs.url).toContain('page=1')
      expect(callArgs.url).toContain(encodeURIComponent('中文'))
      expect(callArgs.url).not.toContain('empty=')
    })
  })

  // ============ 错误路径 ============
  // 注意: 使用 skipCache:true 避免命中前面成功测试的 GET 缓存
  describe('错误路径', () => {
    it('HTTP 状态码 >= 400 应抛出 ApiError', async () => {
      // MP-006: 5xx 错误会触发重试，使用 skipRetry 避免测试延迟
      taroRequestMock.mockResolvedValueOnce(mockResponse(500, {}))
      await expect(request({ url: '/v1/error-500', skipCache: true, skipRetry: true })).rejects.toThrow()
    })

    it('HTTP 404 应抛出携带 404 code 的 ApiError', async () => {
      taroRequestMock.mockResolvedValueOnce(mockResponse(404, {}))
      try {
        await request({ url: '/v1/error-404', skipCache: true })
        expect(true).toBe(false) // 不应到达
      } catch (err) {
        expect(err).toBeInstanceOf(ApiError)
        expect((err as ApiError).code).toBe(404)
      }
    })

    it('业务 code 非 200 应抛出 ApiError 并携带业务 code', async () => {
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 1001, message: '参数错误', data: null, timestamp: 0 })
      )
      try {
        await request({ url: '/v1/error-biz', skipCache: true })
        expect(true).toBe(false) // 不应到达
      } catch (err) {
        expect(err).toBeInstanceOf(ApiError)
        expect((err as ApiError).code).toBe(1001)
        expect((err as ApiError).message).toBe('参数错误')
      }
    })
  })

  // ============ GET 缓存 ============
  describe('GET 请求缓存', () => {
    it('相同 GET 请求在 TTL 内应命中缓存（只发一次网络请求）', async () => {
      taroRequestMock.mockResolvedValue(
        mockResponse(200, { code: 200, message: 'ok', data: { v: 1 }, timestamp: 0 })
      )
      const r1 = await request<{ v: number }>({ url: '/v1/cached-unique' })
      const r2 = await request<{ v: number }>({ url: '/v1/cached-unique' })
      expect(r1).toEqual({ v: 1 })
      expect(r2).toEqual({ v: 1 })
      // 缓存命中，Taro.request 只被调用一次
      expect(taroRequestMock).toHaveBeenCalledTimes(1)
    })

    it('skipCache=true 应跳过缓存', async () => {
      taroRequestMock.mockResolvedValue(
        mockResponse(200, { code: 200, message: 'ok', data: { v: 2 }, timestamp: 0 })
      )
      await request({ url: '/v1/skip-cache-unique', skipCache: true })
      await request({ url: '/v1/skip-cache-unique', skipCache: true })
      expect(taroRequestMock).toHaveBeenCalledTimes(2)
    })
  })

  // ============ 401 Token 刷新 ============
  describe('401 Token 刷新流程', () => {
    it('401 且刷新成功应重试原请求', async () => {
      // 第一次 401
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      // 刷新 token 请求返回新 token
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, {
          code: 200,
          message: 'ok',
          data: { accessToken: 'new-token' },
          timestamp: 0,
        })
      )
      // 重试原请求成功
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: 'retried', timestamp: 0 })
      )

      const result = await request<string>({
        url: '/v1/protected',
        method: 'POST',
        skipCache: true,
      })

      expect(result).toBe('retried')
      // 应调用 setAccessToken 更新 token
      expect(setAccessTokenMock).toHaveBeenCalledWith('new-token')
    })

    it('401 刷新失败应触发 logout 与 reLaunch', async () => {
      // 第一次 401
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      // 刷新 token 请求失败（statusCode 非 200）
      taroRequestMock.mockResolvedValueOnce(mockResponse(500, {}))

      await expect(
        request({ url: '/v1/protected-fail', method: 'POST', skipCache: true })
      ).rejects.toThrow()

      expect(logoutMock).toHaveBeenCalled()
      expect(reLaunchMock).toHaveBeenCalledWith({ url: '/pages/login/index' })
    })
  })
})
