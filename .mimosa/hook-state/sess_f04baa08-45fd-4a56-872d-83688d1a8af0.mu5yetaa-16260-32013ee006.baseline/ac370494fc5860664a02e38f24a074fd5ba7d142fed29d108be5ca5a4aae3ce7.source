/** Admire API (AdmireController - 3端点) */
import { request } from './core'

export const admireApi = {
  like: (targetId: string, isContent = 1) =>
    request<void>({ url: '/v1/admire/like', method: 'POST', params: { targetId, isContent } }),
  dislike: (targetId: string, isContent = 1) =>
    request<void>({ url: '/v1/admire/dislike', method: 'POST', params: { targetId, isContent } }),
  check: (targetId: string, isContent = 1) =>
    request<boolean>({ url: '/v1/admire/check', params: { targetId, isContent } }),
}
