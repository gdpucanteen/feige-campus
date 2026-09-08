/**
 * API 模块定义 — 各 Controller 对应的 API 封装
 * 从原 api/index.ts 拆分
 */
import { request, getCurrentSchoolId, type PageResult } from './core'
import type {
  User, Content, ErrandOrder, PayRecord, PageTemplate, PageTemplateDraftResult,
  PageTemplateReleaseResult, PageTemplateRevision,
  AdminScoreRecord, InviteCodeParticipant, SevenDayCouple, AITokenUsageRow,
} from './types'

// ============ Auth API ============
export const authApi = {
  getPublicKey: () => request<string>({ url: '/v1/auth/public-key' }),
  wxLogin: (code: string, schoolAppId?: string) =>
    request<{ accessToken: string; refreshToken: string; userId: string }>({ url: '/v1/auth/wx-login', method: 'POST', data: { code, schoolAppId } }),
  sendSmsCode: (encryptedPhone: string) =>
    request<void>({ url: '/v1/auth/sms/send', method: 'POST', data: { encryptedPhone } }),
  phoneLogin: (encryptedPhone: string, code: string) =>
    request<{ accessToken: string; refreshToken: string; userId: string }>({ url: '/v1/auth/phone-login', method: 'POST', data: { encryptedPhone, code } }),
  refresh: (refreshToken: string) =>
    request<{ accessToken: string }>({ url: '/v1/auth/refresh', method: 'POST', data: { refreshToken } }),
  adminLogin: (username: string, encryptedPassword: string) =>
    request<{ accessToken: string; refreshToken: string; userId: string; nickname: string; avatarUrl: string; schoolId: number }>({
      url: '/v1/auth/admin/login', method: 'POST', data: { username, encryptedPassword },
    }),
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
  // B10修复: 告警阈值配置
  getAlertThresholds: () => request<Record<string, number>>({ url: '/v1/admin/monitor/thresholds' }),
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
  getVerifications: (params: { page?: number; pageSize?: number; state?: number; schoolId?: number; keyword?: string }) =>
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
  getDetail: (contentId: string) => request<Record<string, unknown>>({ url: `/v1/content/${contentId}` }),
  getHistory: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/content/history', params: params as Record<string, string | number | boolean | undefined> }),
  search: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/content/search', params: params as Record<string, string | number | boolean | undefined> }),
  getUserContents: (targetUserId: string, params: Record<string, unknown>) =>
    request<PageResult<unknown>>({ url: `/v1/content/user/${targetUserId}`, params: params as Record<string, string | number | boolean | undefined> }),
  delete: (contentId: string) => request<void>({ url: `/v1/content/${contentId}`, method: 'DELETE' }),
  updateState: (contentId: string, state: number) =>
    request<void>({ url: `/v1/content/${contentId}/state`, method: 'PUT', params: { state } }),
  like: (contentId: string) => request<void>({ url: `/v1/content/${contentId}/like`, method: 'POST' }),
  getSchools: (appId?: string) => request<unknown[]>({ url: '/v1/content/schools', params: { appId } }),
  searchSchool: (appId: string, keyword: string) =>
    request<unknown[]>({ url: '/v1/content/schools/search', params: { appId, keyword } }),
  getPlates: (schoolId: number, cateId = 0) => request<unknown[]>({ url: '/v1/content/plates', params: { schoolId, cateId } }),
  getPlateInfo: (plateId: string, userId?: string) => request<Record<string, unknown>>({ url: `/v1/content/plates/${plateId}`, params: { userId } }),
  toggleJoinPlate: (plateId: string) => request<boolean>({ url: `/v1/content/plates/${plateId}/join`, method: 'POST' }),
}

// ============ Comment API ============
export const commentApi = {
  publish: (data: Record<string, unknown>) => request<void>({ url: '/v1/comment/publish', method: 'POST', data }),
  getMain: (contentId: string, page = 1, pageSize = 10) =>
    request<PageResult<unknown>>({ url: `/v1/comment/main/${contentId}`, params: { page, pageSize } }),
  getChild: (commentId: string) => request<unknown[]>({ url: `/v1/comment/child/${commentId}` }),
  like: (commentId: string, isLike = true) =>
    request<void>({ url: `/v1/comment/${commentId}/like`, method: 'POST', params: { isLike } }),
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
  accept: (id: string) => request<void>({ url: `/v1/errand/${id}/accept`, method: 'POST' }),
  finish: (id: string) => request<void>({ url: `/v1/errand/${id}/finish`, method: 'POST' }),
  cancel: (id: string) => request<void>({ url: `/v1/errand/${id}/cancel`, method: 'POST' }),
  myOrders: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/errand/my', params: params as Record<string, string | number | boolean | undefined> }),
  appeal: (id: string, reason: string) =>
    request<void>({ url: `/v1/errand/${id}/appeal`, method: 'POST', params: { reason } }),
}

