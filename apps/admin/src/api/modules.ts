/**
 * API 模块定义 — 各 Controller 对应的 API 封装
 * 从原 api/index.ts 拆分
 */
import { request, getCurrentSchoolId, type PageResult } from './core'
import type {
  User, Content, ErrandOrder, PayRecord, PageTemplate, PageTemplateDraftResult,
  PageTemplateReleaseResult, PageTemplateRevision, PageBuilderTemplate, PagePreviewSchema,
  AdminScoreRecord, InviteCodeParticipant, SevenDayCouple, AITokenUsageRow,
} from './types'

// ============ Auth API ============
export const authApi = {
  getPublicKey: () => request<string>({ url: '/v1/auth/public-key' }),
  refresh: (refreshToken: string) =>
    request<{ accessToken: string }>({ url: '/v1/auth/refresh', method: 'POST', data: { refreshToken } }),
  // V58: 管理员登录强制图形验证码
  adminLogin: (username: string, encryptedPassword: string, captchaKey?: string, captchaCode?: string) =>
    request<{ accessToken: string; refreshToken: string; userId: string; nickname: string; avatarUrl: string; schoolId: number }>({
      url: '/v1/auth/admin/login', method: 'POST', data: { username, encryptedPassword, captchaKey, captchaCode },
    }),
  /** V58: 获取登录图形验证码（SVG data URI，3分钟有效，一次性消费）。
   *  MUST skipCache: 验证码一次性消费，命中 GET 缓存会返回已消费的旧 key → 永远校验失败 */
  getAdminCaptcha: () =>
    request<{ captchaKey: string; image: string }>({ url: '/v1/auth/admin/captcha', skipCache: true }),
  /** V61: 忘记密码 — 图形验证码校验通过后返回密保问题（未设置密保时为空串，防枚举） */
  verifyForgotPassword: (username: string, captchaKey: string, captchaCode: string) =>
    request<{ question1: string; question2: string }>({
      url: '/v1/auth/admin/forgot-password/verify', method: 'POST', data: { username, captchaKey, captchaCode },
    }),
  /** V61: 忘记密码 — 密保答案 + RSA 加密的新密码重置（答案错误 5 次锁定 30 分钟） */
  resetForgotPassword: (username: string, answer1: string, answer2: string, encryptedNewPassword: string) =>
    request<void>({ url: '/v1/auth/admin/forgot-password/reset', method: 'POST', data: { username, answer1, answer2, encryptedNewPassword } }),
  /** V61: 获取我的密保问题（仅问题明文回显，答案哈希永不回传） */
  getSecurityQuestions: () =>
    request<{ question1: string; question2: string }>({ url: '/v1/user/security-questions' }),
  /** V61: 设置我的密保问题（答案服务端 BCrypt 哈希存储）。encryptedCurrentPassword 必填 —
   *  绑定密保等于自助发一条"忘记密码"的通行证，必须用当前密码二次确认，防止仅凭登录态被劫持后接管账号 */
  updateSecurityQuestions: (data: { question1: string; answer1: string; question2: string; answer2: string; encryptedCurrentPassword: string }) =>
    request<void>({ url: '/v1/user/security-questions', method: 'PUT', data }),
  // E1修复: 登出 — 服务端吊销当前 access token + 删除 refresh token（需携带有效 Bearer Token）
  logout: () => request<void>({ url: '/v1/auth/logout', method: 'POST' }),
}

