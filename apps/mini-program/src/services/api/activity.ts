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
  /** P0-7: 6位签到核销码（仅本人可见；存量记录懒生成前为空） */
  verifyCode?: string
  /** P0-7: 签到/核销时间（state=1 时有值） */
  checkedInTime?: string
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

/** P0-7: 组织者按码核销结果 — 含活动已核销人数（核销页展示） */
export interface ActivityVerifyResult {
  userId: string
  name?: string
  checkedInTime?: string
  checkedInCount: number
}

export const activityApi = {
  // ==================== 主办方管理 ====================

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
  /**
   * 活动签到
   * P0-7: 报名记录已签发核销码的活动必须携带 verifyCode（服务端校验匹配）；
   * 无码的存量记录不传即保持原行为
   */
  checkIn: (activityId: string, verifyCode?: string) =>
    request<void>({
      url: `/v1/activity/${activityId}/check-in`,
      method: 'POST',
      ...(verifyCode ? { data: { verifyCode } } : {}),
    }),
  /** P0-7: 查询我的报名记录（含6位签到码，仅本人可见；未报名返回 null） */
  mySignUp: (activityId: string) =>
    request<SignUpInfo | null>({ url: `/v1/activity/${activityId}/my-signup` }),
  /** P0-7: 组织者按核销码核销签到（仅活动创建者/管理员） */
  verify: (activityId: string, code: string) =>
    request<ActivityVerifyResult>({
      url: `/v1/activity/${activityId}/verify`,
      method: 'POST',
      data: { code },
    }),
  /** 检查是否已报名 */
  hasSignedUp: (activityId: string) =>
    request<boolean>({ url: `/v1/activity/${activityId}/signed-up` }),
}
