/**
 * V2 管理端与平台接口（Admin 端）。
 *
 * 管理端一律走 `/api/v2/admin/**`：跨校可见性由服务端 viewScope 决定，
 * 本模块不接受任何租户入参（`schoolId` 会被客户端直接拒绝），跨校明细只以响应的 `tenantId` 呈现。
 */
import { apiClient, generateIdempotencyKey, normalizePage, type CursorPage, type QueryParams, type RequestOptions, V2ApiError } from './client'
import type { components, operations } from '@api-schema'

type Schemas = components['schemas']
/** 结论筛选的取值域取自契约本身：页面不许自己编一个服务端不收的字符串。 */
export type AuditStateFilter = NonNullable<
  NonNullable<operations['adminListAuditLogs']['parameters']['query']>['state']>
export type AuditLog = Schemas['AuditLog']
export type AdminApproval = Schemas['AdminApproval']
export type AdminApprovalState = Schemas['AdminApprovalState']
export type AdminApprovalCreateRequest = Schemas['AdminApprovalCreateRequest']
export type AdminApprovalDecisionRequest = Schemas['AdminApprovalDecisionRequest']
export type AdminApprovalSummary = Schemas['AdminApprovalSummary']
export type AdminRewardEntry = Schemas['AdminRewardEntry']
export type AdminRewardState = Schemas['AdminRewardState']
export type AdminRewardCreateRequest = Schemas['AdminRewardCreateRequest']
export type AdminRewardUpdateRequest = Schemas['AdminRewardUpdateRequest']
export type AdminRewardFulfillRequest = Schemas['AdminRewardFulfillRequest']
export type AdminRewardCancelRequest = Schemas['AdminRewardCancelRequest']
export type AdminRewardRedemptionEntry = Schemas['AdminRewardRedemptionEntry']
export type AdminRewardRedemptionState = Schemas['AdminRewardRedemptionState']
export type AdminStatsOverview = Schemas['AdminStatsOverview']
export type AdminContentRecord = Schemas['AdminContentRecord']
export type StudentVerification = Schemas['StudentVerification']
export type SchoolAccessPolicy = Schemas['SchoolAccessPolicy']

export const ADMIN_PATHS = {
  contents: '/api/v2/admin/contents',
  content: (contentId: string) => `/api/v2/admin/contents/${contentId}`,
  // 2026-10-30 审核台揭示匿名作者：治理视角原始内容 + 掩码学号，读取即审计
  contentAuthorIdentity: (contentId: string) => `/api/v2/admin/contents/${contentId}/author-identity`,
  // 2026-10-24 治理视角评论列表（查看全文的评论区半区）
  contentComments: (contentId: string) => `/api/v2/admin/contents/${contentId}/comments`,
  contentReactionAdjustment: (contentId: string) =>
    `/api/v2/admin/contents/${encodeURIComponent(contentId)}/reaction-adjustment`,
  commentReactionAdjustment: (commentId: string) =>
    `/api/v2/admin/comments/${encodeURIComponent(commentId)}/reaction-adjustment`,
  commentPin: (commentId: string) => `/api/v2/admin/comments/${encodeURIComponent(commentId)}/pin`,
  commentUnpin: (commentId: string) => `/api/v2/admin/comments/${encodeURIComponent(commentId)}/unpin`,
  // 2026-10-06 话题管理：幂等创建 + 全量列表（与 C 端广场同投影）
  topics: '/api/v2/admin/topics',
  // 2026-10-24 话题治理：改名 / 停用（软删除）
  topic: (topicId: string) => `/api/v2/admin/topics/${topicId}`,
  userSanctions: (accountId: string) => `/api/v2/admin/users/${accountId}/sanctions`,
  userSanctionPreview: (accountId: string) => `/api/v2/admin/users/${accountId}/sanctions/preview`,
  userSanctionRevoke: (accountId: string, sanctionId: string) =>
    `/api/v2/admin/users/${accountId}/sanctions/${sanctionId}/revoke`,
  schoolSanctionAppeals: '/api/v2/admin/sanction-appeals',
  schoolSanctionAppealDecision: (appealId: string) =>
    `/api/v2/admin/sanction-appeals/${appealId}/decision`,
  // 2026-09-30 论坛治理闭环：举报裁决队列 + 裁决（折叠评论的唯一解封通道）
  reports: '/api/v2/admin/reports',
  reportDecision: (reportId: string) => `/api/v2/admin/reports/${reportId}/decision`,
  reportDmEvidence: (reportId: string) => `/api/v2/admin/reports/${reportId}/dm-evidence`,
  // 2026-11-15 内容治理申诉（W2-I-P1-002 收口）：队列 / 详情 / 裁决（权限键 forum.appeals）
  appeals: '/api/v2/admin/appeals',
  appeal: (appealId: string) => `/api/v2/admin/appeals/${appealId}`,
  appealDecision: (appealId: string) => `/api/v2/admin/appeals/${appealId}/decision`,
  // 2026-10-02 举报目标预览（B1.5 盲裁收口）：裁决前看被举报评论本体
  adminComment: (commentId: string) => `/api/v2/admin/comments/${commentId}`,
  // 2026-10-02 论坛设置中心（B5）：13 键运行参数管理端读写
  forumSettings: '/api/v2/admin/forum/settings',
  forumSettingsHistory: '/api/v2/admin/forum/settings/history',
  // V107 底部导航配置：全局底栏（items≤5 + 全局样式）管控页读写（乐观锁 + 理由）
  navConfig: '/api/v2/admin/nav-config',
  // V159 原生页皮肤：页面级 CSS 令牌覆盖（pageKey → tokens），乐观锁 + 理由
  pageSkins: '/api/v2/admin/page-skins',
  // V137 平台客服联系方式：微信客服二维码（媒体对象）+ 客服公告，GLOBAL 单行读写
  contactConfig: '/api/v2/admin/contact-config',
  users: '/api/v2/admin/users',
  orders: '/api/v2/admin/orders',
  secondhandChannelComplaints: '/api/v2/admin/secondhand/channel-complaints',
  secondhandChannelComplaint: (id: string) => `/api/v2/admin/secondhand/channel-complaints/${id}`,
  orderDetail: (id: string) => `/api/v2/admin/orders/${id}`,
  // V129 审批中心：订单强操作的二次确认单（申请→复核→执行，单次使用）
  approvals: '/api/v2/admin/approvals',
  approval: (id: string) => `/api/v2/admin/approvals/${id}`,
  approvalDecisions: (id: string) => `/api/v2/admin/approvals/${id}/decisions`,
  approvalSummary: '/api/v2/admin/approvals/summary',
  // V135 积分商城：目录读写 + 兑换队列 + 到店核销 + 撤销退分
  rewards: '/api/v2/admin/rewards',
  reward: (id: string) => `/api/v2/admin/rewards/${id}`,
  rewardRedemptions: '/api/v2/admin/rewards/redemptions',
  rewardRedemptionCancel: (id: string) => `/api/v2/admin/rewards/redemptions/${id}/cancel`,
  rewardFulfillments: '/api/v2/admin/rewards/fulfillments',
  // 2026-10-15 订单沟通记录（V86）：买卖双方私信会话只读，查看即审计
  orderConversation: (orderId: string) => `/api/v2/admin/orders/${orderId}/conversation`,
  boards: '/api/v2/admin/boards',
  announcements: '/api/v2/admin/announcements',
  announcementWithdraw: (id: string) => `/api/v2/admin/announcements/${id}/withdraw`,
  announcementDetail: (id: string) => `/api/v2/admin/announcements/${id}`,
  pages: '/api/v2/admin/pages',
  pageDrafts: '/api/v2/admin/pages/drafts',
  pageDraft: (pageId: string) => `/api/v2/admin/pages/${pageId}/drafts`,
  pageRevisions: (pageId: string) => `/api/v2/admin/pages/${pageId}/revisions`,
  pageReleases: (pageId: string) => `/api/v2/admin/pages/${pageId}/releases`,
  pageReleasesOverview: '/api/v2/admin/pages/releases',
  pageRevision: (pageId: string, revision: number) => `/api/v2/admin/pages/${pageId}/revisions/${revision}`,
  adminMedia: '/api/v2/admin/media',
  adminMediaDownloadUrl: (mediaId: string) => `/api/v2/admin/media/${mediaId}/download-url`,
  adminMediaDownloadUrlsBatch: '/api/v2/admin/media/download-urls',
  adminMediaAuditUrl: (mediaId: string) => `/api/v2/admin/media/${mediaId}/audit-url`,
  // P0-4 媒体审核台：队列只出 MEDIA 类型（服务端按 targetType 过滤，不在内存里挑）
  adminMediaModerationQueue: '/api/v2/admin/media/moderation-queue',
  adminMediaModeration: (mediaId: string) => `/api/v2/admin/media/${mediaId}/moderation`,
  activities: '/api/v2/admin/activities',
  // V94 活动报名名单 + 现场签到（名单含取消/候补行，签到只对 SIGNED_UP 生效且幂等）
  activitySignups: (activityId: string) => `/api/v2/admin/activities/${activityId}/signups`,
  activitySettle: (activityId: string) => `/api/v2/admin/activities/${activityId}/settle`,
  activitySignupCheckIn: (signupId: string) => `/api/v2/admin/activity-signups/${signupId}/check-in`,
  courses: '/api/v2/admin/courses',
  ratings: '/api/v2/admin/ratings',
  feedback: '/api/v2/admin/feedback',
  feedbackDetail: (id: string) => `/api/v2/admin/feedback/${id}`,
  feedbackFollowUp: (id: string) => `/api/v2/admin/feedback/${encodeURIComponent(id)}/follow-up`,
  feedbackAssignees: '/api/v2/admin/feedback/assignees',
  feedbackHandling: (id: string) => `/api/v2/admin/feedback/${encodeURIComponent(id)}/handling`,
  feedbackDmEvidence: (id: string) => `/api/v2/admin/feedback/${encodeURIComponent(id)}/dm-evidence`,
  auditLogs: '/api/v2/admin/audit-logs',
  exports: '/api/v2/admin/exports',
  statsOverview: '/api/v2/admin/stats/overview',
  statsRetention: '/api/v2/admin/stats/retention',
  crossTenantMetrics: '/api/v2/admin/stats/cross-tenant/metrics',
  crossTenantStats: '/api/v2/admin/stats/cross-tenant',
  crossTenantRefresh: '/api/v2/admin/stats/cross-tenant/refresh',
  verifications: '/api/v2/admin/verifications',
  verificationApprove: (id: string) => `/api/v2/admin/verifications/${id}/approve`,
  verificationReject: (id: string) => `/api/v2/admin/verifications/${id}/reject`,
  verificationRevoke: (id: string) => `/api/v2/admin/verifications/${id}/revoke`,
  // V69：凭证原图短时签名 URL（审核台查看学生上传材料）
  verificationEvidence: (id: string) => `/api/v2/admin/verifications/${id}/evidence-url`,
  policyWorkspace: (tenantId: string) => `/api/v2/admin/schools/${tenantId}/access-policy/workspace`,
  policyPreview: (tenantId: string) => `/api/v2/admin/schools/${tenantId}/access-policy/workspace/preview`,
  accessPolicy: (tenantId: string) => `/api/v2/admin/schools/${tenantId}/access-policy`,
  errandOrders: '/api/v2/admin/errand/orders',
  errandFinance: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/finance`,
  errandFinanceFacts: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/finance/facts`,
  errandFinanceAction: (orderId: string, auditLogId: string) =>
    `/api/v2/admin/errand/orders/${orderId}/finance/actions/${auditLogId}`,
  errandConfig: '/api/v2/admin/errand/config',
  // 2026-09-30 二手闲置 V2 批次：全局设置（额度/会员/毕业季/IM 保留）
  secondhandSettings: '/api/v2/admin/secondhand/settings',
  secondhandSellerCountPreview: '/api/v2/admin/secondhand/settings/seller-count-preview',
  secondhandChannelFeePreview: '/api/v2/admin/secondhand/settings/channel-fee-preview',
  // 2026-11-11 售后冻结（V173）：确认收货后货款冻多久才能提现，运营自己配
  secondhandPayoutHold: '/api/v2/admin/secondhand/payout-hold',
  secondhandOrderImageRetentionSettings: '/api/v2/admin/secondhand/order-image-retention/settings',
  secondhandOrderImageRetention: (orderId: string) =>
    `/api/v2/admin/secondhand/order-image-retention/orders/${encodeURIComponent(orderId)}`,
  secondhandOrderImageHolds: (orderId: string) =>
    `/api/v2/admin/secondhand/order-image-retention/orders/${encodeURIComponent(orderId)}/holds`,
  secondhandOrderImageHoldRelease: (orderId: string) =>
    `/api/v2/admin/secondhand/order-image-retention/orders/${encodeURIComponent(orderId)}/holds/release`,
  // 2026-11-12 议价时限（V182）：还价有效期与接受后下单窗口，运营自己配
  secondhandTradeTiming: '/api/v2/admin/secondhand/trade-timing',
  // 2026-11-12 交易节点时限（V183）：兜底放款等待与仲裁举证窗，运营自己配
  secondhandTradeNodes: '/api/v2/admin/secondhand/trade-nodes',
  secondhandLegacyNoticePolicy: '/api/v2/admin/secondhand/legacy-anonymous-notice-policy',
  secondhandLegacyPolicyApprovals: '/api/v2/admin/secondhand/legacy-anonymous-policy-approvals',
  secondhandLegacyPolicyApprovalDecision: (id: string) =>
    `/api/v2/admin/secondhand/legacy-anonymous-policy-approvals/${id}/decision`,
  secondhandLegacyOverdueAudits: '/api/v2/admin/secondhand/legacy-anonymous-overdue-audits',
  // 2026-09-30 二手闲置审核流（V43）：待审核队列 + 审核决策
  secondhandListings: '/api/v2/admin/secondhand/listings',
  secondhandAppeals: '/api/v2/admin/secondhand/appeals',
  secondhandAppeal: (id: string) => `/api/v2/admin/secondhand/appeals/${encodeURIComponent(id)}`,
  secondhandAppealDecision: (id: string) => `/api/v2/admin/secondhand/appeals/${encodeURIComponent(id)}/decision`,
  secondhandListingOrder: '/api/v2/admin/secondhand/listings/order',
  // 2026-11-07 治理闭环：单条商品详情（全字段 + 当前留言首屏）
  secondhandListingDetail: (id: string) => `/api/v2/admin/secondhand/listings/${id}`,
  secondhandListingReview: (id: string) => `/api/v2/admin/secondhand/listings/${id}/review`,
  // 2026-10-25 PM 审查 C：管理员违规下架 + 佣金对账
  secondhandListingTakedown: (id: string) => `/api/v2/admin/secondhand/listings/${id}/takedown`,
  secondhandFeeSnapshots: '/api/v2/admin/secondhand/fee-snapshots',
  secondhandLegacyRepublishConsents: '/api/v2/admin/secondhand/legacy-republish-consents',
  // 2026-09-30 二手 360° 档案（V45）：查看即审计
  secondhandUserProfile: (id: string) => `/api/v2/admin/secondhand/users/${id}/profile`,
  secondhandUserLookup: '/api/v2/admin/secondhand/users/lookup',
  // 2026-10-25 P2-5：类目/成色字典 CRUD（V118）
  secondhandCategories: '/api/v2/admin/secondhand/categories',
  secondhandCategory: (code: string) => `/api/v2/admin/secondhand/categories/${encodeURIComponent(code)}`,
  secondhandConditions: '/api/v2/admin/secondhand/conditions',
  secondhandCondition: (code: string) => `/api/v2/admin/secondhand/conditions/${encodeURIComponent(code)}`,
  // 2026-10-25 P2-7：开放仲裁队列 + 裁决（V117）
  secondhandDisputes: '/api/v2/admin/secondhand/disputes',
  secondhandDisputeRuling: (orderId: string) => `/api/v2/admin/secondhand/disputes/${orderId}/ruling`,
  secondhandDisputeTerms: (orderId: string, caseId: string) =>
    `/api/v2/admin/secondhand/disputes/${orderId}/cases/${caseId}/terms`,
  errandConfigDrafts: '/api/v2/admin/errand/config/drafts',
  errandConfigPublish: (draftId: string) => `/api/v2/admin/errand/config/drafts/${draftId}/publish`,
  errandConfigRollback: '/api/v2/admin/errand/config/rollback',
  errandConfigScheduledCancel: (id: string) => `/api/v2/admin/errand/config/scheduled/${id}/cancel`,
  // V159 费用共担运营开关（一租户一行，无版本链）
  // V164 二手闲置跑腿价目表（按重量档位定价 + 谁承担）
  secondhandErrandPricing: '/api/v2/admin/errand/secondhand-pricing',
  errandUserProfile: (userId: string) => `/api/v2/admin/users/${userId}/errand-profile`,
  userGrowth: (userId: string) => `/api/v2/admin/users/${userId}/growth`,
  // 好评率是用户域只读聚合（非管理端专属）：成长画像/二手档案都按它展示信誉口径。
  userRating: (userId: string) => `/api/v2/users/${userId}/rating`,
  errandOrder: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}`,
  errandActionPreview: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/action-preview`,
  errandHandoffHistory: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/handoff/history`,
  errandOrderRating: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/rating`,
  errandReceiptReset: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/receipt-code/reset`,
  errandContact: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/contact`,
  errandRescueQueue: '/api/v2/admin/errand/rescue-queue',
  // P0-2：争议裁决 / 风险标记 / 违约回退（应用层实现早已完整，此前零 HTTP 入口）
  errandDisputeResolve: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/dispute/resolve`,
  errandPostCompletionDisputeResolve: (orderId: string) =>
    `/api/v2/admin/errand/orders/${orderId}/post-completion-dispute/resolve`,
  errandRisk: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/risk`,
  errandRiderDefault: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/rider-default`,
  errandOrderRiderCandidates: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/rider-candidates`,
  errandOrderRiderInvites: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/rider-invites`,
  // P0-1：骑手审批 / 停用（供给侧断链的最后一环：此前骑手永远停在 PENDING）
  errandRiderApprove: (riderId: string) => `/api/v2/admin/errand/riders/${riderId}/approve`,
  errandRiderSuspend: (riderId: string) => `/api/v2/admin/errand/riders/${riderId}/suspend`,
  errandRiderDeny: (riderId: string) => `/api/v2/admin/errand/riders/${riderId}/deny`,
  errandRiderQualify: (riderId: string) => `/api/v2/admin/errand/riders/${riderId}/qualification`,
  // P3-29 骑手平台半区两列：可服务时段（当日分钟窗口）与可服务校园区域
  errandRiderServiceWindow: (riderId: string) => `/api/v2/admin/errand/riders/${riderId}/service-window`,
  errandRiderServiceZone: (riderId: string) => `/api/v2/admin/errand/riders/${riderId}/service-zone`,
  adminRiders: '/api/v2/admin/errand/riders',
  // 骑手收益看板（管理端视角）：累计结算收入 lifetime 桶 + 钱包余额 + 最近 20 条提现记录
  adminRiderEarnings: (riderId: string) => `/api/v2/admin/errand/riders/${riderId}/earnings`,
  adminRiderFinance: (riderId: string) => `/api/v2/admin/errand/riders/${riderId}/finance`,
  // S1 骑手证件（审批不再盲审）：短时效签名 URL + 每次查看写 operation_audit
  adminRiderDocuments: (riderId: string) => `/api/v2/admin/errand/riders/${riderId}/documents`,
  // 2026-10-09 跑腿 V4 第四/五批：SLA 救援任务、风险误判申诉、校园取送区域
  errandSlaHistory: (taskId: string) => `/api/v2/admin/errand/sla-tasks/${taskId}/history`,
  errandSlaOwnerCandidates: '/api/v2/admin/errand/sla-owner-candidates',
  errandSlaTasks: '/api/v2/admin/errand/sla-tasks',
  errandOrderSlaTasks: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/sla-tasks`,
  errandSlaTaskClaim: (taskId: string) => `/api/v2/admin/errand/sla-tasks/${taskId}/claim`,
  errandSlaTaskTransfer: (taskId: string) => `/api/v2/admin/errand/sla-tasks/${taskId}/transfer`,
  errandSlaTaskFollowUp: (taskId: string) => `/api/v2/admin/errand/sla-tasks/${taskId}/follow-up`,
  errandSlaTaskCancel: (taskId: string) => `/api/v2/admin/errand/sla-tasks/${taskId}/cancel`,
  errandSlaTaskClose: (taskId: string) => `/api/v2/admin/errand/sla-tasks/${taskId}/close`,
  errandRiskAppeals: '/api/v2/admin/errand/risk-appeals',
  errandRiskAppealFile: (orderId: string) => `/api/v2/admin/errand/orders/${orderId}/risk-appeals`,
  errandRiskAppealResolve: (appealId: string) => `/api/v2/admin/errand/risk-appeals/${appealId}/resolve`,
  errandZones: '/api/v2/admin/errand/zones',
  errandSchoolPolicy: '/api/v2/admin/errand/policy',
  errandSchoolPolicyTimeZonePreview: '/api/v2/admin/errand/policy/timezone-preview',
  errandZone: (zoneId: string) => `/api/v2/admin/errand/zones/${zoneId}`,
  // 2026-10-09 提现队列（V77）：裁决放款/驳回（只有 PENDING 可动，终态再动 409）
  adminWithdrawals: '/api/v2/admin/withdrawals',
  adminWithdrawalComplete: (id: string) => `/api/v2/admin/withdrawals/${id}/complete`,
  adminWithdrawalReject: (id: string) => `/api/v2/admin/withdrawals/${id}/reject`,
  adminWithdrawalPayoutSucceeded: (id: string) => `/api/v2/admin/withdrawals/${id}/payout-succeeded`,
  adminWithdrawalPayoutFailed: (id: string) => `/api/v2/admin/withdrawals/${id}/payout-failed`,
  // 资金流水（本校全账本分录）：只读，sourceType/direction 服务端筛选
  adminFundsLedger: '/api/v2/admin/funds/ledger',
  // 补偿/差异工单：列表、裁决、人工红冲，以及退款重试/释放
  adminCompensationCases: '/api/v2/admin/funds/compensation-cases',
  adminCompensationCase: (id: string) => `/api/v2/admin/funds/compensation-cases/${id}`,
  adminCompensationOriginalEvents: (id: string) => `/api/v2/admin/funds/compensation-cases/${id}/original-events`,
  adminCompensationResolve: (id: string) => `/api/v2/admin/funds/compensation-cases/${id}/resolve`,
  adminCompensationReverse: (id: string) => `/api/v2/admin/funds/compensation-cases/${id}/reverse`,
  adminRefundRetry: (id: string) => `/api/v2/admin/funds/refunds/${id}/retry`,
  adminRefundReleaseReservation: (id: string) => `/api/v2/admin/funds/refunds/${id}/release-reservation`,
  media: '/api/v2/media',
  mediaDownloadUrl: (id: string) => `/api/v2/media/${id}/download-url`,
  aiConversations: '/api/v2/ai/conversations',
  aiMessages: (id: string) => `/api/v2/ai/conversations/${id}/messages`,
  aiUsage: '/api/v2/ai/usage',
  myVerifications: '/api/v2/verifications',
  mediaComplete: (id: string) => `/api/v2/media/${id}/complete`,
} as const

