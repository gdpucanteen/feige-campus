/** Rating API (RatingController - 9端点) */
import { request } from './core'

export const ratingApi = {
  categoryList: (schoolId: number) =>
    request<unknown[]>({ url: '/v1/rating/category/list', params: { schoolId } }),
  categoryCreate: (data: Record<string, unknown>) =>
    request({ url: '/v1/rating/category/create', method: 'POST', data }),
  categoryDelete: (categoryId: string) =>
    request<void>({ url: `/v1/rating/category/delete/${categoryId}`, method: 'DELETE' }),
  objectList: (params: { schoolId: number; categoryId?: number; keyword?: string; searchType?: string }) =>
    request<unknown[]>({ url: '/v1/rating/object/list', params: params as Record<string, string | number | boolean | undefined> }),
  objectDetail: (objectId: number) =>
    request<unknown>({ url: `/v1/rating/object/${objectId}` }),
  objectCreate: (data: Record<string, unknown>) =>
    request({ url: '/v1/rating/object/create', method: 'POST', data }),
  score: (data: Record<string, unknown>) =>
    request({ url: '/v1/rating/score', method: 'POST', data }),
  scoreList: (objectId: number) =>
    request<unknown[]>({ url: '/v1/rating/score/list', params: { objectId } }),
  scoreLike: (ratingId: number) =>
    request<void>({ url: `/v1/rating/score/${ratingId}/like`, method: 'POST' }),
}
