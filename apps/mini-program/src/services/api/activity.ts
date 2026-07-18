/** Activity API (ActivityController - 活动报名)
 *
 * Bug修复: 字段名与后端 SignUpActivity 实体对齐
 * - id (非 activityId) 作为主键
 * - currentCount (非 signUpNum)
 * - deposit 是 BigDecimal，单位元(非分)
 *
 * Bug修复: ActivityController 路径参数名为 activityId
 * 实体类主键为 id，但 Controller 使用 @PathVariable String activityId
 */
import { request, type PageResult } from './core'

// Bug修复: 定义活动列表查询参数类型，消除 as any
type ActivityListParams = Record<string, string | number | boolean | undefined>

export interface SignUpActivity {
  id: string           // 主键(UUID)
  title: string
  content: string
  image?: string
  deposit: number      // BigDecimal，单位元
  quota: number
  currentCount: number // 当前报名人数(非 signUpNum)
  deadline: string
  kind: number
  state: number
  schoolId: number
  alumniOnly: number
  ownerId: string
  link?: string
  createTime?: string
  updateTime?: string
}

export interface SignUpInfo {
  id: string
  activityId: string
  userId: string
  name: string
  phone: string
  remark?: string
  state: number        // 0=已报名 1=已签到 2=已取消
  createTime: string
}

export const activityApi = {
  /** 获取活动列表 */
  list: (params: ActivityListParams) =>
    request<PageResult<SignUpActivity>>({ url: '/v1/activity/list', params }),
  /** 获取活动详情 */
  detail: (activityId: string) =>
    request<SignUpActivity>({ url: `/v1/activity/${activityId}` }),
  /** 报名活动 */
  signUp: (activityId: string, data: { name: string; phone: string; remark?: string }) =>
    request<SignUpInfo>({ url: `/v1/activity/${activityId}/sign-up`, method: 'POST', data }),
  /** 取消报名 */
  cancelSignUp: (activityId: string) =>
    request<void>({ url: `/v1/activity/${activityId}/sign-up`, method: 'DELETE' }),
  /** 活动签到 */
  checkIn: (activityId: string) =>
    request<void>({ url: `/v1/activity/${activityId}/check-in`, method: 'POST' }),
  /** 检查是否已报名 */
  hasSignedUp: (activityId: string) =>
    request<boolean>({ url: `/v1/activity/${activityId}/signed-up` }),
  /** 获取我报名的活动 */
  myActivities: (page = 1, pageSize = 20) =>
    request<PageResult<SignUpActivity>>({ url: '/v1/activity/my', params: { page, pageSize } }),
}
