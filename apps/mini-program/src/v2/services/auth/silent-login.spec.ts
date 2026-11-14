/**
 * 微信无感登录服务用例：单飞去重、登出抑制、outcome 映射与 weapp 门禁。
 * 这是"登出后被自动签回"行为缺陷的服务级回归防线。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const { taro, identityApi, clientApi, sessionStoreStub } = vi.hoisted(() => ({
  taro: {
    login: vi.fn(),
  },
  identityApi: {
    wechatSession: vi.fn(),
  },
  clientApi: {
    createTaroTokenStore: vi.fn(() => ({
      // 显式标注 `string | null`：默认实现返回 null，若让 TS 自行推导就是 `() => null`，
      // 下面就换不了"已有 token"的实现（`() => string` 不可赋给 `() => null`）。
      getAccessToken: vi.fn((): string | null => null),
      saveTokens: vi.fn(),
      clear: vi.fn(),
    })),
    V2ApiError: class V2ApiError extends Error {
      code: string
      constructor(init: { code: string; message: string }) {
        super(init.message)
        this.code = init.code
      }
    },
  },
  sessionStoreStub: {
    useSessionStore: vi.fn(() => ({ syncFromStorage: vi.fn() })),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../api/identity', () => identityApi)
vi.mock('../api/client', () => clientApi)
vi.mock('../../stores/session', () => sessionStoreStub)

import {
  attemptSilentWechatLogin,
  clearLoginSuppression,
  isLoginSuppressed,
  markLoggedOut,
  resetSilentLoginForTest,
} from './silent-login'

describe('silent-login 服务（登录优化批次）', () => {
  afterEach(() => {
    delete process.env.TARO_ENV
  })
  beforeEach(() => {
    resetSilentLoginForTest()
    clientApi.createTaroTokenStore.mockClear()
    clientApi.createTaroTokenStore.mockImplementation(() => ({
      getAccessToken: vi.fn(() => null),
      getRefreshToken: vi.fn(() => null),
      saveTokens: vi.fn(),
      clear: vi.fn(),
    }))
  })

  it('老客：wx.login → wechatSession → 令牌落库 → logged-in，并自清抑制标志', async () => {
    process.env.TARO_ENV = 'weapp'
    identityApi.wechatSession.mockResolvedValue({
      accessToken: 'at-1', refreshToken: 'rt-1', tokenType: 'Bearer', expiresInSeconds: 900,
    })
    taro.login.mockResolvedValue({ code: 'wx-code-1' })
    const result = await attemptSilentWechatLogin()
    expect(result.outcome).toBe('logged-in')
    expect(identityApi.wechatSession).toHaveBeenCalledWith('wx-code-1', undefined, { skipRetry: true })
    const storeInstance = clientApi.createTaroTokenStore.mock.results.at(-1)!.value
    expect(storeInstance.saveTokens).toHaveBeenCalledTimes(1)
    expect(isLoginSuppressed()).toBe(false)
  })

  it('单飞：并发调用共享同一次尝试，不重复 wx.login', async () => {
    process.env.TARO_ENV = 'weapp'
    // 第一次尝试悬而未决：wechatSession 挂起，两个并发调用应共享同一 promise
    let release!: (value: unknown) => void
    identityApi.wechatSession.mockImplementation(() => new Promise((resolve) => { release = resolve }))
    taro.login.mockResolvedValue({ code: 'wx-code-sf' })
    const p1 = attemptSilentWechatLogin()
    // 让 IIFE 推进到 wechatSession 挂起处（Taro.login mock 在微任务里 resolve）
    await new Promise((resolve) => { setTimeout(resolve, 0) })
    const p2 = attemptSilentWechatLogin()
    release({ accessToken: 'at-sf', refreshToken: 'rt-sf', tokenType: 'Bearer', expiresInSeconds: 900 })
    const [r1, r2] = await Promise.all([p1, p2])
    expect(r1.outcome).toBe('logged-in')
    expect(r2.outcome).toBe('logged-in')
    expect(taro.login).toHaveBeenCalledTimes(1)
    expect(identityApi.wechatSession).toHaveBeenCalledTimes(1)
  })

  it('need-phone：新客 409 NEED_PHONE 原样映射，error 附原文', async () => {
    process.env.TARO_ENV = 'weapp'
    const stub = new clientApi.V2ApiError({ code: 'AUTH_WECHAT_NEED_PHONE', message: '新客需授权手机号' })
    identityApi.wechatSession.mockRejectedValue(stub)
    taro.login.mockResolvedValue({ code: 'wx-code-2' })
    const result = await attemptSilentWechatLogin()
    expect(result.outcome).toBe('need-phone')
    expect(result.error).toBe(stub)
  })

  it('failed：渠道/网络失败如实返回，error 附原文', async () => {
    process.env.TARO_ENV = 'weapp'
    const boom = new Error('渠道故障')
    identityApi.wechatSession.mockRejectedValue(boom)
    taro.login.mockResolvedValue({ code: 'wx-code-3' })
    const result = await attemptSilentWechatLogin()
    expect(result.outcome).toBe('failed')
    expect(result.error).toBe(boom)
  })

  it('suppressed：markLoggedOut 后尝试被抑制，防登出后被自动签回（缺陷回归防线）', async () => {
    process.env.TARO_ENV = 'weapp'
    markLoggedOut()
    expect(isLoginSuppressed()).toBe(true)
    const result = await attemptSilentWechatLogin()
    expect(result.outcome).toBe('suppressed')
    expect(taro.login).not.toHaveBeenCalled()
    expect(identityApi.wechatSession).not.toHaveBeenCalled()
    // 用户重新登录成功即自清
    clearLoginSuppression()
    expect(isLoginSuppressed()).toBe(false)
  })

  it('unsupported：非 weapp 运行时直接返回，不触达微信 API', async () => {
    process.env.TARO_ENV = 'h5'
    const result = await attemptSilentWechatLogin()
    expect(result.outcome).toBe('unsupported')
    expect(taro.login).not.toHaveBeenCalled()
  })

  it('already：已有 access token 时不发起（走既有刷新链），不触达微信 API', async () => {
    process.env.TARO_ENV = 'weapp'
    clientApi.createTaroTokenStore.mockImplementationOnce(() => ({
      getAccessToken: vi.fn(() => 'existing-token-fixture'),
      saveTokens: vi.fn(),
      clear: vi.fn(),
    }))
    const result = await attemptSilentWechatLogin()
    expect(result.outcome).toBe('already')
    expect(taro.login).not.toHaveBeenCalled()
    expect(identityApi.wechatSession).not.toHaveBeenCalled()
  })
})



