/** Errand API (ErrandController - 8端点) */
import { request, type PageResult } from './core'
import type { ErrandVO } from '@feige/shared-types'

export type { ErrandVO }

export const errandApi = {
  publish: (data: Record<string, string | number | boolean | null>) =>
    request<void>({ url: '/v1/errand/publish', method: 'POST', data }),
  list: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<ErrandVO>>({ url: '/v1/errand/list', params }),
  detail: (id: string) =>
    request<ErrandVO>({ url: `/v1/errand/${id}` }),
  accept: (id: string) =>
    request<void>({ url: `/v1/errand/${id}/accept`, method: 'POST' }),
  finish: (id: string) =>
    request<void>({ url: `/v1/errand/${id}/finish`, method: 'POST' }),
  cancel: (id: string) =>
    request<void>({ url: `/v1/errand/${id}/cancel`, method: 'POST' }),
  myOrders: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/errand/my', params }),
  appeal: (id: string, reason: string) =>
    request<void>({ url: `/v1/errand/${id}/appeal`, method: 'POST', params: { reason } }),
}
