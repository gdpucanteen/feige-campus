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
  courseList: (schoolId: number) =>
    request<unknown[]>({ url: '/v1/operation/course/list', params: { schoolId } }),
  courseAdd: (data: CourseAddParams) =>
    request<void>({ url: '/v1/operation/course/add', method: 'POST', data }),
  courseDelete: (courseId: string) =>
    request<void>({ url: `/v1/operation/course/${courseId}`, method: 'DELETE' }),
  /** P1-7: 编辑本人课程（后端归属校验，字段契约与 courseAdd 一致） */
  courseUpdate: (courseId: string, data: CourseAddParams) =>
    request<void>({ url: `/v1/operation/course/${courseId}`, method: 'PUT', data }),
}