// ============ Admin API ============
export const adminApi = {
  getDashboardStats: (params?: { startDate?: string; endDate?: string }) =>
    request<Record<string, number>>({ url: '/v1/admin/dashboard/stats', params: params as Record<string, string | number | boolean | undefined> | undefined }),
  getDashboardTrend: (days = 7) => request<{ dates: string[]; posts: number[]; comments: number[]; newUsers: number[] }>({
    url: '/v1/admin/dashboard/trend', params: { days },
  }),
  getPlateDistribution: () => request<{ plateId: string; plateName: string; count: number }[]>({ url: '/v1/admin/dashboard/plate-distribution' }),
  getUsers: (params: { page?: number; pageSize?: number; keyword?: string; state?: number }) =>
    request<PageResult<User>>({ url: '/v1/admin/users', params: params as Record<string, string | number | boolean | undefined> }),
  updateUserState: (userId: string, state: number) =>
    request<void>({ url: `/v1/admin/users/${userId}/state`, method: 'PUT', params: { state } }),
  getContents: (params: { page?: number; pageSize?: number; keyword?: string; state?: number }) =>
    request<PageResult<Content>>({ url: '/v1/admin/contents', params: params as Record<string, string | number | boolean | undefined> }),
  updateContentState: (contentId: string, state: number) =>
    request<void>({ url: `/v1/admin/contents/${contentId}/state`, method: 'PUT', params: { state } }),
  foldContent: (contentId: string, reason?: string) =>
    request<void>({ url: `/v1/admin/contents/${contentId}/fold`, method: 'POST', params: { reason } }),
  // P1-6: 置顶/加精
  toggleTop: (contentId: string, isTop: boolean) =>
    request<void>({ url: `/v1/admin/contents/${contentId}/top`, method: 'PUT', params: { isTop } }),
  toggleSpecial: (contentId: string, isSpecial: boolean) =>
    request<void>({ url: `/v1/admin/contents/${contentId}/special`, method: 'PUT', params: { isSpecial } }),
  // P0-9: 热帖库管理（运营干预热榜）
  getHotPostLibrary: () =>
    request<Record<string, unknown>[]>({ url: '/v1/content/hot-post/library' }),
  addHotPost: (contentId: string, weight = 1) =>
    request<void>({ url: `/v1/content/hot-post/${contentId}`, method: 'POST', params: { schoolId: getCurrentSchoolId(), weight } }),
  setHotPostActive: (id: string, active: boolean) =>
    request<void>({ url: `/v1/content/hot-post/${id}/active`, method: 'PUT', params: { active } }),
  // P2: 话题运营
  getTopics: (params: { page?: number; pageSize?: number; keyword?: string }) =>
    request<PageResult<Record<string, unknown>>>({ url: '/v1/admin/topics', params: params as Record<string, string | number | boolean | undefined> }),
  setTopicOfficial: (topicId: string, isOfficial: boolean) =>
    request<void>({ url: `/v1/admin/topics/${topicId}/official`, method: 'PUT', params: { isOfficial } }),
  setTopicState: (topicId: string, state: number) =>
    request<void>({ url: `/v1/admin/topics/${topicId}/state`, method: 'PUT', params: { state } }),
  // P2: 官方账号标识
  setUserOfficial: (userId: string, isOfficial: boolean) =>
    request<void>({ url: `/v1/admin/users/${userId}/official`, method: 'PUT', params: { isOfficial } }),
  // P2-16b: 版主任免
  getPlateModerators: (plateId: string) =>
    request<Record<string, unknown>[]>({ url: `/v1/admin/plates/${plateId}/moderators` }),
  appointPlateModerator: (plateId: string, userId: string) =>
    request<void>({ url: `/v1/admin/plates/${plateId}/moderators`, method: 'POST', params: { userId } }),
  removePlateModerator: (plateId: string, userId: string) =>
    request<void>({ url: `/v1/admin/plates/${plateId}/moderators`, method: 'DELETE', params: { userId } }),
  // P2: 自建板块审批（0=通过上线 / 3=驳回）
  updatePlateState: (plateId: string, state: number) =>
    request<void>({ url: `/v1/admin/contents/plates/${plateId}/state`, method: 'PUT', params: { state } }),
  // P1-8: 评论管理
  getComments: (params: { page?: number; pageSize?: number; contentId?: string; userId?: string; state?: number; keyword?: string }) =>
    request<PageResult<unknown>>({ url: '/v1/admin/comments', params: params as Record<string, string | number | boolean | undefined> }),
  updateCommentState: (commentId: string, state: number) =>
    request<void>({ url: `/v1/admin/comments/${commentId}/state`, method: 'PUT', params: { state } }),
  deleteComment: (commentId: string) =>
    request<void>({ url: `/v1/admin/comments/${commentId}`, method: 'DELETE' }),
  // P1-9: 敏感词管理
  getSensitiveWords: (params: { page?: number; pageSize?: number; category?: string; state?: number; keyword?: string }) =>
    request<PageResult<Record<string, unknown>>>({ url: '/v1/admin/sensitive-words', params: params as Record<string, string | number | boolean | undefined> }),
  addSensitiveWord: (data: { word: string; category?: string; state?: number }) =>
    request<void>({ url: '/v1/admin/sensitive-words', method: 'POST', data }),
  updateSensitiveWord: (id: string, data: { word?: string; category?: string; state?: number }) =>
    request<void>({ url: `/v1/admin/sensitive-words/${id}`, method: 'PUT', data }),
  deleteSensitiveWord: (id: string) =>
    request<void>({ url: `/v1/admin/sensitive-words/${id}`, method: 'DELETE' }),
  batchImportSensitiveWords: (data: { words: string[]; category?: string }) =>
    request<number>({ url: '/v1/admin/sensitive-words/batch', method: 'POST', data }),
  // P2-12: 勋章管理
  getBadges: (params: { page?: number; pageSize?: number; category?: string; state?: number }) =>
    request<PageResult<Record<string, unknown>>>({ url: '/v1/admin/badges', params: params as Record<string, string | number | boolean | undefined> }),
  createBadge: (data: { name: string; description?: string; iconUrl?: string; category: string; conditionType: string; conditionValue?: number; state?: number; sortOrder?: number }) =>
    request<void>({ url: '/v1/admin/badges', method: 'POST', data }),
  updateBadge: (badgeId: string, data: Partial<{ name: string; description: string; iconUrl: string; category: string; conditionType: string; conditionValue: number; state: number; sortOrder: number }>) =>
    request<void>({ url: `/v1/admin/badges/${badgeId}`, method: 'PUT', data }),
  deleteBadge: (badgeId: string) =>
    request<void>({ url: `/v1/admin/badges/${badgeId}`, method: 'DELETE' }),
  toggleBadgeState: (badgeId: string, state: number) =>
    request<void>({ url: `/v1/admin/badges/${badgeId}/state`, method: 'PUT', params: { state } }),
  awardBadge: (userId: string, badgeId: string, awardedBy?: string) =>
    request<void>({ url: '/v1/admin/badges/award', method: 'POST', params: { userId, badgeId, awardedBy: awardedBy || 'admin' } }),
  revokeBadge: (userId: string, badgeId: string) =>
    request<void>({ url: '/v1/admin/badges/revoke', method: 'DELETE', params: { userId, badgeId } }),
  getErrands: (params: { page?: number; pageSize?: number; keyword?: string; state?: number }) =>
    request<PageResult<ErrandOrder>>({ url: '/v1/admin/errands', params: params as Record<string, string | number | boolean | undefined> }),
  getPayments: (params: { page?: number; pageSize?: number; keyword?: string; state?: number }) =>
    request<PageResult<PayRecord>>({ url: '/v1/admin/payments', params: params as Record<string, string | number | boolean | undefined> }),
  getPaymentStats: () => request<Record<string, number>>({ url: '/v1/admin/payments/stats' }),
  getSystemMonitor: () => request<Record<string, unknown>>({ url: '/v1/admin/monitor' }),
  getAITokenStats: () => request<Record<string, number>>({ url: '/v1/admin/ai-token/stats' }),
  // 管理端按用户 AI 用量分页查询 — AdminMonitorController GET /v1/admin/ai-token/usage
  // （每行: userId/nickname/balance/totalRecharge/totalConsume/updateTime，支持 userId/昵称模糊搜索）
  getAITokenUsage: (params: { page?: number; pageSize?: number; keyword?: string; schoolId?: number }) =>
    request<PageResult<AITokenUsageRow>>({ url: '/v1/admin/ai-token/usage', params: params as Record<string, string | number | boolean | undefined> }),
  updateAlertThresholds: (data: Record<string, number>) =>
    request<Record<string, number>>({ url: '/v1/admin/monitor/thresholds', method: 'PUT', data }),
  // P0-1: 密码迁移工具已下线，删除 migratePasswords API
  // 学校管理 CRUD — 对应后端 AdminSchoolController /v1/admin/schools
  getSchools: (params?: { page?: number; pageSize?: number; keyword?: string }) =>
    request<PageResult<Record<string, unknown>>>({ url: '/v1/admin/schools', params: params as Record<string, string | number | boolean | undefined> | undefined }),
  getAllSchools: () => request<Record<string, unknown>[]>({ url: '/v1/admin/schools/all' }),
  createSchool: (data: { schoolName: string; appId?: string; state?: number }) =>
    request<Record<string, unknown>>({ url: '/v1/admin/schools', method: 'POST', data }),
  updateSchool: (schoolId: number, data: { schoolName?: string; appId?: string; state?: number }) =>
    request<void>({ url: `/v1/admin/schools/${schoolId}`, method: 'PUT', data }),
  deleteSchool: (schoolId: number) =>
    request<void>({ url: `/v1/admin/schools/${schoolId}`, method: 'DELETE' }),
  // 学生认证审核 — 对应后端 AdminCertificationController
  // GET /v1/admin/certification/list: 认证列表（state: 0=待审 1=已通过 2=已拒绝）
  getVerifications: (params: { page?: number; pageSize?: number; state?: number; schoolId?: number }) =>
    request<PageResult<Record<string, unknown>>>({ url: '/v1/admin/certification/list', params: params as Record<string, string | number | boolean | undefined> }),
  // POST /v1/admin/certification/{id}/approve: 通过认证
  approveVerification: (id: string) =>
    request<void>({ url: `/v1/admin/certification/${id}/approve`, method: 'POST' }),
  // POST /v1/admin/certification/{id}/reject: 驳回认证（含驳回原因）
  rejectVerification: (id: string, reason: string) =>
    request<void>({ url: `/v1/admin/certification/${id}/reject`, method: 'POST', params: { reason } }),
}

