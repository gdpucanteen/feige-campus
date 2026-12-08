import type { components } from '@api-schema'
import { apiClient, type RequestOptions } from './client'

type Schemas = components['schemas']
export type SecondhandMeetingNegotiationHistory = Schemas['SecondhandMeetingNegotiationHistory']
export type SecondhandMeetingProposalRequest = Schemas['SecondhandMeetingProposalRequest']
export type SecondhandMeetingDecisionRequest = Schemas['SecondhandMeetingDecisionRequest']

export const NEGOTIATION_PATHS = {
  history: (id: string) => `/api/v2/secondhand/orders/${id}/meeting/negotiations`,
  propose: (id: string) => `/api/v2/secondhand/orders/${id}/meeting/proposals`,
  decision: (id: string) => `/api/v2/secondhand/orders/${id}/meeting/decision`,
}

export function getSecondhandMeetingNegotiations(orderId: string, options: RequestOptions): Promise<SecondhandMeetingNegotiationHistory> {
  return apiClient.get<SecondhandMeetingNegotiationHistory>(NEGOTIATION_PATHS.history(orderId), undefined,
    { ...options, skipCache: true })
}

export function proposeSecondhandMeetingChange(orderId: string, body: SecondhandMeetingProposalRequest,
  options: RequestOptions): Promise<SecondhandMeetingNegotiationHistory> {
  return apiClient.post<SecondhandMeetingNegotiationHistory>(NEGOTIATION_PATHS.propose(orderId), body,
    { ...options, skipRetry: true })
}

export function decideSecondhandMeetingChange(orderId: string, body: SecondhandMeetingDecisionRequest,
  options: RequestOptions): Promise<SecondhandMeetingNegotiationHistory> {
  return apiClient.post<SecondhandMeetingNegotiationHistory>(NEGOTIATION_PATHS.decision(orderId), body,
    { ...options, skipRetry: true })
}
