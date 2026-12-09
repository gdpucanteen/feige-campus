import type { components } from '@api-schema'
import { apiClient, type RequestOptions } from './client'

type Schemas = components['schemas']
export type StatementChannel = Schemas['AdminMerchantStatementChannel']
export type StatementRoute = Schemas['AdminMerchantStatementRoute']
export type StatementDay = Schemas['AdminMerchantStatementDay']
export type StatementPolicyRequest = Schemas['AdminMerchantStatementPolicyRequest']

export const STATEMENT_PATHS = {
  routes: '/api/v2/admin/funds/merchant-statements',
  days: (channel: StatementChannel) => `/api/v2/admin/funds/merchant-statements/${channel}`,
  policy: (channel: StatementChannel) => `/api/v2/admin/funds/merchant-statements/${channel}/policy`,
}

export function listStatementRoutes() {
  return apiClient.get<{ items: StatementRoute[] }>(STATEMENT_PATHS.routes, undefined, { skipCache: true })
    .then(result => result.items)
}

export function listStatementDays(channel: StatementChannel, from: string, to: string) {
  return apiClient.get<{ items: StatementDay[] }>(STATEMENT_PATHS.days(channel), { from, to }, { skipCache: true })
    .then(result => result.items)
}

export function saveStatementPolicy(channel: StatementChannel, policy: StatementPolicyRequest, options?: RequestOptions) {
  return apiClient.put<StatementRoute>(STATEMENT_PATHS.policy(channel), policy, { skipRetry: true, ...options })
}
