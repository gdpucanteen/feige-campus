/** Rating API (RatingController - 9端点) */
import { request } from './core'

/** 评分分类创建参数 */
export interface RatingCategoryCreateParams {
  categoryName: string
  schoolId: number
  sort?: number
}

/** 评分对象创建参数 — 兼容课表评价/通用评分场景 */
export interface RatingObjectCreateParams {
  objectName: string
  schoolId: number
  categoryId?: number
  teacher?: string
  coverUrl?: string
  description?: string
}

/** 评分参数 — 兼容 score/scores 两种字段名 */
export interface RatingScoreParams {
  objectId: number
  score?: number
  scores?: number | number[] | Array<{ dimension: string; score: number; comment: string }>
  comment?: string
}

export interface RatingObjectListResult {
  list: unknown[]
  total: number
}

export const ratingApi = {
  categoryList: (schoolId: number) =>
    request<unknown[]>({ url: '/v1/rating/category/list', params: { schoolId } }),
  categoryCreate: (data: RatingCategoryCreateParams) =>
    request<void>({ url: '/v1/rating/category/create', method: 'POST', data }),
  categoryDelete: (categoryId: string) =>
    request<void>({ url: `/v1/rating/category/delete/${categoryId}`, method: 'DELETE' }),
  objectList: (params: { schoolId: number; categoryId?: number; keyword?: string; searchType?: string; page?: number; pageSize?: number }) =>
    request<RatingObjectListResult>({ url: '/v1/rating/object/list', params: params as Record<string, string | number | boolean | undefined> }),
  objectDetail: (objectId: number) =>
    request<Record<string, unknown>>({ url: `/v1/rating/object/${objectId}` }),
  objectCreate: (data: RatingObjectCreateParams) =>
    request<{ objectId?: number; id?: number }>({ url: '/v1/rating/object/create', method: 'POST', data }),
  score: (data: RatingScoreParams) =>
    request<void>({ url: '/v1/rating/score', method: 'POST', data }),
  scoreList: (objectId: number) =>
    request<unknown[]>({ url: '/v1/rating/score/list', params: { objectId } }),
  scoreLike: (ratingId: number) =>
    request<void>({ url: `/v1/rating/score/${ratingId}/like`, method: 'POST' }),
}
