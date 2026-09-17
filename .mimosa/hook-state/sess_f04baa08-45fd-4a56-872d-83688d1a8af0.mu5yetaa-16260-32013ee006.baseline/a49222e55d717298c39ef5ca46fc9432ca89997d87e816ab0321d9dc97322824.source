/** Inform API (InformController - 3端点) */
import { request, type PageResult } from './core'

export const informApi = {
  submit: (data: Record<string, unknown>) =>
    request({ url: '/v1/inform/submit', method: 'POST', data }),
  page: (params: { page?: number; pageSize?: number; schoolId?: number; state?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/inform/page', params: params as Record<string, string | number | boolean | undefined> }),
  handle: (informId: string, state: number) =>
    request<void>({ url: `/v1/inform/${informId}/handle`, method: 'POST', params: { state } }),
}
