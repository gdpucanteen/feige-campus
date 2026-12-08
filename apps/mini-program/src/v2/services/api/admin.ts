/**
 * V2 小程序端：管理员内容/用户管理 API（管理模式专用）。
 *
 * <p>后端现状（已核对 server-v2 V2AdminModerationController.java）：
 * <ul>
 *   <li>内容处置：POST /api/v2/admin/contents，body { contentId, action, reason, notifyAuthor }，
 *       action ∈ APPROVE / REJECT / FOLD / UNFOLD / TOP / UNTOP / DELETE / RESTORE / FEATURED / UNFEATURED；</li>
 *   <li>禁言：POST /api/v2/admin/users/{id}/mute，body { reason, durationMinutes, otpCode? }
 *       （durationMinutes 缺省/0 = 永久；只压发帖/评论/点赞/私信，不压登录浏览）；</li>
 *   <li>拉黑：POST /api/v2/admin/users/{id}/ban，body { reason, otpCode? }（复用 DISABLED 状态机，
 *       登录与所有鉴权接口一律拒绝）；解除拉黑走 POST /api/v2/admin/users/{id}/unban。</li>
 *   <li>删评论：POST /api/v2/admin/comments/{commentId}，body { reason }
 *       （走评论域 hideByModeration，终态 DELETED，不冒充作者自删；理由必填落 operation_audit）。</li>
 * </ul>
 *
 * <p>服务端 reason 必填（@Size(min=2,max=500)）且本意是"给人看的处置依据"。本模块
 * 不再写死一条固定理由（旧口径把几十条审计记录压成同一句话，事后无法区分，见审查 P0-3）：
 * 理由由管理面板的**理由快选**逐次传入；确实为空时才退回 {@link ADMIN_REASON_FALLBACK}，
 * 并在文案里标明"未填写具体理由"，让审计读者一眼看出这条记录的质量。
 */
import { apiClient, type CursorPage, type CursorPager, type QueryParams, type RequestOptions } from './client'
import type { components } from '@api-schema'

/**
 * 服务端 reason 必填（≥2 字符）。**不再**由本模块写死一条固定理由：那会让
 * `operation_audit` 里几十条处置无法区分（审查 P0-3）。理由由调用方（管理面板的
 * 理由快选）逐次给出；本兜底只用于"调用方确实没给"的极端情况，并明确标注来源。
 */
export const ADMIN_REASON_FALLBACK = '小程序快捷处置（未填写具体理由）'

/** 内容动作请求体（与后端 ContentModerationRequest 同形）。 */
interface AdminContentModerationBody {
  contentId: string
  action: 'APPROVE' | 'REJECT' | 'FOLD' | 'UNFOLD' | 'TOP' | 'UNTOP' | 'DELETE' | 'RESTORE' | 'FEATURED' | 'UNFEATURED'
  reason: string
  notifyAuthor?: boolean
}

/** 批量处置请求体（契约 AdminContentBatchActionRequest）：批量只允许四个终态明确的动作。 */
export interface AdminContentBatchActionBody {
  action: 'delete' | 'restore' | 'pin' | 'unpin'
  ids: string[]
  reason?: string
}

function normalizeReason(reason?: string): string {
  const trimmed = (reason ?? '').trim()
  // 服务端 @Size(min=2)：单字/空白一律退回兜底，避免必然 400 的请求打出去。
  return trimmed.length >= 2 ? trimmed.slice(0, 500) : ADMIN_REASON_FALLBACK
}

// ==================== 内容管理 ====================

/**
 * 内容处置统一入口：POST /api/v2/admin/contents。
 *
 * <p>十个动作同一端点（`ContentAction`），`reason` 进 `operation_audit`、`notifyAuthor`
 * 决定是否给作者发通知。可逆动作（TOP/UNTOP、FEATURED/UNFEATURED、FOLD/UNFOLD、
 * DELETE/RESTORE）在这里成对暴露，页面据条目当前状态选正向或反向，避免"只能置顶不能取消"。
 */
export function adminModerateContent(
  contentId: string,
  action: AdminContentModerationBody['action'],
  reason?: string,
  options?: RequestOptions,
): Promise<void> {
  return apiClient.post<void>('/api/v2/admin/contents',
    { contentId, action, reason: normalizeReason(reason), notifyAuthor: true } satisfies AdminContentModerationBody,
    { skipRetry: true, ...options })
}

/** 全站隐藏帖子（FOLD）：列表仍可见但标记为折叠；用 {@link adminUnfoldContent} 反向恢复。 */
export function adminHideContent(contentId: string, reason?: string, options?: RequestOptions): Promise<void> {
  return adminModerateContent(contentId, 'FOLD', reason, options)
}

