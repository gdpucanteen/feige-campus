/**
 * V2 资金接口（小程序端）。
 * 金额一律 `*Minor` 整数 + `currency`：前端不做浮点运算、不做元/分换算之外的加工。
 * 支付类写操作只在服务端返回 retryable=true 时按**同一幂等键**重试，绝不换 key 重发（防重复扣款）。
 */
import { apiClient, type CursorPage, type CursorPager, type QueryParams, type RequestOptions } from './client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
export type WalletAccount = Schemas['WalletAccount']
export type LedgerEntry = Schemas['LedgerEntry']
export type PaymentOrder = Schemas['PaymentOrder']
export type RefundOrder = Schemas['RefundOrder']
export type WithdrawalOrder = Schemas['WithdrawalOrder']
export type WithdrawalCapability = Schemas['WithdrawalCapability']

export const MONEY_PATHS = {
  wallet: '/api/v2/wallet',
  topUp: '/api/v2/wallet/top-up',
  ledger: '/api/v2/wallet/ledger',
  payments: '/api/v2/payments',
  payment: (id: string) => `/api/v2/payments/${id}`,
  refund: (id: string) => `/api/v2/payments/${id}/refund`,
  latestRefund: (id: string) => `/api/v2/payments/${id}/refunds/latest`,
  refundDetail: (id: string) => `/api/v2/refunds/${id}`,
  withdrawals: '/api/v2/withdrawals',
  withdrawalCapability: '/api/v2/withdrawals/capability',
  withdrawal: (id: string) => `/api/v2/withdrawals/${id}`,
} as const

export function getWallet(options?: RequestOptions): Promise<WalletAccount> {
  return apiClient.get<WalletAccount>(MONEY_PATHS.wallet, undefined, options)
}

export function topUp(body: Schemas['TopUpRequest'], options?: RequestOptions): Promise<Schemas['TopUpResult']> {
  return apiClient.post<Schemas['TopUpResult']>(MONEY_PATHS.topUp, body, options)
}

export function ledgerPager(query: { cursor?: string; limit?: number; category?: Schemas['LedgerCategory'] } = {}): CursorPager<LedgerEntry> {
  return apiClient.pager<LedgerEntry>(MONEY_PATHS.ledger, query as QueryParams)
}

export function listLedger(query: { cursor?: string; limit?: number; category?: Schemas['LedgerCategory'] } = {}): Promise<CursorPage<LedgerEntry>> {
  return apiClient.page<LedgerEntry>(MONEY_PATHS.ledger, query as QueryParams)
}

export function listPayments(query: { cursor?: string; limit?: number; status?: Schemas['PaymentStatus'] } = {}): Promise<CursorPage<PaymentOrder>> {
  return apiClient.page<PaymentOrder>(MONEY_PATHS.payments, query as QueryParams)
}

export function getPayment(paymentId: string, options?: RequestOptions): Promise<PaymentOrder> {
  return apiClient.get<PaymentOrder>(MONEY_PATHS.payment(paymentId), undefined, options)
}

export function refundPayment(paymentId: string, body: Schemas['RefundCreateRequest'], options?: RequestOptions): Promise<RefundOrder> {
  return apiClient.post<RefundOrder>(MONEY_PATHS.refund(paymentId), body, { skipRetry: true, ...options })
}

export function getLatestRefund(paymentId: string, options?: RequestOptions): Promise<RefundOrder | null> {
  return apiClient.get<RefundOrder | undefined>(MONEY_PATHS.latestRefund(paymentId), undefined, { skipCache: true, ...options })
    .then((refund) => refund ?? null)
}

export function getRefund(refundId: string, options?: RequestOptions): Promise<RefundOrder> {
  return apiClient.get<RefundOrder>(MONEY_PATHS.refundDetail(refundId), undefined, options)
}

export function listWithdrawals(query: { cursor?: string; limit?: number; status?: Schemas['WithdrawalStatus'] } = {}): Promise<CursorPage<WithdrawalOrder>> {
  return apiClient.page<WithdrawalOrder>(MONEY_PATHS.withdrawals, query as QueryParams)
}

/** 我的提现单游标翻页器（与 ledgerPager 同形）。 */
export function withdrawalsPager(query: { cursor?: string; limit?: number; status?: Schemas['WithdrawalStatus'] } = {}): CursorPager<WithdrawalOrder> {
  return apiClient.pager<WithdrawalOrder>(MONEY_PATHS.withdrawals, query as QueryParams)
}

export function getWithdrawal(withdrawalId: string, options?: RequestOptions): Promise<WithdrawalOrder> {
  return apiClient.get<WithdrawalOrder>(MONEY_PATHS.withdrawal(withdrawalId), undefined, options)
}

/**
 * 自助提现能力（GET /api/v2/withdrawals/capability）：前端进入页面先读，
 * enabled=false 时入口前置禁用并展示原因，避免用户填完金额后才收到 503。
 */
export function getWithdrawalCapability(options?: RequestOptions): Promise<WithdrawalCapability> {
  return apiClient.get<WithdrawalCapability>(MONEY_PATHS.withdrawalCapability, undefined, options)
}

/**
 * 发起提现申请（POST /api/v2/withdrawals）。
 *
 * 渠道未接通时服务端 fail-closed 返回 503 CAPABILITY_NOT_CONFIGURED（绝不假装成功、
 * 也不冻结余额）；余额不足是 409 WITHDRAW_INSUFFICIENT_BALANCE。写操作 skipRetry——
 * 幂等键由 client 自动生成并在重试间复用，业务上不自动重发。
 */
export function createWithdrawal(body: Schemas['WithdrawalCreateRequest'], options?: RequestOptions): Promise<WithdrawalOrder> {
  return apiClient.post<WithdrawalOrder>(MONEY_PATHS.withdrawals, body, { skipRetry: true, ...options })
}
