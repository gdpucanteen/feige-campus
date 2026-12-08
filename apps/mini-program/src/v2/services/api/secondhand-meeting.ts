import type { components } from '@api-schema'
import { apiClient, type RequestOptions } from './client'

type Schemas = components['schemas']
export type SecondhandMeetingSelection = Schemas['SecondhandMeetingSelection']
export type SecondhandMeetingDirectory = Schemas['SecondhandMeetingDirectory']
export type SecondhandMeetingSlots = Schemas['SecondhandMeetingSlots']
export type SecondhandOrderMeeting = Schemas['SecondhandOrderMeeting']

export const MEETING_PATHS = {
  directory: '/api/v2/secondhand/meeting-places',
  slots: (code: string) => `/api/v2/secondhand/meeting-places/${code}/slots`,
  order: (id: string) => `/api/v2/secondhand/orders/${id}/meeting`,
}

export function listSecondhandMeetingPlaces(options: RequestOptions): Promise<SecondhandMeetingDirectory> {
  return apiClient.get<SecondhandMeetingDirectory>(MEETING_PATHS.directory, undefined, { ...options, skipCache: true })
}

export function listSecondhandMeetingSlots(code: string, options: RequestOptions): Promise<SecondhandMeetingSlots> {
  return apiClient.get<SecondhandMeetingSlots>(MEETING_PATHS.slots(code), undefined, { ...options, skipCache: true })
}

export function getSecondhandOrderMeeting(orderId: string, options: RequestOptions): Promise<SecondhandOrderMeeting> {
  return apiClient.get<SecondhandOrderMeeting>(MEETING_PATHS.order(orderId), undefined, { ...options, skipCache: true })
}
