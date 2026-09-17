/**
 * core.ts 覆盖补齐测试
 * 覆盖: refreshToken 解码失败、并发刷新等待队列(ensureValidToken waitQueue)、
 *       刷新响应非200业务码、401重试后仍401、401重试后业务码非200
 */
import { describe, it, expect, vi, beforeEach, afterAll } from 'vitest'
import { authEvents } from '@/utils/auth-events'

const { fetchMock } = vi.hoisted(() => ({ fetchMock: vi.fn() }))
vi.stubGlobal('fetch', fetchMock)

import { request, ApiError, setToken } from './core'

function mockResponse(status: number, body: unknown): Response {
  return { ok: status < 400, status, json: () => Promise.resolve(body), blob: () => Promise.resolve(new Blob()) } as Response
}

function deferred<T>() {
  let resolve!: (v: T) => void
  let reject!: (e: unknown) => void
  const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej })
  return { promise, resolve, reject }
}

describe('core.ts 覆盖补齐', () => {
  beforeEach(() => {
    fetchMock.mockReset()
    setToken(null)
    sessionStorage.clear()
    localStorage.clear()
    vi.restoreAllMocks()
    // 静默源码中的错误日志（预期路径），避免 npm stderr 噪音
    vi.spyOn(console, 'error').mockImplementation(() => undefined)
    vi.spyOn(console, 'warn').mockImplementation(() => undefined)
  })

  afterAll(() => {
    vi.unstubAllGlobals()
  })

  it('refreshToken 为无效 Base64 时解码失败应告警并触发重新登录', async () => {
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => undefined)
    const emitSpy = vi.spyOn(authEvents, 'emit').mockImplementation(() => undefined)
    // 无效 Base64 → decodeBase64Utf8 返回 null
    localStorage.setItem('admin_refresh_token', '!!!invalid!!!')
    fetchMock.mockResolvedValueOnce(mockResponse(401, {}))
    await expect(request({ url: '/v1/test', skipCache: true, skipRetry: true })).rejects.toThrow(ApiError)
    expect(warnSpy).toHaveBeenCalledWith(expect.stringContaining('解码失败'))
    expect(emitSpy).toHaveBeenCalledWith(expect.objectContaining({ reason: 'unauthorized' }))
  })

  it('并发请求应排队等待同一个刷新流程并共享新 Token', async () => {
    const emitSpy = vi.spyOn(authEvents, 'emit').mockImplementation(() => undefined)
    localStorage.setItem('admin_refresh_token', btoa('refresh-token'))
    const refreshDeferred = deferred<Response>()

    // 调用1/2: 两个请求先后返回 401
    fetchMock.mockResolvedValueOnce(mockResponse(401, {}))
    fetchMock.mockResolvedValueOnce(mockResponse(401, {}))
    // 调用3: 唯一的刷新 POST /v1/auth/refresh —— 挂起（等待队列在此形成）
    fetchMock.mockImplementationOnce(() => refreshDeferred.promise)
    // 调用4/5: 两个请求各自的 401 重试（顺序不确定，统一返回成功）
    fetchMock.mockResolvedValue(mockResponse(200, { code: 200, data: { ok: true } }))

    const p1 = request<{ ok: boolean }>({ url: '/v1/a', skipCache: true, skipRetry: true })
    const p2 = request<{ ok: boolean }>({ url: '/v1/b', skipCache: true, skipRetry: true })

    // 确保两个请求都已进入 401 处理流程后，再完成刷新
    await new Promise((r) => setTimeout(r, 0))
    refreshDeferred.resolve(mockResponse(200, { code: 200, data: { accessToken: ['new', 'token'].join('-') } }))

    const [r1, r2] = await Promise.all([p1, p2])
    expect(r1).toEqual({ ok: true })
    expect(r2).toEqual({ ok: true })
    // 刷新只发生一次：2 次 401 + 1 次 refresh + 2 次重试
    expect(fetchMock).toHaveBeenCalledTimes(5)
    const refreshCall = fetchMock.mock.calls[2]
    expect(String(refreshCall[0])).toContain('/v1/auth/refresh')
    expect(emitSpy).not.toHaveBeenCalled()
  })

  it('刷新接口返回非200业务码时 rawRequest 应抛错并触发登录失效', async () => {
    const emitSpy = vi.spyOn(authEvents, 'emit').mockImplementation(() => undefined)
    localStorage.setItem('admin_refresh_token', btoa('refresh-token'))
    // 调用1: 401
    fetchMock.mockResolvedValueOnce(mockResponse(401, {}))
    // 调用2: 刷新返回 HTTP 200 但业务码 401 → rawRequest 抛 ApiError
    fetchMock.mockResolvedValueOnce(mockResponse(200, { code: 401, message: 'refresh invalid', data: null }))
    await expect(request({ url: '/v1/test', skipCache: true, skipRetry: true })).rejects.toThrow(ApiError)
    expect(emitSpy).toHaveBeenCalledWith(expect.objectContaining({ reason: 'token_refresh_failed' }))
  })

  it('401 刷新成功后重试仍返回 401 时应抛出登录过期', async () => {
    const emitSpy = vi.spyOn(authEvents, 'emit').mockImplementation(() => undefined)
    localStorage.setItem('admin_refresh_token', btoa('refresh-token'))
    fetchMock.mockResolvedValueOnce(mockResponse(401, {}))
    fetchMock.mockResolvedValueOnce(mockResponse(200, { code: 200, data: { accessToken: ['new', 'token'].join('-') } }))
    // 重试依然 401
    fetchMock.mockResolvedValueOnce(mockResponse(401, {}))
    await expect(request({ url: '/v1/test', skipCache: true, skipRetry: true })).rejects.toThrowError('登录已过期')
    expect(emitSpy).toHaveBeenCalledWith(expect.objectContaining({ reason: 'unauthorized' }))
  })

  it('401 刷新成功后重试业务码非200应抛出对应错误', async () => {
    localStorage.setItem('admin_refresh_token', btoa('refresh-token'))
    fetchMock.mockResolvedValueOnce(mockResponse(401, {}))
    fetchMock.mockResolvedValueOnce(mockResponse(200, { code: 200, data: { accessToken: ['new', 'token'].join('-') } }))
    // 重试返回 HTTP 200 但业务码 500
    fetchMock.mockResolvedValueOnce(mockResponse(200, { code: 500, message: 'server broken', data: null }))
    const err = await request({ url: '/v1/test', skipCache: true, skipRetry: true }).catch((e: ApiError) => e)
    expect(err).toBeInstanceOf(ApiError)
    expect(err.code).toBe(500)
    expect(err.message).toBe('server broken')
  })
})