/** 取消折叠（UNFOLD）：此前折叠后无任何入口可恢复（审查 P0-2）。 */
export function adminUnfoldContent(contentId: string, reason?: string, options?: RequestOptions): Promise<void> {
  return adminModerateContent(contentId, 'UNFOLD', reason, options)
}

/** 管理员删帖（DELETE）：用 {@link adminRestoreContent} 反向恢复。 */
export function adminDeleteContent(contentId: string, reason?: string, options?: RequestOptions): Promise<void> {
  return adminModerateContent(contentId, 'DELETE', reason, options)
}

/** 恢复被管理员删除/隐藏的帖子（RESTORE）。 */
export function adminRestoreContent(contentId: string, reason?: string, options?: RequestOptions): Promise<void> {
  return adminModerateContent(contentId, 'RESTORE', reason, options)
}

/** 置顶/取消置顶：pinned=true → TOP，false → UNTOP。 */
export function adminPinContent(contentId: string, pinned: boolean, reason?: string, options?: RequestOptions): Promise<void> {
  return adminModerateContent(contentId, pinned ? 'TOP' : 'UNTOP', reason, options)
}

/** 加精/取消加精：featured=true → FEATURED，false → UNFEATURED。 */
export function adminFeatureContent(contentId: string, featured: boolean, reason?: string, options?: RequestOptions): Promise<void> {
  return adminModerateContent(contentId, featured ? 'FEATURED' : 'UNFEATURED', reason, options)
}

/** 管理员删评论：POST /api/v2/admin/comments/{commentId}
 *  （走评论域 hideByModeration，终态 DELETED，不冒充作者自删；理由落 operation_audit）。
 *  只按 commentId 处置，**不要求**真实 authorId——匿名评论同样可删（审查 P0-4）。 */
export function adminDeleteComment(commentId: string, reason?: string, options?: RequestOptions): Promise<void> {
  return apiClient.post<void>(`/api/v2/admin/comments/${commentId}`,
    { reason: normalizeReason(reason) },
    { skipRetry: true, ...options })
}

// ==================== 用户管理 ====================

/** 禁言请求体（与后端 MuteRequest 同形；durationMinutes 缺省/0/null = 永久）。 */
interface AdminMuteBody {
  reason: string
  durationMinutes?: number | null
  otpCode?: string
}

/** 拉黑请求体（与后端 BanRequest 同形）。 */
interface AdminBanBody {
  reason: string
  otpCode?: string
}

/**
 * 档位 → durationMinutes（后端 MuteRequest 口径：缺省/0/null = 永久）。
 * 接线时把此表作为 body.durationMinutes 传入。
 */
export const MUTE_DURATION_MINUTES: Record<MuteDuration, number | null> = {
  '1H': 60,
  '24H': 1440,
  '7D': 10080,
  '30D': 43200,
  PERMANENT: null,
}

/**
 * 禁言：POST /api/v2/admin/users/{userId}/mute。
 * duration 是档位枚举（见 MuteDuration），经 MUTE_DURATION_MINUTES 折算为 durationMinutes；
 * PERMANENT 传 null（后端缺省/0/null = 永久禁言）。
 */
export function adminMuteUser(userId: string, duration: MuteDuration, reason?: string, options?: RequestOptions): Promise<void> {
  const durationMinutes = MUTE_DURATION_MINUTES[duration]
  return apiClient.post<void>(`/api/v2/admin/users/${userId}/mute`,
    { reason: normalizeReason(reason), durationMinutes: durationMinutes ?? null } satisfies AdminMuteBody,
    { skipRetry: true, ...options })
}

/** 拉黑/解除拉黑：banned=true → POST /users/{id}/ban；false → POST /users/{id}/unban。
 *  两条分支各自就地调用（不中间过 path 变量）——契约门禁 A 段要求调用点的路径可静态解析，
 *  三元表达式拼出来的 path 既是扫描盲点，也让路由对账漏掉其中一条。 */
export function adminBanUser(userId: string, banned: boolean, reason?: string, options?: RequestOptions): Promise<void> {
  const body = { reason: normalizeReason(reason) } satisfies AdminBanBody
  if (banned) {
    return apiClient.post<void>(`/api/v2/admin/users/${userId}/ban`,
      body,
      { skipRetry: true, ...options })
  }
  return apiClient.post<void>(`/api/v2/admin/users/${userId}/unban`,
    body,
    { skipRetry: true, ...options })
}

/** 禁言时长档位（与管理菜单子菜单一一对应；PERMANENT = 永久禁言）。 */
export type MuteDuration = '1H' | '24H' | '7D' | '30D' | 'PERMANENT'

/** 账号详细状态（契约 AdminUserDetail）：档案抽屉的事实源，敏感读取不缓存。 */
export type AdminUserDetail = Schemas['AdminUserDetail']

