import type { components } from '@api-schema'
import { apiClient } from './client'

type Schemas = components['schemas']
export type SecondhandCampaignHeader = Schemas['SecondhandCampaignHeader']
export type SecondhandCampaign = Schemas['SecondhandCampaign']
export type SecondhandCampaignReminderState = Schemas['SecondhandCampaignReminderState']

export function listSecondhandCampaigns(): Promise<SecondhandCampaignHeader[]> {
  return apiClient.get<SecondhandCampaignHeader[]>('/api/v2/secondhand/campaigns', undefined, { skipCache: true })
}

export function listSubscribableSecondhandCampaigns(): Promise<SecondhandCampaignHeader[]> {
  return apiClient.get<SecondhandCampaignHeader[]>('/api/v2/secondhand/campaigns/subscribable', undefined,
    { skipCache: true })
}

export function getSecondhandCampaign(campaignKey: string): Promise<SecondhandCampaign> {
  return apiClient.get<SecondhandCampaign>(`/api/v2/secondhand/campaigns/${encodeURIComponent(campaignKey)}`,
    undefined, { skipCache: true })
}

export function getSecondhandCampaignReminderState(campaignKey: string): Promise<SecondhandCampaignReminderState> {
  return apiClient.get<SecondhandCampaignReminderState>(
    `/api/v2/secondhand/campaigns/${encodeURIComponent(campaignKey)}/subscription`, undefined, { skipCache: true })
}

export function subscribeSecondhandCampaign(campaignKey: string): Promise<SecondhandCampaignReminderState> {
  return apiClient.put<SecondhandCampaignReminderState>(
    `/api/v2/secondhand/campaigns/${encodeURIComponent(campaignKey)}/subscription`)
}

export function cancelSecondhandCampaignSubscription(campaignKey: string): Promise<SecondhandCampaignReminderState> {
  return apiClient.del<SecondhandCampaignReminderState>(
    `/api/v2/secondhand/campaigns/${encodeURIComponent(campaignKey)}/subscription`)
}
