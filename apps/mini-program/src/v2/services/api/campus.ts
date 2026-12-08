/**
 * V2 校园运营信息（公告/活动/板块，用户侧只读）与反馈接口（小程序端）。
 * 契约事实（packages/api-contract/openapi.yaml，2026-09 核对）：
 *  - GET /api/v2/announcements → UserAnnouncementListResponse（只出 PUBLISHED 且在有效期内；
 *    UserAnnouncement.publishedAt 可选——没发布过时刻的条目页面要如实回退展示 createdAt）。
 *  - GET /api/v2/activities → UserActivityListResponse（用户侧不出 DRAFT/CANCELLED；
 *    注意 UserActivity 不带 location/signedUpCount，那是管理端 Activity 的形状）。
 *  - GET /api/v2/boards → BoardListResponse（只出 ACTIVE；契约注明 description 在 board 表没有列，
 *    响应当前不携带该字段——页面按 optional 字段如实处理，渲染不到就空着）。
 *  - POST /api/v2/feedback → 201 Feedback；FeedbackCreateRequest 只有 category（必填枚举）+
 *    subject（maxLength 64，但服务端对非空值 400 响亮拒绝）+ body（minLength 1 / maxLength 4000），
 *    调用方必须自己决定不发 subject，服务端不会静默吞。
 *  - GET /api/v2/feedback → FeedbackListResponse（我的反馈；归属只取签名账号，
 *    列表保留管理员回复 reply/repliedAt，不回传联系方式）。
 * 三个列表的租户一律取自 access token，不接受也不允许 schoolId 请求参数（client 兜底拒绝）。
 * 列表一律走 `pager/page` 游标封装；写操作由 client 自动携带并复用 Idempotency-Key。
 */
import { apiClient, type CursorPage, type CursorPager, type QueryParams, type RequestOptions } from './client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
export type UserAnnouncement = Schemas['UserAnnouncement']
export type UserActivity = Schemas['UserActivity']
export type Board = Schemas['Board']
export type Feedback = Schemas['Feedback']
export type FeedbackCreateRequest = Schemas['FeedbackCreateRequest']
/** 反馈分类枚举，来源：schema FeedbackCreateRequest.category（BUG/SUGGESTION/ABUSE/PAYMENT/OTHER）。 */
export type FeedbackCategory = FeedbackCreateRequest['category']
export type FeedbackSecondhandSource = Schemas['FeedbackSecondhandSource']
export type FeedbackFollowUp = Schemas['FeedbackFollowUp']
/** V94 活动报名事实（一人一活动一行；取消后复用同一行，state=CANCELLED）。 */
export type ActivitySignupItem = Schemas['ActivitySignupItem']
export type ActivitySignupReceipt = Schemas['ActivitySignupReceipt']
export type ActivitySignupCancelReceipt = Schemas['ActivitySignupCancelReceipt']

export const CAMPUS_PATHS = {
  announcements: '/api/v2/announcements',
  activities: '/api/v2/activities',
  // V94 活动报名：报名/我的报名/取消报名（名额裁决在服务端单行条件 UPDATE，满员自动转候补）
  activitySignups: (activityId: string) => `/api/v2/activities/${activityId}/signups`,
  activityMySignup: (activityId: string) => `/api/v2/activities/${activityId}/signups/me`,
  myActivitySignups: '/api/v2/activities/signups/mine',
  boards: '/api/v2/boards',
  // V94 课程域（学生侧）：本校课程列表/详情（含评分聚合）/评课列表与提交
  courses: '/api/v2/courses',
  course: (courseId: string) => `/api/v2/courses/${courseId}`,
  courseRatings: (courseId: string) => `/api/v2/courses/${courseId}/ratings`,
  courseRating: (ratingId: string) => `/api/v2/ratings/${ratingId}`,
  feedback: '/api/v2/feedback',
  secondhandFeedback: '/api/v2/feedback/secondhand',
  feedbackFollowUp: (id: string) => `/api/v2/feedback/${encodeURIComponent(id)}/follow-up`,
  campuses: '/api/v2/campuses',
  // M2 账号封禁申诉（公开写：封禁账号无法登录，申诉须在拿令牌之前提交）
  accountAppeals: '/api/v2/account-appeals',
  // V109 公开协议/政策文档（免登录，只回 PUBLISHED；DRAFT/OFFLINE/未登记 docKey 一律 404）
  agreement: (docKey: string) => `/api/v2/agreements/${docKey}`,
  agreements: '/api/v2/agreements',
} as const

// ---------- 公开协议/政策文档（V109，注册页与登录弹窗在拿到令牌前就要展示） ----------

export type PublicAgreement = Schemas['AgreementDocument']
export type PublicAgreementList = Schemas['PublicAgreementListResponse']