/** 批量处置回执（契约 AdminContentBatchActionResponse）。 */
export type AdminContentBatchActionResponse = Schemas['AdminContentBatchActionResponse']

/** 账号详细状态：GET /api/v2/admin/users/{id}（banned/banReason/mutedNow/mutedUntil 都来自服务端）。 */
export function adminGetUserDetail(userId: string, options?: RequestOptions): Promise<AdminUserDetail> {
  return apiClient.get<AdminUserDetail>(`/api/v2/admin/users/${userId}`, undefined,
    { skipCache: true, ...options })
}

/** 解除禁言：POST /api/v2/admin/users/{id}/unmute（理由必填，2~500 进审计）。 */
export function adminUnmuteUser(userId: string, reason?: string, options?: RequestOptions): Promise<void> {
  return apiClient.post<void>(`/api/v2/admin/users/${userId}/unmute`,
    { reason: normalizeReason(reason) } satisfies AdminBanBody,
    { skipRetry: true, ...options })
}

/**
 * 批量处置：POST /api/v2/admin/content/batch-action（delete/restore/pin/unpin，1~100 条）。
 *
 * 服务端逐条执行并把失败 ID 收进 failedIds（不整批回滚），所以调用方必须读 successCount /
 * failedIds 才能如实说"哪些没成功"。同一个 Idempotency-Key 覆盖整批：本模块把 key 交给
 * client 的写请求去重，重放不会重复落审计。
 */
export function adminBatchContentAction(body: AdminContentBatchActionBody,
                                       options?: RequestOptions): Promise<AdminContentBatchActionResponse> {
  return apiClient.post<AdminContentBatchActionResponse>('/api/v2/admin/content/batch-action',
    { ...body, reason: body.reason ? normalizeReason(body.reason) : undefined },
    { skipRetry: true, ...options })
}

/**
 * 档位 → i18n 键。标签必须在语言切换时跟着变，所以服务层只给键、不存译文
 * （原先硬编码「1小时/7天/永久」，日文/繁中界面仍显示简体，K-3）。
 */
export const MUTE_DURATION_LABEL_KEYS: Record<MuteDuration, string> = {
  '1H': 'mini.enums.muteDuration.hour1',
  '24H': 'mini.enums.muteDuration.hour24',
  '7D': 'mini.enums.muteDuration.day7',
  '30D': 'mini.enums.muteDuration.day30',
  PERMANENT: 'mini.enums.muteDuration.permanent',
}

/** 取档位文案：t 由调用页注入（服务层不持有 i18n 实例）。 */
export function muteDurationLabel(t: (key: string) => string, duration: MuteDuration): string {
  return t(MUTE_DURATION_LABEL_KEYS[duration])
}

// ==================== 订单管理（admin-orders 页专用） ====================
//
// 与内容/用户快捷处置（上面的固定理由兜底）不同，订单强操作**逐单收集理由与审批单**：
// 服务端对每一条强动作都要求 reason（2~500，进 operation_audit）与 approvalId（已复核的
// 审批单，四眼原则；缺位 409 ADMIN_ACTION_REQUIRES_APPROVAL），出处
// server-v2 V2AdminOrderController#actOnOrder（OrderActionRequest 逐字对齐，PC 端
// apps/admin/src/v2/views/orders/index.vue 同口径）。本模块不做任何理由/审批兜底——
// 缺了就让页面拦下来，不替管理员编造审计事实。

type Schemas = components['schemas']

/** 订单队列行（契约 AdminOrderRecord，只读投影）。 */
export type AdminOrderRecord = Schemas['AdminOrderRecord']
/** 订单状态（契约 AdminOrderState：二手 7 值 ⋃ 跑腿 11 值，PAID/CANCELLED 去重）。 */
export type AdminOrderState = Schemas['AdminOrderState']
/** 订单强动作请求体（契约 AdminOrderActionRequest）。 */
export type AdminOrderActionRequest = Schemas['AdminOrderActionRequest']
/** 动作回执（契约 AdminActionReceipt：APPLIED/PENDING_APPROVAL/REJECTED/NO_OP）。 */
export type AdminActionReceipt = Schemas['AdminActionReceipt']
/** 审批单（契约 AdminApproval，V129 审批中心）。 */
export type AdminApproval = Schemas['AdminApproval']
/** 审批动作码（契约 AdminApprovalAction，与 operation_audit.action 同一词表）。 */
export type AdminApprovalAction = Schemas['AdminApprovalAction']

/**
 * 订单队列（二手 + 跑腿统一视图）游标分页：GET /api/v2/admin/orders。
 * bizType/state 都进 SQL（与 PC 端同一筛选口径）；路径与 PC 端 ADMIN_PATHS.orders 逐字一致。
 */
