/**
 * V2 用户成长体系（小程序端）：积分 / 等级 / 签到 / 好评率。
 * 路径与契约 /api/v2/me/* 一一对应；学校上下文由服务端从 token 得出。
 *
 * 信用分体系（user_credit 表）已下线，替换为"好评率 = 收到的好评数 / 评价总数"。
 */
import { apiClient, type RequestOptions } from './client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
export type MyGrowthPoints = Schemas['MyGrowthPoints']
export type PointsLogEntry = Schemas['PointsLogEntry']
export type PointsLogPage = Schemas['PointsLogPage']
export type SignInResult = Schemas['SignInResult']

/**
 * 用户好评率聚合（本人视角）= 契约 Schemas['UserRating']（V115 起替代信用分）。
 *  - positiveCount 好评条数；totalCount 评价总条数；
 *  - rate 好评率 0-100 刻度（double）；totalCount=0 时 rate=0，前端显示"暂无评价"而非 0%；
 *  - rating 后端预格式化中文串（"90%" / "暂无评价"），前端按 i18n 用 rate/totalCount 渲染。
 */
export type UserRatingSummary = Schemas['UserRating']

export const GROWTH_PATHS = {
  points: '/api/v2/me/points',
  pointsLog: '/api/v2/me/points/log',
  signIn: '/api/v2/me/sign-in',
  // 好评率聚合（信用分端点 /me/credit 已随 user_credit 表下线）。
  myRating: '/api/v2/me/rating',
} as const

/** 我的积分与等级。 */
export function getMyPoints(options?: RequestOptions): Promise<MyGrowthPoints> {
  return apiClient.get<MyGrowthPoints>(GROWTH_PATHS.points, undefined, options)
}

/** 我的积分流水（游标分页）。 */
export function getMyPointsLog(params: { cursor?: string; limit?: number }, options?: RequestOptions): Promise<PointsLogPage> {
  return apiClient.get<PointsLogPage>(GROWTH_PATHS.pointsLog, params, options)
}

/** 今日签到；今天已签服务端回 409。 */
export function signInToday(options?: RequestOptions): Promise<SignInResult> {
  return apiClient.post<SignInResult>(GROWTH_PATHS.signIn, {}, options)
}

/** 我的好评率聚合（好评数/评价总数；无评价时 totalCount=0，前端显示"暂无评价"）。 */
export function getMyRating(options?: RequestOptions): Promise<UserRatingSummary> {
  return apiClient.get<UserRatingSummary>(GROWTH_PATHS.myRating, undefined, options)
}
