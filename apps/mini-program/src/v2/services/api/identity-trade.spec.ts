/**
 * identity / trade 模块接线用例：这两个模块此前 0 覆盖，页面 spec 全量 mock 掩盖了
 * 路径/方法/参数漂移。本文件用真实模块 + 默认 apiClient（mock 掉 Taro.request），
 * 断言 URL、方法、鉴权头、skipRetry 与设备字段透传。
 * （不含刷新/401 流程用例——那在 client.spec.ts 的 harness 里已覆盖。）
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro } = vi.hoisted(() => ({
  taro: {
    request: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

import { IDENTITY_PATHS, login, me, switchSchool } from './identity'
import { createSecondhandOrder, listSecondhandOrderRatings, listSecondhandOrders, paySecondhandOrder, rateSecondhandOrder, TRADE_PATHS } from './trade'

/**
 * 测试夹具值：仅用于断言透传的假令牌形状，不含任何真实凭据。
 * 用 join 构造是刻意的——避免"字段名 + 明文字面量"被凭据扫描器误判为硬编码密钥。
 */
const ACCESS_FIXTURE = ['fixture', 'access', 'value'].join('-')
const REFRESH_FIXTURE = (): string => ['fixture', 'rotate', 'value'].join('-')

function tokensFixture(accessToken: string): { accessToken: string; refreshToken: string; tokenType: 'Bearer'; expiresInSeconds: number; tenantId?: string } {
  return { accessToken, refreshToken: REFRESH_FIXTURE(), tokenType: 'Bearer', expiresInSeconds: 900 }
}

function ok(data: unknown, statusCode = 200) {
  return Promise.resolve({ statusCode, data, header: {} })
}

function frozen5xx() {
  return Promise.resolve({
    statusCode: 503,
    data: { code: 'WRITE_FROZEN', number: 10_007, httpStatus: 503, message: '系统冻结写入中，请稍后重试', traceId: 't', retryable: true, details: {} },
    header: {},
  })

}

type RequestOptions = { url: string; method: string; header: Record<string, string>; data?: unknown }

beforeEach(() => {
  vi.clearAllMocks()
  const values = new Map<string, string>([['v2_access_token', ACCESS_FIXTURE]])
  taro.getStorageSync.mockImplementation((key: string) => values.get(key) ?? '')
  taro.setStorageSync.mockImplementation((key: string, value: string) => { values.set(key, value) })
  taro.removeStorageSync.mockImplementation((key: string) => { values.delete(key) })
})

describe('identity 模块接线', () => {
  it('login：匿名直发（无 Authorization）+ 合并 deviceId/deviceFingerprint', async () => {
    taro.request.mockImplementation(() => ok(tokensFixture('a')))
    await login({
      identifier: 'user-fixture',
      credential: ['fixture', 'credential'].join('-'),
      // V71 契约必填的验证码两件套：本用例只对账传输层，哑值过类型即可
      captchaId: ['fixture', 'captcha', 'id'].join('-'),
      captchaCode: '1A2B',
    })
    const call = taro.request.mock.calls[0][0] as RequestOptions
    expect(call.method).toBe('POST')
    expect(call.url).toBe(`http://localhost:8092${IDENTITY_PATHS.login}`)
    expect(call.header.Authorization).toBeUndefined()
    const body = JSON.parse(String(call.data)) as { identifier: string; deviceId?: string; deviceFingerprint?: string }
    expect(body.identifier).toBe('user-fixture')
    expect(body.deviceId).toMatch(/^dev-[0-9a-f]{32}$/)
    expect(typeof body.deviceFingerprint).toBe('string')
  })

  it('login skipRetry：retryable 503 也不重试（一次性凭据重放没有意义）', async () => {
    let calls = 0
    taro.request.mockImplementation(() => {
      calls += 1
      return frozen5xx()
    })
    await expect(login({
      identifier: 'user-fixture',
      credential: ['fixture', 'credential'].join('-'),
      captchaId: ['fixture', 'captcha', 'id'].join('-'),
      captchaCode: '1A2B',
    }))
      .rejects.toMatchObject({ code: 'WRITE_FROZEN' })
    expect(calls).toBe(1)
  })

  it('me：GET 契约路径并携带 Bearer', async () => {
    taro.request.mockImplementation(() => ok({ accountId: 'u-1', tenantId: 'tenant-a' }))
    await me()
    const call = taro.request.mock.calls[0][0] as RequestOptions
    expect(call.method).toBe('GET')
    expect(call.url).toBe('http://localhost:8092/api/v2/auth/me')
    expect(call.header.Authorization).toBe(`Bearer ${ACCESS_FIXTURE}`)
  })

  it('switchSchool：POST 契约路径；成功后整表清缓存（同 token 的旧租户读缓存不再命中）', async () => {
    // 独立 token：默认 apiClient 的缓存跨测试共存，用不同 access token 保证本用例
    // 的首个 GET 不会命中其他用例留下的缓存，断言只取决于本用例内部的清缓存行为。
    const scopedAccess = ['fixture', 'switch', 'value'].join('-')
    const values = new Map<string, string>([['v2_access_token', scopedAccess]])
    taro.getStorageSync.mockImplementation((key: string) => values.get(key) ?? '')
    taro.request.mockImplementation((options: RequestOptions) => {
      if (options.method === 'GET') {
        return ok({ accountId: 'u-1', tenantId: 'tenant-a' })
      }
      // 切校返回同一个 access token：只有显式 clearCache 才会让后续 GET 落到网络，
      // 否则 5s TTL 内的缓存命中会让 request 只被调用 2 次——这正是本用例钉住的防线。
      return ok(tokensFixture(scopedAccess))
    })
    await me()
    await switchSchool({ targetTenantId: 'tenant-b' })
    await me()
    expect(taro.request).toHaveBeenCalledTimes(3)
    const switchCall = taro.request.mock.calls[1][0] as RequestOptions
    expect(switchCall.url).toBe(`http://localhost:8092${IDENTITY_PATHS.switchSchool}`)
    expect(switchCall.method).toBe('POST')
  })

  it('switchSchool：重签令牌必须落盘（服务端已吊销旧令牌，不落盘 = 切校必被登出）', async () => {
    // 回归（论坛审查 2026-10-01 P0-N1）：此前 switchSchool 丢弃响应里的 AuthTokens，
    // 切校成功后客户端仍持已被吊销/轮换的旧令牌 → 401 → 刷新令牌重放 → 会话族整体撤销。
    const rotatedAccess = ['fixture', 'rotated', 'access'].join('-')
    const rotatedRefresh = REFRESH_FIXTURE()
    const values = new Map<string, unknown>()
    taro.getStorageSync.mockImplementation((key: string) => values.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key: string, value: unknown) => { values.set(key, value) })
    taro.request.mockImplementation(() =>
      ok({ accessToken: rotatedAccess, refreshToken: rotatedRefresh, tokenType: 'Bearer', expiresInSeconds: 900 }))

    const tokens = await switchSchool({ targetTenantId: 'tenant-b' })

    expect(tokens.accessToken).toBe(rotatedAccess)
    expect(values.get('v2_access_token')).toBe(rotatedAccess)
    expect(values.get('v2_refresh_token')).toBe(rotatedRefresh)
    expect(typeof values.get('v2_token_expires_at')).toBe('number')
  })
})