/** 已发布协议/规则目录；游标分页。 */
export function listPublicAgreements(cursor?: string, category?: string, options?: RequestOptions): Promise<PublicAgreementList> {
  return apiClient.get<PublicAgreementList>(CAMPUS_PATHS.agreements,
    { limit: 50, ...(cursor ? { cursor } : {}), ...(category ? { category } : {}) }, { anonymous: true, ...options })
}

/**
 * 公开协议文档（GET /api/v2/agreements/{docKey}）：免登录，只回 PUBLISHED。
 * 404 = 未发布或未登记，调用方按"未发布提示"处理，不向匿名调用者泄漏草稿存在。
 */
export function getPublicAgreement(docKey: string, options?: RequestOptions): Promise<PublicAgreement> {
  return apiClient.get<PublicAgreement>(CAMPUS_PATHS.agreement(docKey), undefined, { anonymous: true, ...options })
}

// ---------- 公开校区列表（注册选校用，匿名可访问） ----------

/**
 * 公开校区条目：直接取契约生成类型 {@code CampusPublicCampus}（packages/api-contract 已落地，
 * 与本文件其余类型同一口径，不再手抄形状）。只出 ACTIVE 学校；
 * 这一格对外叫 {@code tenantId}（契约铁律：响应体不得出现 schoolId）；
 * latitude/longitude 服务端可能未配置（null 时该格省略），调用方必须按"坐标可选"如实处理。
 */
export type CampusPublicItem = Schemas['CampusPublicCampus']
/** 公开校区列表响应：一次性全量 {items}，不走游标分页封装。 */
export type CampusPublicList = Schemas['CampusPublicListResponse']

/**
 * 公开校区列表（GET /api/v2/campuses）：注册选校用，无需登录——anonymous 让 client
 * 不带 Authorization 头（未登录用户本无令牌，client 对缺令牌的 GET 不会抛错）。
 * 响应是 {items:[…]} 平铺列表而非 CursorPage，故走 get 而非 page/pager。
 */
export function listPublicCampuses(options?: RequestOptions): Promise<CampusPublicList> {
  return apiClient.get<CampusPublicList>(CAMPUS_PATHS.campuses, undefined, { anonymous: true, ...options })
}

// ---------- 公告（本校已发布） ----------

export function announcementsPager(query: { cursor?: string; limit?: number } = {}): CursorPager<UserAnnouncement> {
  return apiClient.pager<UserAnnouncement>(CAMPUS_PATHS.announcements, query)
}

