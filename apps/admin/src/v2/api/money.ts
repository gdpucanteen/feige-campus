/**
 * V2 资金接口（Admin 端）。金额一律 `*Minor` 整数 + `currency`，前端禁止出现浮点运算。
 * 所有写操作（充值/支付/退款/提现）都依赖 Idempotency-Key：客户端生成、重试复用。
 */
import { apiClient, type CursorPage, type QueryParams, type RequestOptions } from './client'
import type { components } from '../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
export type WalletAccount = Schemas['WalletAccount']
export type LedgerEntry = Schemas['LedgerEntry']
export type PaymentOrder = Schemas['PaymentOrder']
export type RefundOrder = Schemas['RefundOrder']
export type WithdrawalOrder = Schemas['WithdrawalOrder']
export type ReconciliationRun = Schemas['ReconciliationRun']

export const MONEY_PATHS = {
  wallet: '/api/v2/wallet',
  topUp: '/api/v2/wallet/top-up',
  ledger: '/api/v2/wallet/ledger',
  payments: '/api/v2/payments',
  payment: (id: string) => `/api/v2/payments/${id}`,
  refund: (id: string) => `/api/v2/payments/${id}/refund`,
  refundDetail: (id: string) => `/api/v2/refunds/${id}`,
  withdrawals: '/api/v2/withdrawals',
  withdrawal: (id: string) => `/api/v2/withdrawals/${id}`,
  reconciliationRun: (date: string) => `/api/v2/reconciliation/runs/${date}`,
} as const

export function getWallet(options?: RequestOptions): Promise<WalletAccount> {
  return apiClient.get<WalletAccount>(MONEY_PATHS.wallet, undefined, options)
}

export function topUp(body: Schemas['TopUpRequest'], options?: RequestOptions): Promise<Schemas['TopUpResult']> {
  return apiClient.post<Schemas['TopUpResult']>(MONEY_PATHS.topUp, body, options)
}

export function listLedger(query: { cursor?: string; limit?: number; category?: string } = {}): Promise<CursorPage<LedgerEntry>> {
  return apiClient.page<LedgerEntry>(MONEY_PATHS.ledger, query as QueryParams)
}

export function listPayments(query: { cursor?: string; limit?: number; status?: string } = {}): Promise<CursorPage<PaymentOrder>> {
  return apiClient.page<PaymentOrder>(MONEY_PATHS.payments, query as QueryParams)
}

export function createPayment(body: Schemas['PaymentCreateRequest'], options?: RequestOptions): Promise<PaymentOrder> {
  return apiClient.post<PaymentOrder>(MONEY_PATHS.payments, body, options)
}

export function getPayment(paymentId: string, options?: RequestOptions): Promise<PaymentOrder> {
  return apiClient.get<PaymentOrder>(MONEY_PATHS.payment(paymentId), undefined, options)
}

export function refundPayment(paymentId: string, body: Schemas['RefundCreateRequest'], options?: RequestOptions): Promise<RefundOrder> {
  // 退款是资金写操作：只允许在收到 retryable=true 时按同一幂等键重试，绝不换 key 重发
  return apiClient.post<RefundOrder>(MONEY_PATHS.refund(paymentId), body, options)
}

export function getRefund(refundId: string, options?: RequestOptions): Promise<RefundOrder> {
  return apiClient.get<RefundOrder>(MONEY_PATHS.refundDetail(refundId), undefined, options)
}

export function listWithdrawals(query: { cursor?: string; limit?: number; status?: string } = {}): Promise<CursorPage<WithdrawalOrder>> {
  return apiClient.page<WithdrawalOrder>(MONEY_PATHS.withdrawals, query as QueryParams)
}

export function createWithdrawal(body: Schemas['WithdrawalCreateRequest'], options?: RequestOptions): Promise<WithdrawalOrder> {
  return apiClient.post<WithdrawalOrder>(MONEY_PATHS.withdrawals, body, options)
}

export function getWithdrawal(withdrawalId: string, options?: RequestOptions): Promise<WithdrawalOrder> {
  return apiClient.get<WithdrawalOrder>(MONEY_PATHS.withdrawal(withdrawalId), undefined, options)
}

export function getReconciliationRun(businessDate: string, query: { channel?: string; topN?: number } = {}, options?: RequestOptions): Promise<ReconciliationRun> {
  return apiClient.get<ReconciliationRun>(MONEY_PATHS.reconciliationRun(businessDate), query as QueryParams, options)
}