export function adminOrdersPager(
  query: { cursor?: string; limit?: number; bizType?: 'SECONDHAND' | 'ERRAND'; state?: AdminOrderState } = {},
): CursorPager<AdminOrderRecord> {
  return apiClient.pager<AdminOrderRecord>('/api/v2/admin/orders', query as QueryParams)
}

/**
 * 审批单队列：GET /api/v2/admin/approvals。
 * 订单处置页只取「本单 + 当前动作 + APPROVED」的候选（服务端执行时还会逐格复核）。
 */
export function listAdminOrderApprovals(query: {
  cursor?: string
  limit?: number
  state?: 'PENDING' | 'APPROVED' | 'REJECTED' | 'EXECUTED' | 'EXPIRED'
  action?: AdminApprovalAction
  targetId?: string
} = {}): Promise<CursorPage<AdminApproval>> {
  return apiClient.page<AdminApproval>('/api/v2/admin/approvals', query as QueryParams)
}

/**
 * 治理视角评论列表：GET /api/v2/admin/contents/{contentId}/comments。
 *
 * 与 C 端评论流的区别是"不过滤、不给别名"：已删/被折叠楼层同样可见，作者给**真实账号 ID**
 * （匿名评论在公开面只有稳定别名）。小程序用它做匿名评论的作者追溯（P2-5）。
 * 条目主键字段名是 `commentId`（不是 `id`），与 C 端评论行不同，别混用。
 */
export type AdminCommentRow = Schemas['AdminCommentRow']

export function adminListContentComments(contentId: string,
  query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<AdminCommentRow>> {
  return apiClient.page<AdminCommentRow>(`/api/v2/admin/contents/${contentId}/comments`, query as QueryParams)
}

/**
 * 订单强操作：POST /api/v2/admin/orders（强制退款/放款/完成/取消/关单等同一入口）。
 * skipRetry：4xx 是服务端对这条命令的裁决，重发同一份请求体不会改变结论（与 PC 端 actOnOrder 同口径）；
 * 幂等键由 client 写管线自动生成。reason/approvalId 由调用方逐单收集，本模块不做固定理由兜底。
 */
export function adminActOnOrder(body: AdminOrderActionRequest, options?: RequestOptions): Promise<AdminActionReceipt> {
  return apiClient.post<AdminActionReceipt>('/api/v2/admin/orders', body, { skipRetry: true, ...options })
}

/**
 * 本校骑手列表（GET /api/v2/admin/errand/riders）：定向邀约选人用的候选池。
 *
 * 只取"可接单"档就够（列表页按资质等级/状态展示），但**不在这里过滤**——停用的骑手也可能只是
 * 今天临时停用，管理员点了系统会按契约拒（邀约本身还会再校验一次骑手档案存在）。
 */
export type AdminRiderRow = Schemas['AdminRiderRow']
export type AdminRiderListResponse = Schemas['AdminRiderListResponse']

export function adminListErrandRiders(query: { cursor?: string; limit?: number, state?: string } = {}):
Promise<AdminRiderListResponse> {
  return apiClient.get<AdminRiderListResponse>('/api/v2/admin/errand/riders', query as QueryParams)
}

/**
 * 定向邀约（POST /api/v2/admin/errand/orders/{orderId}/rider-invites）。
 *
 * 只写"我请了他"，**不改订单的接单状态**：接单仍是骑手本人的动作（同意定位 + 资质 + 配额 + 并发裁决）。
 * 同一单对同一骑手重复邀约是幂等的（刷新有效期、作废上次的"不接"）。
 * 订单已有骑手或还没付款 → 409（ERRAND_INVITE_NOT_ALLOWED）；skipRetry，重发不会改变结论。
 */
export type AdminErrandRiderInviteRow = Schemas['AdminErrandRiderInviteRow']
export type AdminErrandRiderInvites = Schemas['AdminErrandRiderInvites']

export function adminInviteErrandRider(orderId: string, riderId: string,
  ttlMinutes?: number, options?: RequestOptions): Promise<AdminErrandRiderInviteRow> {
  // ttlMinutes 不传 = 服务端缺省（120 分钟）；传了按 5–1440 夹取（契约同口径）
  const body: Schemas['AdminErrandRiderInviteRequest'] = ttlMinutes === undefined
    ? { riderId } : { riderId, ttlMinutes }
  return apiClient.post<AdminErrandRiderInviteRow>(`/api/v2/admin/errand/orders/${orderId}/rider-invites`,
    body, { skipRetry: true, ...options })
}

/** 这一单请过谁（含已拒绝、已过期）：GET /api/v2/admin/errand/orders/{orderId}/rider-invites。 */
export function adminListErrandRiderInvites(orderId: string, options?: RequestOptions):
Promise<AdminErrandRiderInvites> {
  return apiClient.get<AdminErrandRiderInvites>(`/api/v2/admin/errand/orders/${orderId}/rider-invites`, undefined,
    options)
}

