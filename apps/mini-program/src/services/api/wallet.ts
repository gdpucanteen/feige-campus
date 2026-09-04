/** Wallet API (WalletController - 4端点) */
// M2修复: 小程序新增钱包 API，对接后端提现/余额/流水接口
import { request, type PageResult } from './core'

export const walletApi = {
  balance: () =>
    request<number>({ url: '/v1/wallet/balance' }),
  withdraw: (amount: number, description?: string) =>
    request<{ id: string; amount: number; state: number }>({ url: '/v1/wallet/withdraw', method: 'POST', data: { amount, description } }),
  records: (page = 1, pageSize = 10) =>
    request<PageResult<unknown>>({ url: '/v1/wallet/records', params: { page, pageSize } }),
  incomeTotal: () =>
    request<number>({ url: '/v1/wallet/income-total' }),
  profitRanking: (params?: { schoolId?: number; page?: number; pageSize?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/wallet/profit-ranking', params: params as Record<string, string | number | boolean | undefined> | undefined }),
}