// ============ Party API ============
export const partyApi = {
  create: (data: Record<string, unknown>) => request<void>({ url: '/v1/party/create', method: 'POST', data }),
  list: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/party/list', params: params as Record<string, string | number | boolean | undefined> }),
  detail: (id: string | number) => request<Record<string, unknown>>({ url: `/v1/party/${id}` }),
  join: (id: string) => request<void>({ url: `/v1/party/${id}/join`, method: 'POST' }),
  leave: (id: string) => request<void>({ url: `/v1/party/${id}/leave`, method: 'POST' }),
  // 新增：更新组局状态（用于关闭/取消组局）
  updateStatus: (id: string, status: number) => request<void>({ url: `/v1/party/${id}/status`, method: 'PUT', params: { status } }),
  // 管理端强制关闭组局 — AdminPartyController PUT /v1/admin/party/{id}/close
  // （绕过"操作者必须是组局创建者"校验，status→2 已结束，幂等）
  adminClose: (id: string) => request<void>({ url: `/v1/admin/party/${id}/close`, method: 'PUT' }),
}

// ============ Chat API ============
export const chatApi = {
  send: (data: Record<string, unknown>) => request<void>({ url: '/v1/chat/send', method: 'POST', data }),
  messages: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/chat/messages', params: params as Record<string, string | number | boolean | undefined> }),
  markRead: (chaterId: string) => request<void>({ url: '/v1/chat/read', method: 'POST', params: { chaterId } }),
  list: () => request<unknown[]>({ url: '/v1/chat/list' }),
}

// ============ Remind API ============
export const remindApi = {
  page: (page = 1, pageSize = 10) => request<PageResult<unknown>>({ url: '/v1/remind/page', params: { page, pageSize } }),
  markRead: (id: string) => request<void>({ url: '/v1/remind/read', method: 'POST', params: { remindId: id } }),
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
  categories: () => request<unknown[]>({ url: '/v1/secondhand/categories' }),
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
}

// ============ SecondHand Chat API ============
export const secondhandChatApi = {
  send: (data: Record<string, unknown>) => request<void>({ url: '/v1/secondhand-chat/send', method: 'POST', data }),
  list: (chaterId?: string) => request<unknown[]>({ url: '/v1/secondhand-chat/list', params: chaterId ? { chaterId } : undefined }),
  markRead: (chatId: string) => request<void>({ url: `/v1/secondhand-chat/read/${chatId}`, method: 'PUT' }),
  unread: () => request<number>({ url: '/v1/secondhand-chat/unread' }),
}

// ============ Search API ============
export const searchApi = {
  content: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/search/content', params: params as Record<string, string | number | boolean | undefined> }),
  userContent: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/search/user-content', params: params as Record<string, string | number | boolean | undefined> }),
  history: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/search/history', params: params as Record<string, string | number | boolean | undefined> }),
  suggest: (keyword: string) => request<string[]>({ url: '/v1/search/suggest', params: { prefix: keyword } }),
  hotKeywords: () => request<string[]>({ url: '/v1/search/hot-keywords' }),
}

// ============ Payment API ============
export const paymentApi = {
  paymentByMiniApp: (data: { appId: string; amount: number; description?: string }) =>
    request<Record<string, unknown>>({ url: '/v1/payment/create', method: 'POST', data: { appId: data.appId, bizType: 'RECHARGE', amount: data.amount, description: data.description } }),
  // BUG-4修复: amount 必须随请求发送（后端 CreatePaymentRequest 契约字段）。
  // orderNum 不发送：后端 P1-T1.1 明确"订单号服务端生成，客户端不可指定"，
  // CreatePaymentRequest 无该字段，参数保留仅为兼容旧调用方签名。
  paymentForSecondHand: (data: { appId: string; amount: number; orderNum?: string; secondHandId?: string }) =>
    request<Record<string, unknown>>({ url: '/v1/payment/create', method: 'POST', data: { appId: data.appId, bizType: 'SECONDHAND', bizId: data.secondHandId, amount: data.amount } }),
  refund: (data: { amount: number; orderNum: string }) =>
    request<number>({ url: '/v1/payment/refund', method: 'POST', data }),
  queryStatus: (orderNum: string) =>
    request<Record<string, unknown>>({ url: '/v1/payment/paySearchStatus', params: { orderNum } }),
  paySuccessNotify: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/payment/paySuccess', method: 'POST', data }),
  refundSuccessNotify: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/payment/refundSuccess', method: 'POST', data }),
  transferSuccessNotify: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/payment/transferSuccess', method: 'POST', data }),
}

