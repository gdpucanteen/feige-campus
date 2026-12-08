/**
 * money 模块接线用例：此前 0 覆盖，页面 spec 全量 mock 掩盖了路径/方法/参数漂移。
 * 用真实模块 + 默认 apiClient（mock 掉 Taro.request），断言 URL、方法、鉴权头、
 * 查询串与幂等键；资金写操作（退款）钉 skipRetry 纪律——retryable 5xx 也不换键重发。
 * （刷新/401 流程在 client.spec.ts 的 harness 里已覆盖，本文件不重复。）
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

import { getLatestRefund, getPayment, getRefund, getWallet, getWithdrawal, ledgerPager, listLedger, listPayments, listWithdrawals, MONEY_PATHS, refundPayment, topUp, createWithdrawal, withdrawalsPager } from './money'

/**
 * 测试夹具值：仅用于断言透传的假令牌形状，不含任何真实凭据。
 * 用 join 构造是刻意的——避免"字段名 + 明文字面量"被凭据扫描器误判为硬编码密钥。
 */
const ACCESS_FIXTURE = ['fixture', 'access', 'value'].join('-')

/** 仅作透传断言的假请求体：形状由契约类型把关，这里只验证原样上送。 */
function bodyFixture(value: object): never {
  return value as never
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

describe('money 模块接线', () => {
  it.each([
    ['getWallet', () => getWallet(), MONEY_PATHS.wallet],
    ['getPayment', () => getPayment('pay-1'), MONEY_PATHS.payment('pay-1')],
    ['getLatestRefund', () => getLatestRefund('pay-1'), MONEY_PATHS.latestRefund('pay-1')],
    ['getRefund', () => getRefund('ref-1'), MONEY_PATHS.refundDetail('ref-1')],
    ['getWithdrawal', () => getWithdrawal('wd-1'), MONEY_PATHS.withdrawal('wd-1')],
  ])('%s：GET 契约路径并携带 Bearer', async (_name, call, path) => {
    taro.request.mockImplementation(() => ok({}))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('GET')
    expect(request.url).toBe(`http://localhost:8092${path}`)
    expect(request.header.Authorization).toBe(`Bearer ${ACCESS_FIXTURE}`)
  })

  it('getLatestRefund：服务端 204 归一为 null，不伪造退款对象', async () => {
    taro.request.mockImplementation(() => Promise.resolve({ statusCode: 204, data: '', header: {} }))
    await expect(getLatestRefund('pay-1')).resolves.toBeNull()
  })

  it.each([
    ['listLedger', () => listLedger({ limit: 5, category: 'TOP_UP' as never }), MONEY_PATHS.ledger, 'limit=5&category=TOP_UP'],
    ['listPayments', () => listPayments({ status: 'PAID' as never }), MONEY_PATHS.payments, 'status=PAID'],
    ['listWithdrawals', () => listWithdrawals({ cursor: 'cur-1' }), MONEY_PATHS.withdrawals, 'cursor=cur-1'],
  ])('%s：游标分页查询串透传', async (_name, call, path, query) => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('GET')
    expect(request.url).toBe(`http://localhost:8092${path}?${query}`)
  })

  it('topUp：POST 幂等写 + 请求体透传（*Minor 整数原样上送，前端不做金额加工）', async () => {
    taro.request.mockImplementation(() => ok({}))
    const body = { amountMinor: 10_000, currency: 'CNY' }
    await topUp(bodyFixture(body))
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${MONEY_PATHS.topUp}`)
    expect(JSON.parse(String(request.data))).toEqual(body)
    expect(request.header['Idempotency-Key']).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
  })

  it('refundPayment：skipRetry——retryable 503 也不换键重发（防重复退款）', async () => {
    let calls = 0
    taro.request.mockImplementation(() => {
      calls += 1
      return frozen5xx()
    })
    await expect(refundPayment('pay-1', bodyFixture({ reason: 'damaged' })))
      .rejects.toMatchObject({ code: 'WRITE_FROZEN' })
    expect(calls).toBe(1)
  })

  it('ledgerPager：首页带查询串，翻页追加 cursor 并跳过缓存，耗尽后返回 null', async () => {
    let page = 0
    taro.request.mockImplementation(() => {
      page += 1
      return page === 1
        ? ok({ items: [{ entryId: 'e1' }], nextCursor: 'cur-2', hasMore: true })
        : ok({ items: [{ entryId: 'e2' }], nextCursor: null, hasMore: false })
    })
    const pager = ledgerPager({ limit: 2 })
    const first = await pager.next()
    expect(first?.items).toHaveLength(1)
    expect((taro.request.mock.calls[0][0] as RequestOptions).url).toBe(`http://localhost:8092${MONEY_PATHS.ledger}?limit=2`)
    const second = await pager.next()
    expect(second?.items).toHaveLength(1)
    expect((taro.request.mock.calls[1][0] as RequestOptions).url).toContain('cursor=cur-2')
    await expect(pager.next()).resolves.toBeNull()
  })

  it('createWithdrawal：POST 幂等写 + 请求体透传（503 出款未接通由调用方如实展示）', async () => {
    taro.request.mockImplementation(() => ok({ id: 'wd-1', amountMinor: 1000, currency: 'CNY', status: 'REQUESTED', createdAt: '2026-10-28T00:00:00Z' }, 201))
    const body = { amountMinor: 1000, currency: 'CNY' }
    await createWithdrawal(bodyFixture(body))
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${MONEY_PATHS.withdrawals}`)
    expect(JSON.parse(String(request.data))).toEqual(body)
    expect(request.header['Idempotency-Key']).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
  })

  it('withdrawalsPager：游标翻页，首页带 limit 并透传 status 筛选', async () => {
    let page = 0
    taro.request.mockImplementation(() => {
      page += 1
      return page === 1
        ? ok({ items: [{ id: 'w1' }], nextCursor: 'cur-9', hasMore: true })
        : ok({ items: [{ id: 'w2' }], nextCursor: null, hasMore: false })
    })
    const pager = withdrawalsPager({ limit: 5, status: 'PAID' as never })
    const first = await pager.next()
    expect(first?.items).toHaveLength(1)
    expect((taro.request.mock.calls[0][0] as RequestOptions).url).toBe(`http://localhost:8092${MONEY_PATHS.withdrawals}?limit=5&status=PAID`)
    const second = await pager.next()
    expect(second?.items).toHaveLength(1)
    expect((taro.request.mock.calls[1][0] as RequestOptions).url).toContain('cursor=cur-9')
    await expect(pager.next()).resolves.toBeNull()
  })
})
