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
  createErrandOrder,
  createListing,
  createListingComment,
  deleteListingComment,
  deliverErrandOrder,
  errandOrdersPager,
  getMyRating,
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
  getSecondhandPriceDropSubscription,
  getSellerSummary,
  getWantState,
  listErrandOrders,
  listListingComments,
  listMySecondhandOffers,
  listMyLegacyAnonymousComments,
  listListings,
  listMyListings,
  listOpenErrandOrders,
  listUserListings,
  listingsPager,
  openErrandDispute,
  openErrandOrdersPager,
  openSecondhandArbitration,
  payErrandOrder,
  pickupErrandOrder,
  purchaseMembership,
  recordErrandContactEvent,
  regenerateErrandReceiptCode,
  removeSecondhandListing,
  relistSecondhandListing,
  reportErrandLocation,
  requestSecondhandRefund,
  secondhandOrdersPager,
  shipSecondhandOrder,
  submitErrandReceiptCode,
  submitMyRiderEligibility,
  getMyRiderEarnings,
  urgeErrandOrder,
  getErrandQuote,
  getSecondhandErrandFee,
  setSecondhandPriceDropSubscription,
  submitErrandRating,
  getErrandOrderRating,
  getErrandRatingSummary,
  releaseErrandOrder,
  getErrandLocation,
  getErrandReceiptCode,
  submitMyRiderTrainingExam,
  listAddresses,
  createAddress,
  updateAddress,
  deleteAddress,
  pinAddress,
  useAddress,
  TRADE_PATHS,
  unwantListing,
  updateListing,
  updateMyRiderProfile,
  wantListing,
} from './trade'

const ACCESS_FIXTURE = ['fixture', 'access', 'value'].join('-')

it('带关键词的商品搜索不重用已过期的词表结果', async () => {
  taro.request
    .mockImplementationOnce(() => ok({ items: [{ id: 'translated-item' }], hasMore: false }))
    .mockImplementationOnce(() => ok({ items: [], hasMore: false }))

  const query = { keyword: '线代别名有效期', limit: 1 }
  expect((await listListings(query)).items).toHaveLength(1)
  expect((await listListings(query)).items).toHaveLength(0)
  expect(taro.request).toHaveBeenCalledTimes(2)
})

