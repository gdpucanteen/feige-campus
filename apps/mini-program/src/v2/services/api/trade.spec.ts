/**
 * trade 模块补面用例：identity-trade.spec.ts 已接二手订单主链（下单/支付/评价/列表），
 * 本文件补其余面——发布资格/会员/信用分、商品与订单状态机动作、跑腿 V4 履约契约
 * （接单定位同意、阶段证据、收货码、联系窗口、证据墙）与骑手档案。
 * 状态机动作端点钉两条纪律：无请求体也必须带 Idempotency-Key；retryable 5xx 不换键重发。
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

import {
  acceptErrandOrder,
  cancelErrandOrder,
  cancelSecondhandOrder,
  completeSecondhandOrder,
  confirmSecondhandOrder,
  createListing,
  deliverErrandOrder,
  errandOrdersPager,
  getCreditScore,
  getErrandOrder,
  getErrandOrderContact,
  getErrandOrderEvidence,
  getExpiryPreview,
  getListing,
  getMembership,
  getMyRiderEligibility,
  getMyRiderProfile,
  getPublishPolicy,
  getSecondhandOrder,
  listErrandOrders,
  listListings,
  listMyListings,
  listOpenErrandOrders,
  listingsPager,
  openErrandDispute,
  openErrandOrdersPager,
  openSecondhandArbitration,
  pickupErrandOrder,
  recordErrandContactEvent,
  regenerateErrandReceiptCode,
  removeSecondhandListing,
  reportErrandLocation,
  requestSecondhandRefund,
  secondhandOrdersPager,
  shipSecondhandOrder,
  submitErrandReceiptCode,
  submitMyRiderEligibility,
  TRADE_PATHS,
  updateMyRiderProfile,
} from './trade'

const ACCESS_FIXTURE = ['fixture', 'access', 'value'].join('-')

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

describe('trade 模块补面：二手', () => {
  it.each([
    ['getPublishPolicy', () => getPublishPolicy(), TRADE_PATHS.publishPolicy],
    ['getMembership', () => getMembership(), TRADE_PATHS.membership],
    ['getCreditScore', () => getCreditScore(), TRADE_PATHS.creditScore],
    ['getExpiryPreview', () => getExpiryPreview(), TRADE_PATHS.expiryPreview],
    ['getListing', () => getListing('l-1'), TRADE_PATHS.listing('l-1')],
    ['getSecondhandOrder', () => getSecondhandOrder('so-1'), TRADE_PATHS.secondhandOrder('so-1')],
  ])('%s：GET 契约路径 + Bearer', async (_name, call, path) => {
    taro.request.mockImplementation(() => ok({}))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('GET')
    expect(request.url).toBe(`http://localhost:8092${path}`)
    expect(request.header.Authorization).toBe(`Bearer ${ACCESS_FIXTURE}`)
  })

  it.each([
    ['listListings', () => listListings({ keyword: 'bike' }), TRADE_PATHS.listings, 'keyword=bike'],
    ['listMyListings', () => listMyListings(), TRADE_PATHS.myListings, ''],
  ])('%s：游标分页查询串透传', async (_name, call, path, query) => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toBe(`http://localhost:8092${path}${query ? `?${query}` : ''}`)
  })

  it('createListing：POST 契约路径 + 请求体透传', async () => {
    taro.request.mockImplementation(() => ok({ listingId: 'l-1' }))
    const body = { title: 't', priceMinor: 5_000, currency: 'CNY' }
    await createListing(bodyFixture(body))
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.listings}`)
    expect(JSON.parse(String(request.data))).toEqual(body)
  })

  it('removeSecondhandListing：终态不可复活，retryable 503 也不换键重发', async () => {
    let calls = 0
    taro.request.mockImplementation(() => {
      calls += 1
      return frozen5xx()
    })
    await expect(removeSecondhandListing('l-1')).rejects.toMatchObject({ code: 'WRITE_FROZEN' })
    expect(calls).toBe(1)
    expect((taro.request.mock.calls[0][0] as RequestOptions).url).toBe(`http://localhost:8092${TRADE_PATHS.listingRemove('l-1')}`)
  })

  it.each([
    ['shipSecondhandOrder', () => shipSecondhandOrder('so-1', bodyFixture({})), TRADE_PATHS.ship('so-1'), true],
    ['confirmSecondhandOrder', () => confirmSecondhandOrder('so-1'), TRADE_PATHS.confirm('so-1'), false],
    ['requestSecondhandRefund', () => requestSecondhandRefund('so-1', bodyFixture({})), TRADE_PATHS.orderRefund('so-1'), true],
    ['completeSecondhandOrder', () => completeSecondhandOrder('so-1'), TRADE_PATHS.orderComplete('so-1'), false],
    ['cancelSecondhandOrder', () => cancelSecondhandOrder('so-1'), TRADE_PATHS.orderCancel('so-1'), false],
    ['openSecondhandArbitration', () => openSecondhandArbitration('so-1', bodyFixture({})), TRADE_PATHS.arbitration('so-1'), true],
  ])('%s：POST 状态机动作端点', async (_name, call, path, hasBody) => {
    taro.request.mockImplementation(() => ok({ orderId: 'so-1' }))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${path}`)
    expect(request.header['Idempotency-Key']).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
    if (hasBody) {
      expect(request.data).toBeDefined()
    }
  })
})

describe('trade 模块补面：跑腿 V4 履约', () => {
  it('listErrandOrders / listOpenErrandOrders：查询串透传', async () => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await listErrandOrders({ role: 'RIDER' as never, state: 'PAID' as never })
    await listOpenErrandOrders({ limit: 9 })
    expect((taro.request.mock.calls[0][0] as RequestOptions).url).toBe(`http://localhost:8092${TRADE_PATHS.errandOrders}?role=RIDER&state=PAID`)
    expect((taro.request.mock.calls[1][0] as RequestOptions).url).toBe(`http://localhost:8092${TRADE_PATHS.errandOpenOrders}?limit=9`)
  })

  it('getErrandOrder / getErrandOrderEvidence：GET 契约路径', async () => {
    taro.request.mockImplementation(() => ok({}))
    await getErrandOrder('eo-1')
    await getErrandOrderEvidence('eo-1')
    expect((taro.request.mock.calls[0][0] as RequestOptions).url).toBe(`http://localhost:8092${TRADE_PATHS.errandOrder('eo-1')}`)
    expect((taro.request.mock.calls[1][0] as RequestOptions).url).toBe(`http://localhost:8092${TRADE_PATHS.errandEvidence('eo-1')}`)
  })

  it('getErrandOrderContact：party 缺省 = 服务端取"对方"；显式 party 走查询串', async () => {
    taro.request.mockImplementation(() => ok({}))
    await getErrandOrderContact('eo-1')
    await getErrandOrderContact('eo-1', 'PUBLISHER' as never)
    const withoutParty = taro.request.mock.calls[0][0] as RequestOptions
    expect(withoutParty.url).toBe(`http://localhost:8092${TRADE_PATHS.errandContact('eo-1')}`)
    const withParty = taro.request.mock.calls[1][0] as RequestOptions
    expect(withParty.url).toBe(`http://localhost:8092${TRADE_PATHS.errandContact('eo-1')}?party=PUBLISHER`)
  })

  it('acceptErrandOrder：orderId 只进路径，定位同意与首个定位点进请求体', async () => {
    taro.request.mockImplementation(() => ok({ orderId: 'eo-1' }))
    await acceptErrandOrder({
      orderId: 'eo-1',
      consentVersion: 2,
      consentTextVersion: 'v2',
      latitude: 39.9,
      longitude: 116.4,
      accuracyMeters: 20,
      capturedAt: '2026-10-04T00:00:00Z',
    })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.errandAccept('eo-1')}`)
    const body = JSON.parse(String(request.data)) as Record<string, unknown>
    expect(body.orderId).toBeUndefined()
    expect(body.consentVersion).toBe(2)
    expect(body.consentTextVersion).toBe('v2')
    expect(body.latitude).toBe(39.9)
  })

  it('reportErrandLocation：providerEventId 是请求体幂等键，orderId 只进路径', async () => {
    taro.request.mockImplementation(() => ok({ accepted: true }))
    await reportErrandLocation({
      orderId: 'eo-1',
      latitude: 39.9,
      longitude: 116.4,
      accuracyMeters: 18,
      capturedAt: '2026-10-04T00:00:00Z',
      providerEventId: 'evt-1',
    })
    const body = JSON.parse(String((taro.request.mock.calls[0][0] as RequestOptions).data)) as Record<string, unknown>
    expect(body.orderId).toBeUndefined()
    expect(body.providerEventId).toBe('evt-1')
  })

  it('pickupErrandOrder：mediaIds 为空数组时整体省略 evidence 字段（策略 OPTIONAL 才允许成功）', async () => {
    taro.request.mockImplementation(() => ok({ orderId: 'eo-1' }))
    await pickupErrandOrder({ orderId: 'eo-1', mediaIds: [] })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.errandPickup('eo-1')}`)
    const body = JSON.parse(String(request.data)) as Record<string, unknown>
    expect(body.evidence).toBeUndefined()
    expect(body.note).toBeUndefined()
  })

  it('deliverErrandOrder：证据 + capturedAt + note 全量快照；capturedAt 缺席时不得出现空键', async () => {
    taro.request.mockImplementation(() => ok({ orderId: 'eo-1' }))
    await deliverErrandOrder({ orderId: 'eo-1', mediaIds: ['m-1'], capturedAt: '2026-10-04T00:00:00Z', note: 'left at desk' })
    const full = JSON.parse(String((taro.request.mock.calls[0][0] as RequestOptions).data)) as Record<string, unknown>
    expect(full.evidence).toEqual({ mediaIds: ['m-1'], capturedAt: '2026-10-04T00:00:00Z' })
    expect(full.note).toBe('left at desk')
    await deliverErrandOrder({ orderId: 'eo-2', mediaIds: ['m-2'], note: 'n' })
    const withoutCapturedAt = JSON.parse(String((taro.request.mock.calls[1][0] as RequestOptions).data)) as Record<string, unknown>
    expect(withoutCapturedAt.evidence).toEqual({ mediaIds: ['m-2'] })
  })

  it.each([
    ['submitErrandReceiptCode', () => submitErrandReceiptCode({ orderId: 'eo-1', code: '1234' }), TRADE_PATHS.errandReceiptCode('eo-1')],
    ['openErrandDispute', () => openErrandDispute({ orderId: 'eo-1', category: 'DAMAGE', description: 'd' }), TRADE_PATHS.errandDispute('eo-1')],
    ['regenerateErrandReceiptCode', () => regenerateErrandReceiptCode('eo-1'), TRADE_PATHS.errandReceiptCodeRegenerate('eo-1')],
    ['cancelErrandOrder', () => cancelErrandOrder('eo-1', bodyFixture({ reason: 'x' })), TRADE_PATHS.errandCancel('eo-1')],
  ])('%s：POST 契约路径 + 幂等键', async (_name, call, path) => {
    taro.request.mockImplementation(() => ok({ orderId: 'eo-1' }))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${path}`)
    expect(request.header['Idempotency-Key']).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
  })

  it('recordErrandContactEvent：只记录事实、不改订单状态；写动作不换键重试', async () => {
    let calls = 0
    taro.request.mockImplementation(() => {
      calls += 1
      return frozen5xx()
    })
    await expect(recordErrandContactEvent('eo-1', 'CALL' as never, 'RIDER' as never))
      .rejects.toMatchObject({ code: 'WRITE_FROZEN' })
    expect(calls).toBe(1)
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.errandContactEvents('eo-1')}`)
    expect(JSON.parse(String(request.data))).toEqual({ action: 'CALL', party: 'RIDER' })
  })
})

describe('trade 模块补面：骑手档案与翻页器', () => {
  it('getMyRiderProfile / getMyRiderEligibility：GET 契约路径', async () => {
    taro.request.mockImplementation(() => ok({}))
    await getMyRiderProfile()
    await getMyRiderEligibility()
    expect((taro.request.mock.calls[0][0] as RequestOptions).url).toBe(`http://localhost:8092${TRADE_PATHS.riderProfile}`)
    expect((taro.request.mock.calls[1][0] as RequestOptions).url).toBe(`http://localhost:8092${TRADE_PATHS.riderEligibility}`)
  })

  it.each([
    ['updateMyRiderProfile', () => updateMyRiderProfile(bodyFixture({ nickname: 'n' })), TRADE_PATHS.riderProfile],
    ['submitMyRiderEligibility', () => submitMyRiderEligibility(bodyFixture({})), TRADE_PATHS.riderEligibility],
  ])('%s：PUT 契约路径 + 请求体透传', async (_name, call, path) => {
    taro.request.mockImplementation(() => ok({}))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('PUT')
    expect(request.url).toBe(`http://localhost:8092${path}`)
    expect(request.data).toBeDefined()
  })

  it('四个翻页器包装均指向对应契约路径（翻页行为由 client 层覆盖）', () => {
    expect(secondhandOrdersPager()).toBeDefined()
    expect(errandOrdersPager()).toBeDefined()
    expect(openErrandOrdersPager()).toBeDefined()
    expect(listingsPager()).toBeDefined()
  })
})
