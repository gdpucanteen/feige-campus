/** TaskOrder API (TaskOrderController - 6端点) */
import { request, type PageResult } from './core'

export const taskOrderApi = {
  create: (data: Record<string, unknown>) =>
    request({ url: '/v1/task-order/create', method: 'POST', data }),
  list: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/task-order/list', params }),
  detail: (orderId: string) =>
    request<unknown>({ url: `/v1/task-order/${orderId}` }),
  apply: (orderId: string) =>
    request<void>({ url: `/v1/task-order/${orderId}/apply`, method: 'POST' }),
  finish: (orderId: string) =>
    request<void>({ url: `/v1/task-order/${orderId}/finish`, method: 'POST' }),
  cancel: (orderId: string) =>
    request<void>({ url: `/v1/task-order/${orderId}/cancel`, method: 'POST' }),
}
