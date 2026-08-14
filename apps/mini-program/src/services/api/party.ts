/** Party API (PartyController - 13端点) */
import { request, type PageResult } from './core'

/** 组局创建参数 — 字段名与后端 PartyController 契约对齐 */
export interface PartyCreateParams {
  title: string
  kindId?: number | null
  detail?: string
  time?: string
  address?: string
  sexId?: number
  sexType?: string
  payType?: string
  num?: number
  manNum?: number
  womanNum?: number
  images?: string
  schoolId?: number
}

/** 组局详情 — 后端返回字段可能为 partyTitle 或 title，均需兼容 */
export interface PartyVO {
  id: string
  partyTitle?: string
  title?: string
  partyContent?: string
  content?: string
  partyPlace?: string
  place?: string
  partyTime?: string
  partyState?: number
  maxNum?: number
  joinNum?: number
  joined?: boolean
  publisherId?: string
  schoolId?: number
  createTime?: string
  updateTime?: string
}

export const partyApi = {
  create: (data: PartyCreateParams) =>
    request<void>({ url: '/v1/party/create', method: 'POST', data }),
  list: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<PartyVO>>({ url: '/v1/party/list', params }),
  detail: (id: string | number) =>
    request<PartyVO>({ url: `/v1/party/${id}` }),
  join: (id: string) =>
    request<void>({ url: `/v1/party/${id}/join`, method: 'POST' }),
  leave: (id: string) =>
    request<void>({ url: `/v1/party/${id}/leave`, method: 'POST' }),
  kindList: (schoolId?: number) =>
    request<unknown[]>({ url: '/v1/party/kind-list', params: schoolId ? { schoolId } : undefined }),
  applicants: (id: string) =>
    request<unknown[]>({ url: `/v1/party/${id}/applicants` }),
  approve: (id: string, userId: string) =>
    request<void>({ url: `/v1/party/${id}/approve/${userId}`, method: 'POST' }),
  reject: (id: string, userId: string) =>
    request<void>({ url: `/v1/party/${id}/reject/${userId}`, method: 'POST' }),
  updateStatus: (id: string, status: number) =>
    request<void>({ url: `/v1/party/${id}/status`, method: 'PUT', params: { status } }),
  myJoins: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<PartyVO>>({ url: '/v1/party/my-joins', params }),
  myPosts: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<PartyVO>>({ url: '/v1/party/my-posts', params }),
  search: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<PartyVO>>({ url: '/v1/party/search', params }),
  totalPeople: (schoolId?: number) =>
    request<number>({ url: '/v1/party/total-people', params: schoolId ? { schoolId } : undefined }),
}
