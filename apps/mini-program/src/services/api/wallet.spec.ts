/**
 * 小程序 Wallet API 单元测试
 * 覆盖余额查询、提现、流水记录、收益排行
 * M2修复: 小程序新增钱包 API
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { walletApi } from './wallet'

describe('Wallet API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('balance 应发起 GET 余额查询', async () => {
    await walletApi.balance()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/wallet/balance',
    })
  })

  it('withdraw 应携带 amount 与 description 作为 POST body', async () => {
    await walletApi.withdraw(100, '提现到微信')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/wallet/withdraw',
      method: 'POST',
      data: { amount: 100, description: '提现到微信' },
    })
  })

  it('withdraw 不传 description 时应为 undefined', async () => {
    await walletApi.withdraw(50)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/wallet/withdraw',
      method: 'POST',
      data: { amount: 50, description: undefined },
    })
  })

  it('records 应携带默认分页参数', async () => {
    await walletApi.records()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/wallet/records',
      params: { page: 1, pageSize: 10 },
    })
  })

  it('records 应支持自定义分页', async () => {
    await walletApi.records(3, 20)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/wallet/records',
      params: { page: 3, pageSize: 20 },
    })
  })

  it('incomeTotal calls the aggregate endpoint', async () => {
    await walletApi.incomeTotal()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/wallet/income-total',
    })
  })

  it('profitRanking 无参数时 params 应为 undefined', async () => {
    await walletApi.profitRanking()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/wallet/profit-ranking',
      params: undefined,
    })
  })

  it('profitRanking 应支持 schoolId 参数', async () => {
    await walletApi.profitRanking({ schoolId: 1 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/wallet/profit-ranking',
      params: { schoolId: 1 },
    })
  })

  it('profitRanking 应支持完整参数', async () => {
    await walletApi.profitRanking({ schoolId: 1, page: 2, pageSize: 15 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/wallet/profit-ranking',
      params: { schoolId: 1, page: 2, pageSize: 15 },
    })
  })
})