// ============ Content API ============
export const contentApi = {
  publish: (data: Record<string, unknown>) => request<void>({ url: '/v1/content/publish', method: 'POST', data }),
  getHome: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/content/home', params: params as Record<string, string | number | boolean | undefined> }),
  // 修复: 管理端删除走 /v1/admin 前缀（原指向用户端点会因"调用者≠帖主"恒 403）
  delete: (contentId: string) => request<void>({ url: `/v1/admin/contents/${contentId}`, method: 'DELETE' }),
  getSchools: (appId?: string) => request<unknown[]>({ url: '/v1/content/schools', params: { appId } }),
}

// ============ Comment API ============
export const commentApi = {
  publish: (data: Record<string, unknown>) => request<void>({ url: '/v1/comment/publish', method: 'POST', data }),
  delete: (commentId: string) => request<void>({ url: `/v1/comment/${commentId}`, method: 'DELETE' }),
}

// ============ Plate API ============
export const plateApi = {
  create: (data: Record<string, unknown>) => request<void>({ url: '/v1/plate/create', method: 'POST', data }),
  list: () => request<Record<string, unknown>[]>({ url: '/v1/plate/list' }),
  detail: (plateId: string) => request<Record<string, unknown>>({ url: `/v1/plate/${plateId}` }),
  join: (plateId: string) => request<void>({ url: `/v1/plate/${plateId}/join`, method: 'POST' }),
  page: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/plate/page', params: params as Record<string, string | number | boolean | undefined> }),
  // A19修复: 添加更新和删除方法
  update: (plateId: string, data: Record<string, unknown>) => request<void>({ url: `/v1/plate/${plateId}`, method: 'PUT', data }),
  delete: (plateId: string) => request<void>({ url: `/v1/plate/${plateId}`, method: 'DELETE' }),
}

// ============ Errand API ============
export const errandApi = {
  publish: (data: Record<string, unknown>) => request<void>({ url: '/v1/errand/publish', method: 'POST', data }),
  list: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/errand/list', params: params as Record<string, string | number | boolean | undefined> }),
  detail: (id: string) => request<Record<string, unknown>>({ url: `/v1/errand/${id}` }),
  cancel: (id: string) => request<void>({ url: `/v1/errand/${id}/cancel`, method: 'POST' }),
}

// ============ Party API ============
export const partyApi = {
  create: (data: Record<string, unknown>) => request<void>({ url: '/v1/party/create', method: 'POST', data }),
  list: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/party/list', params: params as Record<string, string | number | boolean | undefined> }),
  detail: (id: string | number) => request<Record<string, unknown>>({ url: `/v1/party/${id}` }),
  join: (id: string) => request<void>({ url: `/v1/party/${id}/join`, method: 'POST' }),
  // 新增：更新组局状态（用于关闭/取消组局）
  updateStatus: (id: string, status: number) => request<void>({ url: `/v1/party/${id}/status`, method: 'PUT', params: { status } }),
  // 管理端强制关闭组局 — AdminPartyController PUT /v1/admin/party/{id}/close
  // （绕过"操作者必须是组局创建者"校验，status→2 已结束，幂等）
  adminClose: (id: string) => request<void>({ url: `/v1/admin/party/${id}/close`, method: 'PUT' }),
}

// ============ Chat API ============
export const chatApi = {
  list: () => request<unknown[]>({ url: '/v1/chat/list' }),
}

// ============ Remind API ============
export const remindApi = {
  page: (page = 1, pageSize = 10) => request<PageResult<unknown>>({ url: '/v1/remind/page', params: { page, pageSize } }),
  unread: () => request<number>({ url: '/v1/remind/unread' }),
}

