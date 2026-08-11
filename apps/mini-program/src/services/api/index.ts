/**
 * 小程序 API 请求封装 — Barrel 导出
 *
 * 拆分自原 api.ts (742行) 为独立模块，支持 Tree-shaking。
 * 页面仍可通过 `import { xxxApi } from '@/services/api'` 使用，
 * 也可按需引入 `import { xxxApi } from '@/services/api/xxx'` 进一步减小 chunk 体积。
 */

// 核心请求与类型
export { request, BASE_URL, ApiError } from './core'
export type { CommonResult, PageResult } from './core'

// API 模块
export { authApi } from './auth'
export { contentApi } from './content'
export type { ContentVO, CommentVO } from './content'
export { commentApi } from './comment'
export { errandApi } from './errand'
export { partyApi } from './party'
export { secondhandApi, secondhandChatApi } from './secondhand'
export type { SecondhandOrderResult, SecondhandVO } from './secondhand'
export { chatApi } from './chat'
export { remindApi } from './remind'
export { searchApi } from './search'
export { scoreApi } from './score'
export { ossApi } from './oss'
export { paymentApi } from './payment'
export type { WxPayParams } from './payment'
export { aiApi, ragApi } from './ai'
export { lotteryApi } from './lottery'
export { ratingApi } from './rating'
export { rewardApi } from './reward'
export { taskOrderApi } from './taskOrder'
export { admireApi } from './admire'
export { informApi } from './inform'
export { auxiliaryApi } from './auxiliary'
export { operationApi } from './operation'
export { commonApi } from './common'
export { pageBuilderApi } from './pageBuilder'
export { walletApi } from './wallet'
export { userApi } from './user'
export { exchangeApi } from './exchange'
export type { ExchangeItem, ExchangeRecord } from './exchange'
export { clockInApi } from './clockIn'
export type { ClockInActivity, ClockInRecord } from './clockIn'
export { activityApi } from './activity'
export type { SignUpActivity } from './activity'
export { eduSystemApi } from './eduSystem'
export type { CaptchaResult, EduLoginRequest } from './eduSystem'

// 默认导出（向后兼容）
import { authApi } from './auth'
import { contentApi } from './content'
import { commentApi } from './comment'
import { errandApi } from './errand'
import { partyApi } from './party'
import { secondhandApi, secondhandChatApi } from './secondhand'
import { chatApi } from './chat'
import { remindApi } from './remind'
import { searchApi } from './search'
import { scoreApi } from './score'
import { ossApi } from './oss'
import { paymentApi } from './payment'
import { aiApi, ragApi } from './ai'
import { lotteryApi } from './lottery'
import { ratingApi } from './rating'
import { rewardApi } from './reward'
import { taskOrderApi } from './taskOrder'
import { admireApi } from './admire'
import { informApi } from './inform'
import { auxiliaryApi } from './auxiliary'
import { operationApi } from './operation'
import { commonApi } from './common'
import { pageBuilderApi } from './pageBuilder'
import { walletApi } from './wallet'
import { userApi } from './user'
import { exchangeApi } from './exchange'
import { clockInApi } from './clockIn'
import { activityApi } from './activity'
import { eduSystemApi } from './eduSystem'

export default {
  auth: authApi,
  content: contentApi,
  comment: commentApi,
  errand: errandApi,
  party: partyApi,
  secondhand: secondhandApi,
  secondhandChat: secondhandChatApi,
  chat: chatApi,
  remind: remindApi,
  search: searchApi,
  score: scoreApi,
  oss: ossApi,
  payment: paymentApi,
  ai: aiApi,
  rag: ragApi,
  lottery: lotteryApi,
  rating: ratingApi,
  reward: rewardApi,
  taskOrder: taskOrderApi,
  admire: admireApi,
  inform: informApi,
  auxiliary: auxiliaryApi,
  operation: operationApi,
  common: commonApi,
  pageBuilder: pageBuilderApi,
  wallet: walletApi,
  user: userApi,
  exchange: exchangeApi,
  clockIn: clockInApi,
  activity: activityApi,
  eduSystem: eduSystemApi,
}
