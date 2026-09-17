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
export type { PartyVO, PartyCreateParams } from './party'
export { secondhandApi, secondhandChatApi } from './secondhand'
export type { SecondhandOrderResult, SecondhandVO, SecondhandChatMessage } from './secondhand'
export { chatApi } from './chat'
export { remindApi } from './remind'
export { searchApi } from './search'
export { scoreApi } from './score'
export { ossApi } from './oss'
export { paymentApi, PAY_STATE } from './payment'
export type { WxPayParams, VirtualPayParams, UnifiedPayResult } from './payment'
export { isVirtualPayResult } from './payment'
export { aiApi, ragApi } from './ai'
export { lotteryApi } from './lottery'
export type { LotteryMyResult, LotteryWinnerItem, LotteryVerifyResult } from './lottery'
export { socialApi } from './social'
export type { SevenDayInfo, SevenDaySignupParams } from './social'
export { ratingApi } from './rating'
export { rewardApi } from './reward'
export { taskOrderApi } from './taskOrder'
export { admireApi } from './admire'
export { informApi } from './inform'
export { auxiliaryApi } from './auxiliary'
export type { VoteOption } from './auxiliary'
export { operationApi } from './operation'
export { commonApi } from './common'
export { pageBuilderApi } from './pageBuilder'
export { walletApi } from './wallet'
export { userApi } from './user'
export { exchangeApi } from './exchange'
export type { ExchangeItem, ExchangeRecord } from './exchange'
export { clockInApi, normalizeClockInRecords } from './clockIn'
export type { ClockInActivity, ClockInRecord } from './clockIn'
export { activityApi, ACTIVITY_OPEN_STATE, isActivitySignupOpen } from './activity'
export type { SignUpActivity, SignUpInfo, ActivityVerifyResult } from './activity'
export { eduSystemApi } from './eduSystem'
export type { CaptchaResult, EduLoginRequest } from './eduSystem'
export { sensitiveWordApi } from './sensitiveWord'
export { userLevelApi } from './userLevel'
export type { LevelInfo, BadgeItem, BadgeDetail, LevelConfig } from './userLevel'
export { taskApi } from './task'
export type { DailyTask } from './task'
export { reactionApi } from './reaction'
export type { ReactionSummary } from './reaction'
export { collectFolderApi } from './collectFolder'
export type { CollectFolderRow } from './collectFolder'
export { creatorApi } from './creator'
export type { CreatorStats } from './creator'
export { addressApi } from './address'
export type { UserAddressItem } from './address'

// F1优化: 移除默认导出，避免 bundler 将所有 API 模块打入同一 chunk
// 所有页面已使用具名导入 (import { xxxApi } from '@/services/api')，无需 default export
// 如需按需引入，可直接 import { xxxApi } from '@/services/api/xxx' 进一步减小 chunk 体积