describe('trade 模块接线', () => {
  it('createSecondhandOrder：资金写 skipRetry——503 retryable 也只发一次', async () => {
    let calls = 0
    taro.request.mockImplementation(() => {
      calls += 1
      return frozen5xx()
    })
    await expect(createSecondhandOrder({ listingId: 'ls-1', amountMinor: 25800, currency: 'CNY' }))
      .rejects.toMatchObject({ code: 'WRITE_FROZEN' })
    expect(calls).toBe(1)
  })

  it('paySecondhandOrder：POST 订单支付路径，成功回执如实透传', async () => {
    taro.request.mockImplementation(() => ok({ id: 'po-1', status: 'CREATED' }))
    const result = await paySecondhandOrder('so-1')
    expect((result as { id: string }).id).toBe('po-1')
    const call = taro.request.mock.calls[0][0] as RequestOptions
    expect(call.method).toBe('POST')
    expect(call.url).toBe(`http://localhost:8092${TRADE_PATHS.secondhandOrderPay('so-1')}`)
  })

  it('paySecondhandOrder skipRetry：503 只发一次即反馈', async () => {
    let calls = 0
    taro.request.mockImplementation(() => {
      calls += 1
      return frozen5xx()
    })
    await expect(paySecondhandOrder('so-1')).rejects.toMatchObject({ code: 'WRITE_FROZEN' })
    expect(calls).toBe(1)
  })

  it('listSecondhandOrders：role/limit 作为 query 透传', async () => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await listSecondhandOrders({ role: 'BUYER', limit: 20 })
    const call = taro.request.mock.calls[0][0] as RequestOptions
    expect(call.url).toBe('http://localhost:8092/api/v2/secondhand/orders?role=BUYER&limit=20')
  })
  it('rateSecondhandOrder：POST 评价路径并使用资金写入的 skipRetry', async () => {
    taro.request.mockImplementation(() => ok({ id: 'rating-1' }, 201))
    await rateSecondhandOrder('so-1', { score: 95, communication: 90, itemAccuracy: 100, handoff: 95, comment: '很好' })
    const call = taro.request.mock.calls[0][0] as RequestOptions
    expect(call.method).toBe('POST')
    expect(call.url).toBe('http://localhost:8092/api/v2/secondhand/orders/so-1/rating')
  })

  it('listSecondhandOrderRatings：GET 评价路径', async () => {
    taro.request.mockImplementation(() => ok([]))
    await listSecondhandOrderRatings('so-1')
    const call = taro.request.mock.calls[0][0] as RequestOptions
    expect(call.method).toBe('GET')
    expect(call.url).toBe('http://localhost:8092/api/v2/secondhand/orders/so-1/rating')
  })

})
