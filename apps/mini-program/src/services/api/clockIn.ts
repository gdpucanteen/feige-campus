/** ClockIn API (ClockInController - 打卡)
 *
 * Bug修复: 字段名与后端 ClockInActivity 实体对齐
 * - activityName (非 title)
 * - fee (非 deposit，且类型为 BigDecimal/number，单位元)
 * - totalDays, rewardAmount, creatorId
 *
 * Bug修复: 字段名与后端 ClockInRecord 实体对齐
 * - clockDate (非 clockInDate)
 * - dayIndex, payOrderNum, state, rewardStatus
 * - 无 contentId 字段
 */
import { request } from './core'

/** Accept the canonical array and the legacy PageResult envelope during rollout. */
export function normalizeClockInRecords(value: unknown): ClockInRecord[] {
  if (Array.isArray(value)) return value as ClockInRecord[]
  if (value && typeof value === 'object' && Array.isArray((value as { list?: unknown }).list)) {
    return (value as { list: ClockInRecord[] }).list
  }
  return []
}

export interface ClockInActivity {
  id: string
  activityName: string
  schoolId: number
  fee: number          // 打卡费用(元), BigDecimal
  totalDays: number    // 需要打卡的总天数
  rewardAmount: number  // 完成全部打卡的奖励金额(元)
  state: number        // 0=未开始, 1=进行中, 2=已结束
  creatorId: string
  createTime?: string
  updateTime?: string
}

export interface ClockInRecord {
  id: string
  userId: string
  activityId: string
  schoolId: number
  clockDate: string    // 打卡日期
  dayIndex: number     // 第几天打卡(1-based)
  payOrderNum?: string  // 支付订单号
  state: number        // 0=待支付, 1=已支付已打卡, 2=已完成全部打卡
  rewardStatus: number  // 0=奖励未发放, 1=奖励已发放
  createTime?: string
  updateTime?: string
}

export const clockInApi = {
  /** 获取打卡活动列表 */
  activityList: (schoolId: number) =>
    request<ClockInActivity[]>({ url: '/v1/clock-in/activity/list', params: { schoolId } }),
  /** 获取打卡活动详情 */
  activityDetail: (activityId: string) =>
    request<ClockInActivity>({ url: `/v1/clock-in/activity/${activityId}` }),
  /** 打卡支付(创建支付订单) */
  pay: (activityId: string) =>
    request<Record<string, unknown>>({ url: '/v1/clock-in/pay', method: 'POST', params: { activityId } }),
  /** 检查今日是否已打卡 */
  checkToday: (activityId: string) =>
    request<{ hasClocked: boolean }>({ url: '/v1/clock-in/check-today', params: { activityId } }),
  /** 获取我的打卡记录 */
  myRecords: (activityId: string) =>
    request<ClockInRecord[]>({ url: '/v1/clock-in/my-records', params: { activityId } }),
}