// ---------- 队列读取（游标分页） ----------

/**
 * 契约声明的查询参数类型：直接把 `operations[...]` 的 query 取过来，页面就编不出一个服务端不收的值。
 * 本切片前这七个函数各自手写 `{ state?: string }`，于是"下拉里写个 OFFLINE"在类型上完全合法，
 * 而服务端把参数接进 SQL 之后，那个值只会把管理员带到一个筛不中的空页（台账 §69）。
 */
type ListQuery<O extends keyof operations> = NonNullable<operations[O]['parameters']['query']>

export function listAdminContents(query: ListQuery<'adminListContents'> = {}): Promise<CursorPage<Schemas['AdminContentRecord']>> {
  return apiClient.page<Schemas['AdminContentRecord']>(ADMIN_PATHS.contents, query as QueryParams)
}

// ---------- 话题管理（2026-10-06）：与 C 端广场同投影；创建幂等（created=false=同名已存在） ----------

export type AdminTopicSummary = Schemas['TopicSummary']

export function listAdminTopics(query: ListQuery<'adminListTopics'> = {}): Promise<CursorPage<Schemas['TopicSummary']>> {
  return apiClient.page<Schemas['TopicSummary']>(ADMIN_PATHS.topics, query as QueryParams)
}

export function createAdminTopic(name: string, options?: RequestOptions): Promise<Schemas['AdminTopicCreated']> {
  return apiClient.post<Schemas['AdminTopicCreated']>(ADMIN_PATHS.topics, { name },
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/**
 * 话题治理（2026-10-24）：改名 / 停用。改名 409 = 同名 ACTIVE 已存在；
 * 停用是软删除（C 端立即不可见），理由必填随操作审计落库。
 */
export function updateAdminTopic(topicId: string, name: string, options?: RequestOptions)
  : Promise<Schemas['AdminTopicUpdated']> {
  return apiClient.patch<Schemas['AdminTopicUpdated']>(ADMIN_PATHS.topic(topicId), { name },
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function deleteAdminTopic(topicId: string, reason: string, options?: RequestOptions)
  : Promise<Schemas['AdminTopicArchived']> {
  return apiClient.del<Schemas['AdminTopicArchived']>(ADMIN_PATHS.topic(topicId),
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options }, { reason } as QueryParams)
}

/**
 * 治理视角评论列表（2026-10-24）：不过滤状态、正文给原文、作者给真实 ID。
 * 审核台"查看全文"抽屉的评论区半区。
 */
export type AdminCommentRow = Schemas['AdminCommentRow']

export function listAdminContentComments(contentId: string, query: ListQuery<'adminListContentComments'> = {},
                                         options?: RequestOptions): Promise<CursorPage<AdminCommentRow>> {
  return apiClient.page<AdminCommentRow>(ADMIN_PATHS.contentComments(contentId), query as QueryParams, options)
}

export type AdminReactionAdjustment = Schemas['AdminReactionAdjustment']
export type AdminReactionAdjustmentRequest = Schemas['AdminReactionAdjustmentRequest']
export type AdminPinCommentRequest = Schemas['AdminPinCommentRequest']
export type CommentPinReceipt = Schemas['CommentPinReceipt']

/** 展示数快照必须回源读取，以免用缓存中的 revision 覆盖新修正。 */
export function getContentReactionAdjustment(contentId: string, options?: RequestOptions)
  : Promise<AdminReactionAdjustment> {
  return apiClient.get<AdminReactionAdjustment>(ADMIN_PATHS.contentReactionAdjustment(contentId), undefined,
    { skipCache: true, ...options })
}

export function getCommentReactionAdjustment(commentId: string, options?: RequestOptions)
  : Promise<AdminReactionAdjustment> {
  return apiClient.get<AdminReactionAdjustment>(ADMIN_PATHS.commentReactionAdjustment(commentId), undefined,
    { skipCache: true, ...options })
}

/** 修正与置顶均为可审计写操作：客户端生成幂等键并关闭自动重试。 */
export function setContentReactionAdjustment(contentId: string, body: AdminReactionAdjustmentRequest,
                                             options?: RequestOptions): Promise<AdminReactionAdjustment> {
  return apiClient.put<AdminReactionAdjustment>(ADMIN_PATHS.contentReactionAdjustment(contentId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function setCommentReactionAdjustment(commentId: string, body: AdminReactionAdjustmentRequest,
                                             options?: RequestOptions): Promise<AdminReactionAdjustment> {
  return apiClient.put<AdminReactionAdjustment>(ADMIN_PATHS.commentReactionAdjustment(commentId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function pinComment(commentId: string, body: AdminPinCommentRequest,
                           options?: RequestOptions): Promise<CommentPinReceipt> {
  return apiClient.post<CommentPinReceipt>(ADMIN_PATHS.commentPin(commentId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function unpinComment(commentId: string, body: AdminPinCommentRequest,
                             options?: RequestOptions): Promise<CommentPinReceipt> {
  return apiClient.post<CommentPinReceipt>(ADMIN_PATHS.commentUnpin(commentId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 按举报案件读取单条私信证据；每次请求携带理由并要求 users.dm-view。 */
export function getAdminDmReportEvidence(reportId: string, reason: string,
                                         options?: RequestOptions): Promise<Schemas['AdminDmReportEvidence']> {
  return apiClient.get<Schemas['AdminDmReportEvidence']>(ADMIN_PATHS.reportDmEvidence(reportId),
    { reason } as QueryParams, { skipCache: true, ...options })
}

export function linkFeedbackDmEvidence(feedbackId: string, body: Schemas['FeedbackDmEvidenceLinkRequest'],
                                       options?: RequestOptions): Promise<Schemas['FeedbackDmEvidenceLinkReceipt']> {
  return apiClient.post<Schemas['FeedbackDmEvidenceLinkReceipt']>(ADMIN_PATHS.feedbackDmEvidence(feedbackId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function getFeedbackDmEvidence(feedbackId: string, reason: string,
                                      options?: RequestOptions): Promise<Schemas['FeedbackDmEvidence']> {
  return apiClient.get<Schemas['FeedbackDmEvidence']>(ADMIN_PATHS.feedbackDmEvidence(feedbackId),
    { reason } as QueryParams, { skipCache: true, ...options })
}

/**
 * 审核台查看全文（论坛 P1-9 盲审收口）：ADMIN_REVIEW 视角详情，正文按当前策略脱敏后下发。
 * 服务端固定审计理由；处置动作自身才落 operation_audit。
 */
export type AdminContentDetail = Schemas['AdminContentDetail']

export function getAdminContent(contentId: string, options?: RequestOptions): Promise<AdminContentDetail> {
  return apiClient.get<AdminContentDetail>(ADMIN_PATHS.content(contentId), undefined, options)
}

/** 审核台揭示匿名内容作者：返回真实昵称 + 掩码学号，服务端每次读取落 CONTENT_AUTHOR_REVEAL 审计。 */
export type AdminContentAuthorIdentity = Schemas['AdminContentAuthorIdentity']

export function revealContentAuthorIdentity(contentId: string,
                                            options?: RequestOptions): Promise<AdminContentAuthorIdentity> {
  return apiClient.get<AdminContentAuthorIdentity>(ADMIN_PATHS.contentAuthorIdentity(contentId), undefined,
    { skipCache: true, ...options })
}

/**
 * 举报裁决队列（论坛 P1-7）：服务端固定承载待裁决两态（PENDING + FOLDED），
 * 页面不提供状态筛选——历史裁决走审计日志检索，不是本队列的职责。
 * 被阈值折叠的评论只有走到 REJECTED 裁决才会解封，这是治理工作台的入口页。
 */
export type AdminReportRow = Schemas['AdminReport']

export function listAdminReports(query: ListQuery<'adminListReports'> = {}): Promise<CursorPage<AdminReportRow>> {
  return apiClient.page<AdminReportRow>(ADMIN_PATHS.reports, query as QueryParams)
}

/** 举报裁决（UPHELD 维持联动 / REJECTED 误报解封）：理由必填，落 operation_audit。 */
export function decideReport(reportId: string, body: Schemas['AdminReportDecisionRequest'],
                             options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.reportDecision(reportId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

// ---------- 内容治理申诉（W2-I-P1-002 收口，权限键 forum.appeals） ----------

export type AdminAppealRow = Schemas['AdminAppeal']

/** 申诉裁决队列（OPEN，due_at 升序 = SLA 最紧在前）。 */
export function listAdminAppeals(query: ListQuery<'adminListAppeals'> = {}): Promise<CursorPage<AdminAppealRow>> {
  return apiClient.page<AdminAppealRow>(ADMIN_PATHS.appeals, query as QueryParams)
}

/** 申诉单条详情（裁决前查看目标上下文）。 */
export function getAdminAppeal(appealId: string, options?: RequestOptions): Promise<AdminAppealRow> {
  return apiClient.get<AdminAppealRow>(ADMIN_PATHS.appeal(appealId), undefined, options)
}

/** 申诉裁决（upheld=true 反转治理动作 / false 维持原判）：理由必填，落 operation_audit。 */
export function decideAppeal(appealId: string, body: Schemas['AdminAppealDecisionRequest'],
                             options?: RequestOptions): Promise<Schemas['AdminAppealDecisionReceipt']> {
  return apiClient.post<Schemas['AdminAppealDecisionReceipt']>(ADMIN_PATHS.appealDecision(appealId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 举报目标预览（B1.5 盲裁收口）：被举报评论本体，正文对裁决人解密。 */
export type AdminCommentDetail = Schemas['AdminCommentDetail']

export function getAdminComment(commentId: string, options?: RequestOptions): Promise<AdminCommentDetail> {
  return apiClient.get<AdminCommentDetail>(ADMIN_PATHS.adminComment(commentId), undefined, options)
}
/** 管理员删除评论（P0-7 接线，2026-11-06）：走 hideByModeration，理由必填、幂等。 */
export function adminDeleteComment(commentId: string, reason: string,
                                   options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.adminComment(commentId),
    { reason }, options)
}

/** 论坛设置读取（B5）：values 键集 = 注册表，整数语义；version 乐观锁依据。 */
export type AdminForumSettings = Schemas['AdminForumSettings']

/** W2-T-P1-001：论坛设置变更历史（append-only 审计行，跨管理员可见）。 */
export function getForumSettingChanges(params?: { cursor?: string; limit?: number },
                                       options?: RequestOptions): Promise<AdminForumSettingChangeList> {
  return apiClient.get<AdminForumSettingChangeList>(ADMIN_PATHS.forumSettingsHistory, params,
    { skipCache: true, ...options })
}
export type AdminForumSettingChange = Schemas['AdminForumSettingChange']
export type AdminForumSettingChangeList = Schemas['AdminForumSettingChangeList']

export function getForumSettings(options?: RequestOptions): Promise<AdminForumSettings> {
  return apiClient.get<AdminForumSettings>(ADMIN_PATHS.forumSettings, undefined,
    { skipCache: true, ...options })
}

/** 论坛设置保存：expectedVersion 乐观锁 + 理由必填（落 forum_setting.reason 行内审计）。 */
export function updateForumSettings(body: Schemas['AdminForumSettingsUpdateRequest'],
                                    options?: RequestOptions): Promise<AdminForumSettings> {
  return apiClient.put<AdminForumSettings>(ADMIN_PATHS.forumSettings, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export type AdminNavConfig = Schemas['AdminNavConfig']
export type AdminNavConfigUpdateRequest = Schemas['AdminNavConfigUpdateRequest']

/** 底部导航配置读取（V107）：未配置时服务端回落默认五槽 + version 0。 */
export function getNavConfig(options?: RequestOptions): Promise<AdminNavConfig> {
  return apiClient.get<AdminNavConfig>(ADMIN_PATHS.navConfig, undefined, { skipCache: true, ...options })
}

/** 底部导航配置保存：expectedVersion 乐观锁 + 理由必填（全量替换 items + 全局样式）。 */
export function updateNavConfig(body: Schemas['AdminNavConfigUpdateRequest'],
                                options?: RequestOptions): Promise<AdminNavConfig> {
  return apiClient.put<AdminNavConfig>(ADMIN_PATHS.navConfig, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

// V159 原生页皮肤：原生 Vue 页面的页面级令牌覆盖（不改页面结构也能让装修编辑器生效）
export type AdminPageSkinCatalog = Schemas['AdminPageSkinCatalog']
export type AdminPageSkinUpdateRequest = Schemas['AdminPageSkinUpdateRequest']
export type PageSkinTokens = Schemas['PageSkinTokens']

/** 读取全量皮肤目录（未配置时 skins 为空对象 + version 0）。 */
export function getPageSkins(options?: RequestOptions): Promise<AdminPageSkinCatalog> {
  return apiClient.get<AdminPageSkinCatalog>(ADMIN_PATHS.pageSkins, undefined,
    { skipCache: true, ...options })
}

/** 保存全量皮肤目录：expectedVersion 乐观锁 + 理由必填（逐 token 服务端校验）。 */
export function updatePageSkins(body: Schemas['AdminPageSkinUpdateRequest'],
                                options?: RequestOptions): Promise<AdminPageSkinCatalog> {
  return apiClient.put<AdminPageSkinCatalog>(ADMIN_PATHS.pageSkins, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

// V137 平台客服联系方式：微信客服二维码（媒体对象）+ 客服公告，GLOBAL 单行（乐观锁 + 理由进审计）
export type AdminContactConfig = Schemas['AdminContactConfig']
export type AdminContactConfigUpdateRequest = Schemas['AdminContactConfigUpdateRequest']

/** 平台客服联系方式读取（V137）：未配置时服务端两字段缺席 + version 0。 */
export function getContactConfig(options?: RequestOptions): Promise<AdminContactConfig> {
  return apiClient.get<AdminContactConfig>(ADMIN_PATHS.contactConfig, undefined, { skipCache: true, ...options })
}

/** 平台客服联系方式保存：expectedVersion 乐观锁 + 理由必填（理由随动作落 operation_audit）。 */
export function updateContactConfig(body: AdminContactConfigUpdateRequest,
                                    options?: RequestOptions): Promise<AdminContactConfig> {
  return apiClient.put<AdminContactConfig>(ADMIN_PATHS.contactConfig, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function listAdminUsers(query: ListQuery<'adminListUsers'> = {}): Promise<CursorPage<Schemas['AdminUserRecord']>> {
  return apiClient.page<Schemas['AdminUserRecord']>(ADMIN_PATHS.users, query as QueryParams)
}

export function listAdminOrders(query: ListQuery<'adminListOrders'> = {}): Promise<CursorPage<Schemas['AdminOrderRecord']>> {
  return apiClient.page<Schemas['AdminOrderRecord']>(ADMIN_PATHS.orders, query as QueryParams)
}

/** 订单工作台详情（GET /admin/orders/{id}）：五轴 + 费用快照 + trade_order_move 时间线。 */
export function getAdminOrderDetail(orderId: string, options?: RequestOptions): Promise<Schemas['AdminOrderDetail']> {
  return apiClient.get<Schemas['AdminOrderDetail']>(ADMIN_PATHS.orderDetail(orderId), undefined, options)
}

export function getSecondhandReportingClassification(orderId: string): Promise<Schemas['AdminSecondhandOrderReportingClassification']> {
  return apiClient.get(`/api/v2/admin/orders/${encodeURIComponent(orderId)}/reporting-classification`, undefined,
    { skipCache: true })
}

export function updateSecondhandReportingClassification(orderId: string,
  body: Schemas['AdminSecondhandOrderReportingClassificationRequest']): Promise<Schemas['AdminSecondhandOrderReportingClassification']> {
  return apiClient.put(`/api/v2/admin/orders/${encodeURIComponent(orderId)}/reporting-classification`, body)
}

export type AdminOrderConversationView = Schemas['AdminOrderConversationView']

/**
 * 订单沟通记录（买卖双方私信会话，查看即审计）：reason 必填，一次查看落一行操作审计。
 * 双方从未开过会话时 `conversationId` 缺席、`messages` 为空数组，页面呈现"无沟通记录"。
 */
export function listOrderConversation(orderId: string, reason: string,
                                      options?: RequestOptions, cursor?: string): Promise<AdminOrderConversationView> {
  return apiClient.get<AdminOrderConversationView>(ADMIN_PATHS.orderConversation(orderId),
    { reason, ...(cursor ? { cursor } : {}) } as QueryParams, options)
}

// ------------------------------------------------------------------ V129 审批中心

export function listApprovals(query: ListQuery<'adminListApprovals'> = {}): Promise<CursorPage<AdminApproval>> {
  return apiClient.page<AdminApproval>(ADMIN_PATHS.approvals, query as QueryParams)
}

/** 发起强操作审批申请：只登记"打算做什么"，不执行订单动作；金额与币种必须成对出现。 */
export function createApproval(body: Schemas['AdminApprovalCreateRequest'],
                               options?: RequestOptions): Promise<AdminApproval> {
  return apiClient.post<AdminApproval>(ADMIN_PATHS.approvals, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function getApproval(id: string, options?: RequestOptions): Promise<AdminApproval> {
  return apiClient.get<AdminApproval>(ADMIN_PATHS.approval(id), undefined, options)
}

/** 侧栏角标：只回未过期的待复核存量，与概况卡片同一口径。 */
export function getApprovalSummary(options?: RequestOptions): Promise<AdminApprovalSummary> {
  return apiClient.get<AdminApprovalSummary>(ADMIN_PATHS.approvalSummary, undefined, options)
}

/** 复核审批单：申请人不得复核自己的单；驳回必须写意见。 */
export function decideApproval(id: string, body: Schemas['AdminApprovalDecisionRequest'],
                               options?: RequestOptions): Promise<AdminApproval> {
  return apiClient.post<AdminApproval>(ADMIN_PATHS.approvalDecisions(id), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

// ------------------------------------------------------------------ V135 积分商城

/** 目录（GET /admin/rewards）：本校全量（含下架行），一次拉全、不翻页。 */
export function listRewards(state?: AdminRewardState, options?: RequestOptions):
    Promise<{ rewards: AdminRewardEntry[] }> {
  return apiClient.get<{ rewards: AdminRewardEntry[] }>(ADMIN_PATHS.rewards,
    state ? { state } as QueryParams : undefined, options)
}

/** 新建奖励：code 校内唯一，重复提交 409（改配置走 updateReward）。 */
export function createReward(body: AdminRewardCreateRequest, options?: RequestOptions):
    Promise<AdminRewardEntry> {
  return apiClient.post<AdminRewardEntry>(ADMIN_PATHS.rewards, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 改写奖励（缺席=不改）：库存不能低于已兑数量；改不限量用 stockUnlimited。 */
export function updateReward(id: string, body: AdminRewardUpdateRequest, options?: RequestOptions):
    Promise<AdminRewardEntry> {
  return apiClient.patch<AdminRewardEntry>(ADMIN_PATHS.reward(id), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 兑换记录队列（游标分页，新单在前）。 */
export function listRewardRedemptions(query: ListQuery<'adminListRewardRedemptions'> = {}):
    Promise<CursorPage<AdminRewardRedemptionEntry>> {
  return apiClient.page<AdminRewardRedemptionEntry>(ADMIN_PATHS.rewardRedemptions, query as QueryParams)
}

/** 按到店报出的核销码发货（REDEEMED → FULFILLED）；理由随审计落库。 */
export function fulfillReward(body: AdminRewardFulfillRequest, options?: RequestOptions):
    Promise<AdminRewardRedemptionEntry> {
  return apiClient.post<AdminRewardRedemptionEntry>(ADMIN_PATHS.rewardFulfillments, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 撤销兑换：同事务还库存并退积分；已核销的单服务端拒绝。 */
export function cancelRewardRedemption(id: string, body: AdminRewardCancelRequest, options?: RequestOptions):
    Promise<AdminRewardRedemptionEntry> {
  return apiClient.post<AdminRewardRedemptionEntry>(ADMIN_PATHS.rewardRedemptionCancel(id), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

// ---------- 跑腿工作台（V4 第二批：/api/v2/admin/errand/**） ----------

/**
 * 契约 {@code AdminErrandOrderRow}：跑腿列表与救援队列共用的行视图。
 * 证据/争议/轨迹/窗口/收货码防护五段事实只在 {@link getAdminErrandOrder} 的详情里下发。
 */
export type SecondhandGlobalSettings = Schemas['SecondhandGlobalSettings']
export type SecondhandGlobalSettingsUpdateRequest = Schemas['SecondhandGlobalSettingsUpdateRequest']
export type SecondhandSellerCountPreview = Schemas['SecondhandSellerCountPreview']
/** 售后冻结天数（V173）：holdDays 0~30，configured=false 表示当前是系统默认 1 天。 */
export type SecondhandPayoutHoldSettings = Schemas['SecondhandPayoutHoldSettings']
export type SecondhandPayoutHoldSettingsUpdateRequest = Schemas['SecondhandPayoutHoldSettingsUpdateRequest']
export type SecondhandOrderImageRetentionSettings = Schemas['SecondhandOrderImageRetentionSettings']
export type SecondhandOrderImageRetentionSettingsUpdateRequest = Schemas['SecondhandOrderImageRetentionSettingsUpdateRequest']
export type SecondhandOrderImageRetentionView = Schemas['SecondhandOrderImageRetentionView']
export type SecondhandOrderImageHoldRequest = Schemas['SecondhandOrderImageHoldRequest']
/** 议价时限（V182）：还价有效期 1~72 小时、接受后下单 1~24 小时，configured=false 表示当前是系统默认 24/2。 */
export type SecondhandTradeTiming = Schemas['SecondhandTradeTiming']
export type SecondhandTradeTimingUpdateRequest = Schemas['SecondhandTradeTimingUpdateRequest']
/** 交易节点时限（V183）：兜底放款等待 1~30 天、举证窗 1~168 小时，configured=false 表示系统默认 7/48。 */
export type SecondhandTradeNodeSettings = Schemas['SecondhandTradeNodeSettings']
export type SecondhandTradeNodeSettingsUpdateRequest = Schemas['SecondhandTradeNodeSettingsUpdateRequest']
/** 历史匿名内容提醒与逾期策略（V229），按学校隔离并带版本控制。 */
export type SecondhandLegacyNoticePolicy = Schemas['SecondhandLegacyNoticePolicy']
export type SecondhandLegacyNoticePolicyUpdateRequest = Schemas['SecondhandLegacyNoticePolicyUpdateRequest']

/**
 * 二手闲置全局设置（GET）：租户从未配置时返回 version=0 的文档默认口径；
 * 读取失败服务端 fail-closed，这里把异常如实抛给页面。
 */
export function getSecondhandGlobalSettings(options?: RequestOptions): Promise<SecondhandGlobalSettings> {
  return apiClient.get<SecondhandGlobalSettings>(ADMIN_PATHS.secondhandSettings, undefined, options)
}

export type SecondhandChannelFeePreview = Schemas['SecondhandChannelFeePreview']
export type SecondhandChannelFeePreviewRequest = Schemas['SecondhandChannelFeePreviewRequest']

export function previewSecondhandChannelFee(body: SecondhandChannelFeePreviewRequest,
                                             options?: RequestOptions): Promise<SecondhandChannelFeePreview> {
  return apiClient.post<SecondhandChannelFeePreview>(ADMIN_PATHS.secondhandChannelFeePreview, body, options)
}

export function previewSecondhandSellerCount(query: {
  expectedVersion: number
  includeFullyRefunded: boolean
  includePartiallyRefunded: boolean
  includeFreeGifts: boolean
}, options?: RequestOptions): Promise<SecondhandSellerCountPreview> {
  return apiClient.get<SecondhandSellerCountPreview>(ADMIN_PATHS.secondhandSellerCountPreview, query, options)
}

/** 更新全局设置（PUT）：expectedVersion 乐观锁（0 = 首次初始化），reason 随操作审计落库。 */
export function updateSecondhandGlobalSettings(body: SecondhandGlobalSettingsUpdateRequest,
                                               options?: RequestOptions): Promise<SecondhandGlobalSettings> {
  return apiClient.put<SecondhandGlobalSettings>(ADMIN_PATHS.secondhandSettings, body, options)
}

/** 读售后冻结天数（GET /api/v2/admin/secondhand/payout-hold）。 */
export function getSecondhandPayoutHoldSettings(options?: RequestOptions): Promise<SecondhandPayoutHoldSettings> {
  return apiClient.get<SecondhandPayoutHoldSettings>(ADMIN_PATHS.secondhandPayoutHold, undefined, options)
}

/** 改售后冻结天数（PUT）：只影响之后确认收货的单，已冻着的按各自解冻时刻走完。 */
export function updateSecondhandPayoutHoldSettings(body: SecondhandPayoutHoldSettingsUpdateRequest,
                                                   options?: RequestOptions): Promise<SecondhandPayoutHoldSettings> {
  return apiClient.put<SecondhandPayoutHoldSettings>(ADMIN_PATHS.secondhandPayoutHold, body, options)
}

export function getSecondhandOrderImageRetentionSettings(options?: RequestOptions): Promise<SecondhandOrderImageRetentionSettings> {
  return apiClient.get<SecondhandOrderImageRetentionSettings>(ADMIN_PATHS.secondhandOrderImageRetentionSettings, undefined, options)
}

export function updateSecondhandOrderImageRetentionSettings(body: SecondhandOrderImageRetentionSettingsUpdateRequest,
                                                             options?: RequestOptions): Promise<SecondhandOrderImageRetentionSettings> {
  return apiClient.put<SecondhandOrderImageRetentionSettings>(ADMIN_PATHS.secondhandOrderImageRetentionSettings,
    body, { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function getSecondhandOrderImageRetention(orderId: string,
                                                 options?: RequestOptions): Promise<SecondhandOrderImageRetentionView> {
  return apiClient.get<SecondhandOrderImageRetentionView>(ADMIN_PATHS.secondhandOrderImageRetention(orderId), undefined, options)
}

export function holdSecondhandOrderImages(orderId: string, body: SecondhandOrderImageHoldRequest,
                                          options?: RequestOptions): Promise<SecondhandOrderImageRetentionView> {
  return apiClient.post<SecondhandOrderImageRetentionView>(ADMIN_PATHS.secondhandOrderImageHolds(orderId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function releaseSecondhandOrderImageHold(orderId: string, body: SecondhandOrderImageHoldRequest,
                                                options?: RequestOptions): Promise<SecondhandOrderImageRetentionView> {
  return apiClient.post<SecondhandOrderImageRetentionView>(ADMIN_PATHS.secondhandOrderImageHoldRelease(orderId),
    body, { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 读议价时限（GET /api/v2/admin/secondhand/trade-timing）。 */
export function getSecondhandTradeTiming(options?: RequestOptions): Promise<SecondhandTradeTiming> {
  return apiClient.get<SecondhandTradeTiming>(ADMIN_PATHS.secondhandTradeTiming, undefined, options)
}

/** 改议价时限（PUT）：只影响之后发出的报价，已发出/已接受的按各自到期时刻走完。 */
export function updateSecondhandTradeTiming(body: SecondhandTradeTimingUpdateRequest,
                                            options?: RequestOptions): Promise<SecondhandTradeTiming> {
  return apiClient.put<SecondhandTradeTiming>(ADMIN_PATHS.secondhandTradeTiming, body, options)
}

/** 读交易节点时限（GET /api/v2/admin/secondhand/trade-nodes）。 */
export function getSecondhandTradeNodes(options?: RequestOptions): Promise<SecondhandTradeNodeSettings> {
  return apiClient.get<SecondhandTradeNodeSettings>(ADMIN_PATHS.secondhandTradeNodes, undefined, options)
}

/** 改交易节点时限（PUT）：兜底等待按当前值判定；举证窗只用于之后新立的仲裁案。 */
export function updateSecondhandTradeNodes(body: SecondhandTradeNodeSettingsUpdateRequest,
                                           options?: RequestOptions): Promise<SecondhandTradeNodeSettings> {
  return apiClient.put<SecondhandTradeNodeSettings>(ADMIN_PATHS.secondhandTradeNodes, body, options)
}

/** 读逐校历史匿名内容提醒策略。 */
export function getSecondhandLegacyNoticePolicy(options?: RequestOptions): Promise<SecondhandLegacyNoticePolicy> {
  return apiClient.get<SecondhandLegacyNoticePolicy>(ADMIN_PATHS.secondhandLegacyNoticePolicy, undefined, options)
}

/** 保存逐校策略：包含预期版本与审计理由，409 时调用方重读基线。 */
export function updateSecondhandLegacyNoticePolicy(body: SecondhandLegacyNoticePolicyUpdateRequest,
                                                   options?: RequestOptions): Promise<SecondhandLegacyNoticePolicy> {
  return apiClient.put<SecondhandLegacyNoticePolicy>(ADMIN_PATHS.secondhandLegacyNoticePolicy, body, options)
}

export type SecondhandLegacyPolicyApproval = Schemas['SecondhandLegacyPolicyApproval']
export type SecondhandLegacyPolicyApprovalPage = Schemas['SecondhandLegacyPolicyApprovalPage']
export type SecondhandLegacyOverdueAuditPage = Schemas['SecondhandLegacyOverdueAuditPage']

export function listSecondhandLegacyPolicyApprovals(query: ListQuery<'listSecondhandLegacyPolicyApprovals'> = {},
                                                   options?: RequestOptions): Promise<SecondhandLegacyPolicyApprovalPage> {
  return apiClient.page<SecondhandLegacyPolicyApproval>(ADMIN_PATHS.secondhandLegacyPolicyApprovals,
    query as QueryParams, options)
}

export function requestSecondhandLegacyPolicyApproval(body: Schemas['SecondhandLegacyPolicyApprovalRequest'],
                                                       options?: RequestOptions): Promise<SecondhandLegacyPolicyApproval> {
  return apiClient.post<SecondhandLegacyPolicyApproval>(ADMIN_PATHS.secondhandLegacyPolicyApprovals, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function decideSecondhandLegacyPolicyApproval(id: string,
    body: Schemas['SecondhandLegacyPolicyDecisionRequest'], options?: RequestOptions): Promise<SecondhandLegacyPolicyApproval> {
  return apiClient.post<SecondhandLegacyPolicyApproval>(ADMIN_PATHS.secondhandLegacyPolicyApprovalDecision(id), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function listSecondhandLegacyOverdueAudits(query: ListQuery<'listSecondhandLegacyOverdueAudits'>,
                                                   options?: RequestOptions): Promise<SecondhandLegacyOverdueAuditPage> {
  return apiClient.page<SecondhandLegacyOverdueAuditPage['items'][number]>(ADMIN_PATHS.secondhandLegacyOverdueAudits,
    query as QueryParams, options)
}

export type SecondhandUserProfile = Schemas['SecondhandUserProfile']
export type SecondhandUserLookup = Schemas['SecondhandUserLookup']

/** 用户二手 360° 档案（查看即审计）：reason 必填，随访问审计与操作审计落库。 */
export function getSecondhandUserProfile(id: string, reason: string,
                                         options?: RequestOptions): Promise<SecondhandUserProfile> {
  return apiClient.get<SecondhandUserProfile>(
    ADMIN_PATHS.secondhandUserProfile(id), { reason } as QueryParams, options)
}

/** 按本校手机号精确定位用户；reason 必填并随请求写入敏感访问审计。 */
export function lookupSecondhandUserByPhone(phone: string, reason: string,
                                            options?: RequestOptions): Promise<SecondhandUserLookup> {
  return apiClient.get<SecondhandUserLookup>(
    ADMIN_PATHS.secondhandUserLookup, { phone, reason } as QueryParams, { skipCache: true, ...options })
}
export type SecondhandListingReviewRequest = Schemas['SecondhandListingReviewRequest']

/** 骑手列表（GET /admin/errand/riders）：本校全部骑手档案行，keyset 游标（account_id 稳定序）。 */
export function listAdminRiders(query: ListQuery<'adminListRiders'> = {}): Promise<CursorPage<Schemas['AdminRiderRow']>> {
  return apiClient.page<Schemas['AdminRiderRow']>(ADMIN_PATHS.adminRiders, query as QueryParams)
}

/**
 * 定向邀约（V175）：后台点名请某位骑手接这一单。
 *
 * 口径（owner 2026-11-11 拍板）：**邀约 ≠ 指派**。这里只写"我请了他"，订单的 riderId / ACCEPTED
 * 仍只能由骑手本人的接单动作写入（定位同意 + 资质 + 当日配额 + 并发 CAS 一个不少）。
 * 同键重试回放原请求；显式重邀使用新键，追加新轮事件。
 */
export type AdminErrandRiderInviteRow = Schemas['AdminErrandRiderInviteRow']
export type AdminErrandRiderInviteRequest = Schemas['AdminErrandRiderInviteRequest']

export function inviteErrandRider(orderId: string, body: AdminErrandRiderInviteRequest,
                                  options?: RequestOptions): Promise<AdminErrandRiderInviteRow> {
  return apiClient.post<AdminErrandRiderInviteRow>(ADMIN_PATHS.errandOrderRiderInvites(orderId), body,
    { skipRetry: true, ...options })
}

export function listErrandRiderCandidates(orderId: string, query: { cursor?: string; limit?: number; q?: string } = {},
                                          options?: RequestOptions): Promise<Schemas['AdminErrandRiderCandidates']> {
  return apiClient.get<Schemas['AdminErrandRiderCandidates']>(ADMIN_PATHS.errandOrderRiderCandidates(orderId), query,
    { ...options, skipCache: true })
}

/** 这一单请过谁（含已拒绝、已过期）：GET /admin/errand/orders/{orderId}/rider-invites。 */
export function listErrandRiderInvites(orderId: string,
                                       options?: RequestOptions): Promise<Schemas['AdminErrandRiderInvites']> {
  return apiClient.get<Schemas['AdminErrandRiderInvites']>(ADMIN_PATHS.errandOrderRiderInvites(orderId),
    undefined, { skipCache: true, ...options })
}

/** 单个骑手收益看板（GET /admin/errand/riders/{id}/earnings）：累计结算收入 + 余额 + 最近提现记录。 */export function getAdminRiderEarnings(riderId: string, options?: RequestOptions): Promise<Schemas['AdminRiderEarningsView']> {
  return apiClient.get<Schemas['AdminRiderEarningsView']>(ADMIN_PATHS.adminRiderEarnings(riderId), undefined, { skipCache: true, ...options })
}

/** 跨订单骑手账本汇总（GET /admin/errand/riders/{id}/finance），只在 trade.orders 授权后调用。 */
export function getAdminRiderFinance(riderId: string, options?: RequestOptions): Promise<Schemas['AdminErrandRiderFinanceSummary']> {
  return apiClient.get<Schemas['AdminErrandRiderFinanceSummary']>(ADMIN_PATHS.adminRiderFinance(riderId), undefined,
    { skipCache: true, ...options })
}

/** S1 骑手证件（GET /admin/errand/riders/{id}/documents）：全部证件 + 短时效签名 URL；查看即审计。 */
export type AdminRiderDocuments = Schemas['AdminRiderDocumentsView']

export function listErrandRiderDocuments(riderId: string,
                                         options?: RequestOptions): Promise<AdminRiderDocuments> {
  return apiClient.get<AdminRiderDocuments>(ADMIN_PATHS.adminRiderDocuments(riderId), undefined,
    { skipCache: true, ...options })
}

/** 商品审核队列（GET /admin/secondhand/listings，state 默认 REVIEWING）。 */
export function listSecondhandReviewQueue(query: ListQuery<'adminListSecondhandListings'> = {},
                                         options?: RequestOptions): Promise<CursorPage<Schemas['SecondhandListing']>> {
  return apiClient.page<Schemas['SecondhandListing']>(ADMIN_PATHS.secondhandListings, query as QueryParams, options)
}

export function listSecondhandAppeals(query: { cursor?: string; limit?: number } = {},
                                      options?: RequestOptions): Promise<CursorPage<Schemas['SecondhandListingAppeal']>> {
  return apiClient.page<Schemas['SecondhandListingAppeal']>(ADMIN_PATHS.secondhandAppeals,
    query as QueryParams, options)
}

export function getSecondhandAppeal(id: string, options?: RequestOptions): Promise<Schemas['SecondhandListingAppealDetail']> {
  return apiClient.get<Schemas['SecondhandListingAppealDetail']>(ADMIN_PATHS.secondhandAppeal(id), undefined,
    { skipCache: true, ...options })
}

export function decideSecondhandAppeal(id: string, body: Schemas['SecondhandAppealDecisionRequest'],
                                       options?: RequestOptions): Promise<Schemas['SecondhandAppealDecisionReceipt']> {
  return apiClient.post<Schemas['SecondhandAppealDecisionReceipt']>(ADMIN_PATHS.secondhandAppealDecision(id), body,
    { skipRetry: true, ...options })
}

/**
 * 人工编排在售商品次序（POST /admin/secondhand/listings/order，契约 adminReorderSecondhandListings）。
 * 入参是最终次序（整批有序 ID），服务端按步长留缝落 `secondhand_listing.rank`；只影响 ON_SALE 行，
 * `applied` 可能小于 `requested`（差额=已不在售），调用方必须如实提示差额。
 */
export function reorderSecondhandListings(
  body: Schemas['AdminSecondhandListingOrderRequest'],
  options?: RequestOptions,
): Promise<Schemas['AdminSecondhandListingOrderResponse']> {
  return apiClient.post<Schemas['AdminSecondhandListingOrderResponse']>(
    ADMIN_PATHS.secondhandListingOrder, body, { skipRetry: true, ...options },
  )
}

/** 管理端商品详情（GET /admin/secondhand/listings/{id}，2026-11-07）：单条全字段 + 留言首屏。 */
export type AdminSecondhandListingDetail = Schemas['AdminSecondhandListingDetailResponse']

/**
 * 读取单条商品详情。cursor/limit 只作用于内嵌留言分页（留言按 ID 升序）。
 * skipCache：详情要看到刚删过的留言状态，缓存会给出上一次的留言列表。
 */
export function getAdminSecondhandListingDetail(
  id: string,
  query: { cursor?: string; limit?: number } = {},
  options?: RequestOptions,
): Promise<AdminSecondhandListingDetail> {
  return apiClient.get<AdminSecondhandListingDetail>(ADMIN_PATHS.secondhandListingDetail(id),
    query as QueryParams, { skipCache: true, ...options })
}

/** 审核决策（POST）：恰好一次由服务端状态 CAS 裁决，重放 409。 */
export function reviewSecondhandListing(id: string, body: SecondhandListingReviewRequest,
                                        options?: RequestOptions): Promise<Schemas['SecondhandListing']> {
  return apiClient.post<Schemas['SecondhandListing']>(ADMIN_PATHS.secondhandListingReview(id), body, options)
}

/** 违规处置在售、锁单或到期隐藏的商品。 */
export function takedownSecondhandListing(id: string, body: Schemas['SecondhandListingTakedownRequest'],
                                          options?: RequestOptions): Promise<Schemas['SecondhandListing']> {
  return apiClient.post<Schemas['SecondhandListing']>(ADMIN_PATHS.secondhandListingTakedown(id), body, options)
}

/** 删除商品留言（P0-5 治理闭环，2026-11-06）：软删 + 理由必填 + 幂等 204。 */
/**
 * 删除二手商品留言（治理动作）：与其它写出口同口径——跳过自动重试 + 幂等键，
 * 否则弱网重放可能把"已删"当失败再打一次（或撞上服务端的重复提交判定）。
 */
export function adminDeleteListingComment(id: string, reason: string, options?: RequestOptions): Promise<void> {
  return apiClient.post<void>(`/api/v2/admin/secondhand/comments/${encodeURIComponent(id)}/delete`,
    { reason }, { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 佣金对账列表（GET /fee-snapshots，V2 PM 审查 C 新增）：分页明细 + 平台收入合计。 */
export async function listSecondhandFeeSnapshots(query: ListQuery<'adminListSecondhandFeeSnapshots'> = {},
                                                 options?: RequestOptions)
  : Promise<CursorPage<Schemas['AdminSecondhandFeeSnapshot']> & { platformRevenueTotalMinor: number }> {
  // page() 的 normalizePage 只保留 items/nextCursor/hasMore，契约必发的合计字段会被丢掉，
  // 页面再读就永远是 0——这里保留原始信封单独取合计。
  const envelope = await apiClient.get<unknown>(ADMIN_PATHS.secondhandFeeSnapshots, query as QueryParams, options)
  const page = normalizePage<Schemas['AdminSecondhandFeeSnapshot']>(envelope)
  const total = (envelope as { platformRevenueTotalMinor?: unknown } | null)?.platformRevenueTotalMinor
  return { ...page, platformRevenueTotalMinor: typeof total === 'number' ? total : 0 }
}

/** 查看历史匿名商品作者实名重发同意记录；必须传理由，服务端每次分页访问都留敏感查看审计。 */
export function listSecondhandLegacyRepublishConsents(
  query: ListQuery<'adminListSecondhandLegacyRepublishConsents'>,
  options?: RequestOptions,
): Promise<CursorPage<Schemas['AdminSecondhandLegacyRepublishConsent']>> {
  return apiClient.page<Schemas['AdminSecondhandLegacyRepublishConsent']>(
    ADMIN_PATHS.secondhandLegacyRepublishConsents, query as QueryParams, options)
}

// ---------- P2-5：类目/成色字典维护（V118） ----------

export type AdminCatalogItem = Schemas['AdminCatalogItem']
export type AdminCatalogList = Schemas['AdminCatalogList']

export function listPublicSecondhandCategories(options?: RequestOptions): Promise<Schemas['CatalogList']> {
  return apiClient.get<Schemas['CatalogList']>('/api/v2/secondhand/categories', undefined, options)
}

/** 新建/修改请求体：契约补齐 requestBody（AdminCatalogUpsert/UpdateRequest）后从生成类型派生——
 *  此前手写 interface 使 check-contract-sync 管不到这两个端点的请求形状（2026-11-20 收编）。 */
export type AdminCatalogUpsertRequest = Schemas['AdminCatalogUpsertRequest']
export type AdminCatalogUpdateRequest = Schemas['AdminCatalogUpdateRequest']

/** 类目列表（含停用）。 */
export function listSecondhandCategories(options?: RequestOptions): Promise<AdminCatalogList> {
  return apiClient.get<AdminCatalogList>(ADMIN_PATHS.secondhandCategories, undefined, options)
}

export function createSecondhandCategory(body: AdminCatalogUpsertRequest,
                                         options?: RequestOptions): Promise<AdminCatalogItem> {
  return apiClient.post<AdminCatalogItem>(ADMIN_PATHS.secondhandCategories, body, options)
}

export function updateSecondhandCategory(code: string, body: AdminCatalogUpdateRequest,
                                         options?: RequestOptions): Promise<AdminCatalogItem> {
  return apiClient.put<AdminCatalogItem>(ADMIN_PATHS.secondhandCategory(code), body, options)
}

export function deleteSecondhandCategory(code: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(ADMIN_PATHS.secondhandCategory(code), options)
}

/** 成色列表（含停用）。 */
export function listSecondhandConditions(options?: RequestOptions): Promise<AdminCatalogList> {
  return apiClient.get<AdminCatalogList>(ADMIN_PATHS.secondhandConditions, undefined, options)
}

export function createSecondhandCondition(body: AdminCatalogUpsertRequest,
                                          options?: RequestOptions): Promise<AdminCatalogItem> {
  return apiClient.post<AdminCatalogItem>(ADMIN_PATHS.secondhandConditions, body, options)
}

export function updateSecondhandCondition(code: string, body: AdminCatalogUpdateRequest,
                                          options?: RequestOptions): Promise<AdminCatalogItem> {
  return apiClient.put<AdminCatalogItem>(ADMIN_PATHS.secondhandCondition(code), body, options)
}

export function deleteSecondhandCondition(code: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(ADMIN_PATHS.secondhandCondition(code), options)
}

// ---------- P2-7：开放仲裁队列（V117） ----------

export type DisputeQueueList = Schemas['DisputeQueueList']
export type DisputeQueueItem = DisputeQueueList['items'][number]
export type DisputeRuling = Schemas['DisputeRuling']
/** 裁决结论的完整六种（契约 {@code ArbitrationRuling}）：继续履行 / 全额退款 / 部分退款 / 放款 / 驳回 / 调解。 */
export type ArbitrationRuling = Schemas['ArbitrationRuling']

/**
 * 裁决请求体（契约 {@code POST /admin/secondhand/disputes/{orderId}/ruling} 的 requestBody，
 * 从契约派生）。`ruling` 是完整结论；`judgement` 是兼容旧调用的四档口径（都给以 ruling 为准）。
 * 分级口径：退款类（REFUND_FULL / REFUND_PARTIAL）必须带 approvalId 并过二次因子；
 * 继续履行 / 驳回 / 调解不动钱，凭 reason 即可执行。
 */
export type DisputeRulingRequest = operations['adminRuleDispute']['requestBody']['content']['application/json']
/** 兼容旧调用的四档口径（契约 {@code judgement}）。 */
export type DisputeJudgement = NonNullable<DisputeRulingRequest['judgement']>

/** 仲裁队列（GET /disputes，游标分页）：只返回 state=FILED 的未决案件。 */
export function listSecondhandDisputes(query: ListQuery<'adminListDisputes'> = {},
                                        options?: RequestOptions): Promise<CursorPage<DisputeQueueItem>> {
  return apiClient.page<DisputeQueueItem>(ADMIN_PATHS.secondhandDisputes, query as QueryParams, options)
}

export function getSecondhandDisputeTerms(orderId: string, caseId: string, reason: string) {
  return apiClient.get<Schemas['SecondhandOrderTermsResponse']>(
    ADMIN_PATHS.secondhandDisputeTerms(orderId, caseId), { reason }, { skipCache: true },
  )
}

/**
 * 裁决（POST /disputes/{orderId}/ruling）：与订单页共用同一条分级闸门——退款类裁决必须带
 * approvalId 并过二次因子（验证码经 X-MFA-Code 头发送），缺失由服务端 409，客户端不静默重试。
 * 重复裁决由状态机拒绝（409）。裁决之后资金不会自己动：还要再执行一次（actOnOrder 的 EXECUTE_ARBITRATION）。
 */
export function ruleSecondhandDispute(orderId: string, body: DisputeRulingRequest, otpCode?: string,
                                      options?: RequestOptions): Promise<DisputeRuling> {
  return apiClient.post<DisputeRuling>(ADMIN_PATHS.secondhandDisputeRuling(orderId), body,
    mfaRequestOptions(otpCode, { skipRetry: true, ...options }))
}

export type AdminErrandOrderRow = Schemas['AdminErrandOrderRow']
export type AdminErrandOrderDetail = Schemas['AdminErrandOrderDetail']
export type AdminErrandFinanceSummary = Schemas['AdminErrandFinanceSummary']
export type AdminErrandFinancePage = Schemas['AdminErrandFinancePage']
export type AdminErrandFinanceFact = Schemas['AdminErrandFinanceFact']
export type AdminErrandFinanceAction = Schemas['AdminErrandFinanceAction']
/** 敏感查看联系方式回执：phone 缺席 = 事实缺失或策略隐藏，不得伪装成"查到了"。 */
export type AdminErrandContactView = Schemas['AdminErrandContactView']

export function listAdminErrandOrders(query: ListQuery<'listAdminErrandOrders'> = {}): Promise<CursorPage<AdminErrandOrderRow>> {
  return apiClient.page<AdminErrandOrderRow>(ADMIN_PATHS.errandOrders, query as QueryParams)
}

export function getAdminErrandFinance(orderId: string): Promise<AdminErrandFinanceSummary> {
  return apiClient.get<AdminErrandFinanceSummary>(ADMIN_PATHS.errandFinance(orderId), undefined,
    { skipCache: true })
}

export function listAdminErrandFinanceFacts(orderId: string,
  query: operations['listAdminErrandFinanceFacts']['parameters']['query']): Promise<AdminErrandFinancePage> {
  return apiClient.get<AdminErrandFinancePage>(ADMIN_PATHS.errandFinanceFacts(orderId), query,
    { skipCache: true })
}

export function getAdminErrandFinanceAction(orderId: string, auditLogId: string): Promise<AdminErrandFinanceAction> {
  return apiClient.get<AdminErrandFinanceAction>(ADMIN_PATHS.errandFinanceAction(orderId, auditLogId), undefined,
    { skipCache: true })
}

export function getAdminErrandOrder(orderId: string, options?: RequestOptions,
  include?: NonNullable<operations['getAdminErrandOrder']['parameters']['query']>['include']): Promise<AdminErrandOrderDetail> {
  const query = include?.length ? { include: include.join(',') } : undefined
  return apiClient.get<AdminErrandOrderDetail>(ADMIN_PATHS.errandOrder(orderId), query, { ...options, skipCache: true })
}

export function getAdminErrandActionPreview(orderId: string, action: Schemas['AdminErrandPreviewAction'],
  amountMinor?: number, currency?: string, options?: RequestOptions): Promise<Schemas['AdminErrandActionPreview']> {
  return apiClient.get<Schemas['AdminErrandActionPreview']>(ADMIN_PATHS.errandActionPreview(orderId),
    { action, ...(amountMinor === undefined ? {} : { amountMinor, currency }) }, { skipCache: true, ...options })
}

/** 管理员只读交接段历史，服务端按订单租户授权且不下发精确坐标。 */
export function getAdminErrandHandoffHistory(orderId: string,
                                             options?: RequestOptions): Promise<Schemas['AdminErrandHandoffLocationHistory']> {
  return apiClient.get<Schemas['AdminErrandHandoffLocationHistory']>(ADMIN_PATHS.errandHandoffHistory(orderId), undefined,
    { skipCache: true, ...options })
}

/** 双方评价（P0-1，裁决/客诉依据）：互不可见策略不适用于管理端，返回全集（创建时间升序）。 */
export function getAdminErrandOrderRating(orderId: string,
                                          options?: RequestOptions): Promise<Schemas['AdminErrandRatingView'][]> {
  return apiClient.get<Schemas['AdminErrandRatingView'][]>(ADMIN_PATHS.errandOrderRating(orderId), undefined,
    { skipCache: true, ...options })
}

/**
 * 重置收货码：D2 后 approvalId 为可选审计备注（缺位服务端透传，不再 409），本模块不静默重试。
 * 回执只有"已重置"事实——新旧码值服务端从不下发给管理端。
 */
export function resetErrandReceiptCode(orderId: string, body: Schemas['AdminErrandReceiptResetRequest'], options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandReceiptReset(orderId), body, { skipRetry: true, ...options })
}

/** 敏感查看联系方式：手机号只出现在本次响应体；auditLogId 是这次查看的审计凭据，页面必须展示。 */
export function viewAdminErrandContact(orderId: string, body: Schemas['AdminErrandContactViewRequest'], options?: RequestOptions): Promise<AdminErrandContactView> {
  return apiClient.post<AdminErrandContactView>(ADMIN_PATHS.errandContact(orderId), body, { skipRetry: true, ...options })
}

// ---------- 跑腿 P0-2：争议裁决 / 风险标记 / 违约回退（补接入层缺口） ----------

/** 裁决待确认期异议：upholdUser=true 支持用户（回到待确认）；并发裁决单胜（败方 409），不静默重试。 */
export function resolveErrandDispute(orderId: string, body: Schemas['ErrandDisputeResolveRequest'], otpCode?: string, options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandDisputeResolve(orderId), body, mfaRequestOptions(otpCode, { skipRetry: true, ...options }))
}

/** 裁决售后期争议：还原到原完成态（完成方式不可改写）。 */
export function resolveErrandPostCompletionDispute(orderId: string, body: Schemas['ErrandDisputeResolveRequest'], otpCode?: string, options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandPostCompletionDisputeResolve(orderId), body, mfaRequestOptions(otpCode, { skipRetry: true, ...options }))
}

/** 登记风险等级：中高风险阻断自动完结，也是申诉翻案后解除风险的唯一通道。 */
export function markErrandRisk(orderId: string, body: Schemas['ErrandRiskMarkRequest'], options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandRisk(orderId), body, { skipRetry: true, ...options })
}

/** 判定骑手违约回退：订单过期 + 用户全额退款 + 对骑手投递扣款（罚金由服务端策略派生）。 */
export function declareErrandRiderDefault(orderId: string, body: Schemas['ErrandRiderDefaultRequest'], otpCode?: string, options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandRiderDefault(orderId), body, mfaRequestOptions(otpCode, { skipRetry: true, ...options }))
}

/** P0-1 审批骑手资质：待审 → 可接单；重复审批服务端 409（不静默重试）。 */
export function approveErrandRider(riderId: string, body: Schemas['ErrandRiderApproveRequest'], options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandRiderApprove(riderId), body, { skipRetry: true, ...options })
}

/** P0-1 停用 / 解除停用骑手：suspendedUntil 缺席即解除。 */
export function suspendErrandRider(riderId: string, body: Schemas['ErrandRiderSuspendRequest'], options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandRiderSuspend(riderId), body, { skipRetry: true, ...options })
}

/** P0-1 驳回骑手：仅待审态（服务端 setDenial 谓词 approved_at IS NULL AND denied_at IS NULL）；重复驳回服务端 409（不静默重试）。 */
export function denyErrandRider(riderId: string, body: Schemas['ErrandRiderDenyRequest'], options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandRiderDeny(riderId), body, { skipRetry: true, ...options })
}

/**
 * P1-13 调整骑手资质等级：BASIC(1) → VERIFIED(2) → PRO(3)，降级同径。
 * 在此之前 qualification_level 只有建档一个写入点且恒 BASIC，requiredRiderTier>=2 的订单永久无人可接。
 * 只作用于已审批档案（待审 409 提示先审批）；同级调整服务端按空操作返回现状（不报错）。
 */
export function setErrandRiderQualification(riderId: string, body: Schemas['ErrandRiderQualificationRequest'], options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandRiderQualify(riderId), body, { skipRetry: true, ...options })
}

/**
 * P3-29 配置骑手可服务时段：当日分钟窗口（0~1439），与校园区域闸同一把尺子
 * （半开 [from, to)、from > to 跨零点、两端皆空不限制）。
 * 零宽窗口 400（等于永关，而骑手侧无从归因）；只作用于已审批档案（待审 409）。
 */
export function setErrandRiderServiceWindow(riderId: string, body: Schemas['ErrandRiderServiceWindowRequest'], options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandRiderServiceWindow(riderId), body, { skipRetry: true, ...options })
}

/**
 * P3-29 配置骑手可服务校园区域：缺席/空 = 取消限制；非空时必须在本租户已存在
 * （写错名字 400——否则骑手永远接不了单，而页面只说"区域不含本单校园"）。
 */
export function setErrandRiderServiceZone(riderId: string, body: Schemas['ErrandRiderServiceZoneRequest'], options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandRiderServiceZone(riderId), body, { skipRetry: true, ...options })
}

/** 救援队列：本校被阻断自动完结的订单（blockReason 与行视图同一枚枚举，词表外 400）。 */
export function listErrandRescueQueue(query: ListQuery<'listErrandRescueQueue'> = {}): Promise<CursorPage<AdminErrandOrderRow>> {
  return apiClient.page<AdminErrandOrderRow>(ADMIN_PATHS.errandRescueQueue, query as QueryParams)
}

// ---------- 跑腿 V4 第三批：用户档案（E09）与配置中心（E08） ----------

/** 用户跑腿档案：敏感读取（reason 必填），每次都落 ERRAND_PROFILE_VIEW 审计；只含脱敏号。 */
export function getAdminUserErrandProfile(userId: string, query: ListQuery<'getAdminUserErrandProfile'>,
                                          options?: RequestOptions): Promise<Schemas['AdminErrandUserProfile']> {
  return apiClient.get<Schemas['AdminErrandUserProfile']>(ADMIN_PATHS.errandUserProfile(userId),
    query as QueryParams, { skipCache: true, ...options })
}

/** 用户成长画像（V112）：积分/等级/近期签到，只读投影。好评率见 {@link getUserRating}。 */
export function getAdminUserGrowth(userId: string,
                                   options?: RequestOptions): Promise<Schemas['AdminUserGrowth']> {
  return apiClient.get<Schemas['AdminUserGrowth']>(ADMIN_PATHS.userGrowth(userId), undefined,
    { skipCache: true, ...options })
}

/** 用户好评率（V115 起替代信用分）：成长画像与二手档案共用同一份聚合。 */
export function getUserRating(userId: string,
                              options?: RequestOptions): Promise<Schemas['UserRating']> {
  return apiClient.get<Schemas['UserRating']>(ADMIN_PATHS.userRating(userId), undefined,
    { skipCache: true, ...options })
}

/** 配置看板：当前发布 + 草稿 + 版本历史（有界集合，非游标分页）。 */
export function getErrandConfig(options?: RequestOptions): Promise<Schemas['ErrandConfigBoard']> {
  return apiClient.get<Schemas['ErrandConfigBoard']>(ADMIN_PATHS.errandConfig, undefined,
    { skipCache: true, ...options })
}

/** 新建配置草稿：payload 依赖违规 422 ERRAND_EVIDENCE_POLICY_VIOLATED，页面据此提示改配置。 */
export function createErrandConfigDraft(body: Schemas['ErrandConfigDraftRequest'],
                                        options?: RequestOptions): Promise<Schemas['ErrandFulfillmentConfigView']> {
  return apiClient.post<Schemas['ErrandFulfillmentConfigView']>(ADMIN_PATHS.errandConfigDrafts, body,
    { skipRetry: true, ...options })
}

/** 发布草稿：分配新版本号；D2 后 approvalId 为可选审计备注（缺位服务端透传，不再 409）。 */
export function publishErrandConfig(draftId: string, body: Schemas['ErrandConfigPublishRequest'],
                                    options?: RequestOptions): Promise<Schemas['ErrandFulfillmentConfigView']> {
  return apiClient.post<Schemas['ErrandFulfillmentConfigView']>(ADMIN_PATHS.errandConfigPublish(draftId), body,
    { skipRetry: true, ...options })
}

/** 回滚 = 以历史 payload 发布新版本；不改写历史行。 */
export function rollbackErrandConfig(body: Schemas['ErrandConfigRollbackRequest'],
                                     options?: RequestOptions): Promise<Schemas['ErrandFulfillmentConfigView']> {
  return apiClient.post<Schemas['ErrandFulfillmentConfigView']>(ADMIN_PATHS.errandConfigRollback, body,
    { skipRetry: true, ...options })
}

/** 撤销待定时生效行：SCHEDULED → SUPERSEDED，当前发布不受影响（404 = 行不存在或已不在待生效）。 */
export function cancelScheduledErrandConfig(id: string, body: Schemas['ErrandConfigScheduledCancelRequest'],
                                            options?: RequestOptions): Promise<void> {
  return apiClient.post<void>(ADMIN_PATHS.errandConfigScheduledCancel(id), body,
    { skipRetry: true, ...options })
}

/**
 * V164 二手闲置跑腿价目表读取：缺行按缺省价目表返回（≤1kg ¥3 / ≤3kg ¥5 / ≤5kg ¥8、
 * 默认卖家承担、超重转人工，revision 0），页面不要把 revision=0 渲染成"未启用"。
 */
export function getSecondhandErrandPricing(
    options?: RequestOptions): Promise<Schemas['AdminSecondhandErrandPricingConfig']> {
  return apiClient.get<Schemas['AdminSecondhandErrandPricingConfig']>(ADMIN_PATHS.secondhandErrandPricing,
    undefined, { skipCache: true, ...options })
}

/**
 * V164 价目表保存：整份覆盖（档位全量替换），revision +1。
 * 档位重量必须递增、单档 ≤¥200、最多 8 档，越界 400——页面不做本地截断，让运营看见失败。
 */
export function saveSecondhandErrandPricing(body: Schemas['SecondhandErrandPricingRequest'],
                                            options?: RequestOptions): Promise<Schemas['AdminSecondhandErrandPricingConfig']> {
  return apiClient.post<Schemas['AdminSecondhandErrandPricingConfig']>(ADMIN_PATHS.secondhandErrandPricing, body,
    { skipRetry: true, ...options })
}

export function listBoards(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Schemas['Board']>> {
  return apiClient.page<Schemas['Board']>(ADMIN_PATHS.boards, query)
}

export function listAnnouncements(query: ListQuery<'adminListAnnouncements'> = {}): Promise<CursorPage<Schemas['Announcement']>> {
  return apiClient.page<Schemas['Announcement']>(ADMIN_PATHS.announcements, query as QueryParams)
}

export function listPages(query: ListQuery<'adminListPages'> = {}): Promise<CursorPage<Schemas['PageTemplate']>> {
  return apiClient.page<Schemas['PageTemplate']>(ADMIN_PATHS.pages, query as QueryParams)
}

export function createPageDraft(body: Schemas['PageDraftCreateRequest'], options?: RequestOptions): Promise<Schemas['PageDraft']> {
  return apiClient.post<Schemas['PageDraft']>(ADMIN_PATHS.pageDrafts, body, options)
}

export function getPageDraft(pageId: string, options?: RequestOptions): Promise<Schemas['PageDraft']> {
  return apiClient.get<Schemas['PageDraft']>(ADMIN_PATHS.pageDraft(pageId), undefined, options)
}

export function listPageRevisions(pageId: string, options?: RequestOptions): Promise<Schemas['AdminPageRevisionSummary'][]> {
  return apiClient.get<Schemas['AdminPageRevisionSummary'][]>(ADMIN_PATHS.pageRevisions(pageId), undefined, options)
}

/** 发布历史（只读）：最近 50 条发布/回滚单，含失败原因与被回滚单，按发布时间倒序。 */
export function listPageReleases(pageId: string, limit = 50, options?: RequestOptions): Promise<Schemas['AdminPageReleaseList']> {
  return apiClient.get<Schemas['AdminPageReleaseList']>(ADMIN_PATHS.pageReleases(pageId), { limit } as QueryParams, options)
}

/** 发布看板（只读）：本租户最近 50 条发布/回滚单，不跨校。 */
export function listRecentPageReleases(limit = 50, options?: RequestOptions): Promise<Schemas['AdminPageReleaseList']> {
  return apiClient.get<Schemas['AdminPageReleaseList']>(ADMIN_PATHS.pageReleasesOverview, { limit } as QueryParams, options)
}

export function getPageRevision(pageId: string, revision: number, options?: RequestOptions): Promise<Schemas['PageDraft']> {
  return apiClient.get<Schemas['PageDraft']>(ADMIN_PATHS.pageRevision(pageId, revision), undefined, options)
}

export function listAdminMedia(query: { cursor?: string; limit?: number } = {}, options?: RequestOptions): Promise<Schemas['AdminMediaSummaryList']> {
  return apiClient.get<Schemas['AdminMediaSummaryList']>(ADMIN_PATHS.adminMedia, query as QueryParams, options)
}

/** 管理端素材预览签名地址：仅 APPROVED 且未隔离未删除的本租户媒体可签（学生端属主语义不变）。 */
export function getAdminMediaDownloadUrl(mediaId: string, options?: RequestOptions): Promise<Schemas['MediaDownloadUrl']> {
  return apiClient.get<Schemas['MediaDownloadUrl']>(ADMIN_PATHS.adminMediaDownloadUrl(mediaId), undefined, options)
}

/**
 * 管理端素材批量预览签发（契约 POST /api/v2/admin/media/download-urls，admin 语义）：
 * 授权口径与单签完全一致（仅 APPROVED），一次为审核队列的缩略图签发 ≤50 条。
 * 响应复用 MediaDownloadUrlBatch：`urls`（mediaId → {url, expiresAt}）+ `rejected`（带失败码穷尽）。
 * C 端批量端点走学生端属主/可见性语义，对审核队列里的待审图会拒签，两者不可互替。
 */
export function getAdminMediaDownloadUrlsBatch(mediaIds: string[],
                                               options?: RequestOptions): Promise<Schemas['MediaDownloadUrlBatch']> {
  return apiClient.post<Schemas['MediaDownloadUrlBatch']>(
    ADMIN_PATHS.adminMediaDownloadUrlsBatch, { mediaIds }, { skipRetry: true, ...options })
}

/**
 * 管理端审核预览签名地址：不限 APPROVED——待审/已拒/隔离的本租户媒体在审核语境下可看
 * （产品 2026-10-08 拍板）；每次签发由服务端写 media.audit-preview 审计（拒绝也留痕）。
 */
export function getAdminMediaAuditUrl(mediaId: string, options?: RequestOptions): Promise<Schemas['AdminMediaAuditUrl']> {
  return apiClient.get<Schemas['AdminMediaAuditUrl']>(ADMIN_PATHS.adminMediaAuditUrl(mediaId), undefined, options)
}

/**
 * P0-4 媒体待审队列（GET /admin/media/moderation-queue）。
 *
 * <p>`machineDecision` 可选。筛选发生在服务端 SQL：审核队列表是内容/评论/媒体共用的，
 * 先取一页再在前端挑类型会让页大小被别的类型挤占、并跳过夹在中间的媒体行——
 * 页面看到的长度与真实积压量不符，会漏审。
 */
export function listAdminMediaModerationQueue(
  query: { cursor?: string; limit?: number; machineDecision?: Schemas['ModerationMachineDecision'] } = {},
  options?: RequestOptions,
): Promise<CursorPage<Schemas['AdminMediaModerationItem']>> {
  return apiClient.page<Schemas['AdminMediaModerationItem']>(ADMIN_PATHS.adminMediaModerationQueue,
    query as QueryParams, options)
}

/**
 * P0-4 媒体审核决策（POST /admin/media/{mediaId}/moderation）。
 *
 * <p>`skipRetry`：决策恰好一次由服务端队列条目的乐观锁裁决，409 意味着"已被他人处置"，
 * 重试只会把一次真实的并发冲突变成一次看似成功的重复提交。回执不含审计行 ID——
 * 追溯走 `GET /admin/audit-logs`（动作码 moderation.approve / moderation.reject）。
 */
export function decideAdminMediaModeration(mediaId: string,
                                           body: Schemas['AdminMediaModerationDecisionRequest'],
                                           options?: RequestOptions): Promise<Schemas['AdminMediaModerationReceipt']> {
  return apiClient.post<Schemas['AdminMediaModerationReceipt']>(ADMIN_PATHS.adminMediaModeration(mediaId), body,
    { skipRetry: true, ...options })
}

export function appendPageDraft(pageId: string, body: Schemas['PageDraftAppendRequest'], options?: RequestOptions): Promise<Schemas['PageDraft']> {
  return apiClient.put<Schemas['PageDraft']>(ADMIN_PATHS.pageDraft(pageId), body, options)
}

export function listActivities(query: ListQuery<'adminListActivities'> = {}): Promise<CursorPage<Schemas['Activity']>> {
  return apiClient.page<Schemas['Activity']>(ADMIN_PATHS.activities, query as QueryParams)
}

/** V94 报名事实（名单含已取消/候补行）。 */
export type AdminActivitySignup = Schemas['ActivitySignupItem']

/** 活动报名名单（按报名先后；跨校 activityId 404）。 */
export function listAdminActivitySignups(activityId: string,
                                         query: { cursor?: string; limit?: number } = {}):
Promise<CursorPage<AdminActivitySignup>> {
  return apiClient.page<AdminActivitySignup>(ADMIN_PATHS.activitySignups(activityId), query as QueryParams)
}

/** 现场签到（只对占座的 SIGNED_UP 生效；重复扫码幂等返回现状）。 */
export function checkInActivitySignup(signupId: string,
                                      options?: RequestOptions): Promise<AdminActivitySignup> {
  return apiClient.post<AdminActivitySignup>(ADMIN_PATHS.activitySignupCheckIn(signupId), undefined,
    { skipRetry: true, ...options })
}

export function listCourses(query: ListQuery<'adminListCourses'> = {}): Promise<CursorPage<Schemas['Course']>> {
  return apiClient.page<Schemas['Course']>(ADMIN_PATHS.courses, query as QueryParams)
}

export function listRatings(query: ListQuery<'adminListRatings'> = {}): Promise<CursorPage<Schemas['Rating']>> {
  return apiClient.page<Schemas['Rating']>(ADMIN_PATHS.ratings, query as QueryParams)
}

export function listFeedback(query: ListQuery<'adminListFeedback'> = {}): Promise<CursorPage<Schemas['Feedback']>> {
  return apiClient.page<Schemas['Feedback']>(ADMIN_PATHS.feedback, query as QueryParams)
}

export function listAuditLogs(query: { cursor?: string; limit?: number; actorId?: string; targetType?: string; targetId?: string; action?: string; from?: string; to?: string; state?: AuditStateFilter } = {}, options?: RequestOptions): Promise<CursorPage<AuditLog>> {
  // targetId 在场 = 按目标查处置历史（所有操作者）；契约注明与 actorId 互斥，混给是 400。
  // options 供治理视图跳过读缓存（处置刚发生就要看到对应审计行）。
  return apiClient.page<AuditLog>(ADMIN_PATHS.auditLogs, query as QueryParams, options)
}

export function statsOverview(query: ListQuery<'adminStatsOverview'> = {}, options?: RequestOptions): Promise<AdminStatsOverview> {
  return apiClient.get<AdminStatsOverview>(ADMIN_PATHS.statsOverview, query as QueryParams, { skipCache: true, ...options })
}

/** 系统健康（运营驾驶舱）：服务器 / 数据库连接池 / 对象存储容量，三格各自带 available 位。 */
export type AdminSystemHealth = Schemas['AdminSystemHealth']
export function adminSystemHealth(options?: RequestOptions): Promise<AdminSystemHealth> {
  return apiClient.get<AdminSystemHealth>('/api/v2/admin/system/health', {}, { skipCache: true, ...options })
}

/** 留存报表（运营报表扩展）：返回近 N 天 cohort 的次日/第 7 日留存。 */export type AdminRetentionReport = Schemas['AdminRetentionReport']
export type AdminRetentionCohort = Schemas['AdminRetentionCohort']
export function statsRetention(query: ListQuery<'adminStatsRetention'> = {}, options?: RequestOptions): Promise<AdminRetentionReport> {
  return apiClient.get<AdminRetentionReport>(ADMIN_PATHS.statsRetention, query as QueryParams, { skipCache: true, ...options })
}

// ---------- 跨校统计 / 读模型派生（W2-P-P1-001） ----------

export type AdminCrossTenantMetric = Schemas['AdminCrossTenantMetric']
export type AdminCrossTenantStats = Schemas['AdminCrossTenantStats']
export type AdminCrossTenantRefresh = Schemas['AdminCrossTenantRefresh']
export type AdminCrossTenantRefreshRequest = Schemas['AdminCrossTenantRefreshRequest']

/** 指标字典：空视图时也有值（字典先于数据存在，否则派生第一条数据会被"未登记"校验挡住）。 */
export function crossTenantMetrics(options?: RequestOptions): Promise<string[]> {
  return apiClient.get<string[]>(ADMIN_PATHS.crossTenantMetrics, undefined, { skipCache: true, ...options })
}

/** 跨校明细：schools 必填且必须落在当前账号 viewScope 内；空白名单一律 400。 */
export function crossTenantStats(schools: number[], metric: string, from: string, to: string,
                                 options?: RequestOptions): Promise<AdminCrossTenantStats> {
  return apiClient.get<AdminCrossTenantStats>(ADMIN_PATHS.crossTenantStats,
    { schools: schools.join(','), metric, from, to } as unknown as QueryParams,
    { skipCache: true, ...options })
}

/** 派生重算（幂等）：按事实表重算窗口内授权学校的按天计数。 */
export function refreshCrossTenantStats(body: AdminCrossTenantRefreshRequest,
                                        options?: RequestOptions): Promise<AdminCrossTenantRefresh> {
  return apiClient.post<AdminCrossTenantRefresh>(ADMIN_PATHS.crossTenantRefresh, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

// ---------- 治理动作 ----------

export function moderateContent(body: Schemas['AdminContentModerationRequest'], options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.contents, body, options)
}

export function actOnUser(body: Schemas['AdminUserActionRequest'], options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.users, body, options)
}

export type SchoolUserSanction = Schemas['AdminSchoolUserSanction']
export type SchoolUserSanctionPage = Schemas['AdminSchoolUserSanctionPage']
export type SchoolUserSanctionCreateRequest = Schemas['SchoolUserSanctionCreateRequest']
export type SchoolUserSanctionRevokeRequest = Schemas['SchoolUserSanctionRevokeRequest']
export type SchoolUserSanctionPreview = Schemas['SchoolUserSanctionPreview']
export type SchoolUserSanctionReceipt = Schemas['SchoolUserSanctionReceipt']
export type AdminSchoolSanctionAppeal = Schemas['AdminSchoolSanctionAppeal']
export type SchoolUserSanctionAppealDecisionRequest = Schemas['SchoolUserSanctionAppealDecisionRequest']

/** 读取本校待裁决个人处分申诉，不接受客户端租户号。 */
export function listSchoolSanctionAppeals(query: { cursor?: string; limit?: number } = {},
                                        options?: RequestOptions): Promise<CursorPage<AdminSchoolSanctionAppeal>> {
  return apiClient.page<AdminSchoolSanctionAppeal>(ADMIN_PATHS.schoolSanctionAppeals,
    query, { skipCache: true, ...options })
}

/** 按申诉和处分版本裁决；apiClient 自动生成并在重试中复用幂等键。 */
export function decideSchoolSanctionAppeal(appealId: string,
    body: SchoolUserSanctionAppealDecisionRequest, options?: RequestOptions): Promise<AdminSchoolSanctionAppeal> {
  return apiClient.post<AdminSchoolSanctionAppeal>(ADMIN_PATHS.schoolSanctionAppealDecision(appealId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 读取指定账号在当前学校的处分历史。服务端按当前可信学校重新解析用户目录关系。 */
export function listUserSanctions(userId: string, query: { cursor?: string; limit?: number } = {},
                                  options?: RequestOptions): Promise<SchoolUserSanctionPage> {
  return apiClient.get<SchoolUserSanctionPage>(ADMIN_PATHS.userSanctions(userId),
    { sourceType: 'ADMIN_USER_DIRECTORY', sourceId: userId, sourceRole: 'SUBJECT', ...query },
    { skipCache: true, ...options })
}

/** 执行前预览处分叠加及受保护履约入口。 */
export function previewUserSanction(userId: string, body: SchoolUserSanctionCreateRequest,
                                    options?: RequestOptions): Promise<SchoolUserSanctionPreview> {
  return apiClient.post<SchoolUserSanctionPreview>(ADMIN_PATHS.userSanctionPreview(userId), body,
    { skipRetry: true, skipCache: true, ...options })
}

/** 创建校级个人处分并以幂等键安全重试。 */
export function createUserSanction(userId: string, body: SchoolUserSanctionCreateRequest,
                                   options?: RequestOptions): Promise<SchoolUserSanctionReceipt> {
  return apiClient.post<SchoolUserSanctionReceipt>(ADMIN_PATHS.userSanctions(userId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 按历史版本定向解除单条处分。 */
export function revokeUserSanction(userId: string, sanctionId: string, body: SchoolUserSanctionRevokeRequest,
                                   options?: RequestOptions): Promise<SchoolUserSanctionReceipt> {
  return apiClient.post<SchoolUserSanctionReceipt>(ADMIN_PATHS.userSanctionRevoke(userId, sanctionId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

// ---------- 用户管理增强：禁言 / 拉黑（V2AdminModerationController 已实现） ----------
//
// 四枚语义路径与 POST /users 的枚举动作同口径（MFA 二次因子可选 otpCode + 必填理由 +
// operation_audit），只是按前端语义暴露成独立路径。拉黑复用 DISABLED 状态机（登录与所有鉴权
// 接口一律拒绝），与 DISABLE 动作同根但走独立审计动作码 ACCOUNT_BAN。
// 注意：拉黑/解除拉黑的真实路径是 /ban 与 /unban（不是早先草案的 /blacklist）。

/** 禁言（限时禁止发言，不影响登录）：durationMinutes 缺省/0/null = 永久。 */
export function muteUser(userId: string, body: { durationMinutes?: number | null; reason: string; otpCode?: string },
                         options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(`/api/v2/admin/users/${userId}/mute`, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 解除禁言。 */
export function unmuteUser(userId: string, body: { reason: string; otpCode?: string },
                          options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(`/api/v2/admin/users/${userId}/unmute`, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 拉黑（复用 DISABLED 状态机）：durationMinutes 缺省/0 = 永久，>0 = 限时封禁且到期自动解封。 */
export function blacklistUser(userId: string, body: { durationMinutes?: number | null; reason: string; otpCode?: string },
                             options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(`/api/v2/admin/users/${userId}/ban`, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 解除拉黑。真实路径为 /unban。 */
export function unblacklistUser(userId: string, body: { reason: string; otpCode?: string },
                               options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(`/api/v2/admin/users/${userId}/unban`, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

// ---------- 用户档案详情（GET /admin/users/{id}） ----------
// 后端 V2AdminModerationController#adminUserDetail 返回封禁/禁言标记、原因、角色、认证状态、
// 注册与最后活跃时间。契约 AdminUserDetail 已登记；这里保留本地窄接口，因为后端可选字段按
// Jackson NON_NULL 省略，本地按"缺省即无事实"消费，而不是把 null 当默认值。

/** 管理员视角的用户档案详情（与后端 AdminUserDetail record 同形）。 */
export interface AdminUserDetailView {
  userId: string
  tenantId: string
  displayName: string
  banned: boolean
  banReason: string | null
  /** 限时封禁到期时刻（ISO）；缺省 = 永久封禁或未封禁。banned=true 且此格为空即永久。 */
  bannedUntil?: string | null
  mutedUntil: string | null
  muteReason: string | null
  registeredAt: string
  lastActiveAt: string | null
  mutedNow: boolean
  /** 本校生效关系上的角色名；普通学生账号没有关系行时缺省。 */
  role?: string | null
  /** 最近一条认证的状态枚举名；从未提交过认证时缺省。 */
  verification?: string | null
  /** 最近一条认证记录 ID；从未提交时缺省。 */
  verificationId?: string | null
}

/** 档案抽屉打开时拉取：封禁/禁言横幅的事实源。敏感读取不做缓存，每次进抽屉都重取。 */
export function getAdminUserDetail(userId: string, options?: RequestOptions): Promise<AdminUserDetailView> {
  return apiClient.get<AdminUserDetailView>(`/api/v2/admin/users/${userId}`, undefined,
    { skipCache: true, ...options })
}

// ---------- 管理员手动认证（POST /admin/users/{id}/verification/grant） ----------
// 线下窗口场景：学生带学生证当面核验后，校级管理员直接落一条已通过的 OFFLINE_COUNTER。
// 与自助认证共用同一份冲突判定（一人一条生效记录 / 同校学号唯一），因此重复点击的第二次会 409。

export type AdminVerificationGrantResult = Schemas['AdminVerificationGrantResult']

/** 手动认证：学号只随请求上行，响应回掩码；成功后刷新档案详情即可看到新状态。 */
export function grantAdminUserVerification(userId: string,
                                           body: { studentNumber: string; reason: string; otpCode?: string; expiresAt?: string },
                                           options?: RequestOptions): Promise<AdminVerificationGrantResult> {
  return apiClient.post<AdminVerificationGrantResult>(`/api/v2/admin/users/${userId}/verification/grant`, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

// ---------- 用户行为时间线（GET /admin/users/{id}/timeline，契约 adminUserTimeline） ----------
// type ∈ posts / errand / secondhand：posts = 该用户发过的帖子；errand = 发过的单+接过的单；
// secondhand = 卖过的+买过的。按创建时间倒序游标翻页。返回契约 AdminUserTimeline。

export type AdminUserTimeline = Schemas['AdminUserTimeline']
export type AdminTimelineItem = Schemas['AdminTimelineItem']
export type AdminTimelineType = NonNullable<NonNullable<operations['adminUserTimeline']['parameters']['query']>['type']>

/** 用户行为时间线：档案抽屉切到跑腿/二手 tab 时拉取。posts tab 仍走 listAdminContents(authorId) 的富视图。 */
export function listUserTimeline(userId: string, type: AdminTimelineType,
                                 query: { cursor?: string; limit?: number } = {},
                                 options?: RequestOptions): Promise<AdminUserTimeline> {
  return apiClient.get<AdminUserTimeline>(`/api/v2/admin/users/${userId}/timeline`,
    { type, ...query } as QueryParams, { skipCache: true, ...options })
}

// ---------- 内容批量处置（POST /admin/content/batch-action，契约 adminContentBatchAction） ----------
// 后端逐个执行 delete/restore/pin/unpin，失败 id 收集到 failedIds；每个成功操作落一条审计行。
// action 是后端小写词表（delete/restore/pin/unpin），与单条处置的大写枚举不同——页面层负责映射。

/** 批量处置动作词表（后端 BatchActionRequest.action）。 */
export type AdminContentBatchAction = Schemas['AdminContentBatchActionRequest']['action']
export type AdminContentBatchResult = Schemas['AdminContentBatchActionResponse']

/** 批量内容处置：一次多 id 删除/恢复/置顶/取消置顶。reason 进审计（后端缺省落"批量操作"）。 */
export function batchModerateContents(body: Schemas['AdminContentBatchActionRequest'],
                                     options?: RequestOptions): Promise<AdminContentBatchResult> {
  return apiClient.post<AdminContentBatchResult>('/api/v2/admin/content/batch-action', body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/**
 * 订单强操作（POST /admin/orders）。分级口径：动钱的动作（退款 / 放款 / 强制完成 / 已付款取消 /
 * 退款类裁决及其执行）必须带 approvalId 并过二次因子，缺 approvalId 服务端返回
 * 409 ADMIN_ACTION_REQUIRES_APPROVAL；不动钱的动作（关单 / 未付款取消 / 继续履行·驳回·调解的裁决与执行）
 * 凭 reason 即可执行。两种情况客户端都不做静默重试。
 */
export function actOnOrder(body: Schemas['AdminOrderActionRequest'], otpCode?: string,
                           options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.orders, body,
    mfaRequestOptions(otpCode, { skipRetry: true, ...options }))
}

export function createBoard(body: Schemas['BoardCreateRequest'], options?: RequestOptions): Promise<Schemas['Board']> {
  return apiClient.post<Schemas['Board']>(ADMIN_PATHS.boards, body, options)
}

/** V157：编辑板块（名称/描述/认证门槛/排序/上下线）；slug 与 kind 是板块身份不可改。 */
export function updateBoard(boardId: string, body: Schemas['BoardUpdateRequest'],
                            options?: RequestOptions): Promise<Schemas['Board']> {
  return apiClient.put<Schemas['Board']>(`/api/v2/admin/boards/${boardId}`, body, options)
}

/** 创建公告：契约要求 Idempotency-Key；同键同体重放由服务端返回首次公告。 */
export function createAnnouncement(body: Schemas['AnnouncementCreateRequest'], options?: RequestOptions): Promise<Schemas['Announcement']> {
  return apiClient.post<Schemas['Announcement']>(ADMIN_PATHS.announcements, body, {
    skipRetry: true,
    idempotencyKey: generateIdempotencyKey(),
    ...options,
  })
}

/** 撤回已发布公告（POST /admin/announcements/{id}/withdraw）：读者列表立即不再返回。 */
export function withdrawAnnouncement(id: string, options?: RequestOptions): Promise<Schemas['Announcement']> {
  return apiClient.post<Schemas['Announcement']>(ADMIN_PATHS.announcementWithdraw(id), undefined, {
    skipRetry: true,
    idempotencyKey: generateIdempotencyKey(),
    ...options,
  })
}

/** 公告详情（GET /admin/announcements/{id}）：列表不解密正文，编辑弹窗按 id 取一次。 */
export function getAnnouncementDetail(id: string, options?: RequestOptions): Promise<Schemas['Announcement']> {
  return apiClient.get<Schemas['Announcement']>(ADMIN_PATHS.announcementDetail(id), undefined, options)
}

/** 编辑草稿/已撤回公告（PUT /admin/announcements/{id}）：标题与正文整体替换。 */
export function updateAnnouncement(id: string, body: Schemas['AnnouncementUpdateRequest'],
                                   options?: RequestOptions): Promise<Schemas['Announcement']> {
  return apiClient.put<Schemas['Announcement']>(ADMIN_PATHS.announcementDetail(id), body, {
    skipRetry: true,
    idempotencyKey: generateIdempotencyKey(),
    ...options,
  })
}

/**
 * 发布/回滚是异步受理：契约 202 返回的是**发布单**（PageReleaseReceipt），
 * 不是模板行。把返回类型写成 PageTemplate 会让页面读到 undefined 的 revision/state。
 */
export function releasePage(body: Schemas['PageReleaseRequest'], options?: RequestOptions): Promise<Schemas['PageReleaseReceipt']> {
  return apiClient.post<Schemas['PageReleaseReceipt']>(ADMIN_PATHS.pages, body, options)
}

export function createActivity(body: Schemas['ActivityCreateRequest'], options?: RequestOptions): Promise<Schemas['Activity']> {
  return apiClient.post<Schemas['Activity']>(ADMIN_PATHS.activities, body, options)
}

/** V158：活动详情。列表的正文是加密列投影，编辑回填必须走这里。 */
export function getActivity(activityId: string, options?: RequestOptions): Promise<Schemas['Activity']> {
  return apiClient.get<Schemas['Activity']>(`/api/v2/admin/activities/${activityId}`, undefined, options)
}

/** V158：编辑活动文案三格（标题/正文/地点）；时间/容量/票价不在编辑语义内。 */
export function updateActivityCopy(activityId: string, body: Schemas['ActivityUpdateCopyRequest'],
                                   options?: RequestOptions): Promise<Schemas['Activity']> {
  return apiClient.put<Schemas['Activity']>(`/api/v2/admin/activities/${activityId}`, body, options)
}

/** V159：取消活动。服务端同事务作废全部有效报名、释放座位并登记已支付票的原路退款。 */
export function cancelActivity(activityId: string,
                               options?: RequestOptions): Promise<Schemas['ActivityCancelResponse']> {
  return apiClient.post<Schemas['ActivityCancelResponse']>(
    `/api/v2/admin/activities/${activityId}/cancel`, undefined, options)
}

/** V161：活动结束后结算封账。返回结算时刻的报名计数快照；已结算重放幂等。 */
export function settleActivity(activityId: string,
                               options?: RequestOptions): Promise<Schemas['ActivitySettlementResponse']> {
  return apiClient.post<Schemas['ActivitySettlementResponse']>(
    ADMIN_PATHS.activitySettle(activityId), undefined, { skipRetry: true, ...options })
}

export function importCourses(body: Schemas['CourseImportRequest'], options?: RequestOptions): Promise<Schemas['CourseImportReceipt']> {
  return apiClient.post<Schemas['CourseImportReceipt']>(ADMIN_PATHS.courses, body, options)
}

export function moderateRating(body: Schemas['RatingModerationRequest'], options?: RequestOptions): Promise<Schemas['Rating']> {
  return apiClient.post<Schemas['Rating']>(ADMIN_PATHS.ratings, body, options)
}

export function replyFeedback(body: Schemas['FeedbackReplyRequest'], options?: RequestOptions): Promise<Schemas['Feedback']> {
  return apiClient.post<Schemas['Feedback']>(ADMIN_PATHS.feedback, body, options)
}

/** 反馈工单详情（GET /admin/feedback/{id}）：正文与已有回复按需解密，联系方式已抹除。 */
export function getFeedbackDetail(feedbackId: string, options?: RequestOptions): Promise<Schemas['Feedback']> {
  return apiClient.get<Schemas['Feedback']>(ADMIN_PATHS.feedbackDetail(feedbackId), undefined, options)
}

export function getFeedbackFollowUp(feedbackId: string): Promise<Schemas['FeedbackFollowUp']> {
  return apiClient.get<Schemas['FeedbackFollowUp']>(ADMIN_PATHS.feedbackFollowUp(feedbackId), undefined, { skipCache: true })
}

export function listFeedbackAssignees(q = ''): Promise<Schemas['FeedbackAssigneeList']> {
  return apiClient.get<Schemas['FeedbackAssigneeList']>(ADMIN_PATHS.feedbackAssignees, { q }, { skipCache: true })
}

export function getFeedbackHandling(feedbackId: string): Promise<Schemas['FeedbackHandling']> {
  return apiClient.get<Schemas['FeedbackHandling']>(ADMIN_PATHS.feedbackHandling(feedbackId), undefined, { skipCache: true })
}

export function updateFeedbackHandling(feedbackId: string, body: Schemas['FeedbackHandlingRequest']): Promise<Schemas['FeedbackHandling']> {
  return apiClient.post<Schemas['FeedbackHandling']>(ADMIN_PATHS.feedbackHandling(feedbackId), body)
}

export function createExport(body: Schemas['ExportCreateRequest'], options?: RequestOptions): Promise<Schemas['ExportJob']> {
  return apiClient.post<Schemas['ExportJob']>(ADMIN_PATHS.exports, body, options)
}

/**
 * GET /api/v2/admin/exports/{jobId}：取件即重签。
 * 服务端按对象 key 与过期时刻重推新签名 URL（URL 不落库）；未完成/已过期/越校由后端拒绝。
 */
export function getExport(jobId: string, options?: RequestOptions): Promise<Schemas['ExportJob']> {
  return apiClient.get<Schemas['ExportJob']>(`/api/v2/admin/exports/${jobId}`, undefined, options)
}

/**
 * GET /api/v2/admin/exports：当前学校最近的导出任务（导出记录区）。
 * 列表项不带 downloadUrl；完成的任务点单条走 getExport 重签。
 */
export async function listExports(options?: RequestOptions): Promise<Schemas['ExportJob'][]> {
  const res = await apiClient.get<Schemas['ExportJobListResponse']>(ADMIN_PATHS.exports, { limit: 20 }, options)
  return res.items
}

// ---------- 学生认证与访问策略 ----------

export function listAdminVerifications(query: { cursor?: string; limit?: number; status?: string; evidenceProgress?: string } = {}, options?: RequestOptions): Promise<CursorPage<StudentVerification>> {
  return apiClient.page<StudentVerification>(ADMIN_PATHS.verifications, query as QueryParams, { skipCache: true, ...options })
}

export function approveVerification(id: string, body: Schemas['VerificationApprovalRequest'], options?: RequestOptions): Promise<StudentVerification> {
  return apiClient.post<StudentVerification>(ADMIN_PATHS.verificationApprove(id), body, options)
}

export function rejectVerification(id: string, body: Schemas['AdminRejectRequest'], options?: RequestOptions): Promise<StudentVerification> {
  return apiClient.post<StudentVerification>(ADMIN_PATHS.verificationReject(id), body, options)
}

export function revokeVerification(id: string, body: Schemas['AdminRevokeRequest'], options?: RequestOptions): Promise<StudentVerification> {
  return apiClient.post<StudentVerification>(ADMIN_PATHS.verificationRevoke(id), body, options)
}

export function getAccessPolicy(tenantId: string, options?: RequestOptions): Promise<SchoolAccessPolicy> {
  return apiClient.get<SchoolAccessPolicy>(ADMIN_PATHS.accessPolicy(tenantId), undefined, options)
}

export function updateAccessPolicy(tenantId: string, body: Schemas['SchoolAccessPolicyUpdateRequest'], options?: RequestOptions): Promise<SchoolAccessPolicy> {
  return apiClient.put<SchoolAccessPolicy>(ADMIN_PATHS.accessPolicy(tenantId), body, options)
}

export function getSchoolPolicyWorkspace(tenantId: string, options?: RequestOptions, cursor?: { historyBefore?: number; operationBefore?: number }): Promise<Schemas['SchoolPolicyWorkspace']> {
  return apiClient.get(ADMIN_PATHS.policyWorkspace(tenantId), cursor, options)
}

export function schoolPolicyCommand(tenantId: string, body: Schemas['SchoolPolicyWorkflowCommand'], options?: RequestOptions): Promise<Schemas['SchoolPolicyReceipt']> {
  return apiClient.post(ADMIN_PATHS.policyWorkspace(tenantId), body, options)
}

export function previewSchoolPolicy(tenantId: string, body: Schemas['SchoolPolicyPreview'], options?: RequestOptions): Promise<Schemas['SchoolPolicyPreviewResult']> {
  return apiClient.post(ADMIN_PATHS.policyPreview(tenantId), body, options)
}

// ---------- 媒体与 AI ----------

export function createMedia(body: Schemas['MediaCreateRequest'], options?: RequestOptions): Promise<Schemas['Media']> {
  return apiClient.post<Schemas['Media']>(ADMIN_PATHS.media, body, options)
}

export function completeMediaUpload(mediaId: string, options?: RequestOptions): Promise<Schemas['Media']> {
  return apiClient.post<Schemas['Media']>(ADMIN_PATHS.mediaComplete(mediaId), undefined, options)
}

export function getMediaDownloadUrl(mediaId: string, options?: RequestOptions): Promise<Schemas['MediaDownloadUrl']> {
  return apiClient.get<Schemas['MediaDownloadUrl']>(ADMIN_PATHS.mediaDownloadUrl(mediaId), undefined, options)
}

export function createAiConversation(body: Schemas['AiConversationCreateRequest'], options?: RequestOptions): Promise<Schemas['AiConversation']> {
  return apiClient.post<Schemas['AiConversation']>(ADMIN_PATHS.aiConversations, body, options)
}

/**
 * SSE 端点不走 JSON 客户端：页面用 fetch/EventSource 直连，
 * 但必须带同一套头（X-Client-Version + Bearer + Idempotency-Key），断线重连复用同一 key 避免重复计费。
 */
export interface AiMessagesRequestOptions {
  idempotencyKey?: string
  lastEventId?: string
  accessToken?: string | null
  clientVersion?: string
}

export function aiMessagesRequest(conversationId: string, body: Schemas['AiMessageRequest'], options: AiMessagesRequestOptions = {}): { method: 'POST'; path: string; body: Schemas['AiMessageRequest']; headers: Record<string, string> } {
  // 不回落 currentIdempotencyKey()：那是共享客户端"上一次完成写请求"的 key，与这次 AI 对话无关，
  // 复用它会把两条不同业务的请求当成同一幂等意图（重放/去重可能吞掉其中一条）。
  const idempotencyKey = options.idempotencyKey ?? generateIdempotencyKey()
  const accessToken = options.accessToken === undefined ? apiClient.currentAccessToken() : options.accessToken
  const headers: Record<string, string> = {
    Accept: 'text/event-stream',
    'Content-Type': 'application/json',
    'X-Client-Version': options.clientVersion ?? apiClient.options.clientVersion,
    'Idempotency-Key': idempotencyKey,
  }
  if (accessToken) headers.Authorization = `Bearer ${accessToken}`
  if (options.lastEventId) headers['Last-Event-ID'] = options.lastEventId
  return {
    method: 'POST',
    path: ADMIN_PATHS.aiMessages(conversationId),
    body,
    headers,
  }
}

export type AiSseEvent = Schemas['AiStreamEvent']

/** Parse complete SSE frames. Data lines are joined without a separator so JSON split across lines remains valid. */
export function parseAiSse(input: string): AiSseEvent[] {
  const events: AiSseEvent[] = []
  for (const frame of input.split(/\r?\n\r?\n/)) {
    if (!frame.trim()) continue
    let eventType = ''
    let eventId = ''
    const data: string[] = []
    for (const line of frame.split(/\r?\n/)) {
      if (line.startsWith(':')) continue
      const separator = line.indexOf(':')
      const field = separator < 0 ? line : line.slice(0, separator)
      const value = separator < 0 ? '' : line.slice(separator + 1).replace(/^ /, '')
      if (field === 'event') eventType = value
      else if (field === 'id') eventId = value
      else if (field === 'data') data.push(value)
    }
    if (!data.length) continue
    try {
      const payload = JSON.parse(data.join('')) as AiSseEvent
      events.push({ ...payload, type: payload.type ?? eventType, eventId: payload.eventId ?? eventId })
    } catch {
      // Ignore incomplete frames; the streaming reader retries with the buffered data.
    }
  }
  return events
}

export interface StreamAiMessageOptions extends AiMessagesRequestOptions {
  signal?: AbortSignal
  maxReconnects?: number
  reconnectDelayMs?: number
  timeoutMs?: number
  onEvent?: (event: AiSseEvent) => void
}

export interface StreamAiMessageResult {
  events: AiSseEvent[]
  lastEventId?: string
}

export async function streamAiMessage(
  conversationId: string,
  body: Schemas['AiMessageRequest'],
  options: StreamAiMessageOptions = {},
): Promise<StreamAiMessageResult> {
  const idempotencyKey = options.idempotencyKey ?? generateIdempotencyKey()
  const maxReconnects = options.maxReconnects ?? 1
  let reconnects = 0
  let lastEventId = options.lastEventId
  const events: AiSseEvent[] = []
  const seen = new Set<string>()
  const controller = new AbortController()
  let timedOut = false
  const abort = () => controller.abort()
  options.signal?.addEventListener('abort', abort, { once: true })
  if (options.signal?.aborted) abort()
  const timeout = setTimeout(() => {
    timedOut = true
    controller.abort()
  }, options.timeoutMs ?? 120_000)

  const accept = (event: AiSseEvent) => {
    if (event.eventId && seen.has(event.eventId)) return
    if (event.eventId) {
      seen.add(event.eventId)
      lastEventId = event.eventId
    }
    events.push(event)
    options.onEvent?.(event)
  }

  try {
    while (true) {
    const request = aiMessagesRequest(conversationId, body, {
      ...options,
      idempotencyKey,
      lastEventId,
    })
    try {
      const response = await fetch(`${apiClient.options.baseUrl}${request.path}`, {
        method: request.method,
        headers: request.headers,
        body: JSON.stringify(request.body),
        signal: controller.signal,
      })
      if (!response.ok) {
        const raw = await response.text()
        let parsed: Record<string, unknown> = {}
        try { parsed = JSON.parse(raw) as Record<string, unknown> } catch { /* use status fallback */ }
        throw new V2ApiError({
          code: typeof parsed.code === 'string' ? parsed.code : response.status === 429 ? 'RATE_LIMITED' : 'INTERNAL_ERROR',
          number: typeof parsed.number === 'number' ? parsed.number : 0,
          httpStatus: response.status,
          message: typeof parsed.message === 'string' ? parsed.message : `AI SSE request failed (${response.status})`,
          traceId: typeof parsed.traceId === 'string' ? parsed.traceId : '',
          retryable: response.status === 429 || response.status >= 500,
          details: typeof parsed.details === 'object' && parsed.details !== null ? parsed.details as Record<string, unknown> : {},
          envelope: Object.keys(parsed).length > 0,
        })
      }
      if (!response.body) throw new TypeError('AI SSE response has no body')
      const reader = response.body.getReader()
      const decoder = new TextDecoder()
      let buffer = ''
      let terminal = false
      while (true) {
        const chunk = await reader.read()
        if (chunk.done) break
        buffer += decoder.decode(chunk.value, { stream: true })
        let boundary: RegExpExecArray | null
        while ((boundary = /\r?\n\r?\n/.exec(buffer)) !== null) {
          const complete = buffer.slice(0, boundary.index + boundary[0].length)
          buffer = buffer.slice(boundary.index + boundary[0].length)
          for (const event of parseAiSse(complete)) {
            accept(event)
            if (event.type === 'ai.done' || event.type === 'ai.error') terminal = true
          }
          if (terminal) {
            await reader.cancel()
            return { events, lastEventId }
          }
        }
      }
      buffer += decoder.decode()
      for (const event of parseAiSse(buffer)) {
        accept(event)
        if (event.type === 'ai.done' || event.type === 'ai.error') terminal = true
      }
      if (terminal) return { events, lastEventId }
    } catch (error) {
      if (timedOut) throw new DOMException('AI stream timed out', 'TimeoutError')
      if (options.signal?.aborted || (error instanceof DOMException && error.name === 'AbortError')) throw error
      if (error instanceof V2ApiError) throw error
      if (reconnects >= maxReconnects) throw error
      reconnects += 1
      if (options.reconnectDelayMs) await new Promise((resolve) => setTimeout(resolve, options.reconnectDelayMs))
      continue
    }
    if (reconnects >= maxReconnects) throw new TypeError('AI stream ended without a terminal event')
    reconnects += 1
    if (options.reconnectDelayMs) await new Promise((resolve) => setTimeout(resolve, options.reconnectDelayMs))
  }
  } finally {
    clearTimeout(timeout)
    options.signal?.removeEventListener('abort', abort)
  }
}

export function listAiUsage(query: { cursor?: string; limit?: number; conversationId?: string } = {}): Promise<CursorPage<Schemas['AiUsageRecord']>> {
  return apiClient.page<Schemas['AiUsageRecord']>(ADMIN_PATHS.aiUsage, query as QueryParams)
}

// ---------- V69：校区（学校/租户）管理 + 支付渠道状态 + 认证凭证原图 ----------

/**
 * 校区即租户：响应里的 tenantId 是契约 TenantId（十进制字符串，BIGINT 走 JSON number 会在
 * 2^53 以上静默失真；铁律禁止这一格叫 schoolId），version 是行乐观锁（更新要回填 expectedVersion）。
 */
export type CampusRecord = Schemas['CampusRecord']
export type MemberSwitchPolicy = Schemas['MemberSwitchPolicy']

export const ADMIN_PATHS_CAMPUSES = {
  campuses: '/api/v2/admin/campuses',
  campus: (tenantId: Schemas['TenantId']) => `/api/v2/admin/campuses/${tenantId}`,
} as const

export function listCampuses(options?: RequestOptions): Promise<Schemas['CampusListResponse']> {
  return apiClient.get<Schemas['CampusListResponse']>(ADMIN_PATHS_CAMPUSES.campuses, undefined,
    { skipCache: true, ...options })
}

/** 请求体直接取契约形状（CampusCreateRequest/CampusUpdateRequest）：坐标在契约里是
 * `[number, 'null']`，手写 `latitude?: number` 会把"显式清空坐标"这一档在类型层抹掉，
 * 也让 openapi 改了字段而这里无声不跟着变。 */
export function createCampus(body: Schemas['CampusCreateRequest'],
  options?: RequestOptions): Promise<CampusRecord> {
  return apiClient.post<CampusRecord>(ADMIN_PATHS_CAMPUSES.campuses, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function updateCampus(tenantId: Schemas['TenantId'],
  body: Schemas['CampusUpdateRequest'],
  options?: RequestOptions): Promise<CampusRecord> {
  return apiClient.put<CampusRecord>(ADMIN_PATHS_CAMPUSES.campus(tenantId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 支付渠道配置状态（只读）：凭据本体永不下发，页面按 configured/missingFields 渲染缺失清单。 */
export type PaymentChannelsView = Schemas['PaymentChannelsView']

export const ADMIN_PATHS_PAYMENT_CHANNELS = '/api/v2/admin/settings/payment-channels'

export function getPaymentChannelSettings(options?: RequestOptions): Promise<PaymentChannelsView> {
  return apiClient.get<PaymentChannelsView>(ADMIN_PATHS_PAYMENT_CHANNELS, undefined,
    { skipCache: true, ...options })
}

// ---------------- V119 凭据保险柜：运行时状态 / 保存凭据 / 启停收款 ----------------

export type PaymentChannelRuntimeStatus = Schemas['PaymentChannelRuntimeStatus']
export type PaymentChannelRuntimeRow = Schemas['PaymentChannelRuntimeRow']
export type PaymentChannelConfigReceipt = Schemas['PaymentChannelConfigReceipt']
export type PaymentChannelConfigSaveRequest = Schemas['PaymentChannelConfigSaveRequest']

/** 运行时状态（脱敏）：来源（ENV/DB）、启停、尾缀掩码与解密障碍；无任何材料形态。 */
export function getPaymentChannelRuntime(options?: RequestOptions): Promise<PaymentChannelRuntimeStatus> {
  return apiClient.get<PaymentChannelRuntimeStatus>('/api/v2/admin/settings/payment-channels/runtime',
    undefined, { skipCache: true, ...options })
}

/**
 * 保存渠道凭据（平台级）：材料只进不出——请求体经 HTTPS 直达服务端验证加密，
 * 响应只有脱敏回执。skipRetry 保证机密材料不进重试队列。
 */
export function savePaymentChannelConfig(channel: 'WECHAT' | 'TIANQUE',
                                          body: PaymentChannelConfigSaveRequest,
                                          options?: RequestOptions): Promise<PaymentChannelConfigReceipt> {
  // 全字面起头 + 渠道段插值：契约对账把 ${x} 归一为参数段，与 {channel} 路由对上。
  return apiClient.put<PaymentChannelConfigReceipt>(
    `/api/v2/admin/settings/payment-channels/${channel}/config`, body,
    { skipRetry: true, skipCache: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 启/停收款（kill switch：停用即新支付意图 503，在途退款不受影响）。 */
export function enablePaymentChannel(channel: 'WECHAT' | 'TIANQUE', reason: string,
                                        options?: RequestOptions): Promise<PaymentChannelConfigReceipt> {
  return apiClient.post<PaymentChannelConfigReceipt>(
    `/api/v2/admin/settings/payment-channels/${channel}/enable`, { reason },
    { skipRetry: true, skipCache: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function disablePaymentChannel(channel: 'WECHAT' | 'TIANQUE', reason: string,
                                       options?: RequestOptions): Promise<PaymentChannelConfigReceipt> {
  return apiClient.post<PaymentChannelConfigReceipt>(
    `/api/v2/admin/settings/payment-channels/${channel}/disable`, { reason },
    { skipRetry: true, skipCache: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 凭证原图短时签名 URL：url 是 bearer 凭证，只在内存中转手给 <img>，绝不落日志/存储。 */
export type EvidenceUrlView = Schemas['EvidenceUrlView']

export function getVerificationEvidenceUrl(verificationId: string, evidenceVersion: number,
  options?: RequestOptions): Promise<EvidenceUrlView> {
  return apiClient.get<EvidenceUrlView>(ADMIN_PATHS.verificationEvidence(verificationId), { evidenceVersion },
    { skipCache: true, ...options })
}

// ── 细粒度 RBAC（V72）：权限目录 / 自定义角色 / 账号指派 ──────────────

export type AdminPermissionOption = Schemas['AdminPermissionOption']
export type AdminPermissionGroup = Schemas['AdminPermissionGroup']
export type AdminPermissionCatalogView = Schemas['AdminPermissionCatalog']
export type AdminRoleViewRow = Schemas['AdminRoleView']
export type AdminRolePage = Schemas['AdminRoleListResponse']
export type AdminRoleUpsertInput = Schemas['AdminRoleUpsertRequest']
export type AdminRoleAssignInput = Schemas['AdminRoleAssignRequest']
export type AdminRoleAssignResult = Schemas['AdminRoleAssignResult']
export type AdminAccountRoleView = Schemas['AdminAccountRoleView']
export type AdminRoleMember = Schemas['AdminRoleMember']
export type AdminRoleMemberPage = Schemas['AdminRoleMemberListResponse']

export const ADMIN_RBAC_PATHS = {
  permissions: '/api/v2/admin/permissions',
  roles: '/api/v2/admin/roles',
  role: (roleId: string) => `/api/v2/admin/roles/${roleId}`,
  roleMembers: (roleId: string) => `/api/v2/admin/roles/${roleId}/members`,
  assignRole: (accountId: string) => `/api/v2/admin/users/${accountId}/role`,
} as const

/** 权限点目录（按权限集分组）：角色编辑器的勾选树数据源。 */
export function getPermissionCatalog(options?: RequestOptions): Promise<AdminPermissionCatalogView> {
  return apiClient.get<AdminPermissionCatalogView>(ADMIN_RBAC_PATHS.permissions, undefined,
    { skipCache: true, ...options })
}

/** 本校角色列表（内置只读 + 自定义），角色数量有限、一次取全。 */
export function listAdminRoles(options?: RequestOptions): Promise<AdminRolePage> {
  return apiClient.get<AdminRolePage>(ADMIN_RBAC_PATHS.roles, { limit: 100 }, options)
}

/** 创建自定义角色：服务端强制"权限集 ⊆ 操作者本人有效权限"（越权 403 点名键）。 */
export function createAdminRole(input: AdminRoleUpsertInput, options?: RequestOptions): Promise<AdminRoleViewRow> {
  return apiClient.post<AdminRoleViewRow>(ADMIN_RBAC_PATHS.roles, input, { skipRetry: true, ...options })
}

/** 修改自定义角色（名称/描述/权限集整体替换）；内置角色 409。 */
export function updateAdminRole(roleId: string, input: AdminRoleUpsertInput,
  options?: RequestOptions): Promise<AdminRoleViewRow> {
  return apiClient.put<AdminRoleViewRow>(ADMIN_RBAC_PATHS.role(roleId), input, { skipRetry: true, ...options })
}

/** 删除自定义角色：仍有在册成员时 409，需先在用户管理解除指派。 */
export function deleteAdminRole(roleId: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(ADMIN_RBAC_PATHS.role(roleId), { skipRetry: true, ...options })
}

/** 角色在册成员分页（游标；用户管理解除指派后此列表随之缩短）。 */
export function listRoleMembers(roleId: string, query: { cursor?: string; limit?: number } = {},
  options?: RequestOptions): Promise<AdminRoleMemberPage> {
  return apiClient.get<AdminRoleMemberPage>(ADMIN_RBAC_PATHS.roleMembers(roleId), query, options)
}

/** 账号当前指派回显（roleId/roleName 省略 = 未指派，当前生效内置权限集）。 */
export function getAccountRole(accountId: string, options?: RequestOptions): Promise<AdminAccountRoleView> {
  return apiClient.get<AdminAccountRoleView>(ADMIN_RBAC_PATHS.assignRole(accountId), undefined,
    { skipCache: true, ...options })
}

/** 给账号指派自定义角色（roleId=null 解除指派，回退内置权限集）。 */
export function assignAccountRole(accountId: string, input: AdminRoleAssignInput,
  options?: RequestOptions): Promise<AdminRoleAssignResult> {
  return apiClient.put<AdminRoleAssignResult>(ADMIN_RBAC_PATHS.assignRole(accountId), input,
    { skipRetry: true, ...options })
}

// ---------- 跑腿 V4 第四/五批：SLA 救援任务（6.2）、风险误判申诉（6.4）、校园取送区域（6.1） ----------

export type AdminErrandSlaTaskRow = Schemas['AdminErrandSlaTaskRow']
export type ErrandSlaTaskCreateRequest = Schemas['ErrandSlaTaskCreateRequest']
export type ErrandSlaTaskCloseRequest = Schemas['ErrandSlaTaskCloseRequest']
export type AdminErrandRiskAppealRow = Schemas['AdminErrandRiskAppealRow']
export type ErrandRiskAppealResolveRequest = Schemas['ErrandRiskAppealResolveRequest']
export type ErrandZoneRow = Schemas['ErrandZoneRow']
export type ErrandZoneUpsertRequest = Schemas['ErrandZoneUpsertRequest']

/**
 * SLA 任务队列（GET /admin/errand/sla-tasks）：本校任务按到期升序（NULLS LAST），
 * status/layer/kind 全部服务端筛选，keyset 游标。
 */
export function listErrandSlaHistory(taskId: string, query: ListQuery<'listErrandSlaHistory'>) {
  return apiClient.get<Schemas['ErrandSlaHistoryPage']>(ADMIN_PATHS.errandSlaHistory(taskId), query as QueryParams, { skipCache: true })
}

export type ErrandOwnerCandidate = Schemas['ErrandOwnerCandidate']
export function listErrandSlaOwnerCandidates(query: ListQuery<'listErrandSlaOwnerCandidates'>) {
  return apiClient.page<ErrandOwnerCandidate>(ADMIN_PATHS.errandSlaOwnerCandidates, query as QueryParams, { skipCache: true })
}

export function listErrandSlaTasks(query: ListQuery<'listErrandSlaTasks'> = {}): Promise<CursorPage<AdminErrandSlaTaskRow>> {
  return apiClient.page<AdminErrandSlaTaskRow>(ADMIN_PATHS.errandSlaTasks, query as QueryParams, { skipCache: true })
}

/**
 * 开立分层 SLA 救援任务（POST /admin/errand/orders/{id}/sla-tasks）：
 * 同租户同订单同 kind 只有一条 OPEN 任务——重复告警按唯一键幂等去重，不静默重试。
 */
export function createErrandSlaTask(orderId: string, body: ErrandSlaTaskCreateRequest,
                                   options?: RequestOptions): Promise<AdminErrandSlaTaskRow> {
  return apiClient.post<AdminErrandSlaTaskRow>(ADMIN_PATHS.errandOrderSlaTasks(orderId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 关闭 SLA 任务（POST /admin/errand/sla-tasks/{taskId}/close）：result 处置结论必填（审计）；只有 OPEN 可关，终态再动 409。 */
export function claimErrandSlaTask(taskId: string, body: Schemas['ErrandSlaTaskClaimRequest'],
                                  options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandSlaTaskClaim(taskId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function transferErrandSlaTask(taskId: string, body: Schemas['ErrandSlaTaskTransferRequest'],
                                  options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandSlaTaskTransfer(taskId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function followUpErrandSlaTask(taskId: string, body: Schemas['ErrandSlaTaskFollowUpRequest'],
                                  options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandSlaTaskFollowUp(taskId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function cancelErrandSlaTask(taskId: string, body: Schemas['ErrandSlaTaskCancelRequest'],
                                  options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandSlaTaskCancel(taskId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function closeErrandSlaTask(taskId: string, body: ErrandSlaTaskCloseRequest,
                                  options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandSlaTaskClose(taskId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 风险误判申诉列表（GET /admin/errand/risk-appeals）：低频人工面，有界 ≤200，非游标，status 服务端筛选。 */
export function listErrandRiskAppeals(query: ListQuery<'listErrandRiskAppeals'> = {},
                                     options?: RequestOptions): Promise<Schemas['ErrandRiskAppealListResponse']> {
  return apiClient.get<Schemas['ErrandRiskAppealListResponse']>(ADMIN_PATHS.errandRiskAppeals,
    query as QueryParams, options)
}

/** 登记风险误判申诉（POST /admin/errand/orders/{id}/risk-appeals）：一单一申诉，已有 409；理由进审计。 */
export function fileErrandRiskAppeal(orderId: string, body: Schemas['ErrandRiskAppealFileRequest'],
                                     options?: RequestOptions): Promise<Schemas['AdminErrandRiskAppealRow']> {
  return apiClient.post<Schemas['AdminErrandRiskAppealRow']>(ADMIN_PATHS.errandRiskAppealFile(orderId), body,
    { skipRetry: true, ...options })
}

/** 裁决申诉（POST /admin/errand/risk-appeals/{appealId}/resolve）：uphold=true 维持 / false 误判翻案；并发裁决 CAS 单胜，败方 409。 */
export function resolveErrandRiskAppeal(appealId: string, body: ErrandRiskAppealResolveRequest,
                                       options?: RequestOptions): Promise<Schemas['AdminActionReceipt']> {
  return apiClient.post<Schemas['AdminActionReceipt']>(ADMIN_PATHS.errandRiskAppealResolve(appealId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 本校跑腿校区（GET /errand/campus）：campusId 由租户派生，区域配置默认使用它。 */
export function getErrandCampus(options?: RequestOptions): Promise<{ campusId: string; name?: string }> {
  return apiClient.get<{ campusId: string; name?: string }>('/api/v2/errand/campus', undefined, options)
}

/** 校园取送区域列表（GET /admin/errand/zones）：campusId 缺省 = 当前租户全部校区，keyset 游标。 */
export function listErrandZones(query: ListQuery<'listErrandZones'> = {}): Promise<CursorPage<ErrandZoneRow>> {
  return apiClient.page<ErrandZoneRow>(ADMIN_PATHS.errandZones, query as QueryParams)
}

/**
 * 新建校园取送区域（POST /admin/errand/zones）：openMinute/closeMinute 是当日分钟数（0–1439），
 * close < open 表示跨零点营业窗口；同幂等键重放返回首次结果。
 */
export function createErrandZone(body: ErrandZoneUpsertRequest,
                                options?: RequestOptions): Promise<ErrandZoneRow> {
  return apiClient.post<ErrandZoneRow>(ADMIN_PATHS.errandZones, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 更新区域（PUT /admin/errand/zones/{id}）：请求形状与新建一致；行 version 供服务端并发裁决，冲突 409。 */
export function updateErrandZone(zoneId: string, body: ErrandZoneUpsertRequest,
                                options?: RequestOptions): Promise<ErrandZoneRow> {
  return apiClient.put<ErrandZoneRow>(ADMIN_PATHS.errandZone(zoneId), body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 本校跑腿营业状态与暂停影响量；学校范围来自管理端令牌。 */
export function getErrandSchoolPolicy(options?: RequestOptions): Promise<Schemas['ErrandSchoolPolicyView']> {
  return apiClient.get<Schemas['ErrandSchoolPolicyView']>(ADMIN_PATHS.errandSchoolPolicy, undefined, options)
}

/** 时区切换预览：全量区域用于确认影响；分钟值只展示、不自动改写。 */
export function previewErrandTimeZone(targetTimeZoneId: string,
                                      options?: RequestOptions): Promise<Schemas['ErrandTimeZoneMigrationPreview']> {
  return apiClient.get<Schemas['ErrandTimeZoneMigrationPreview']>(
    ADMIN_PATHS.errandSchoolPolicyTimeZonePreview, { targetTimeZoneId }, options)
}

/** 保存本校暂停与时区；时区有变化时必须携带刚生成的预览 checksum。 */
export function updateErrandSchoolPolicy(body: Schemas['ErrandSchoolPolicyUpdateRequest'],
                                          options?: RequestOptions): Promise<Schemas['ErrandSchoolPolicyView']> {
  return apiClient.put<Schemas['ErrandSchoolPolicyView']>(ADMIN_PATHS.errandSchoolPolicy, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

// ---------- 提现队列（V77）：裁决（放款 = 出款给用户；驳回 = 解冻回可用余额） ----------

export type AdminWithdrawalRecord = Schemas['AdminWithdrawalRecord']
export type AdminWithdrawalView = Schemas['AdminWithdrawalView']

/**
 * 提现队列（GET /admin/withdrawals）：本校全部用户的 WITHDRAWAL 结算单，
 * 创建序倒序 keyset 游标；state 服务端筛选，缺省返回全部状态。
 */
export function listAdminWithdrawals(query: ListQuery<'adminListWithdrawals'> = {}): Promise<CursorPage<AdminWithdrawalRecord>> {
  return apiClient.page<AdminWithdrawalRecord>(ADMIN_PATHS.adminWithdrawals, query as QueryParams)
}

export type AdminFundsLedgerEntry = Schemas['AdminFundsLedgerEntry']

/**
 * 资金流水（GET /admin/funds/ledger）：本校全账本分录（充值/支付入账/退款/提现出款/
 * 冻结解冻/红冲同表），时间倒序 keyset 游标；sourceType 与 direction 服务端筛选，只读。
 */
export function listAdminFundsLedger(query: ListQuery<'adminListFundsLedger'> = {}): Promise<CursorPage<AdminFundsLedgerEntry>> {
  return apiClient.page<AdminFundsLedgerEntry>(ADMIN_PATHS.adminFundsLedger, query as QueryParams)
}

// ---------- 补偿/资金差异工单（资金人工出口） ----------

export type AdminCompensationCase = Schemas['AdminCompensationCase']
export type AdminCompensationCaseState = NonNullable<AdminCompensationCase['state']>

export function listAdminCompensationCases(
  query: ListQuery<'adminListCompensationCases'> = {},
): Promise<CursorPage<AdminCompensationCase>> {
  return apiClient.page<AdminCompensationCase>(ADMIN_PATHS.adminCompensationCases, query as QueryParams)
}

export function getAdminCompensationCase(id: string, options?: RequestOptions): Promise<AdminCompensationCase> {
  return apiClient.get<AdminCompensationCase>(ADMIN_PATHS.adminCompensationCase(id), undefined,
    { skipCache: true, ...options })
}

/** 裁决只改状态；需要资金修正时再调 reverse（红冲）。 */
export function resolveAdminCompensationCase(
  id: string,
  body: Schemas['AdminCompensationCaseResolveRequest'],
): Promise<AdminCompensationCase> {
  return apiClient.post<AdminCompensationCase>(ADMIN_PATHS.adminCompensationResolve(id), body,
    { skipRetry: true })
}

/** 人工红冲：对原始业务事件追加反向分录（204）。 */
export function reverseAdminCompensationCase(
  id: string,
  body: Schemas['AdminCompensationReverseRequest'],
): Promise<void> {
  return apiClient.post<void>(ADMIN_PATHS.adminCompensationReverse(id), body, { skipRetry: true })
}

/** 红冲候选原始事件（P0-05）：只返回工单差异主体在本校账本里真实落过的业务事件。 */
export function listAdminCompensationOriginalEvents(
  id: string,
  options?: RequestOptions,
): Promise<Schemas['AdminCompensationOriginalEventListResponse']> {
  return apiClient.get<Schemas['AdminCompensationOriginalEventListResponse']>(
    ADMIN_PATHS.adminCompensationOriginalEvents(id), undefined, { skipCache: true, ...options })
}

/** 退款人工重试（与 worker 同路径；204，明细另读退款详情）。 */
export function retryAdminRefund(id: string): Promise<void> {
  return apiClient.post<void>(ADMIN_PATHS.adminRefundRetry(id), undefined, { skipRetry: true })
}

/** 退款不再退：把待退科目资金红冲回来源账户（204）。 */
export function releaseAdminRefundReservation(
  id: string,
  body: Schemas['AdminRefundReleaseRequest'],
): Promise<void> {
  return apiClient.post<void>(ADMIN_PATHS.adminRefundReleaseReservation(id), body, { skipRetry: true })
}

/**
 * 放款（POST /admin/withdrawals/{id}/complete）：解冻槽位出款给用户，领域内 CAS；
 * reason 必填并双轨落审计（operation_audit + 资金侧结算审计）。只有 PENDING 可动，终态再动 409。
 */
export function completeAdminWithdrawal(id: string, reason: string, otpCode?: string,
                                        options?: RequestOptions): Promise<AdminWithdrawalView> {
  return apiClient.post<AdminWithdrawalView>(ADMIN_PATHS.adminWithdrawalComplete(id), { reason },
    mfaRequestOptions(otpCode, { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options }))
}

/** 驳回（POST /admin/withdrawals/{id}/reject）：解冻回用户可用余额（不出款）；理由必填，双轨落审计。 */
export function rejectAdminWithdrawal(id: string, reason: string, otpCode?: string,
                                      options?: RequestOptions): Promise<AdminWithdrawalView> {
  return apiClient.post<AdminWithdrawalView>(ADMIN_PATHS.adminWithdrawalReject(id), { reason },
    mfaRequestOptions(otpCode, { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options }))
}

/** 确认渠道出款到账（POST /admin/withdrawals/{id}/payout-succeeded）：P0-04 收敛出口，只落账不再外呼。 */
export function confirmAdminWithdrawalPayoutSucceeded(id: string, reason: string, otpCode?: string,
                                                      options?: RequestOptions): Promise<AdminWithdrawalView> {
  return apiClient.post<AdminWithdrawalView>(ADMIN_PATHS.adminWithdrawalPayoutSucceeded(id), { reason },
    mfaRequestOptions(otpCode, { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options }))
}

/** 确认渠道出款失败（POST /admin/withdrawals/{id}/payout-failed）：P0-04 唯一解冻出口，理由必填。 */
export function confirmAdminWithdrawalPayoutFailed(id: string, reason: string, otpCode?: string,
                                                   options?: RequestOptions): Promise<AdminWithdrawalView> {
  return apiClient.post<AdminWithdrawalView>(ADMIN_PATHS.adminWithdrawalPayoutFailed(id), { reason },
    mfaRequestOptions(otpCode, { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options }))
}

// ---------- V82：本地敏感词库（发布链路的本地兜底过滤） ----------

export type AdminSensitiveWordRecord = Schemas['AdminSensitiveWordRecord']

export const ADMIN_PATHS_SENSITIVE_WORDS = {
  sensitiveWords: '/api/v2/admin/sensitive-words',
  sensitiveWordState: (id: string) => `/api/v2/admin/sensitive-words/${id}/state`,
  sensitiveWord: (id: string) => `/api/v2/admin/sensitive-words/${id}`,
} as const

export function listSensitiveWords(query: { enabled?: boolean; limit?: number } = {},
  options?: RequestOptions): Promise<Schemas['AdminSensitiveWordListResponse']> {
  return apiClient.get<Schemas['AdminSensitiveWordListResponse']>(
    ADMIN_PATHS_SENSITIVE_WORDS.sensitiveWords, query as QueryParams, { skipCache: true, ...options })
}

export function addSensitiveWords(words: string[], reason: string,
  options?: RequestOptions): Promise<Schemas['AdminSensitiveWordAddResultResponse']> {
  return apiClient.post<Schemas['AdminSensitiveWordAddResultResponse']>(
    ADMIN_PATHS_SENSITIVE_WORDS.sensitiveWords, { words, reason },
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function setSensitiveWordState(id: string, enabled: boolean, expectedRevision: number, reason: string,
  options?: RequestOptions): Promise<AdminSensitiveWordRecord> {
  return apiClient.post<AdminSensitiveWordRecord>(
    ADMIN_PATHS_SENSITIVE_WORDS.sensitiveWordState(id), { enabled, expectedRevision, reason },
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function removeSensitiveWord(id: string, reason: string,
  options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(ADMIN_PATHS_SENSITIVE_WORDS.sensitiveWord(id),
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options }, { reason })
}

// ---------- 安全中心：登录日志（游标分页） ----------

/**
 * 管理端登录日志行：直接取契约行 `AdminLoginLogView`（GET /api/v2/admin/security/login-logs）。
 *
 * 服务端字段口径（V2AdminSecurityController#LoginLogView）：`identifier` 是登录标识（登录名/手机号），
 * `ipPrefix` 已脱敏，`accountId`/`tenantId` 对撞库尝试（登录名不存在）为 null，`anomaly` 是异常标记。
 * 契约落地后不再本地占位——字段名与服务端一一对应，页面照此渲染。
 */
export type AdminLoginLogRow = Schemas['AdminLoginLogView']

/** 登录日志的筛选维度（cursor/limit 由 useCursorList 注入，不在此声明）。 */
export interface AdminLoginLogQuery {
  success?: boolean
  anomalyOnly?: boolean
  /** 按账号 UUID 精确过滤（2026-11-08，契约同步新增查询参数）。 */
  accountId?: string
}

export const ADMIN_PATHS_SECURITY = {
  loginLogs: '/api/v2/admin/security/login-logs',
  policy: '/api/v2/admin/security/policy',
  ipWhitelist: '/api/v2/admin/security/ip-whitelist',
  ipWhitelistEntry: (id: string) => `/api/v2/admin/security/ip-whitelist/${id}`,
} as const

/** 登录日志游标读取（cursor/limit，返回 { items, nextCursor, hasMore }）。 */
export function listAdminLoginLogs(
  query: AdminLoginLogQuery & { cursor?: string; limit?: number } = {}): Promise<CursorPage<AdminLoginLogRow>> {
  return apiClient.page<AdminLoginLogRow>(ADMIN_PATHS_SECURITY.loginLogs, query as QueryParams)
}

// ---------- 安全策略设置（登录安全 / 密码策略 / IP 白名单 / 登录告警） ----------

/** 管理端高风险配置：MFA 码走请求头，不进入契约请求体。 */
function mfaRequestOptions(otpCode: string | undefined, options: RequestOptions): RequestOptions {
  if (!otpCode || otpCode.trim() === '') return options
  return { ...options, headers: { ...(options.headers ?? {}), 'X-MFA-Code': otpCode.trim() } }
}

/** 单条策略项：契约行 `AdminSecurityPolicyView`（key/value/description/updatedAt，值统一为字符串）。 */
export type SecurityPolicyItem = Schemas['AdminSecurityPolicyView']

/** GET / PUT 返回：全量策略 `{ items: [...] }`（服务端白名单 9 键，一次拉全、不翻页）。 */
export type SecurityPolicyList = Schemas['AdminSecurityPolicyListResponse']

/** PUT body：`{ values: { key: value } }` 批量更新，值以字符串承载。 */
export type SecurityPolicyUpdate = Schemas['AdminSecurityPolicyUpdateRequest']

export function getSecurityPolicy(options?: RequestOptions): Promise<SecurityPolicyList> {
  return apiClient.get<SecurityPolicyList>(ADMIN_PATHS_SECURITY.policy, undefined,
    { skipCache: true, ...options })
}

export function updateSecurityPolicy(body: SecurityPolicyUpdate, otpCode?: string,
  options?: RequestOptions): Promise<SecurityPolicyList> {
  return apiClient.put<SecurityPolicyList>(ADMIN_PATHS_SECURITY.policy, body,
    mfaRequestOptions(otpCode, { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options }))
}

/** IP 白名单行：契约行 `AdminIpWhitelistView`（id 为 UUIDv7 字符串、note 可空）。 */
export type SecurityIpWhitelistEntry = Schemas['AdminIpWhitelistView']

/** 白名单全量：`{ items: [...] }`（不翻页）。 */
export type SecurityIpWhitelistList = Schemas['AdminIpWhitelistListResponse']

export function listSecurityIpWhitelist(options?: RequestOptions): Promise<SecurityIpWhitelistList> {
  return apiClient.get<SecurityIpWhitelistList>(ADMIN_PATHS_SECURITY.ipWhitelist, undefined,
    { skipCache: true, ...options })
}

export function createSecurityIpWhitelistEntry(body: Schemas['AdminIpWhitelistAddRequest'], otpCode?: string,
  options?: RequestOptions): Promise<SecurityIpWhitelistEntry> {
  return apiClient.post<SecurityIpWhitelistEntry>(ADMIN_PATHS_SECURITY.ipWhitelist, body,
    mfaRequestOptions(otpCode, { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options }))
}

export function deleteSecurityIpWhitelistEntry(id: string, otpCode?: string,
  options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(ADMIN_PATHS_SECURITY.ipWhitelistEntry(id),
    mfaRequestOptions(otpCode, { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options }))
}

// ---------- V85：广告位投放管理（域/仓储 V7 已有，本批出 REST 面） ----------

// 契约里队列行与动作回执同形，统一投影到 AdminAdSlotRecord；AdminAdSlotView 只是本端视图别名。
export type AdminAdSlotView = Schemas['AdminAdSlotRecord']

export const ADMIN_PATHS_AD_SLOTS = {
  adSlots: '/api/v2/admin/ad-slots',
  adSlotActivate: (id: string) => `/api/v2/admin/ad-slots/${id}/activate`,
  adSlotPause: (id: string) => `/api/v2/admin/ad-slots/${id}/pause`,
} as const

export function listAdSlots(query: { cursor?: string; limit?: number } = {},
  options?: RequestOptions): Promise<Schemas['AdminAdSlotListResponse']> {
  return apiClient.page<Schemas['AdminAdSlotRecord']>(
    ADMIN_PATHS_AD_SLOTS.adSlots, query as QueryParams, options)
}

export function createAdSlot(body: { placement: string; creative: string; targetUrl: string;
  startAt: string; endAt: string; impressionsCap?: number },
  options?: RequestOptions): Promise<AdminAdSlotView> {
  return apiClient.post<AdminAdSlotView>(ADMIN_PATHS_AD_SLOTS.adSlots, body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function activateAdSlot(id: string, options?: RequestOptions): Promise<AdminAdSlotView> {
  return apiClient.post<AdminAdSlotView>(ADMIN_PATHS_AD_SLOTS.adSlotActivate(id), {},
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

export function pauseAdSlot(id: string, options?: RequestOptions): Promise<AdminAdSlotView> {
  return apiClient.post<AdminAdSlotView>(ADMIN_PATHS_AD_SLOTS.adSlotPause(id), {},
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}
