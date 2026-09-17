/**
 * API 统一入口 — Barrel 重导出
 *
 * 原始 799 行巨型文件已拆分为:
 *   - core.ts:    类型定义 + Token管理 + 请求封装（request/setToken/getToken/ApiError等）
 *   - modules.ts: 各 Controller 对应的 API 模块定义（authApi/adminApi/contentApi等）
 *
 * 所有 `import { xxx } from '@/api'` 的现有代码无需修改，此文件确保向后兼容。
 */

// 核心请求能力
export { request, setToken, getToken, ApiError, getCurrentSchoolId, setSchoolIdProvider } from './core'
export type { CommonResult, PageResult } from './core'

// 通用类型（替代 any）
export type { TableRecord, CrudRow, BlockData, ExamineQuestion, BlockRecord, InfoCard, VipRecord, Activity, AdRecord } from './types'
export type { AdminFeedback, FeedbackStatus, FeedbackType } from './modules'

// 全部 API 模块
export {
  authApi,
  adminApi,
  contentApi,
  commentApi,
  plateApi,
  errandApi,
  partyApi,
  chatApi,
  remindApi,
  secondhandApi,
  secondhandChatApi,
  searchApi,
  paymentApi,
  ossApi,
  aiApi,
  ragApi,
  scoreApi,
  lotteryApi,
  ratingApi,
  rewardApi,
  taskOrderApi,
  admireApi,
  informApi,
  auxiliaryApi,
  operationApi,
  commonApi,
  pageBuilderApi,
  announcementApi,
  payConfigApi,
  configApi,
  bbsConfigApi,
  riderApi,
  walletApi,
  courseImportApi,
  logApi,
  miniAppApi,
  socialFeatureApi,
  activityApi,
  exchangeApi,
  clockInApi,
  examineApi,
  blockApi,
  infocardApi,
  advertisementApi,
  vipApi,
  feedbackApi,
} from './modules'

// 汇总导出（向后兼容 default import）
import {
  authApi, adminApi, contentApi, commentApi, plateApi,
  errandApi, partyApi, chatApi, remindApi, secondhandApi,
  secondhandChatApi, searchApi, paymentApi, ossApi, aiApi,
  ragApi, scoreApi, lotteryApi, ratingApi, rewardApi,
  taskOrderApi, admireApi, informApi, auxiliaryApi, operationApi,
  commonApi, pageBuilderApi, announcementApi, payConfigApi,
  configApi, bbsConfigApi,
  riderApi, walletApi, courseImportApi, logApi, miniAppApi,
  socialFeatureApi, activityApi, exchangeApi, clockInApi,
  examineApi, blockApi, infocardApi, advertisementApi, vipApi, feedbackApi,
} from './modules'

export const api = {
  auth: authApi,
  admin: adminApi,
  content: contentApi,
  comment: commentApi,
  plate: plateApi,
  errand: errandApi,
  party: partyApi,
  chat: chatApi,
  remind: remindApi,
  secondhand: secondhandApi,
  secondhandChat: secondhandChatApi,
  search: searchApi,
  payment: paymentApi,
  oss: ossApi,
  ai: aiApi,
  rag: ragApi,
  score: scoreApi,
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
  announcement: announcementApi,
  config: configApi,
  bbsConfig: bbsConfigApi,
  payConfig: payConfigApi,
  log: logApi,
  rider: riderApi,
  wallet: walletApi,
  courseImport: courseImportApi,
  miniApp: miniAppApi,
  socialFeature: socialFeatureApi,
  activity: activityApi,
  exchange: exchangeApi,
  clockIn: clockInApi,
  examine: examineApi,
  block: blockApi,
  infocard: infocardApi,
  advertisement: advertisementApi,
  vip: vipApi,
  feedback: feedbackApi,
}

export default api