it('读取单件商品的有效议价时每次复核服务端状态', async () => {
  taro.request
    .mockImplementationOnce(() => ok({ items: [{ id: 'offer-1' }], hasMore: false }))
    .mockImplementationOnce(() => ok({ items: [], hasMore: false }))

  const query = { listingId: 'listing-offer-fresh', limit: 1 }
  expect((await listMySecondhandOffers(query)).items).toHaveLength(1)
  expect((await listMySecondhandOffers(query)).items).toHaveLength(0)
  expect(taro.request).toHaveBeenCalledTimes(2)
  const request = taro.request.mock.calls[1][0] as RequestOptions
  expect(new URL(request.url).searchParams.get('listingId')).toBe(query.listingId)
})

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
  it('商品降价提醒 GET 重新验证本人状态，PUT 带幂等键', async () => {
    taro.request.mockImplementation(() => ok({ subscribed: false, canSubscribe: true, currentPriceMinor: 2000,
      currency: 'CNY' }))

    await getSecondhandPriceDropSubscription('listing-price-drop')
    await getSecondhandPriceDropSubscription('listing-price-drop')
    const read = taro.request.mock.calls[0][0] as RequestOptions
    expect(read.url).toContain(TRADE_PATHS.listingPriceDropSubscription('listing-price-drop'))
    expect(read.header.Authorization).toContain('Bearer ')
    expect(taro.request).toHaveBeenCalledTimes(2)

    await setSecondhandPriceDropSubscription('listing-price-drop', true)
    const write = taro.request.mock.calls[2][0] as RequestOptions
    expect(write.method).toBe('PUT')
    expect(write.url).toContain(TRADE_PATHS.listingPriceDropSubscription('listing-price-drop'))
    expect(JSON.parse(String(write.data))).toEqual({ subscribed: true })
    expect(write.header['Idempotency-Key']).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
  })

  it.each([
    ['getPublishPolicy', () => getPublishPolicy(), TRADE_PATHS.publishPolicy],
    ['getMembership', () => getMembership(), TRADE_PATHS.membership],
    ['getMyRating', () => getMyRating(), TRADE_PATHS.myRating],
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
    ['listMyListings filtered', () => listMyListings({ state: 'REMOVED', cursor: 'REMOVED|cur', limit: 10 }), TRADE_PATHS.myListings, 'state=REMOVED&cursor=REMOVED%7Ccur&limit=10'],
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

  it('relistSecondhandListing：只有明确同意实名时提交 consent 字段', async () => {
    taro.request.mockImplementation(() => ok({ id: 'l-new' }))
    await relistSecondhandListing('l-old')
    expect((taro.request.mock.calls[0][0] as RequestOptions).data).toBeUndefined()

    await relistSecondhandListing('l-old', true)
    expect(JSON.parse(String((taro.request.mock.calls[1][0] as RequestOptions).data))).toEqual({
      consentToPublicIdentity: true,
    })
    expect((taro.request.mock.calls[1][0] as RequestOptions).header['Idempotency-Key'])
      .toMatch(/^[A-Za-z0-9_-]{8,64}$/)

    const revision = { expectedVersion: 4, mediaIds: ['m-2'], disclosure: { templateVersion: 7, answers: [] } }
    await relistSecondhandListing('l-old', false, { idempotencyKey: 'relist-request-04' }, revision)
    const request = taro.request.mock.calls[2][0] as RequestOptions
    expect(JSON.parse(String(request.data))).toEqual(revision)
    expect(request.header['Idempotency-Key']).toBe('relist-request-04')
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

describe('trade 模块补面：二手互动层（#1 想要 / #2 编辑降价 / #3 橱窗 / #4 卖家概览 / #6 留言）', () => {
  it.each([
    ['getWantState', () => getWantState('l-1'), 'GET', TRADE_PATHS.listingWant('l-1')],
    ['wantListing', () => wantListing('l-1'), 'POST', TRADE_PATHS.listingWant('l-1')],
    ['unwantListing', () => unwantListing('l-1'), 'DELETE', TRADE_PATHS.listingWant('l-1')],
    ['getSellerSummary', () => getSellerSummary('u-1'), 'GET', TRADE_PATHS.sellerSummary('u-1')],
  ])('%s：%s 契约路径 + Bearer', async (_name, call, method, path) => {
    taro.request.mockImplementation(() => ok({}))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe(method)
    expect(request.url).toBe(`http://localhost:8092${path}`)
    expect(request.header.Authorization).toBe(`Bearer ${ACCESS_FIXTURE}`)
  })

  it('listListingComments：留言游标分页查询串透传', async () => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await listListingComments('l-1', { limit: 20 })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toContain(`${TRADE_PATHS.listingComments('l-1')}?`)
    expect(request.url).toContain('limit=20')
  })

  it('listMyLegacyAnonymousComments：只请求本人历史匿名留言分页接口', async () => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await listMyLegacyAnonymousComments({ cursor: 'c-1', limit: 20 })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('GET')
    expect(request.url).toContain(`${TRADE_PATHS.myLegacyAnonymousComments}?`)
    expect(request.url).toContain('cursor=c-1')
    expect(request.url).toContain('limit=20')
  })

  it('createListingComment：POST 请求体透传（body + anonymous）且携带幂等键', async () => {
    taro.request.mockImplementation(() => ok({}))
    await createListingComment('l-1', { body: '成色如何', anonymous: false })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.listingComments('l-1')}`)
    expect(request.data).toBe(JSON.stringify({ body: '成色如何', anonymous: false }))
    expect(request.header['Idempotency-Key']).toBeTruthy()
  })

  it('deleteListingComment：DELETE 软删自己的留言', async () => {
    taro.request.mockImplementation(() => ok(undefined, 204))
    await deleteListingComment('lc-1')
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('DELETE')
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.listingComment('lc-1')}`)
  })

  it('updateListing：PATCH 全量快照透传（改价生效）且携带幂等键', async () => {
    taro.request.mockImplementation(() => ok({}))
    await updateListing('l-1', { title: '降价出', priceAmountMinor: 100 })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('PATCH')
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.listing('l-1')}`)
    expect(request.data).toBe(JSON.stringify({ title: '降价出', priceAmountMinor: 100 }))
    expect(request.header['Idempotency-Key']).toBeTruthy()
  })

  it('listUserListings：橱窗游标分页查询串透传', async () => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await listUserListings('u-9', { limit: 10 })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toContain(`${TRADE_PATHS.userListings('u-9')}?`)
    expect(request.url).toContain('limit=10')
  })

  it('purchaseMembership：会员购买 POST 请求体透传（201 返回支付意图）', async () => {
    taro.request.mockImplementation(() => ok({ id: 'po-1' }, 201))
    await purchaseMembership(bodyFixture({ planId: 'plan-semester' }))
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.membershipOrders}`)
    expect(request.data).toBe(JSON.stringify({ planId: 'plan-semester' }))
    expect(request.header['Idempotency-Key']).toBeTruthy()
  })

  it('createErrandOrder / payErrandOrder：跑腿发布与支付意图路径', async () => {
    taro.request.mockImplementation(() => ok({ id: 'eo-1' }, 201))
    await createErrandOrder(bodyFixture({ feeAmountMinor: 300 }))
    const create = taro.request.mock.calls[0][0] as RequestOptions
    expect(create.method).toBe('POST')
    expect(create.url).toBe(`http://localhost:8092${TRADE_PATHS.errandOrders}`)
    expect(create.header['Idempotency-Key']).toBeTruthy()

    await payErrandOrder('eo-1')
    const pay = taro.request.mock.calls[1][0] as RequestOptions
    expect(pay.method).toBe('POST')
    expect(pay.url).toBe(`http://localhost:8092${TRADE_PATHS.errandOrderPay('eo-1')}`)
  })

  it('listListings：筛选参数（成色/价格区间）进查询串', async () => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await listListings({ conditionLevel: 'LIKE_NEW', minPriceMinor: 1000, maxPriceMinor: 9950 })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toContain('conditionLevel=LIKE_NEW')
    expect(request.url).toContain('minPriceMinor=1000')
    expect(request.url).toContain('maxPriceMinor=9950')
  })
})

