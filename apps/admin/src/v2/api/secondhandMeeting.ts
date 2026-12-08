import type { components } from '@api-schema'
import { apiClient } from './client'

type Schemas = components['schemas']
export type SecondhandMeetingPolicy = Schemas['SecondhandMeetingPolicy']
const MEETING_POLICY = '/api/v2/admin/secondhand/meeting-places'

export function getSecondhandMeetingPolicy(): Promise<SecondhandMeetingPolicy> {
  return apiClient.get<SecondhandMeetingPolicy>(MEETING_POLICY, undefined, { skipCache: true })
}

export function saveSecondhandMeetingPolicy(body: Schemas['SecondhandMeetingPolicyRequest']): Promise<SecondhandMeetingPolicy> {
  return apiClient.put<SecondhandMeetingPolicy>(MEETING_POLICY, body, { skipRetry: true })
}
