/**
 * V2 用户成长体系（小程序端）：积分 / 等级 / 签到 / 好评率。
 * 路径与契约 /api/v2/me/* 一一对应；学校上下文由服务端从 token 得出。
 *
 * 信用分体系（user_credit 表）已下线，替换为"好评率 = 收到的好评数 / 评价总数"。
 */
import { apiClient, type RequestOptions } from './client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
export type MyGrowthPoints = Schemas['MyGrowthPoints']
export type PointsLogEntry = Schemas['PointsLogEntry']
export type PointsLogPage = Schemas['PointsLogPage']
export type SignInResult = Schemas['SignInResult']
/** V133 邀请码：我的码 / 摘要 / 兑换结果。 */
export type InviteCode = Schemas['InviteCode']
export type InviteSummary = Schemas['InviteSummary']
export type InviteRedeemResult = Schemas['InviteRedeemResult']
/** V136 邀请阶梯：档位进度随 InviteSummary 一起下发。 */
export type InviteTierProgress = Schemas['InviteTierProgress']
/** V137 被邀请人任务进度：推广者查看每位被邀请人"还差什么任务"。 */
export type InviteeTaskProgress = Schemas['InviteeTaskProgress']
export type InviteeProgressView = Schemas['InviteeProgressView']
/** V140 邀请排行榜：窗口 + 榜单行 + 我的名次。 */
export type InviteLeaderboardWindow = Schemas['InviteLeaderboardWindow']
export type InviteLeaderboardRow = Schemas['InviteLeaderboardRow']
export type InviteLeaderboard = Schemas['InviteLeaderboard']
/** V134 每日任务：今日进度与领取结果。 */
export type GrowthTaskCode = Schemas['GrowthTaskCode']
export type GrowthTaskItem = Schemas['GrowthTaskItem']
export type GrowthTaskToday = Schemas['GrowthTaskToday']
export type GrowthTaskClaimResult = Schemas['GrowthTaskClaimResult']
/** V135 积分兑换商城：目录 / 兑换凭证 / 兑换回执。 */
export type RewardCatalogEntry = Schemas['RewardCatalogEntry']
export type RewardCatalogResponse = Schemas['RewardCatalogResponse']
export type RewardRedemptionEntry = Schemas['RewardRedemptionEntry']
export type RewardRedemptionPage = Schemas['RewardRedemptionPage']
export type RewardRedemptionState = Schemas['RewardRedemptionState']
export type RewardRedeemResult = Schemas['RewardRedeemResult']

/**
 * 用户好评率聚合（本人视角）= 契约 Schemas['UserRating']（V115 起替代信用分）。
 *  - positiveCount 好评条数；totalCount 评价总条数；
 *  - rate 好评率 0-100 刻度（double）；totalCount=0 时 rate=0，前端显示"暂无评价"而非 0%；
 *  - rating 后端预格式化中文串（"90%" / "暂无评价"），前端按 i18n 用 rate/totalCount 渲染。
 */
export type UserRatingSummary = Schemas['UserRating']

export const GROWTH_PATHS = {
  points: '/api/v2/me/points',
  pointsLog: '/api/v2/me/points/log',
  signIn: '/api/v2/me/sign-in',
  // 好评率聚合（信用分端点 /me/credit 已随 user_credit 表下线）。
  myRating: '/api/v2/me/rating',
  // V133 邀请码：我的码 / 生成复用 / 兑换
  inviteMe: '/api/v2/invites/me',
  inviteCode: '/api/v2/invites/me/code',
  inviteRedeem: '/api/v2/invites/redeem',
  // V137 被邀请人任务进度：推广者只读视图
  inviteeProgress: '/api/v2/invites/me/invitees',
  // V140 邀请排行榜：本校成绩榜
  inviteLeaderboard: '/api/v2/invites/leaderboard',
  // V134 每日任务：今日进度 / 领取
  tasksToday: '/api/v2/tasks/today',
  taskClaim: (code: string) => `/api/v2/tasks/${encodeURIComponent(code)}/claim`,
  // V135 积分兑换商城：目录 / 我的兑换 / 兑换
  rewards: '/api/v2/rewards',
  myRedemptions: '/api/v2/rewards/mine',
  redeem: (code: string) => `/api/v2/rewards/${encodeURIComponent(code)}/redeem`,
} as const

/** 我的积分与等级。 */
export function getMyPoints(options?: RequestOptions): Promise<MyGrowthPoints> {
  return apiClient.get<MyGrowthPoints>(GROWTH_PATHS.points, undefined, options)
}

