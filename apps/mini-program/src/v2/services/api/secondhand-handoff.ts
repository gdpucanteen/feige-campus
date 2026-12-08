import type { components } from '@api-schema'
import { apiClient, type RequestOptions } from './client'

type Schemas = components['schemas']
export type SecondhandHandoff = Schemas['SecondhandHandoff']

export const HANDOFF_PATHS = {
  status: (id: string) => `/api/v2/secondhand/orders/${id}/handoff`,
  issue: (id: string) => `/api/v2/secondhand/orders/${id}/handoff/issue`,
  revoke: (id: string) => `/api/v2/secondhand/orders/${id}/handoff/revoke`,
  verify: (id: string) => `/api/v2/secondhand/orders/${id}/handoff/verify`,
}

export function getSecondhandHandoff(orderId: string, options: RequestOptions): Promise<SecondhandHandoff> {
  return apiClient.get<SecondhandHandoff>(HANDOFF_PATHS.status(orderId), undefined, { ...options, skipCache: true })
}

export function issueSecondhandHandoff(orderId: string, expectedVersion: number,
                                        options: RequestOptions): Promise<SecondhandHandoff> {
  return apiClient.post<SecondhandHandoff>(HANDOFF_PATHS.issue(orderId),
    { expectedVersion, inspectionAccepted: true } satisfies Schemas['SecondhandHandoffIssueRequest'],
    { ...options, skipRetry: true })
}

export function revokeSecondhandHandoff(orderId: string, expectedVersion: number,
                                         options: RequestOptions): Promise<SecondhandHandoff> {
  return apiClient.post<SecondhandHandoff>(HANDOFF_PATHS.revoke(orderId),
    { expectedVersion } satisfies Schemas['SecondhandHandoffRevokeRequest'], { ...options, skipRetry: true })
}

export function verifySecondhandHandoff(orderId: string, expectedVersion: number, code: string,
                                         options: RequestOptions): Promise<SecondhandHandoff> {
  return apiClient.post<SecondhandHandoff>(HANDOFF_PATHS.verify(orderId),
    { expectedVersion, code } satisfies Schemas['SecondhandHandoffVerifyRequest'], { ...options, skipRetry: true })
}