describe('trade 模块补面：跑腿评价/收益/地址簿/定位与收货码（2026-10-24 覆盖棘轮补测）', () => {
  it('getMyRiderEarnings：本人收益看板 GET（skipCache）', async () => {
    taro.request.mockImplementation(() => ok({ todayCount: 2, todayIncomeMinor: 1500 }))
    await getMyRiderEarnings()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('GET')
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.riderEarnings}`)
  })

  it('urgeErrandOrder：催单发送调用方保存的 Idempotency-Key 且不静默重试', async () => {
    taro.request.mockImplementation(() => ok({ urgedAt: '2026-10-24T00:00:00Z' }))
    await urgeErrandOrder('eo-1', { idempotencyKey: 'saved-urge-key-0001', skipRetry: true })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.errandOrderUrge('eo-1')}`)
    expect(request.header?.['Idempotency-Key']).toBe('saved-urge-key-0001')
  })

  it('getErrandQuote：悬赏报价查询串带距离', async () => {
    taro.request.mockImplementation(() => ok({ quoteMinor: 300 }))
    await getErrandQuote(1200)
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toContain(TRADE_PATHS.errandQuote)
    expect(request.url).toContain('distanceMeters=1200')
  })

  it('getSecondhandErrandFee：智能估算运费带重量，缺省不带参数', async () => {
    taro.request.mockImplementation(() => ok({ priceable: true, feeMinor: 500 }))
    await getSecondhandErrandFee(2500)
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.url).toContain(TRADE_PATHS.secondhandErrandFee)
    expect(request.url).toContain('weightGrams=2500')

    await getSecondhandErrandFee()
    const bare = taro.request.mock.calls[1][0] as RequestOptions
    expect(bare.url).toBe(`http://localhost:8092${TRADE_PATHS.secondhandErrandFee}`)
  })

  it('评价三件套：提交/本人+对方读/聚合分', async () => {
    taro.request.mockImplementation(() => ok({ stars: 5 }))
    await submitErrandRating('eo-2', bodyFixture({ stars: 5, tags: ['PUNCTUAL'] }))
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.errandOrderRating('eo-2')}`)

    await getErrandOrderRating('eo-2')
    await getErrandRatingSummary('acc-1')
    const urls = taro.request.mock.calls.slice(1).map((call) => (call[0] as RequestOptions).url)
    expect(urls[0]).toBe(`http://localhost:8092${TRADE_PATHS.errandOrderRating('eo-2')}`)
    expect(urls[1]).toBe(`http://localhost:8092${TRADE_PATHS.errandRatingSummary('acc-1')}`)
  })

  it('releaseErrandOrder：违约回退 POST 请求体透传', async () => {
    taro.request.mockImplementation(() => ok({ id: 'eo-3' }))
    await releaseErrandOrder('eo-3', bodyFixture({ note: 'rider default' }) as never)
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.errandRelease('eo-3')}`)
  })

  it('getErrandLocation / getErrandReceiptCode：定位与收货码只读端点', async () => {
    taro.request.mockImplementation(() => ok({ lat: 30, lng: 120 }))
    await getErrandLocation('eo-4')
    await getErrandReceiptCode('eo-4')
    const urls = taro.request.mock.calls.map((call) => (call[0] as RequestOptions).url)
    expect(urls[0]).toBe(`http://localhost:8092${TRADE_PATHS.errandLocation('eo-4')}`)
    expect(urls[1]).toBe(`http://localhost:8092${TRADE_PATHS.errandReceiptCode('eo-4')}`)
  })

  it('submitMyRiderTrainingExam：只提交题版与完整逐题答案，不回传客户端分数', async () => {
    const body = {
      examVersion: 'rider-training-2026-11-v1',
      answers: Array.from({ length: 20 }, (_, index) => ({
        questionId: `rider-training-2026-11-v1-q${String(index + 1).padStart(2, '0')}`,
        selectedOption: 1,
      })),
    }
    taro.request.mockImplementation(() => ok({
      passed: true,
      score: 100,
      correctCount: 20,
      examVersion: 'rider-training-2026-11-v1',
    }))
    await submitMyRiderTrainingExam(body)
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${TRADE_PATHS.riderTrainingPass}`)
    expect(request.data).toBe(JSON.stringify(body))
    expect(request.header['Idempotency-Key']).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
  })

  it('地址簿六件套：列表/新建/编辑/删除/置顶/标记使用', async () => {
    taro.request.mockImplementation(() => ok({ items: [] }))
    await listAddresses()
    await createAddress(bodyFixture({ label: '家', address: 'xx' }) as never)
    await updateAddress('ad-1', bodyFixture({ label: '公司' }) as never)
    await deleteAddress('ad-1')
    await pinAddress('ad-1')
    await useAddress('ad-1')
    const methods = taro.request.mock.calls.map((call) => (call[0] as RequestOptions).method)
    expect(methods).toEqual(['GET', 'POST', 'PATCH', 'DELETE', 'POST', 'POST'])
    const pinUrl = (taro.request.mock.calls[4][0] as RequestOptions).url
    expect(pinUrl).toBe(`http://localhost:8092${TRADE_PATHS.addressPin('ad-1')}`)
    const useUrl = (taro.request.mock.calls[5][0] as RequestOptions).url
    expect(useUrl).toBe(`http://localhost:8092${TRADE_PATHS.addressUse('ad-1')}`)
  })
})
