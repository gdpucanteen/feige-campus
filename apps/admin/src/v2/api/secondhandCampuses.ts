import type { components } from '@api-schema'
import { apiClient, type RequestOptions } from './client'

type Schemas = components['schemas']
export type SecondhandCampus = Schemas['SecondhandCampus']
export type CampusDirectory = Schemas['SecondhandCampusDirectory']
export type CampusDirectoryUpdate = Schemas['SecondhandCampusDirectoryUpdate']

const DIRECTORY_PATH = '/api/v2/admin/secondhand/campuses'

export function getSecondhandCampuses(options?: RequestOptions): Promise<CampusDirectory> {
  return apiClient.get<CampusDirectory>(DIRECTORY_PATH, undefined, { skipCache: true, ...options })
}

export function saveSecondhandCampuses(body: CampusDirectoryUpdate, options?: RequestOptions): Promise<CampusDirectory> {
  return apiClient.put<CampusDirectory>(DIRECTORY_PATH, body, { skipRetry: true, ...options })
}
