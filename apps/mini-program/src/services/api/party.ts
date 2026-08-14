/** Party API (PartyController - 13端点) */
import { request, type PageResult } from './core'

export const partyApi = {
  create: (data: Record<string, unknown>) =>
    request({ url: '/v1/party/create', method: 'POST', data }),
  list: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/party/list', params }),
  detail: (id: string | number) =>
    request<Record<string, unknown>>({ url: `/v1/party/${id}` }),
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
    request<PageResult<unknown>>({ url: '/v1/party/my-joins', params }),
  myPosts: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/party/my-posts', params }),
  search: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/party/search', params }),
  totalPeople: (schoolId?: number) =>
    request<number>({ url: '/v1/party/total-people', params: schoolId ? { schoolId } : undefined }),
}
