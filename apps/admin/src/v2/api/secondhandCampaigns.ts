import type { components, operations } from '@api-schema'
import { apiClient, type CursorPage } from './client'

type Schemas = components['schemas']
export type SecondhandCampaignConfig = Schemas['SecondhandCampaignConfig']
export type SecondhandCampaign = Schemas['SecondhandCampaign']
export type SecondhandCampaignSubsidyBudgetSummary = Schemas['SecondhandCampaignSubsidyBudgetSummary']
export type CampaignListingCandidate = Schemas['SecondhandListing']

type CandidateQuery = Pick<NonNullable<operations['listSecondhandListings']['parameters']['query']>, 'keyword' | 'cursor' | 'limit' | 'campusId'>

export function listCampaignListingCandidates(query: CandidateQuery): Promise<CursorPage<CampaignListingCandidate>> {
  return apiClient.page<CampaignListingCandidate>('/api/v2/secondhand/listings', query, { skipCache: true })
}

export function previewSecondhandCampaigns(body: Schemas['SecondhandCampaignPreviewRequest']): Promise<SecondhandCampaign[]> {
  return apiClient.post<SecondhandCampaign[]>('/api/v2/admin/secondhand/campaigns/preview', body)
}
