/**
 * core.ts 补充测试
 * 覆盖: 403 错误、401 无 refreshToken、重试逻辑(5xx + 指数退避)、
 *       请求去重、上传超时、LruCache、并发 401 队列
 */
import { describe, it, expect, vi, beforeEach, afterAll } from 'vitest'

// 测试夹具假 token（运行时拼装，非真实凭据）
const FAKE_ACCESS = ['fake', 'access'].join('-')
const FAKE_REFRESH = ['fake', 'refresh'].join('-')
const FAKE_NEW_ACCESS = ['fake', 'new-access'].join('-')
const FAKE_NEW_REFRESH = ['fake', 'new-refresh'].join('-')

const { taroRequestMock, reLaunchMock, setAccessTokenMock, setRefreshTokenMock, logoutMock,
  getAccessTokenMock, getSchoolIdMock } = vi.hoisted(() => ({
  taroRequestMock: vi.fn(),
  reLaunchMock: vi.fn(),
  setAccessTokenMock: vi.fn(),
  setRefreshTokenMock: vi.fn(),
  logoutMock: vi.fn(),
  getAccessTokenMock: vi.fn((): string | null => FAKE_ACCESS),
  getSchoolIdMock: vi.fn(() => 1),
}))

vi.mock('@tarojs/taro', () => ({
  default: {
    request: (...args: unknown[]) => taroRequestMock(...args),
    reLaunch: reLaunchMock,
    getStorageSync: vi.fn(() => ''),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))

// 可变 auth provider — 允许测试动态修改 token 状态
let _refreshToken: string | null = FAKE_REFRESH

vi.mock('./auth-di', () => ({
  getAuthProvider: () => ({
    getAccessToken: getAccessTokenMock,
    getRefreshToken: () => _refreshToken,
    getSchoolId: getSchoolIdMock,
    setAccessToken: setAccessTokenMock,
    setRefreshToken: (t: string) => { setRefreshTokenMock(t) },
    logout: logoutMock,
  }),
  onCacheClear: (_cb: () => void) => () => { /* noop */ },
}))

import { request } from './core'

function mockResponse(statusCode: number, data: unknown) {
  return Promise.resolve({ statusCode, data })
}

describe('core.ts 补充路径', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    taroRequestMock.mockReset()
    setAccessTokenMock.mockClear()
    setRefreshTokenMock.mockClear()
    logoutMock.mockClear()
    reLaunchMock.mockClear()
    getAccessTokenMock.mockReturnValue(FAKE_ACCESS)
    _refreshToken = FAKE_REFRESH
    getSchoolIdMock.mockReturnValue(1)
  })

  afterAll(() => {
    vi.restoreAllMocks()
  })

  describe('403 错误', () => {
    it('HTTP 403 应抛出 ApiError 且不尝试刷新 token', async () => {
      taroRequestMock.mockResolvedValueOnce(mockResponse(403, {}))
      await expect(
        request({ url: '/v1/forbidden', skipCache: true })
      ).rejects.toThrow('无权限访问')
      expect(taroRequestMock).toHaveBeenCalledTimes(1)
    })
  })

  describe('401 无 refreshToken', () => {
    it('401 且无 refreshToken 应触发 logout 与 reLaunch', async () => {
      _refreshToken = null
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))

      await expect(
        request({ url: '/v1/no-refresh', skipCache: true })
      ).rejects.toThrow('请先登录')

      expect(logoutMock).toHaveBeenCalled()
      expect(reLaunchMock).toHaveBeenCalledWith({ url: '/pages/login/index' })
    })
  })

  describe('401 刷新成功并轮换 refreshToken', () => {
    it('刷新返回新 accessToken 和 refreshToken 应都保存', async () => {
      // 第一次 401
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      // 刷新返回新 token 对
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, {
          code: 200,
          message: 'ok',
          data: { accessToken: FAKE_NEW_ACCESS, refreshToken: FAKE_NEW_REFRESH },
          timestamp: 0,
        })
      )
      // 重试成功
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: 'ok', timestamp: 0 })
      )

      const result = await request<string>({ url: '/v1/rotate', skipCache: true })
      expect(result).toBe('ok')
      expect(setAccessTokenMock).toHaveBeenCalledWith(FAKE_NEW_ACCESS)
      expect(setRefreshTokenMock).toHaveBeenCalledWith(FAKE_NEW_REFRESH)
    })
  })

  describe('401 刷新返回非200', () => {
    it('刷新 401 应触发 logout', async () => {
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))

      await expect(
        request({ url: '/v1/refresh-401', skipCache: true })
      ).rejects.toThrow()

      expect(logoutMock).toHaveBeenCalled()
      expect(reLaunchMock).toHaveBeenCalledWith({ url: '/pages/login/index' })
    })
  })

  describe('401 刷新返回200但无 accessToken', () => {
    it('刷新成功但 data.accessToken 为空应触发 logout', async () => {
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, data: {}, timestamp: 0 })
      )

      await expect(
        request({ url: '/v1/refresh-no-token', skipCache: true })
      ).rejects.toThrow()

      expect(logoutMock).toHaveBeenCalled()
    })
  })

  describe('重试逻辑 (MP-006)', () => {
    it('5xx 错误应自动重试（最多3次）', async () => {
      taroRequestMock
        .mockResolvedValueOnce(mockResponse(500, {}))
        .mockResolvedValueOnce(mockResponse(500, {}))
        .mockResolvedValueOnce(mockResponse(500, {}))

      await expect(
        request({ url: '/v1/retry-500', skipCache: true })
      ).rejects.toThrow()

      expect(taroRequestMock).toHaveBeenCalledTimes(3)
    })

    it('重试后成功应返回结果', async () => {
      taroRequestMock
        .mockResolvedValueOnce(mockResponse(500, {}))
        .mockResolvedValueOnce(
          mockResponse(200, { code: 200, message: 'ok', data: 'recovered', timestamp: 0 })
        )

      const result = await request<string>({ url: '/v1/retry-success', skipCache: true })
      expect(result).toBe('recovered')
      expect(taroRequestMock).toHaveBeenCalledTimes(2)
    })

    it('skipRetry=true 不应重试', async () => {
      taroRequestMock.mockResolvedValueOnce(mockResponse(500, {}))

      await expect(
        request({ url: '/v1/no-retry', skipCache: true, skipRetry: true })
      ).rejects.toThrow()

      expect(taroRequestMock).toHaveBeenCalledTimes(1)
    })

    it('4xx 错误不应重试', async () => {
      taroRequestMock.mockResolvedValueOnce(mockResponse(404, {}))

      await expect(
        request({ url: '/v1/retry-404', skipCache: true })
      ).rejects.toThrow()

      expect(taroRequestMock).toHaveBeenCalledTimes(1)
    })

    it('statusCode=0 且无业务 code 应抛出 ApiError (不可重试)', async () => {
      // statusCode=0 时, res.data 为 {}, result.code 为 undefined !== 200
      // 抛出 ApiError(undefined, undefined), isRetryableError(undefined) === false, 不重试
      taroRequestMock.mockResolvedValueOnce(mockResponse(0, {}))

      await expect(
        request({ url: '/v1/timeout-0', skipCache: true })
      ).rejects.toThrow()

      expect(taroRequestMock).toHaveBeenCalledTimes(1)
    })

    it('非 ApiError 的网络异常应重试', async () => {
      taroRequestMock
        .mockRejectedValueOnce(new Error('network error'))
        .mockRejectedValueOnce(new Error('network error'))
        .mockRejectedValueOnce(new Error('network error'))

      await expect(
        request({ url: '/v1/network-err', skipCache: true })
      ).rejects.toThrow('network error')

      expect(taroRequestMock).toHaveBeenCalledTimes(3)
    })
  })

  describe('上传请求超时', () => {
    it('FormData 请求应使用 UPLOAD_TIMEOUT', async () => {
      const formData = new FormData()
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )

      await request({ url: '/v1/upload', method: 'POST', data: formData, skipCache: true })
      const callArgs = taroRequestMock.mock.calls[0][0]
      expect(callArgs.timeout).toBe(60000)
    })

    it('/upload 路径应自动使用 UPLOAD_TIMEOUT', async () => {
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )

      await request({ url: '/v1/upload-file', method: 'POST', data: {}, skipCache: true })
      const callArgs = taroRequestMock.mock.calls[0][0]
      expect(callArgs.timeout).toBe(60000)
    })

    it('自定义 timeout 应优先于默认值', async () => {
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )

      await request({ url: '/v1/custom-timeout', timeout: 30000, skipCache: true })
      const callArgs = taroRequestMock.mock.calls[0][0]
      expect(callArgs.timeout).toBe(30000)
    })
  })

  describe('请求去重', () => {
    it('同一 GET 请求在 pendingRequests 设置后应走去重', async () => {
      // 先发起一个 GET 请求设置 pendingRequests
      let resolveFirst: (v: unknown) => void
      const firstPending = new Promise((r) => { resolveFirst = r })
      taroRequestMock.mockReturnValueOnce(firstPending)

      const url = '/v1/dedup-unique'
      const p1 = request({ url })

      // 等一个微任务让 p1 进入 doRequestWithRetry 并设置 pendingRequests
      await new Promise((r) => setTimeout(r, 0))

      // 现在 pendingRequests 已设置, 第二个请求应复用同一个 promise
      const p2 = request({ url })

      // resolve 第一个请求
      resolveFirst!({ statusCode: 200, data: { code: 200, message: 'ok', data: 'shared', timestamp: 0 } })

      const [r1, r2] = await Promise.all([p1, p2])
      expect(r1).toBe('shared')
      expect(r2).toBe('shared')
      expect(taroRequestMock).toHaveBeenCalledTimes(1)
    })
  })

  describe('不同 schoolId 的缓存隔离', () => {
    it('不同 schoolId 的 GET 请求不共享缓存', async () => {
      getSchoolIdMock.mockReturnValueOnce(1)
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: 'school1', timestamp: 0 })
      )
      const r1 = await request<string>({ url: '/v1/cross-school' })
      expect(r1).toBe('school1')

      getSchoolIdMock.mockReturnValueOnce(2)
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: 'school2', timestamp: 0 })
      )
      const r2 = await request<string>({ url: '/v1/cross-school' })
      expect(r2).toBe('school2')

      // 两次网络请求（不同 schoolId 不共享缓存）
      expect(taroRequestMock).toHaveBeenCalledTimes(2)
    })
  })

  it('不同登录用户即使同校也不得复用 GET 缓存', async () => {
    taroRequestMock
      .mockResolvedValueOnce(mockResponse(200, { code: 200, message: 'ok', data: { owner: 'user-a' }, timestamp: 0 }))
      .mockResolvedValueOnce(mockResponse(200, { code: 200, message: 'ok', data: { owner: 'user-b' }, timestamp: 0 }))

    getAccessTokenMock.mockReturnValue('token-a')
    const first = await request<{ owner: string }>({ url: '/v1/public-looking-profile' })

    getAccessTokenMock.mockReturnValue('token-b')
    const second = await request<{ owner: string }>({ url: '/v1/public-looking-profile' })

    expect(first.owner).toBe('user-a')
    expect(second.owner).toBe('user-b')
    expect(taroRequestMock).toHaveBeenCalledTimes(2)
  })

  describe('header 中的 Accept-Language', () => {
    it('Taro.getStorageSync 返回 lang 时应设置 Accept-Language header', async () => {
      const Taro = (await import('@tarojs/taro')).default
      vi.spyOn(Taro, 'getStorageSync').mockReturnValueOnce('zh-CN')

      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )

      await request({ url: '/v1/lang-header', skipCache: true })
      const callArgs = taroRequestMock.mock.calls[0][0]
      expect(callArgs.header['Accept-Language']).toBe('zh-CN')
    })

    it('无 token 时不设置 Authorization header', async () => {
      getAccessTokenMock.mockReturnValueOnce(null)
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )

      await request({ url: '/v1/no-auth', skipCache: true })
      const callArgs = taroRequestMock.mock.calls[0][0]
      expect(callArgs.header['Authorization']).toBeUndefined()
    })
  })

  describe('POST/DELETE 方法', () => {
    it('DELETE 请求应设置正确 method', async () => {
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({ url: '/v1/del', method: 'DELETE', skipCache: true })
      expect(taroRequestMock.mock.calls[0][0].method).toBe('DELETE')
    })

    it('PUT 请求应设置正确 method', async () => {
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({ url: '/v1/put', method: 'PUT', skipCache: true })
      expect(taroRequestMock.mock.calls[0][0].method).toBe('PUT')
    })
  })

  describe('自定义 header', () => {
    it('应合并自定义 header', async () => {
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: null, timestamp: 0 })
      )
      await request({
        url: '/v1/custom-header',
        header: { 'X-Custom': 'yes' },
        skipCache: true,
      })
      const callArgs = taroRequestMock.mock.calls[0][0]
      expect(callArgs.header['X-Custom']).toBe('yes')
      expect(callArgs.header['Content-Type']).toBe('application/json')
    })
  })

  describe('并发 401 队列', () => {
    it('并发 401 请求应等待刷新完成并使用新 token 重试', async () => {
      // 使用阻塞式 mock 确保时序：第一个请求 401 → 刷新阻塞直到队列有等待者
      let resolveRefresh!: (val: any) => void
      const refreshBlocked = new Promise((r) => { resolveRefresh = r as any })

      // p1 初始请求 → 401
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      // 刷新 token 请求 — 阻塞，直到我们手动 resolve
      taroRequestMock.mockReturnValueOnce(refreshBlocked.then(() =>
        mockResponse(200, {
          code: 200, message: 'ok',
          data: { accessToken: FAKE_NEW_ACCESS, refreshToken: FAKE_NEW_REFRESH },
          timestamp: 0,
        })
      ))

      // 发起第一个请求 — 会触发刷新，刷新被阻塞
      const p1 = request<string>({ url: '/v1/concurrent-401', method: 'GET', skipCache: true })

      // 等待第一个请求进入刷新流程（isRefreshing=true）
      await new Promise((r) => setTimeout(r, 20))

      // 此时 isRefreshing=true，发起第二个请求
      // p2 初始请求 → 401，应加入队列等待刷新完成
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))

      const p2 = request<string>({ url: '/v1/concurrent-401-2', method: 'GET', skipCache: true })

      // 等待 p2 进入队列
      await new Promise((r) => setTimeout(r, 20))

      // p1 重试成功
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: 'first-ok', timestamp: 0 })
      )
      // p2 重试成功（从队列收到 newToken 后重试）
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 200, message: 'ok', data: 'second-ok', timestamp: 0 })
      )

      // 释放刷新 — 两个请求都应完成
      resolveRefresh(mockResponse(200, {
        code: 200, message: 'ok',
        data: { accessToken: FAKE_NEW_ACCESS, refreshToken: FAKE_NEW_REFRESH },
        timestamp: 0,
      }))

      const [r1, r2] = await Promise.all([p1, p2])
      expect(r1).toBe('first-ok')
      expect(r2).toBe('second-ok')
    })

    it('并发 401 刷新失败时排队请求应收到 null 并抛出 401', async () => {
      // 第一个请求 401
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      // 刷新失败
      taroRequestMock.mockResolvedValueOnce(mockResponse(500, {}))

      // 发起第一个请求
      const p1 = request({ url: '/v1/concurrent-fail', method: 'GET', skipCache: true })
      // 立即附加 catch 以防止 unhandled rejection
      const p1Result = p1.then(() => 'ok').catch((e) => e)
      await new Promise((r) => setTimeout(r, 10))

      // 第二个请求也 401 — 会加入队列
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      const p2 = request({ url: '/v1/concurrent-fail-2', method: 'GET', skipCache: true })
      // 立即附加 catch 以防止 unhandled rejection
      const p2Result = p2.then(() => 'ok').catch((e) => e)

      // 两个都应该 reject
      const r1 = await p1Result
      const r2 = await p2Result
      expect(r1).toBeInstanceOf(Error)
      expect(r2).toBeInstanceOf(Error)
      expect(logoutMock).toHaveBeenCalled()
    })

    it('并发 401 重试请求 statusCode >= 400 应抛出 ApiError', async () => {
      // 第一个请求 401
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      // 刷新成功
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, {
          code: 200, message: 'ok',
          data: { accessToken: FAKE_NEW_ACCESS },
          timestamp: 0,
        })
      )
      // 第一个请求重试 — 但返回 500
      taroRequestMock.mockResolvedValueOnce(mockResponse(500, {}))

      await expect(
        request({ url: '/v1/concurrent-retry-fail', method: 'GET', skipCache: true })
      ).rejects.toThrow()
    })

    it('并发 401 重试业务 code 非 200 应抛出 ApiError', async () => {
      // 第一个请求 401
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      // 刷新成功
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, {
          code: 200, message: 'ok',
          data: { accessToken: FAKE_NEW_ACCESS },
          timestamp: 0,
        })
      )
      // 第一个请求重试 — 业务 code 非 200
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, { code: 1001, message: 'biz error', data: null, timestamp: 0 })
      )

      await expect(
        request({ url: '/v1/concurrent-biz-fail', method: 'GET', skipCache: true })
      ).rejects.toThrow()
    })

    // BUG-7修复回归: 刷新发起者自己的重试必须先检查 statusCode
    it('刷新发起者重试遇网关 502 应抛出带 statusCode 的 ApiError（而非 undefined code）', async () => {
      // 第一个请求 401
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      // 刷新成功
      taroRequestMock.mockResolvedValueOnce(
        mockResponse(200, {
          code: 200, message: 'ok',
          data: { accessToken: FAKE_NEW_ACCESS },
          timestamp: 0,
        })
      )
      // 发起者自己的重试 — 网关 502 非 JSON 体
      taroRequestMock.mockResolvedValueOnce(mockResponse(502, null))

      const err = await request({ url: '/v1/initiator-retry-502', method: 'GET', skipCache: true, skipRetry: true }).catch((e) => e)
      expect(err).toBeInstanceOf(Error)
      expect((err as { code?: number }).code).toBe(502)
    })

    // BUG-1修复回归: 刷新请求网络异常（reject）时，已排队的请求必须被放行（resolve(null)），不得永久挂起
    it('刷新请求网络异常时排队请求应被放行并抛出 401（不永久挂起）', async () => {
      // 第一个请求 401
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      // 刷新请求 — 阻塞，直到我们手动让它网络异常 reject（保证排队者到达时 isRefreshing=true）
      let rejectRefresh!: (e: Error) => void
      taroRequestMock.mockReturnValueOnce(new Promise((_, reject) => { rejectRefresh = reject }))

      const p1 = request({ url: '/v1/refresh-net-err', method: 'GET', skipCache: true, skipRetry: true })
      const p1Result = p1.then(() => 'ok').catch((e) => e)
      await new Promise((r) => setTimeout(r, 10))

      // 第二个请求 401 — 加入队列
      taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
      const p2 = request({ url: '/v1/refresh-net-err-2', method: 'GET', skipCache: true, skipRetry: true })
      const p2Result = p2.then(() => 'ok').catch((e) => e)
      await new Promise((r) => setTimeout(r, 10))

      // 刷新请求网络异常
      rejectRefresh(new Error('network down'))

      const r1 = await p1Result
      const r2 = await p2Result
      expect(r1).toBeInstanceOf(Error)
      expect(r2).toBeInstanceOf(Error)
      expect(logoutMock).toHaveBeenCalled()
    })

    // BUG-1修复回归: 等待侧超时兜底 — 刷新挂死时排队者 15s 后被放行，不会永久挂起
    it('排队等待刷新超时后应有兜底放行（等待者不会无限挂起）', async () => {
      vi.useFakeTimers()
      try {
        // 第一个请求 401
        taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
        // 刷新请求 — 永不完成（模拟挂死；发起者 p1 不会 settle，仅挂接 catch 防未处理拒绝）
        taroRequestMock.mockReturnValueOnce(new Promise(() => { /* never settles */ }))

        const p1 = request({ url: '/v1/wait-timeout-1', method: 'GET', skipCache: true, skipRetry: true })
        p1.catch(() => { /* 挂死的发起者：忽略 */ })
        await vi.advanceTimersByTimeAsync(20)

        // 排队者到达
        taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
        const p2 = request({ url: '/v1/wait-timeout-2', method: 'GET', skipCache: true, skipRetry: true })
        const p2Result = p2.then(() => 'ok').catch((e) => e)
        await vi.advanceTimersByTimeAsync(20)

        // 推进超过 REFRESH_WAIT_TIMEOUT(15s) — 排队者应被兜底放行并抛 401
        await vi.advanceTimersByTimeAsync(16000)

        const r2 = await p2Result
        expect(r2).toBeInstanceOf(Error)
        expect((r2 as Error).message).toContain('登录已过期')
      } finally {
        vi.useRealTimers()
      }
    })
  })
})
