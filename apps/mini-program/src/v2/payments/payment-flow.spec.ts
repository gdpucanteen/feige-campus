import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { PaymentOrder } from '../services/api/money'
import {
  cashierParamsOf,
  resetPaymentFlowCache,
  runPaymentFlow,
  type CashierParams,
} from './payment-flow'

const { taro, moneyApi } = vi.hoisted(() => ({
  taro: { requestPayment: vi.fn(), getStorageSync: vi.fn(), setStorageSync: vi.fn() },
  moneyApi: { getPayment: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../services/api/identity', () => ({ me: async () => ({ userId: 'payer', tenantId: 'school' }) }))
vi.mock('../services/api/money', () => moneyApi)

const CASHIER: CashierParams = {
  timeStamp: '1730000000',
  nonceStr: 'n-1',
  package: 'prepay_id=wx123',
  signType: 'MD5',
  paySign: 'sign-abc',
}

function order(overrides: Record<string, unknown> = {}): PaymentOrder {
  return {
    id: 'pay-1',
    bizType: 'SECONDHAND',
    bizId: 'biz-1',
    amountMinor: 1000,
    currency: 'CNY',
    channel: 'WECHAT',
    status: 'PAYING',
    createdAt: '2026-10-31T00:00:00Z',
    ...overrides,
  } as unknown as PaymentOrder
}

beforeEach(() => {
  const store = new Map<string, string>()
  taro.getStorageSync.mockImplementation(key => store.get(key))
  taro.setStorageSync.mockImplementation((key, value) => store.set(key, value))
  vi.clearAllMocks()
  resetPaymentFlowCache()
  taro.requestPayment.mockResolvedValue(undefined)
})

describe('payment-flow', () => {
  it('首响无收银台参数：轮询到 AUTHORIZED 后调起 requestPayment', async () => {
    moneyApi.getPayment.mockResolvedValueOnce(order({ status: 'PAYING', gatewayParams: CASHIER })).mockResolvedValueOnce(order({ status: 'SUCCEEDED' }))

    const result = await runPaymentFlow({
      bizKey: 'secondhand:o-1',
      createIntent: async () => ({ paymentId: 'pay-1', status: 'PAYING' }),
      sleep: async () => undefined,
      now: () => 0,
    })

    expect(result.outcome).toBe('paid')
    expect(moneyApi.getPayment).toHaveBeenCalledWith('pay-1', { skipCache: true })
    expect(taro.requestPayment).toHaveBeenCalledWith(CASHIER)
  })

  it('同一业务键复用同一支付意图：第二次点击不重复建单', async () => {
    const createIntent = vi.fn(async () => ({ paymentId: 'pay-1', status: 'PAYING' }))
    const first = await runPaymentFlow({
      bizKey: 'secondhand:o-2',
      createIntent,
      lookup: async () => order({ status: 'PAYING' }),
      timeoutMs: 0,
      sleep: async () => undefined,
      now: () => 0,
    })
    expect(first.outcome).toBe('pending')

    moneyApi.getPayment.mockResolvedValueOnce(order({ status: 'PAYING', gatewayParams: CASHIER })).mockResolvedValueOnce(order({ status: 'SUCCEEDED' }))
    const second = await runPaymentFlow({
      bizKey: 'secondhand:o-2',
      createIntent,
      sleep: async () => undefined,
      now: () => 0,
    })
    expect(second.outcome).toBe('paid')
    expect(createIntent).toHaveBeenCalledTimes(1)
  })

  it('H5：不伪造调起，只返回意图已创建', async () => {
    const result = await runPaymentFlow({
      bizKey: 'wallet:1000',
      h5: true,
      createIntent: async () => ({ paymentId: 'pay-1', status: 'PAYING', gatewayParams: { ...CASHIER } }),
    })
    expect(result.outcome).toBe('intent-only')
    expect(taro.requestPayment).not.toHaveBeenCalled()
  })

  it('用户取消：返回 cancelled，不抛错', async () => {
    taro.requestPayment.mockRejectedValueOnce(new Error('requestPayment:fail cancel'))
    const result = await runPaymentFlow({
      bizKey: 'membership:MONTHLY',
      createIntent: async () => ({ paymentId: 'pay-1', status: 'PAYING', gatewayParams: { ...CASHIER } }),
    })
    expect(result.outcome).toBe('cancelled')
  })

  it('收银台参数不完整/签名类型非法：不调起、不轮询，如实回落', async () => {
    const result = await runPaymentFlow({
      bizKey: 'wallet-invalid',
      createIntent: async () => ({
        paymentId: 'pay-1',
        status: 'PAYING',
        gatewayParams: { ...CASHIER, signType: 'RSA2' },
      }),
    })
    expect(result.outcome).toBe('intent-only')
    expect(taro.requestPayment).not.toHaveBeenCalled()
    expect(moneyApi.getPayment).not.toHaveBeenCalled()
  })

  it('轮询超时：返回 pending，不伪装成功', async () => {
    moneyApi.getPayment.mockResolvedValue(order({ status: 'PAYING' }))
    let clock = 0
    const result = await runPaymentFlow({
      bizKey: 'errand:e-1',
      createIntent: async () => ({ paymentId: 'pay-1', status: 'PAYING' }),
      lookup: () => moneyApi.getPayment('pay-1') as Promise<PaymentOrder>,
      timeoutMs: 20_000,
      sleep: async () => { clock += 10_000 },
      now: () => clock,
    })
    expect(result.outcome).toBe('pending')
    expect(taro.requestPayment).not.toHaveBeenCalled()
  })

  it('cashierParamsOf 只接受五要素齐备且签名类型合法', () => {
    expect(cashierParamsOf({ ...CASHIER })).toEqual(CASHIER)
    expect(cashierParamsOf({ ...CASHIER, paySign: '' })).toBeNull()
    expect(cashierParamsOf({ ...CASHIER, signType: 'MD2' })).toBeNull()
  })
})
