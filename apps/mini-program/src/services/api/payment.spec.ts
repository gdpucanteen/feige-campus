/**
 * 小程序 Payment API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { isVirtualPayResult, paymentApi } from './payment'

describe('Payment API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('isVirtualPayResult recognizes only virtual payment payloads', () => {
    expect(isVirtualPayResult({ channel: 'virtual', virtualAmount: 10 })).toBe(true)
    expect(isVirtualPayResult({ channel: 'wechat' })).toBe(false)
    expect(isVirtualPayResult(null)).toBe(false)
    expect(isVirtualPayResult('virtual')).toBe(false)
  })

  it('create 应发起 POST', async () => {
    const params = { appId: 'wx123', bizType: 'RECHARGE' as const, amount: 100 }
    await paymentApi.create(params)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/payment/create',
      method: 'POST',
      data: { ...params },
    })
  })

  it('paymentForSecondHand 应发起 POST 且 bizType=SECONDHAND', async () => {
    await paymentApi.paymentForSecondHand('sh001', 'wx123')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/payment/create',
      method: 'POST',
      data: { appId: 'wx123', bizType: 'SECONDHAND', bizId: 'sh001' },
    })
  })

  it('paymentForSecondHand 默认 appId 为空', async () => {
    await paymentApi.paymentForSecondHand('sh001')
    expect((requestMock.mock.calls[0][0] as { data: { appId: string } }).data.appId).toBe('')
  })

  it('refund 应发起 POST', async () => {
    await paymentApi.refund({ amount: 50, orderNum: 'ORD001' })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/payment/refund',
      method: 'POST',
      data: { amount: 50, orderNum: 'ORD001' },
    })
  })

  it('queryStatus 应携带 orderNum 并跳过缓存（BUG-2修复：轮询不得命中 GET 缓存）', async () => {
    await paymentApi.queryStatus('ORD001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/payment/paySearchStatus',
      params: { orderNum: 'ORD001' },
      skipCache: true,
    })
  })
})