// ============ Secondhand API (Admin) ============
// P0-9修复: 管理后台使用 admin 专用接口，全状态分页/强制下架
export const secondhandApi = {
  list: (params: {
    page?: number
    size?: number
    status?: number
    keyword?: string
    orderKind?: string
    schoolId?: number
  }) => request<PageResult<unknown>>({ url: '/v1/admin/secondhand', params: params as Record<string, string | number | boolean | undefined> }),
  detail: (id: string) => request<Record<string, unknown>>({ url: `/v1/admin/secondhand/${id}` }),
  updateStatus: (id: string, status: number) =>
    request<void>({ url: `/v1/admin/secondhand/${id}/status`, method: 'PUT', params: { status } }),
  // P2: 运营看板
  dashboard: (schoolId?: number) => request<Record<string, number>>({ url: '/v1/admin/secondhand/dashboard', params: { schoolId } }),
  // P2: 纠纷仲裁
  getArbitrationList: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/admin/secondhand/arbitration', params: params as Record<string, string | number | boolean | undefined> }),
  forceRelease: (id: string) => request<void>({ url: `/v1/admin/secondhand/arbitration/${id}/release`, method: 'PUT' }),
  forceRefund: (id: string) => request<void>({ url: `/v1/admin/secondhand/arbitration/${id}/refund`, method: 'PUT' }),
  // P3: 在途资金监控
  escrowFund: () => request<Record<string, number>>({ url: '/v1/admin/secondhand/escrow-fund' }),
  // 管理端删除商品 — AdminSecondhandController DELETE /v1/admin/secondhand/{id}
  // （在途担保中的订单返回 80001/404，ApiError.message 为后端原始提示）
  adminDelete: (id: string) => request<void>({ url: `/v1/admin/secondhand/${id}`, method: 'DELETE' }),
  // P2: 结算模式切换（平台代持/微信分账/电商收付通）
  getSettlementMode: () => request<string>({ url: '/v1/admin/secondhand/settlement-mode' }),
  setSettlementMode: (mode: string) =>
    request<string>({ url: '/v1/admin/secondhand/settlement-mode', method: 'PUT', params: { mode } }),
}

// ============ SecondHand Chat API ============
export const secondhandChatApi = {
  list: (chaterId?: string) => request<unknown[]>({ url: '/v1/secondhand-chat/list', params: chaterId ? { chaterId } : undefined }),
  unread: () => request<number>({ url: '/v1/secondhand-chat/unread' }),
}

// ============ Search API ============
export const searchApi = {
}

// ============ Payment API ============
export const paymentApi = {
}

// ============ OSS API ============
export const ossApi = {
  uploadImage: (file: File, folder?: string) => {
    const formData = new FormData()
    formData.append('file', file)
    return request<string>({ url: '/v1/upload/image', method: 'POST', data: formData, params: folder ? { folder } : undefined })
  },
}

// ============ AI API ============
export const aiApi = {
}

// ============ RAG API ============
export const ragApi = {
}

// ============ Score API ============
export const scoreApi = {
  records: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/score/records', params: params as Record<string, string | number | boolean | undefined> }),
  // 管理端跨用户积分流水 — AdminScoreController GET /v1/admin/score/records
  // （返回 ScoreRecord 实体分页；userId 精确过滤，actionType 按事件类型过滤，
  //   schoolId 仅超管可指定，非超管后端强制按 JWT 租户过滤）
  adminRecords: (params: { page?: number; pageSize?: number; userId?: string; actionType?: number; schoolId?: number }) =>
    request<PageResult<AdminScoreRecord>>({ url: '/v1/admin/score/records', params: params as Record<string, string | number | boolean | undefined> }),
}

