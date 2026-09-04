/** Operation API (OperationController - 10端点) */
// Bug Fix: userId不再由客户端传入，后端从JWT获取
import { request } from './core'

/** 报名活动创建参数 */
export interface SignupCreateParams {
  activityName: string
  activityDesc?: string
  kind?: number
  schoolId?: number
  alumniOnly?: number
  maxNum?: number
  startTime?: string
  endTime?: string
  location?: string
}

/** 课程添加参数 — 字段名与后端 OperationController 契约对齐 */
export interface CourseAddParams {
  courseName: string
  courseId?: string
  teacher?: string
  teacherName?: string
  location?: string
  classroom?: string
  courseColor?: string
  schoolId: number
  startTime?: string
  endTime?: string
  day?: number
  weekDay?: number
  sectionStart?: number
  sectionEnd?: number
  startWeek?: number
  endWeek?: number
}

export const operationApi = {
  signupCreate: (data: SignupCreateParams) =>
    request<void>({ url: '/v1/operation/signup/create', method: 'POST', data }),
  signupList: (params: { ownerId?: string; kind?: number; state?: number; schoolId?: number; alumniOnly?: number; pageNum?: number; pageSize?: number }) =>
    request<{ list: unknown[]; total: number }>({ url: '/v1/operation/signup/list', params: params as Record<string, string | number | boolean | undefined> }),
  signupDetail: (activityId: string) =>
    request<Record<string, unknown>>({ url: `/v1/operation/signup/${activityId}` }),
  courseList: (schoolId: number) =>
    request<unknown[]>({ url: '/v1/operation/course/list', params: { schoolId } }),
  courseAdd: (data: CourseAddParams) =>
    request<void>({ url: '/v1/operation/course/add', method: 'POST', data }),
  courseDelete: (courseId: string) =>
    request<void>({ url: `/v1/operation/course/${courseId}`, method: 'DELETE' }),
  advList: (schoolId: number, showPosition?: string) =>
    request<unknown[]>({ url: '/v1/operation/adv/list', params: { schoolId, showPosition } }),
  recordList: (schoolId: number, pageNum = 1, pageSize = 10) =>
    request<unknown[]>({ url: '/v1/operation/record/list', params: { schoolId, pageNum, pageSize } }),
  infocardList: (schoolId: number, kind?: number) =>
    request<unknown[]>({ url: '/v1/operation/infocard/list', params: { schoolId, kind } }),
  subscriptionCount: (templateId: string) =>
    request<number>({ url: '/v1/operation/subscription/count', params: { templateId } }),
}