// ============ OSS API ============
export const ossApi = {
  uploadImage: (file: File, folder?: string) => {
    const formData = new FormData()
    formData.append('file', file)
    return request<string>({ url: '/v1/upload/image', method: 'POST', data: formData, params: folder ? { folder } : undefined })
  },
  uploadVideo: (file: File, folder?: string) => {
    const formData = new FormData()
    formData.append('file', file)
    return request<string>({ url: '/v1/upload/video', method: 'POST', data: formData, params: folder ? { folder } : undefined })
  },
}

// ============ AI API ============
export const aiApi = {
  getToken: () => request<Record<string, unknown>>({ url: '/v1/ai/token' }),
  rechargeToken: (amount: number, orderNum: string) =>
    request<void>({ url: '/v1/ai/token/recharge', method: 'POST', params: { amount, orderNum } }),
  search: (params: { text: string; schoolId: number; searchWay?: number }) =>
    request<Record<string, unknown>>({ url: '/v1/ai/search', params: params as Record<string, string | number | boolean | undefined> }),
  agentInfo: () => request<Record<string, unknown>>({ url: '/v1/ai/agent/info' }),
  chatStreamUrl: (message: string) => `${import.meta.env.VITE_API_BASE || ''}/v1/ai/chat/stream?message=${encodeURIComponent(message)}`,
}

// ============ RAG API ============
export const ragApi = {
  uploadKnowledge: (schoolId?: number, startTime?: string, endTime?: string) =>
    request<void>({ url: '/v1/rag/knowledge/upload', method: 'POST', params: { schoolId, startTime, endTime } }),
  cleanupDataset: (schoolId?: number) =>
    request<void>({ url: '/v1/rag/dataset/cleanup', method: 'POST', params: { schoolId } }),
  datasets: (params?: { name?: string; type?: number; schoolId?: number; page?: number; pageSize?: number }) =>
    request<unknown[]>({ url: '/v1/rag/datasets', params: params as Record<string, string | number | boolean | undefined> }),
  // B17/S3修复: 后端已改为POST方法，Token通过Header传递
  chatStream: (message: string, schoolId?: number) =>
    request<Record<string, unknown>>({ url: '/v1/rag/chat/stream', method: 'POST', data: { message, schoolId } }),
  schoolConfig: (schoolId: number) => request<Record<string, unknown>>({ url: '/v1/rag/school-config', params: { schoolId } }),
  uploadDocument: (datasetId: string, documentName: string, content: string) =>
    request<void>({ url: `/v1/rag/document/upload`, method: 'POST', params: { datasetId, documentName }, data: content }),
}

// ============ Score API ============
export const scoreApi = {
  records: (params: Record<string, unknown>) => request<PageResult<unknown>>({ url: '/v1/score/records', params: params as Record<string, string | number | boolean | undefined> }),
  balance: () => request<number>({ url: '/v1/score/balance' }),
  // 管理端跨用户积分流水 — AdminScoreController GET /v1/admin/score/records
  // （返回 ScoreRecord 实体分页；userId 精确过滤，actionType 按事件类型过滤，
  //   schoolId 仅超管可指定，非超管后端强制按 JWT 租户过滤）
  adminRecords: (params: { page?: number; pageSize?: number; userId?: string; actionType?: number; schoolId?: number }) =>
    request<PageResult<AdminScoreRecord>>({ url: '/v1/admin/score/records', params: params as Record<string, string | number | boolean | undefined> }),
}