/** 我的积分流水（游标分页）。 */
export function getMyPointsLog(params: { cursor?: string; limit?: number }, options?: RequestOptions): Promise<PointsLogPage> {
  return apiClient.get<PointsLogPage>(GROWTH_PATHS.pointsLog, params, options)
}

/** 今日签到；今天已签服务端回 409。 */
export function signInToday(options?: RequestOptions): Promise<SignInResult> {
  return apiClient.post<SignInResult>(GROWTH_PATHS.signIn, {}, options)
}

/** 我的好评率聚合（好评数/评价总数；无评价时 totalCount=0，前端显示"暂无评价"）。 */
export function getMyRating(options?: RequestOptions): Promise<UserRatingSummary> {
  return apiClient.get<UserRatingSummary>(GROWTH_PATHS.myRating, undefined, options)
}

/** 我的邀请码与邀请成绩（GET /invites/me；未建码时 code 缺席，不产生写副作用）。 */
export function getMyInvite(options?: RequestOptions): Promise<InviteSummary> {
  return apiClient.get<InviteSummary>(GROWTH_PATHS.inviteMe, undefined, options)
}

/** 生成或复用我的邀请码（有效码原样返回；用尽/过期自动换新码）。 */
export function ensureMyInviteCode(options?: RequestOptions): Promise<InviteCode> {
  return apiClient.post<InviteCode>(GROWTH_PATHS.inviteCode, {}, options)
}

/** 兑换同校邀请码；同一张码重复提交幂等返回首次奖励。 */
export function redeemInviteCode(code: string, options?: RequestOptions): Promise<InviteRedeemResult> {
  return apiClient.post<InviteRedeemResult>(GROWTH_PATHS.inviteRedeem, { code }, options)
}

/**
 * 我的被邀请人任务进度（V137，GET /invites/me/invitees）：每位被邀请人一行，
 * tasks 与被邀请人自见的 /tasks/today 同口径（按当日积分流水现算）。
 */
export function getMyInviteeProgress(options?: RequestOptions): Promise<InviteeProgressView[]> {
  return apiClient.get<InviteeProgressView[]>(GROWTH_PATHS.inviteeProgress, undefined, options)
}

/**
 * 本校邀请排行榜（V140，GET /invites/leaderboard）。
 * range 对应契约查询参数 window（WEEK / MONTH / ALL，滚动窗口不是自然周）；
 * 行数由服务端固定为前 20，客户端不能放大。myRank=0 表示本窗口还没邀请成功过、无名次。
 */
export function getInviteLeaderboard(range: InviteLeaderboardWindow,
  options?: RequestOptions): Promise<InviteLeaderboard> {
  return apiClient.get<InviteLeaderboard>(GROWTH_PATHS.inviteLeaderboard, { window: range }, options)
}

/** 今日任务与进度（GET /tasks/today）。 */
export function getTodayGrowthTasks(options?: RequestOptions): Promise<GrowthTaskToday> {
  return apiClient.get<GrowthTaskToday>(GROWTH_PATHS.tasksToday, undefined, options)
}

/** 领取每日任务奖励；已领取幂等返回首次奖励值。 */
export function claimGrowthTaskReward(code: string, options?: RequestOptions): Promise<GrowthTaskClaimResult> {
  return apiClient.post<GrowthTaskClaimResult>(GROWTH_PATHS.taskClaim(code), {}, options)
}

/** 积分商城目录与我的余额（GET /rewards；只出此刻可兑的行）。 */
export function getRewardCatalog(options?: RequestOptions): Promise<RewardCatalogResponse> {
  return apiClient.get<RewardCatalogResponse>(GROWTH_PATHS.rewards, undefined, options)
}

/** 我的兑换记录（游标分页，新单在前）。 */
export function getMyRewardRedemptions(params: { cursor?: string; limit?: number },
  options?: RequestOptions): Promise<RewardRedemptionPage> {
  return apiClient.get<RewardRedemptionPage>(GROWTH_PATHS.myRedemptions, params, options)
}

/**
 * 兑换积分奖励（扣分 + 占库存 + 返回核销码）。
 * 幂等键由 client 自动带上并在重试时复用；同键重放返回首次那张凭证。
 */
export function redeemReward(code: string, options?: RequestOptions): Promise<RewardRedeemResult> {
  return apiClient.post<RewardRedeemResult>(GROWTH_PATHS.redeem(code), {}, options)
}
