/** TaskOrder API (TaskOrderController - 6端点) */
import { request, type PageResult } from './core'

/** 任务订单创建参数 */
export interface TaskOrderCreateParams {
  orderTitle: string
  orderContent: string
  orderCost?: number
  orderKind?: string
  orderStartPlace?: string
  orderEndPlace?: string
  orderImg?: string
  schoolId?: number
}

export const taskOrderApi = {
  create: (data: TaskOrderCreateParams) =>
    request<void>({ url: '/v1/task-order/create', method: 'POST', data }),
  list: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/task-order/list', params }),
  detail: (orderId: string) =>
    request<Record<string, unknown>>({ url: `/v1/task-order/${orderId}` }),
  apply: (orderId: string) =>
    request<void>({ url: `/v1/task-order/${orderId}/apply`, method: 'POST' }),
  finish: (orderId: string) =>
    request<void>({ url: `/v1/task-order/${orderId}/finish`, method: 'POST' }),
  cancel: (orderId: string) =>
    request<void>({ url: `/v1/task-order/${orderId}/cancel`, method: 'POST' }),
}