// ============ Lottery API ============
export const lotteryApi = {
  create: (data: Record<string, unknown>) => request<void>({ url: '/v1/lottery/create', method: 'POST', data }),
  participate: (lotteryId: string) => request<void>({ url: '/v1/lottery/participate', method: 'POST', params: { lotteryId } }),
  draw: (lotteryId: string) => request<Record<string, unknown>>({ url: '/v1/lottery/draw', method: 'POST', params: { lotteryId } }),
  cancel: (lotteryId: string) => request<void>({ url: '/v1/lottery/cancel', method: 'POST', params: { lotteryId } }),
  checkParticipated: (lotteryId: string) => request<{ participated: boolean }>({ url: '/v1/lottery/checkParticipated', params: { lotteryId } }),
  prizes: (lotteryId: string) => request<unknown[]>({ url: '/v1/lottery/prizes', params: { lotteryId } }),
  detailByContent: (contentId: string) => request<Record<string, unknown>>({ url: '/v1/lottery/detail/byContent', params: { contentId } }),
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
  categoryCreate: (data: Record<string, unknown>) => request<void>({ url: '/v1/rating/category/create', method: 'POST', data }),
  categoryDelete: (categoryId: string) => request<void>({ url: `/v1/rating/category/delete/${categoryId}`, method: 'DELETE' }),
  // ADMIN-RATING-01修复: 添加分页参数，改为服务端分页
  objectList: (params: { schoolId: number; categoryId?: number; keyword?: string; page?: number; pageSize?: number }) =>
    request<{ list: unknown[]; total: number }>({ url: '/v1/rating/object/list', params: params as Record<string, string | number | boolean | undefined> }),
  objectDetail: (objectId: string) => request<Record<string, unknown>>({ url: `/v1/rating/object/${objectId}` }),
  objectCreate: (data: Record<string, unknown>) => request<void>({ url: '/v1/rating/object/create', method: 'POST', data }),
  score: (data: Record<string, unknown>) => request<void>({ url: '/v1/rating/score', method: 'POST', data }),
  scoreList: (objectId: number) => request<unknown[]>({ url: '/v1/rating/score/list', params: { objectId } }),
  scoreLike: (ratingId: string) => request<void>({ url: `/v1/rating/score/${ratingId}/like`, method: 'POST' }),
}

// ============ Reward API ============
export const rewardApi = {
  create: (data: Record<string, unknown>) => request<void>({ url: '/v1/reward/create', method: 'POST', data }),
  getByContent: (contentId: string) => request<Record<string, unknown>>({ url: `/v1/reward/content/${contentId}` }),
  claim: (rewardId: string, answerId: string) =>
    request<void>({ url: `/v1/reward/${rewardId}/claim`, method: 'POST', params: { answerId } }),
  finish: (rewardId: string) => request<void>({ url: `/v1/reward/${rewardId}/finish`, method: 'POST' }),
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
  apply: (orderId: string) => request<void>({ url: `/v1/task-order/${orderId}/apply`, method: 'POST' }),
  finish: (orderId: string) => request<void>({ url: `/v1/task-order/${orderId}/finish`, method: 'POST' }),
  cancel: (orderId: string) => request<void>({ url: `/v1/task-order/${orderId}/cancel`, method: 'POST' }),
  // 管理端修改任务订单状态 — AdminTaskOrderController PUT /v1/admin/task-order/{id}/state?state=
  // （绕过发布者限制但保留状态机校验: 仅 3=已完成 / 10=已取消，非法流转 80001，幂等）
  adminUpdateState: (orderId: string, state: 3 | 10) =>
    request<void>({ url: `/v1/admin/task-order/${orderId}/state`, method: 'PUT', params: { state } }),
}

// ============ Admire API ============
export const admireApi = {
  like: (targetId: string, isContent = 1) =>
    request<void>({ url: '/v1/admire/like', method: 'POST', params: { targetId, isContent } }),
  dislike: (targetId: string, isContent = 1) =>
    request<void>({ url: '/v1/admire/dislike', method: 'POST', params: { targetId, isContent } }),
  check: (targetId: string, isContent = 1) =>
    request<boolean>({ url: '/v1/admire/check', params: { targetId, isContent } }),
}

