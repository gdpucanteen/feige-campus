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

/** SignUpService 的真实状态：0=报名中，1/2/3=不可报名（结束/取消/历史状态）。 */
export const ACTIVITY_OPEN_STATE = 0

export function isActivitySignupOpen(state: number | null | undefined): boolean {
  return state === ACTIVITY_OPEN_STATE
}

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

/** 活动主办方信息 */
export interface ActivityOwner {
  id: string
  userId: string
  ownerName: string
  ownerType: number      // 1=个人 2=社团 3=组织
  contactInfo?: string
  state: number          // 0=待审核 1=已通过 2=已拒绝
  schoolId: number
  createTime?: string
  updateTime?: string
}

/** 活动创建请求 DTO — 与后端 ActivityCreateDTO 对齐 */
export interface ActivityCreatePayload {
  title: string
  content?: string
  image?: string
  kind: number
  alumniOnly: number
  link?: string
  deposit: number
  quota: number
  deadline: string
}

/** 报名信息VO — 手机号已脱敏 */
export interface SignUpInfoVO {
  id: string
  activityId: string
  userId: string
  name: string
  maskedPhone: string   // 脱敏手机号，如 138****8000
  remark?: string
  state: number         // 0=已报名 1=已签到 2=已取消
  createTime: string
  updateTime: string
}

export const activityApi = {
  // ==================== 主办方管理 ====================

  /** 申请成为主办方 */
  applyOwner: (data: { ownerName: string; ownerType?: number; contactInfo?: string }) =>
    request<ActivityOwner>({ url: '/v1/activity/owner/apply', method: 'POST', data }),
  /** 获取我的主办方信息 */
  getMyOwnerInfo: () =>
    request<ActivityOwner | null>({ url: '/v1/activity/owner/me' }),
  /** 获取主办方列表(公开) */
  getOwnerList: (params: { schoolId?: number; state?: number; page?: number; pageSize?: number }) =>
    request<PageResult<ActivityOwner>>({ url: '/v1/activity/owner/list', params }),

  // ==================== 活动管理 ====================

  /** 创建活动(主办方) */
  createActivity: (data: ActivityCreatePayload) =>
    request<SignUpActivity>({ url: '/v1/activity', method: 'POST', data }),
  /** 获取活动列表 */
  list: (params: ActivityListParams) =>
    request<PageResult<SignUpActivity>>({ url: '/v1/activity/list', params }),
  /** 获取活动详情 */
  detail: (activityId: string) =>
    request<SignUpActivity>({ url: `/v1/activity/${activityId}` }),

  // ==================== 报名管理 ====================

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
  /** 获取活动报名列表(主办方) — 手机号已脱敏 */
  getParticipants: (activityId: string, page = 1, pageSize = 20) =>
    request<PageResult<SignUpInfoVO>>({ url: `/v1/activity/${activityId}/participants`, params: { page, pageSize } }),
  /** 获取我报名的活动 */
  myActivities: (page = 1, pageSize = 20) =>
    request<PageResult<SignUpActivity>>({ url: '/v1/activity/my', params: { page, pageSize } }),
}
