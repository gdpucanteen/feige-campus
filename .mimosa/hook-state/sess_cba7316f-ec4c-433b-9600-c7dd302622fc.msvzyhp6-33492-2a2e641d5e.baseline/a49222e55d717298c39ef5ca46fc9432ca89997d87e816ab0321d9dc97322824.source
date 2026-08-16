/** Inform API (InformController - 3端点) */
import { request, type PageResult } from './core'

/** 举报提交参数 — 字段名与调用方对齐 */
export interface InformSubmitParams {
  targetId?: string
  type?: number
  description?: string
  contentId?: string
  informType?: number
  informReason?: string
  images?: string
  schoolId?: number
}

export const informApi = {
  submit: (data: InformSubmitParams) =>
    request<void>({ url: '/v1/inform/submit', method: 'POST', data }),
  page: (params: { page?: number; pageSize?: number; schoolId?: number; state?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/inform/page', params: params as Record<string, string | number | boolean | undefined> }),
  handle: (informId: string, state: number) =>
    request<void>({ url: `/v1/inform/${informId}/handle`, method: 'POST', params: { state } }),
}