// ============ Inform API ============
export const informApi = {
  submit: (data: Record<string, unknown>) => request<void>({ url: '/v1/inform/submit', method: 'POST', data }),
  page: (params: { page?: number; pageSize?: number; schoolId?: number; state?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/inform/page', params: params as Record<string, string | number | boolean | undefined> }),
  handle: (informId: string, state: number) =>
    request<void>({ url: `/v1/inform/${informId}/handle`, method: 'POST', params: { state } }),
}

// ============ Auxiliary API ============
export const auxiliaryApi = {
  checkContent: (contentId: string, schoolId: number) =>
    request<Record<string, unknown>>({ url: '/v1/auxiliary/check', method: 'POST', params: { contentId, schoolId } }),
  toggleBlock: (targetId: string) =>
    request<boolean>({ url: '/v1/auxiliary/block/toggle', method: 'POST', params: { targetId } }),
  isBlocked: (targetId: string) =>
    request<boolean>({ url: '/v1/auxiliary/block/check', params: { targetId } }),
  getVotes: (contentId: string) => request<Record<string, unknown>>({ url: `/v1/auxiliary/vote/${contentId}` }),
  vote: (voteId: string) =>
    request<void>({ url: `/v1/auxiliary/vote/${voteId}`, method: 'POST' }),
  createVote: (contentId: string, isMultiple = 0, optionText: string, deadlineDays = 7) =>
    request<void>({ url: '/v1/auxiliary/vote/create', method: 'POST', params: { contentId, isMultiple, optionText, deadlineDays } }),
}

// ============ Operation API ============
export const operationApi = {
  signupCreate: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/operation/signup/create', method: 'POST', data }),
  // BUG-3修复: 后端 @RequestParam 读 page（原 pageNum 被忽略导致翻页失效）
  signupList: (params: { ownerId?: string; kind?: number; state?: number; schoolId?: number; alumniOnly?: number; page?: number; pageSize?: number }) =>
    request<Record<string, unknown>>({ url: '/v1/operation/signup/list', params: params as Record<string, string | number | boolean | undefined> }),
  signupDetail: (activityId: string) =>
    request<Record<string, unknown>>({ url: `/v1/operation/signup/${activityId}` }),
  // A5修复: 新增 signupDelete 方法，删除报名活动时调用专用接口
  signupDelete: (activityId: string) =>
    request<void>({ url: `/v1/operation/signup/${activityId}`, method: 'DELETE' }),
  courseList: (schoolId: number) =>
    request<unknown[]>({ url: '/v1/operation/course/list', params: { schoolId } }),
  courseAdminList: (params?: { schoolId?: number; keyword?: string; page?: number; pageSize?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/operation/course/admin/list', params: params as Record<string, string | number | boolean | undefined> | undefined }),
  courseAdd: (data: Record<string, unknown>) =>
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

// ============ Common API ============
export const commonApi = {
  globalSearch: (keyword: string, schoolId?: number) =>
    request<Record<string, unknown>>({ url: '/v1/common/search', params: { keyword, schoolId } }),
  hotContents: (schoolId?: number) => request<unknown[]>({ url: '/v1/common/hot', params: schoolId ? { schoolId } : undefined }),
  unreadStats: () => request<Record<string, number>>({ url: '/v1/common/unread-count' }),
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
  version: (id: string, revisionId: string) => request<PageTemplateRevision>({ url: `/v1/page-builder/${id}/versions/${revisionId}` }),
  rollback: (id: string, data: { targetRevisionId: string; expectedVersion?: number }) =>
    request<PageTemplateDraftResult>({ url: `/v1/page-builder/${id}/rollback`, method: 'POST', data }),
  getPublished: (pageKey: string) => request<Record<string, unknown>>({ url: `/v1/page-builder/published/${pageKey}` }),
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
  apply: (data: Record<string, unknown>) => request<void>({ url: '/v1/rider/apply', method: 'POST', data }),
  info: () => request<Record<string, unknown>>({ url: '/v1/rider/info' }),
  list: (params: { page?: number; pageSize?: number; schoolId?: number; auditState?: number; isBanned?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/rider/list', params: params as Record<string, string | number | boolean | undefined> }),
  audit: (riderId: string, auditState: number, reason?: string) =>
    request<void>({ url: `/v1/rider/${riderId}/audit`, method: 'PUT', params: { auditState, reason } }),
  toggleBan: (riderId: string) => request<void>({ url: `/v1/rider/${riderId}/ban`, method: 'PUT' }),
}

// ============ 钱包 API ============
export const walletApi = {
  balance: () => request<number>({ url: '/v1/wallet/balance' }),
  // FE-003修复: 金额改为 POST body 传参，避免出现在 URL 日志中
  withdraw: (amount: number, description?: string) =>
    request<Record<string, unknown>>({ url: '/v1/wallet/withdraw', method: 'POST', data: { amount, description } }),
  // A6修复: records 支持 targetUserId 参数，查指定骑手流水而非当前管理员
  records: (page = 1, pageSize = 10, targetUserId?: string) =>
    request<PageResult<unknown>>({ url: '/v1/wallet/records', params: { page, pageSize, targetUserId } as Record<string, string | number | boolean | undefined> }),
  adjust: (targetUserId: string, amount: number, description?: string) =>
    request<void>({ url: '/v1/wallet/adjust', method: 'PUT', params: { targetUserId, amount, description } }),
}

// ============ 课表导入 API ============
export const courseImportApi = {
  importExcel: (file: File) => {
    const formData = new FormData()
    formData.append('file', file)
    return request<unknown[]>({ url: '/v1/course/import/excel', method: 'POST', data: formData })
  },
  importJson: (json: string) =>
    request<unknown[]>({ url: '/v1/course/import/json', method: 'POST', data: json }),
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
  list: async (params?: { page?: number; pageSize?: number; schoolId?: number }): Promise<PageResult<unknown>> => {
    const page = params?.page || 1
    const pageSize = params?.pageSize || 20
    const data = await request<OperationRecordPage>({
      url: '/v1/operation/record/list',
      params: { page, pageSize },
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

// ============ 社交功能 API ============
// A2/B2修复: 补全社交功能API，添加batchNum参数
export const socialFeatureApi = {
  // 七日情侣
  sevenDaySignup: (batchNum: string, sex: string, education: string) =>
    request<void>({ url: '/v1/social/seven-day/signup', method: 'POST', params: { batchNum, sex, education } }),
  sevenDayInfo: (batchNum: string) =>
    request<Record<string, unknown>>({ url: '/v1/social/seven-day/info', params: { batchNum } }),
  sevenDayLike: (batchNum: string, targetUserId: string, likeState: number) =>
    request<void>({ url: '/v1/social/seven-day/like', method: 'POST', params: { batchNum, targetUserId, likeState } }),
  sevenDayJudgeLike: (batchNum: string, targetUserId: string) =>
    request<Record<string, unknown>>({ url: '/v1/social/seven-day/judge-like', method: 'POST', params: { batchNum, targetUserId } }),
  sevenDayQuit: (batchNum: string) =>
    request<void>({ url: '/v1/social/seven-day/quit', method: 'POST', params: { batchNum } }),
  sevenDayMyLikes: (batchNum: string) =>
    request<unknown[]>({ url: '/v1/social/seven-day/my-likes', params: { batchNum } }),
  sevenDayWhoLikesMe: (batchNum: string) =>
    request<unknown[]>({ url: '/v1/social/seven-day/who-likes-me', params: { batchNum } }),
  // 七日情侣配对名单（管理）— AdminSevenDayController GET /v1/admin/seven-day/couples
  // （分页返回已成对 couple；batchNum 过滤批次；schoolId 仅超管可指定）
  adminSevenDayCouples: (params: { page?: number; pageSize?: number; batchNum?: string; schoolId?: number }) =>
    request<PageResult<SevenDayCouple>>({ url: '/v1/admin/seven-day/couples', params: params as Record<string, string | number | boolean | undefined> }),
  // 邀请码抽奖
  inviteCodeInfo: () => request<Record<string, unknown>>({ url: '/v1/social/invite-code/info' }),
  inviteCodeEnter: (code: string) =>
    request<void>({ url: '/v1/social/invite-code/enter', method: 'POST', params: { code } }),
  inviteCodeDraw: () =>
    request<void>({ url: '/v1/social/invite-code/draw', method: 'POST' }),
}

// ============ 活动报名 API ============
// A3修复: 补全活动API，对齐后端ActivityController 12个接口
export const activityApi = {
  // 主办方管理
  applyOwner: (data: { ownerName: string; ownerType?: number; contactInfo?: string }) =>
    request<void>({ url: '/v1/activity/owner/apply', method: 'POST', data }),
  getMyOwnerInfo: () => request<Record<string, unknown>>({ url: '/v1/activity/owner/me' }),
  getOwnerList: (params: { schoolId?: number; state?: number; page?: number; pageSize?: number }) =>
    request<Record<string, unknown>>({ url: '/v1/activity/owner/list', params: params as Record<string, string | number | boolean | undefined> }),
  // 活动管理
  create: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/activity', method: 'POST', data }),
  list: (params: { ownerId?: string; kind?: number; state?: number; schoolId?: number; alumniOnly?: number; page?: number; pageSize?: number }) =>
    request<Record<string, unknown>>({ url: '/v1/activity/list', params: params as Record<string, string | number | boolean | undefined> }),
  adminList: (params: { ownerId?: string; kind?: number; state?: number; alumniOnly?: number; page?: number; pageSize?: number }) =>
    request<Record<string, unknown>>({ url: '/v1/activity/admin/list', params: params as Record<string, string | number | boolean | undefined> }),
  detail: (activityId: string) => request<Record<string, unknown>>({ url: `/v1/activity/${activityId}` }),
  // 报名管理
  signUp: (activityId: string, data: { name: string; phone?: string; remark?: string }) =>
    request<void>({ url: `/v1/activity/${activityId}/sign-up`, method: 'POST', data }),
  cancelSignUp: (activityId: string) =>
    request<void>({ url: `/v1/activity/${activityId}/sign-up`, method: 'DELETE' }),
  checkIn: (activityId: string) =>
    request<void>({ url: `/v1/activity/${activityId}/check-in`, method: 'POST' }),
  hasSignedUp: (activityId: string) =>
    request<boolean>({ url: `/v1/activity/${activityId}/signed-up` }),
  getParticipants: (activityId: string, params?: { page?: number; pageSize?: number }) =>
    request<Record<string, unknown>>({ url: `/v1/activity/${activityId}/participants`, params: params as Record<string, string | number | boolean | undefined> | undefined }),
  getMyActivities: (params?: { page?: number; pageSize?: number }) =>
    request<Record<string, unknown>>({ url: '/v1/activity/my', params: params as Record<string, string | number | boolean | undefined> | undefined }),
  /** [Admin] 取消活动（管理端） */
  cancel: (activityId: string) =>
    request<void>({ url: `/v1/operation/signup/${activityId}`, method: 'DELETE' }),
}

// ============ 积分兑换 API ============
// A4修复: 补全管理后台积分兑换API
export const exchangeApi = {
  getItemList: (params?: { page?: number; pageSize?: number; schoolId?: number; keyword?: string }) =>
    request<PageResult<unknown>>({ url: '/v1/exchange/admin/items', params: params as Record<string, string | number | boolean | undefined> | undefined }),
  createItem: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/exchange/admin/items', method: 'POST', data }),
  updateItem: (itemId: string, data: Record<string, unknown>) =>
    request<void>({ url: `/v1/exchange/admin/items/${itemId}`, method: 'PUT', data }),
  deleteItem: (itemId: string) =>
    request<void>({ url: `/v1/exchange/admin/items/${itemId}`, method: 'DELETE' }),
  getRecords: (params?: { page?: number; pageSize?: number; userId?: string; state?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/exchange/records', params: params as Record<string, string | number | boolean | undefined> | undefined }),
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
  getRecords: (activityId: string, params?: { page?: number; pageSize?: number }) =>
    request<PageResult<unknown>>({ url: '/v1/clock-in/all-records', params: { activityId, ...(params || {}) } as Record<string, string | number | boolean | undefined> }),
}

// ============ 题库管理 API ============
// 对应后端 ExamineQuestionController /v1/examine/* + AdminExamineController /v1/admin/examine/*
export const examineApi = {
  /** 随机获取认证题目（用户端） */
  getQuestions: (schoolId?: number, count = 5) =>
    request<unknown[]>({ url: '/v1/examine/questions', params: { schoolId, count } as Record<string, string | number | boolean | undefined> }),
  /** 提交答题认证 */
  submit: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/examine/submit', method: 'POST', data }),
  /** [Admin] 题库列表 */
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
  toggle: (targetId: string) =>
    request<boolean>({ url: '/v1/auxiliary/block/toggle', method: 'POST', params: { targetId } }),
  /** 检查是否已拉黑 */
  check: (targetId: string) =>
    request<boolean>({ url: '/v1/auxiliary/block/check', params: { targetId } }),
  /** [Admin] 拉黑记录列表 */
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
  list: (params: { page?: number; pageSize?: number; schoolId?: number; state?: number }) =>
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
