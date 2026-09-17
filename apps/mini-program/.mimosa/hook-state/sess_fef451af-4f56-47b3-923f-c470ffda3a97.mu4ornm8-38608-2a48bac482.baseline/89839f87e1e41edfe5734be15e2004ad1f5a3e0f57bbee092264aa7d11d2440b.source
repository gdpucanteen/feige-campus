/** Admire API (AdmireController - 3端点) */
import { request } from './core'

export const admireApi = {
  like: (targetId: string, isContent = 1) =>
    request<void>({ url: '/v1/admire/like', method: 'POST', params: { targetId, isContent } }),
}