// ============ Lottery API ============
export const lotteryApi = {
  create: (data: Record<string, unknown>) => request<void>({ url: '/v1/lottery/create', method: 'POST', data }),
  cancel: (lotteryId: string) => request<void>({ url: '/v1/lottery/cancel', method: 'POST', params: { lotteryId } }),
  prizes: (lotteryId: string) => request<unknown[]>({ url: '/v1/lottery/prizes', params: { lotteryId } }),
  // 新增：管理员获取抽奖列表
  adminList: (params: { page?: number; pageSize?: number; schoolId?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/admin/lottery/list', params: params as Record<string, string | number | boolean | undefined> }),
  // 管理员强制开奖
  adminDraw: (id: string) => request<void>({ url: `/v1/admin/lottery/${id}/draw`, method: 'POST' }),
  // 管理员取消抽奖
  adminCancel: (id: string) => request<void>({ url: `/v1/admin/lottery/${id}/cancel`, method: 'PUT' }),
  // 邀请码抽奖参与名单（管理）— AdminInviteCodeController GET /v1/admin/invite-code/{lotteryId}/participants
  // （按 lotteryId 分页返回全部参与者，含中奖标记 isWinner）
  adminInviteParticipants: (lotteryId: string, params?: { page?: number; pageSize?: number }) =>
    request<PageResult<InviteCodeParticipant>>({
      url: `/v1/admin/invite-code/${lotteryId}/participants`,
      params: params as Record<string, string | number | boolean | undefined> | undefined,
    }),
}

// ============ Rating API ============
export const ratingApi = {
  categoryList: (schoolId: number) => request<unknown[]>({ url: '/v1/rating/category/list', params: { schoolId } }),
  // ADMIN-RATING-01修复: 添加分页参数，改为服务端分页
  objectList: (params: { schoolId: number; categoryId?: number; keyword?: string; page?: number; pageSize?: number }) =>
    request<{ list: unknown[]; total: number }>({ url: '/v1/rating/object/list', params: params as Record<string, string | number | boolean | undefined> }),
  scoreList: (objectId: number) => request<unknown[]>({ url: '/v1/rating/score/list', params: { objectId } }),
}

// ============ Reward API ============
export const rewardApi = {
  create: (data: Record<string, unknown>) => request<void>({ url: '/v1/reward/create', method: 'POST', data }),
  // BUG-8修复: 管理员审核悬赏（finish 为发布者专属接口，管理员调用恒 403）
  // 对应后端 AdminRewardController PUT /v1/admin/reward/{id}/audit?approved=
  adminAudit: (rewardId: string, approved: boolean) =>
    request<void>({ url: `/v1/admin/reward/${rewardId}/audit`, method: 'PUT', params: { approved } }),
  // 新增：管理员获取悬赏列表
  adminList: (params: { page?: number; pageSize?: number; schoolId?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/admin/reward/list', params: params as Record<string, string | number | boolean | undefined> }),
  // 管理端结赏 — AdminRewardController PUT /v1/admin/reward/{id}/settle
  // （状态流转与正常结赏一致: 1→2 记录 endTime；仅已领取(1)可结赏，幂等）
  adminSettle: (rewardId: string) =>
    request<void>({ url: `/v1/admin/reward/${rewardId}/settle`, method: 'PUT' }),
}

// ============ TaskOrder API ============
export const taskOrderApi = {
  create: (data: Record<string, unknown>) => request<void>({ url: '/v1/task-order/create', method: 'POST', data }),
  list: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/task-order/list', params: params as Record<string, string | number | boolean | undefined> }),
  detail: (orderId: string) => request<Record<string, unknown>>({ url: `/v1/task-order/${orderId}` }),
  cancel: (orderId: string) => request<void>({ url: `/v1/task-order/${orderId}/cancel`, method: 'POST' }),
  // 管理端修改任务订单状态 — AdminTaskOrderController PUT /v1/admin/task-order/{id}/state?state=
  // （绕过发布者限制但保留状态机校验: 仅 3=已完成 / 10=已取消，非法流转 80001，幂等）
  adminUpdateState: (orderId: string, state: 3 | 10) =>
    request<void>({ url: `/v1/admin/task-order/${orderId}/state`, method: 'PUT', params: { state } }),
}

// ============ Admire API ============
export const admireApi = {
}

// ============ Inform API ============
export const informApi = {
  page: (params: { page?: number; pageSize?: number; schoolId?: number; state?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/inform/page', params: params as Record<string, string | number | boolean | undefined> }),
  handle: (informId: string, state: number) =>
    request<void>({ url: `/v1/inform/${informId}/handle`, method: 'POST', params: { state } }),
}

// ============ Auxiliary API ============
export const auxiliaryApi = {
}

// ============ Operation API ============
export const operationApi = {
  signupCreate: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/operation/signup/create', method: 'POST', data }),
  // BUG-3修复: 后端 @RequestParam 读 page（原 pageNum 被忽略导致翻页失效）
  signupList: (params: { ownerId?: string; kind?: number; state?: number; schoolId?: number; alumniOnly?: number; page?: number; pageSize?: number }) =>
    request<Record<string, unknown>>({ url: '/v1/operation/signup/list', params: params as Record<string, string | number | boolean | undefined> }),
  // A5修复: 新增 signupDelete 方法，删除报名活动时调用专用接口
  signupDelete: (activityId: string) =>
    request<void>({ url: `/v1/operation/signup/${activityId}`, method: 'DELETE' }),
  courseAdminList: (params?: { schoolId?: number; keyword?: string; page?: number; pageSize?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/operation/course/admin/list', params: params as Record<string, string | number | boolean | undefined> | undefined }),
  courseDelete: (courseId: string) =>
    request<void>({ url: `/v1/operation/course/${courseId}`, method: 'DELETE' }),
}

// ============ Common API ============
export const commonApi = {
}

// ============ Page Builder API ============
export const pageBuilderApi = {
  list: () => request<PageTemplate[]>({ url: '/v1/page-builder/list' }),
  detail: (id: string) => request<PageTemplate>({ url: `/v1/page-builder/${id}` }),
  save: (data: Record<string, unknown>) => request<Record<string, unknown>>({ url: '/v1/page-builder/save', method: 'POST', data }),
  saveDraft: (data: {
    id?: string
    pageName: string
    pageKey: string
    pageType?: number
    schema: string
    expectedVersion?: number
    clientMutationId?: string
  }) => request<PageTemplateDraftResult>({ url: '/v1/page-builder/draft', method: 'POST', data }),
  delete: (id: string) => request<void>({ url: `/v1/page-builder/${id}`, method: 'DELETE' }),
  publish: (id: string) => request<void>({ url: `/v1/page-builder/${id}/publish`, method: 'POST' }),
  publishVersion: (id: string, data?: {
    expectedVersion?: number
    revisionId?: string
    releaseId?: string
    releaseNote?: string
  }) => request<PageTemplateReleaseResult>({ url: `/v1/page-builder/${id}/publish-version`, method: 'POST', data }),
  versions: (id: string, params?: { page?: number; pageSize?: number }) =>
    request<{ list: PageTemplateRevision[]; total: number; page: number; pageSize: number; hasMore: boolean }>({
      url: `/v1/page-builder/${id}/versions`, params,
    }),
  rollback: (id: string, data: { targetRevisionId: string; expectedVersion?: number }) =>
    request<PageTemplateDraftResult>({ url: `/v1/page-builder/${id}/rollback`, method: 'POST', data }),
  // ============ 云端模板库（pm-editor P1-6） ============
  templates: (params?: { page?: number; pageSize?: number; keyword?: string }) =>
    request<PageResult<PageBuilderTemplate>>({ url: '/v1/page-builder/templates', params: params as Record<string, string | number | boolean | undefined> }),
  templateDetail: (id: string) =>
    request<PageBuilderTemplate>({ url: `/v1/page-builder/templates/${id}` }),
  createTemplate: (data: { name: string; description?: string; schema: string; thumbUrl?: string }) =>
    request<PageBuilderTemplate>({ url: '/v1/page-builder/templates', method: 'POST', data }),
  deleteTemplate: (id: string) =>
    request<void>({ url: `/v1/page-builder/templates/${id}`, method: 'DELETE' }),
  // ============ 真机预览（pm-editor P1-7，mini 侧后续消费） ============
  previewSchema: (id: string) =>
    request<PagePreviewSchema>({ url: `/v1/page-builder/${id}/preview-schema` }),
}

// ============ BbsConfig Admin API ============
// P1-架构5修复: 统一配置管理，合并 configApi 到 bbsConfigApi
export const bbsConfigApi = {
  // 获取配置列表（带学校ID筛选）
  list: (params?: { schoolId?: number }) =>
    request<unknown[]>({ url: '/v1/common/admin/configs', params: params as Record<string, string | number | boolean | undefined> }),
  // 获取单个配置（P1-架构5: 从 configApi 合并而来）
  get: (configKey: string, params?: { schoolId?: number }) =>
    request<Record<string, unknown>>({ url: `/v1/common/admin/config/${encodeURIComponent(configKey)}`, params: params as Record<string, string | number | boolean | undefined> | undefined }),
  // 保存或更新配置
  // 修复: configValue 是 JSON 字符串，可能很长，改用 request body 传输而非 URL query params，避免 URL 超长截断
  save: (data: { configKey: string; configValue: string; schoolId?: number; description?: string }) =>
    request<Record<string, unknown>>({
      url: `/v1/common/admin/config/${encodeURIComponent(data.configKey)}`,
      method: 'PUT',
      data: { configValue: data.configValue, schoolId: data.schoolId, description: data.description },
    }),
  // 删除配置
  delete: (configKey: string, params?: { schoolId?: number }) =>
    request<void>({ url: `/v1/common/admin/config/${encodeURIComponent(configKey)}`, method: 'DELETE', params }),
}

// ============ 公告管理 API ============
// FE-004修复: 公告 API 不再复用 signup API (kind=99)，改为独立 /v1/announcement/* 端点
// 后端 ARCH-008 完成独立 announcement 表后即可对接
export const announcementApi = {
  list: (params?: { page?: number; pageSize?: number; type?: number; state?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/announcement/list', params: params as Record<string, string | number | boolean | undefined> | undefined }),
  adminList: (params?: { page?: number; pageSize?: number; type?: number; state?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/announcement/admin/list', params: params as Record<string, string | number | boolean | undefined> | undefined }),
  create: (data: Record<string, unknown>) =>
    request<{ id?: string }>({ url: '/v1/announcement/create', method: 'POST', data }),
  update: (id: string, data: Record<string, unknown>) =>
    request<void>({ url: `/v1/announcement/${id}`, method: 'PUT', data }),
  publish: (id: string) =>
    request<void>({ url: `/v1/announcement/${id}/publish`, method: 'POST' }),
  unpublish: (id: string) =>
    request<void>({ url: `/v1/announcement/${id}/unpublish`, method: 'POST' }),
  delete: (id: string) =>
    request<void>({ url: `/v1/announcement/${id}`, method: 'DELETE' }),
}

// ============ 支付配置 API ============
export const payConfigApi = {
  getWechat: () => request<Record<string, unknown>>({ url: '/v1/admin/pay-config/wechat' }),
  saveWechat: (data: Record<string, unknown>) =>
    request<Record<string, unknown>>({ url: '/v1/admin/pay-config/wechat', method: 'POST', data }),
  uploadPrivateKey: (file: File) => {
    const formData = new FormData()
    formData.append('file', file)
    return request<Record<string, unknown>>({ url: '/v1/admin/pay-config/wechat/private-key', method: 'POST', data: formData })
  },
  getTianque: () => request<Record<string, unknown>>({ url: '/v1/admin/pay-config/tianque' }),
  saveTianque: (data: Record<string, unknown>) =>
    request<Record<string, unknown>>({ url: '/v1/admin/pay-config/tianque', method: 'POST', data }),
  test: () => request<Record<string, unknown>>({ url: '/v1/admin/pay-config/test', method: 'POST' }),
}

// ============ 系统配置 API（已合并到 bbsConfigApi）============
// P1-架构5修复: configApi 已合并到 bbsConfigApi，统一配置管理
// 旧代码可使用 bbsConfigApi.get('__system_config') 替代 configApi.get()
// 旧代码可使用 bbsConfigApi.save({configKey: '__system_config', ...}) 替代 configApi.save()
export const configApi = {
  get: () => bbsConfigApi.get('__system_config'),
  save: (data: Record<string, unknown>) =>
    bbsConfigApi.save({ configKey: '__system_config', configValue: JSON.stringify(data), schoolId: 0, description: '系统配置' }),
}

// ============ 跑腿骑手 API ============
export const riderApi = {
  info: () => request<Record<string, unknown>>({ url: '/v1/rider/info' }),
  list: (params: { page?: number; pageSize?: number; schoolId?: number; auditState?: number; isBanned?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/rider/list', params: params as Record<string, string | number | boolean | undefined> }),
  audit: (riderId: string, auditState: number, reason?: string) =>
    request<void>({ url: `/v1/rider/${riderId}/audit`, method: 'PUT', params: { auditState, reason } }),
  toggleBan: (riderId: string) => request<void>({ url: `/v1/rider/${riderId}/ban`, method: 'PUT' }),
}

// ============ 钱包 API ============
export const walletApi = {
  // A6修复: records 支持 targetUserId 参数，查指定骑手流水而非当前管理员
  records: (page = 1, pageSize = 10, targetUserId?: string) =>
    request<PageResult<unknown>>({ url: '/v1/wallet/records', params: { page, pageSize, targetUserId } as Record<string, string | number | boolean | undefined> }),
}

// ============ 课表导入 API ============
export const courseImportApi = {
  importExcel: (file: File) => {
    const formData = new FormData()
    formData.append('file', file)
    return request<unknown[]>({ url: '/v1/course/import/excel', method: 'POST', data: formData })
  },
  list: () => request<unknown[]>({ url: '/v1/course/import/list' }),
}

// ============ 操作日志 API ============
// B5修复: 删除重复的 getCurrentSchoolId 定义，已从 core.ts 导入

/** BUG-3修复: 后端 /v1/operation/record/list 返回 MyBatis-Plus Page，序列化为 { records, total, ... } 对象 */
interface OperationRecordPage {
  records?: unknown[]
  total?: number
  size?: number
  current?: number
  pages?: number
}

export const logApi = {
  /**
   * BUG-3修复（操作日志页恒为空）:
   * 1. 分页参数名对齐后端 @RequestParam page/pageSize（原发送 pageNum 被后端忽略，永远第 1 页）
   * 2. 不再下发 schoolId — 后端 SEC-REC-01 修复后从 JWT 获取（保留入参类型兼容旧调用方，运行时忽略）
   * 3. 将 Page 对象解包为统一 PageResult 结构（调用方按数组判断导致列表恒为空）
   */
  list: async (params?: { page?: number; pageSize?: number; schoolId?: number; userId?: string; action?: string }): Promise<PageResult<unknown>> => {
    const page = params?.page || 1
    const pageSize = params?.pageSize || 20
    const data = await request<OperationRecordPage>({
      url: '/v1/operation/record/list',
      params: {
        page,
        pageSize,
        ...(params?.userId ? { userId: params.userId } : {}),
        ...(params?.action ? { action: params.action } : {}),
      },
    })
    const records = Array.isArray(data?.records) ? data.records : []
    return {
      list: records,
      total: typeof data?.total === 'number' ? data.total : records.length,
      page,
      pageSize,
      hasMore: false,
    }
  },
}

// ============ 用户反馈 API ============
export type FeedbackStatus = 'pending' | 'processing' | 'resolved' | 'closed'
export type FeedbackType = 'bug' | 'suggestion' | 'complaint' | 'other'

export interface AdminFeedback {
  id: string
  userId?: string
  schoolId?: number
  type: FeedbackType | string
  content: string
  contact?: string
  status: FeedbackStatus | string
  reply?: string
  createdAt?: string
  updatedAt?: string
}

export const feedbackApi = {
  list: (params?: { page?: number; pageSize?: number; status?: FeedbackStatus }) =>
    request<PageResult<AdminFeedback>>({
      url: '/v1/feedback/admin/list',
      params: params as Record<string, string | number | boolean | undefined> | undefined,
    }),
  update: (id: string, data: { status: FeedbackStatus; reply?: string }) =>
    request<void>({ url: `/v1/feedback/admin/${id}`, method: 'PUT', data }),
}

// ============ 社交功能 API ============
// A2/B2修复: 补全社交功能API，添加batchNum参数
export const socialFeatureApi = {
  // 七日情侣配对名单（管理）— AdminSevenDayController GET /v1/admin/seven-day/couples
  // （分页返回已成对 couple；batchNum 过滤批次；schoolId 仅超管可指定）
  adminSevenDayCouples: (params: { page?: number; pageSize?: number; batchNum?: string; schoolId?: number }) =>
    request<PageResult<SevenDayCouple>>({ url: '/v1/admin/seven-day/couples', params: params as Record<string, string | number | boolean | undefined> }),
  // 邀请码抽奖
  inviteCodeInfo: () => request<Record<string, unknown>>({ url: '/v1/social/invite-code/info' }),
}

// ============ 活动报名 API ============
// A3修复: 补全活动API，对齐后端ActivityController 12个接口
export const activityApi = {
  // 活动管理
  create: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/activity', method: 'POST', data }),
  list: (params: { ownerId?: string; kind?: number; state?: number; schoolId?: number; alumniOnly?: number; page?: number; pageSize?: number }) =>
    request<Record<string, unknown>>({ url: '/v1/activity/list', params: params as Record<string, string | number | boolean | undefined> }),
  adminList: (params: { ownerId?: string; kind?: number; state?: number; alumniOnly?: number; page?: number; pageSize?: number }) =>
    request<Record<string, unknown>>({ url: '/v1/activity/admin/list', params: params as Record<string, string | number | boolean | undefined> }),
  detail: (activityId: string) => request<Record<string, unknown>>({ url: `/v1/activity/${activityId}` }),
  getParticipants: (activityId: string, params?: { page?: number; pageSize?: number }) =>
    request<Record<string, unknown>>({ url: `/v1/activity/${activityId}/participants`, params: params as Record<string, string | number | boolean | undefined> | undefined }),
  cancel: (activityId: string) =>
    request<void>({ url: `/v1/operation/signup/${activityId}`, method: 'DELETE' }),
}

// ============ 积分兑换 API ============
// A4修复: 补全管理后台积分兑换API
export const exchangeApi = {
}

// ============ 打卡活动 API ============
// A5修复: 补全管理后台打卡活动API
export const clockInApi = {
  getList: (params?: { page?: number; pageSize?: number; schoolId?: number; state?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/clock-in/activity/list', params: params as Record<string, string | number | boolean | undefined> | undefined }),
  detail: (activityId: string) =>
    request<Record<string, unknown>>({ url: `/v1/clock-in/activity/${activityId}` }),
  create: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/clock-in/activity/create', method: 'POST', data }),
  update: (activityId: string, data: Record<string, unknown>) =>
    request<void>({ url: `/v1/clock-in/activity/${activityId}`, method: 'PUT', data }),
  delete: (activityId: string) =>
    request<void>({ url: `/v1/clock-in/activity/${activityId}`, method: 'DELETE' }),
}

// ============ 题库管理 API ============
// 对应后端 ExamineQuestionController /v1/examine/* + AdminExamineController /v1/admin/examine/*
export const examineApi = {
  /** 随机获取认证题目（用户端） */
  list: (params: { page?: number; pageSize?: number; schoolId?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/admin/examine/list', params: params as Record<string, string | number | boolean | undefined> }),
  /** [Admin] 新增题目 */
  create: (data: Record<string, unknown>) =>
    request<Record<string, unknown>>({ url: '/v1/admin/examine', method: 'POST', data }),
  /** [Admin] 更新题目 */
  update: (id: number | string, data: Record<string, unknown>) =>
    request<void>({ url: `/v1/admin/examine/${id}`, method: 'PUT', data }),
  /** [Admin] 删除题目 */
  delete: (id: number | string) =>
    request<void>({ url: `/v1/admin/examine/${id}`, method: 'DELETE' }),
}

// ============ 拉黑管理 API ============
// 对应后端 AuxiliaryController 拉黑相关接口 + AdminBlockController /v1/admin/block/*
export const blockApi = {
  /** 切换拉黑状态（用户端） */
  list: (params: { page?: number; pageSize?: number; userId?: string; targetId?: string }) =>
    request<PageResult<unknown>>({ url: '/v1/admin/block/list', params: params as Record<string, string | number | boolean | undefined> }),
  /** [Admin] 解除拉黑 */
  unblock: (recordId: string) =>
    request<void>({ url: `/v1/admin/block/${recordId}`, method: 'DELETE' }),
}

// ============ 信息卡片管理 API ============
// 对应后端 OperationController infocard 相关接口
export const infocardApi = {
  /** 获取信息卡片列表 */
  list: (params: { schoolId: number; kind?: number }) =>
    request<unknown[]>({ url: '/v1/operation/infocard/list', params: params as Record<string, string | number | boolean | undefined> }),
  /** 新增信息卡片 */
  create: (data: Record<string, unknown>) =>
    request<Record<string, unknown>>({ url: '/v1/operation/infocard/create', method: 'POST', data }),
  /** 更新信息卡片 */
  update: (id: string, data: Record<string, unknown>) =>
    request<void>({ url: `/v1/operation/infocard/${id}`, method: 'PUT', data }),
  /** 删除信息卡片 */
  delete: (id: string) =>
    request<void>({ url: `/v1/operation/infocard/${id}`, method: 'DELETE' }),
}

// ============ 广告管理 API ============
// B-8: 对应后端 AdminAdvertisementController /v1/admin/adv/*
export const advertisementApi = {
  /** [Admin] 广告列表 */
    list: (params: { page?: number; pageSize?: number; schoolId?: number; state?: number; showPosition?: string }) =>
    request<PageResult<unknown>>({ url: '/v1/admin/adv/list', params: params as Record<string, string | number | boolean | undefined> }),
  /** [Admin] 新增广告 */
  create: (data: Record<string, unknown>) =>
    request<Record<string, unknown>>({ url: '/v1/admin/adv', method: 'POST', data }),
  /** [Admin] 更新广告 */
  update: (advId: string, data: Record<string, unknown>) =>
    request<void>({ url: `/v1/admin/adv/${advId}`, method: 'PUT', data }),
  /** [Admin] 删除广告 */
  delete: (advId: string) =>
    request<void>({ url: `/v1/admin/adv/${advId}`, method: 'DELETE' }),
}

// ============ VIP 会员管理 API ============
// 对应后端 AdminVipController /v1/admin/vip/*
export const vipApi = {
  /** [Admin] VIP 记录列表 */
  list: (params: { page?: number; pageSize?: number; schoolId?: number; state?: number; userId?: string; vipType?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/admin/vip/list', params: params as Record<string, string | number | boolean | undefined> }),
  /** [Admin] 新增 VIP 记录（手动开通） */
  create: (data: Record<string, unknown>) =>
    request<Record<string, unknown>>({ url: '/v1/admin/vip', method: 'POST', data }),
  /** [Admin] 更新 VIP 记录 */
  update: (recordId: string, data: Record<string, unknown>) =>
    request<void>({ url: `/v1/admin/vip/${recordId}`, method: 'PUT', data }),
  /** [Admin] 删除 VIP 记录 */
  delete: (recordId: string) =>
    request<void>({ url: `/v1/admin/vip/${recordId}`, method: 'DELETE' }),
}

// ============ 小程序管理 API ============
export const miniAppApi = {
  /** 获取小程序配置信息 */
  getConfig: () => request<Record<string, unknown>>({ url: '/v1/admin/mini-app/config' }),
  /** 保存小程序配置 */
  saveConfig: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/admin/mini-app/config', method: 'POST', data }),
  /** 获取小程序基本信息（从微信公众平台同步） */
  getAccountInfo: () => request<Record<string, unknown>>({ url: '/v1/admin/mini-app/account-info' }),
  /** 获取小程序版本列表 */
  getVersions: () => request<unknown[]>({ url: '/v1/admin/mini-app/versions' }),
  /** 上传代码（生成体验版） */
  uploadCode: (data: { version: string; description?: string }) =>
    request<Record<string, unknown>>({ url: '/v1/admin/mini-app/upload', method: 'POST', data }),
  /** 提交审核 */
  submitAudit: (data?: { item_list?: unknown[] }) =>
    request<Record<string, unknown>>({ url: '/v1/admin/mini-app/submit-audit', method: 'POST', data }),
  /** 发布上线 */
  release: () => request<Record<string, unknown>>({ url: '/v1/admin/mini-app/release', method: 'POST' }),
  /** 版本回退 */
  revert: () => request<Record<string, unknown>>({ url: '/v1/admin/mini-app/revert', method: 'POST' }),
  /** 获取体验版二维码 */
  getTrialQrcode: () => request<{ url: string }>({ url: '/v1/admin/mini-app/trial-qrcode' }),
  /** 获取线上版二维码 */
  getReleaseQrcode: () => request<{ url: string }>({ url: '/v1/admin/mini-app/release-qrcode' }),
  /** 设置服务器域名 */
  setDomain: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/admin/mini-app/domain', method: 'POST', data }),
  /** 获取服务器域名配置 */
  getDomain: () => request<Record<string, unknown>>({ url: '/v1/admin/mini-app/domain' }),
  /** 发布页面装修到小程序 */
  publishPage: (pageId: string) =>
    request<void>({ url: `/v1/admin/mini-app/publish-page/${pageId}`, method: 'POST' }),
  /** 获取小程序页面列表（装修用） */
  getPages: () => request<unknown[]>({ url: '/v1/page-builder/list', params: { pageType: 'mini' } }),
}
