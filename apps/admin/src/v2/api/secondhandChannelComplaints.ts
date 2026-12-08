import type { components, operations } from '@api-schema'
import { apiClient, type CursorPage } from './client'

type Schemas = components['schemas']
type ListQuery = operations['adminListSecondhandChannelComplaints']['parameters']['query']
type AssigneeQuery = operations['adminListSecondhandChannelComplaintAssignees']['parameters']['query']
type PolicyQuery = operations['adminGetSecondhandChannelComplaintPolicy']['parameters']['query']

export type SecondhandChannelComplaint = Schemas['AdminSecondhandChannelComplaint']
export type SecondhandChannelComplaintRegister = Schemas['SecondhandChannelComplaintRegister']
export type SecondhandChannelComplaintUpdate = Schemas['SecondhandChannelComplaintUpdate']
export type ComplaintAssignee = Schemas['SecondhandChannelComplaintAssigneePage']['items'][number]
export type SecondhandChannelComplaintPolicy = Schemas['SecondhandChannelComplaintPolicyView']
export type SecondhandChannelComplaintPolicyUpdate = Schemas['SecondhandChannelComplaintPolicyUpdate']

export function listSecondhandChannelComplaints(query: ListQuery = {}): Promise<CursorPage<SecondhandChannelComplaint>> {
  return apiClient.page<SecondhandChannelComplaint>('/api/v2/admin/secondhand/channel-complaints', query, { skipCache: true })
}

export function getSecondhandChannelComplaint(id: string): Promise<SecondhandChannelComplaint> {
  return apiClient.get<SecondhandChannelComplaint>(`/api/v2/admin/secondhand/channel-complaints/${encodeURIComponent(id)}`, undefined, { skipCache: true })
}

export function listSecondhandChannelComplaintAssignees(query: AssigneeQuery = {}): Promise<CursorPage<ComplaintAssignee>> {
  return apiClient.page<ComplaintAssignee>('/api/v2/admin/secondhand/channel-complaints/assignees', query, { skipCache: true })
}

export function getSecondhandChannelComplaintPolicy(query: PolicyQuery = {}): Promise<SecondhandChannelComplaintPolicy> {
  return apiClient.get<SecondhandChannelComplaintPolicy>('/api/v2/admin/secondhand/channel-complaints/policy', query,
    { skipCache: true })
}

export function updateSecondhandChannelComplaintPolicy(body: SecondhandChannelComplaintPolicyUpdate): Promise<SecondhandChannelComplaintPolicy> {
  return apiClient.put<SecondhandChannelComplaintPolicy>('/api/v2/admin/secondhand/channel-complaints/policy', body,
    { skipRetry: true })
}

export function registerSecondhandChannelComplaint(body: SecondhandChannelComplaintRegister): Promise<SecondhandChannelComplaint> {
  return apiClient.post<SecondhandChannelComplaint>('/api/v2/admin/secondhand/channel-complaints', body)
}

export function updateSecondhandChannelComplaint(id: string, body: SecondhandChannelComplaintUpdate): Promise<SecondhandChannelComplaint> {
  return apiClient.put<SecondhandChannelComplaint>(`/api/v2/admin/secondhand/channel-complaints/${encodeURIComponent(id)}`, body)
}