export function listAnnouncements(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<UserAnnouncement>> {
  return apiClient.page<UserAnnouncement>(CAMPUS_PATHS.announcements, query)
}

// ---------- 活动（本校可见状态集合，服务端固定，不作为请求参数） ----------

export function activitiesPager(query: { cursor?: string; limit?: number } = {}): CursorPager<UserActivity> {
  return apiClient.pager<UserActivity>(CAMPUS_PATHS.activities, query)
}

export function listActivities(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<UserActivity>> {
  return apiClient.page<UserActivity>(CAMPUS_PATHS.activities, query)
}

// ---------- 活动报名（V94）：满员进候补也是成功（201/200 都是“我报上了”） ----------

/**
 * 报名活动（POST /activities/{id}/signups）：幂等，已报过返回 200+现状；
 * 满员自动进候补（WAITLISTED），截止/结束 409，跨校 404。写操作自动带 Idempotency-Key。
 */
export function signUpForActivity(activityId: string, options?: RequestOptions): Promise<ActivitySignupReceipt> {
  return apiClient.post<ActivitySignupReceipt>(CAMPUS_PATHS.activitySignups(activityId), undefined,
    { skipRetry: true, ...options })
}

/** 我在该活动的报名事实（未报名 404；已取消的行照常返回）。 */
export function getMyActivitySignup(activityId: string, options?: RequestOptions): Promise<ActivitySignupItem> {
  return apiClient.get<ActivitySignupItem>(CAMPUS_PATHS.activityMySignup(activityId), undefined, options)
}

/** 取消报名（DELETE）：已签到 409；回执里的 promoted 表示本次取消递补了一位候补。 */
export function cancelMyActivitySignup(activityId: string,
                                       options?: RequestOptions): Promise<ActivitySignupCancelReceipt> {
  return apiClient.del<ActivitySignupCancelReceipt>(CAMPUS_PATHS.activityMySignup(activityId),
    { skipRetry: true, ...options })
}

/** 我的报名列表（含已取消；游标分页）。用于校园页一次性回填“哪些活动我已报名”。 */
export function listMyActivitySignups(query: { cursor?: string; limit?: number } = {}):
Promise<CursorPage<ActivitySignupItem>> {
  return apiClient.page<ActivitySignupItem>(CAMPUS_PATHS.myActivitySignups, query)
}

// ---------- 课程域（V94，学生侧）：列表 / 详情（含评分聚合）/ 评课 ----------

export type CourseBrowseItem = Schemas['CourseBrowseItem']
export type CourseDetail = Schemas['CourseDetail']
export type CourseRatingItem = Schemas['CourseRatingItem']
export type CourseRatingSubmission = Schemas['CourseRatingSubmission']

export function coursesPager(query: { cursor?: string; limit?: number } = {}): CursorPager<CourseBrowseItem> {
  return apiClient.pager<CourseBrowseItem>(CAMPUS_PATHS.courses, query)
}

export function listCourses(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<CourseBrowseItem>> {
  return apiClient.page<CourseBrowseItem>(CAMPUS_PATHS.courses, query)
}

/** 课程详情（含评分聚合）；跨校 403、不存在 404。 */
export function getCourse(courseId: string, options?: RequestOptions): Promise<CourseDetail> {
  return apiClient.get<CourseDetail>(CAMPUS_PATHS.course(courseId), undefined, options)
}

/** 评价列表：不可读评价仍占位（masked=true），分页数量稳定。 */
export function listCourseRatings(courseId: string, query: { cursor?: string; limit?: number } = {}):
Promise<CursorPage<CourseRatingItem>> {
  return apiClient.page<CourseRatingItem>(CAMPUS_PATHS.courseRatings(courseId), query)
}

/** 提交评课（一人一课一条；重复 409，改分需先删再提交）。 */
export function submitCourseRating(courseId: string, body: CourseRatingSubmission,
                                   options?: RequestOptions): Promise<CourseRatingItem> {
  return apiClient.post<CourseRatingItem>(CAMPUS_PATHS.courseRatings(courseId), body,
    { skipRetry: true, ...options })
}

/** 删除自己的评课（204；不是本人 403/404）。 */
export function deleteCourseRating(ratingId: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(CAMPUS_PATHS.courseRating(ratingId), { skipRetry: true, ...options })
}

// ---------- 板块（本校 ACTIVE） ----------

export function boardsPager(query: { cursor?: string; limit?: number } = {}): CursorPager<Board> {
  return apiClient.pager<Board>(CAMPUS_PATHS.boards, query)
}

export function listBoards(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Board>> {
  return apiClient.page<Board>(CAMPUS_PATHS.boards, query)
}

// ---------- 反馈 ----------

/**
 * 提交反馈工单：工单归属（tenant/account）取自签名态；弱网双击由 client 的
 * Idempotency-Key（同键复用）去重，服务端同键重放返回首次那条工单。
 * 响应 201 Feedback（刚提交的工单没有 reply/repliedAt）。
 */
export function submitFeedback(body: FeedbackCreateRequest, options?: RequestOptions): Promise<Feedback> {
  return apiClient.post<Feedback>(CAMPUS_PATHS.feedback, body, options)
}

export function submitSecondhandFeedback(body: Schemas['LinkedFeedbackCreateRequest']): Promise<Feedback> {
  return apiClient.post<Feedback>(CAMPUS_PATHS.secondhandFeedback, body)
}

export function getFeedbackFollowUp(id: string): Promise<FeedbackFollowUp> {
  return apiClient.get<FeedbackFollowUp>(CAMPUS_PATHS.feedbackFollowUp(id), undefined, { skipCache: true })
}

export function supplementFeedback(id: string, body: Schemas['FeedbackSupplementRequest'], options?: RequestOptions): Promise<Schemas['FeedbackSupplement']> {
  return apiClient.post<Schemas['FeedbackSupplement']>(CAMPUS_PATHS.feedbackFollowUp(id), body, options)
}

/** 账号封禁申诉回执（M2）：只回工单号/状态/时间，不透露账号是否存在。 */
export type AccountAppealReceipt = Schemas['AccountAppealReceipt']

/**
 * 提交账号封禁申诉（POST /account-appeals，公开）：登录页在拿到令牌之前调用。
 * 客户端匿名发送、不静默重试（失败如实提示）；幂等键由 client 为本次写操作生成并复用。
 */
export function submitAccountAppeal(body: Schemas['AccountAppealRequest'],
                                    options?: RequestOptions): Promise<AccountAppealReceipt> {
  return apiClient.post<AccountAppealReceipt>(CAMPUS_PATHS.accountAppeals, body,
      { anonymous: true, skipRetry: true, ...options })
}

/**
 * 我的反馈工单（GET /api/v2/feedback）：归属只取签名账号，列表保留管理员回复
 * （reply/repliedAt），不回传联系方式。游标按 id 升序，与后端 listMine 一致。
 */
export function feedbackPager(query: { cursor?: string; limit?: number } = {}): CursorPager<Feedback> {
  return apiClient.pager<Feedback>(CAMPUS_PATHS.feedback, query as QueryParams)
}

export function listFeedback(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Feedback>> {
  return apiClient.page<Feedback>(CAMPUS_PATHS.feedback, query as QueryParams)
}
