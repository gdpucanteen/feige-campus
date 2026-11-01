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
 * <p>小程序管理菜单形态没有二次确认/理由输入框，而服务端 reason 必填（@Size(min=2,max=500)）。
 * 因此本模块对内容处置与禁言/拉黑统一用固定理由 {@link ADMIN_ACTION_REASON} 兜底——这是 C 端
 * 管理模式快捷处置的既有口径；删评论按后端审计口径用固定理由“小程序管理模式删除”落审计。
 * 后续若在菜单里加理由输入框，把对应函数的 body.reason 换成入参即可。
 * otpCode 为可选字段，小程序管理模式暂不带（服务端 MFA 门禁未要求时直接放行）。
 */
import { apiClient, type CursorPage, type CursorPager, type QueryParams, type RequestOptions } from './client'
import type { components } from '@api-schema'

/**
 * 服务端 reason 必填（≥2 字符）。小程序管理菜单没有理由输入框，统一用这条兜底理由落审计。
 * 后续菜单加理由输入时，把对应 body.reason 替换为调用方传入的理由即可。
 */
const ADMIN_ACTION_REASON = '小程序管理模式处置'

/** 删评论固定理由（后端 COMMENT_DELETE 审计口径）。 */
const ADMIN_DELETE_COMMENT_REASON = '小程序管理模式删除'

/** 内容动作请求体（与后端 ContentModerationRequest 同形）。 */
interface AdminContentModerationBody {
  contentId: string
  action: 'APPROVE' | 'REJECT' | 'FOLD' | 'UNFOLD' | 'TOP' | 'UNTOP' | 'DELETE' | 'RESTORE' | 'FEATURED' | 'UNFEATURED'
  reason: string
  notifyAuthor?: boolean
}

// ==================== 内容管理 ====================

/** 全站隐藏帖子：POST /api/v2/admin/contents action=FOLD。 */
export function adminHideContent(contentId: string, options?: RequestOptions): Promise<void> {
  return apiClient.post<void>('/api/v2/admin/contents',
    { contentId, action: 'FOLD', reason: ADMIN_ACTION_REASON, notifyAuthor: true } satisfies AdminContentModerationBody,
    { skipRetry: true, ...options })
}

/** 管理员删帖（区别于作者本人 deleteContent）：POST /api/v2/admin/contents action=DELETE。 */
export function adminDeleteContent(contentId: string, options?: RequestOptions): Promise<void> {
  return apiClient.post<void>('/api/v2/admin/contents',
    { contentId, action: 'DELETE', reason: ADMIN_ACTION_REASON, notifyAuthor: true } satisfies AdminContentModerationBody,
    { skipRetry: true, ...options })
}

/** 置顶/取消置顶：POST /api/v2/admin/contents，pinned=true → TOP，false → UNTOP。 */
export function adminPinContent(contentId: string, pinned: boolean, options?: RequestOptions): Promise<void> {
  return apiClient.post<void>('/api/v2/admin/contents',
    { contentId, action: pinned ? 'TOP' : 'UNTOP', reason: ADMIN_ACTION_REASON, notifyAuthor: true } satisfies AdminContentModerationBody,
    { skipRetry: true, ...options })
}

/** 加精/取消加精：POST /api/v2/admin/contents，featured=true → FEATURED，false → UNFEATURED。 */
export function adminFeatureContent(contentId: string, featured: boolean, options?: RequestOptions): Promise<void> {
  return apiClient.post<void>('/api/v2/admin/contents',
    { contentId, action: featured ? 'FEATURED' : 'UNFEATURED', reason: ADMIN_ACTION_REASON } satisfies AdminContentModerationBody,
    { skipRetry: true, ...options })
}

/** 管理员删评论：POST /api/v2/admin/comments/{commentId}
 *  （走评论域 hideByModeration，终态 DELETED，不冒充作者自删；理由落 operation_audit）。 */
export function adminDeleteComment(commentId: string, options?: RequestOptions): Promise<void> {
  return apiClient.post<void>(`/api/v2/admin/comments/${commentId}`,
    { reason: ADMIN_DELETE_COMMENT_REASON },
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
export function adminMuteUser(userId: string, duration: MuteDuration, options?: RequestOptions): Promise<void> {
  const durationMinutes = MUTE_DURATION_MINUTES[duration]
  return apiClient.post<void>(`/api/v2/admin/users/${userId}/mute`,
    { reason: ADMIN_ACTION_REASON, durationMinutes: durationMinutes ?? null } satisfies AdminMuteBody,
    { skipRetry: true, ...options })
}

/** 拉黑/解除拉黑：banned=true → POST /users/{id}/ban；false → POST /users/{id}/unban。
 *  两条分支各自就地调用（不中间过 path 变量）——契约门禁 A 段要求调用点的路径可静态解析，
 *  三元表达式拼出来的 path 既是扫描盲点，也让路由对账漏掉其中一条。 */
export function adminBanUser(userId: string, banned: boolean, options?: RequestOptions): Promise<void> {
  const body = { reason: ADMIN_ACTION_REASON } satisfies AdminBanBody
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

export const MUTE_DURATION_LABELS: Record<MuteDuration, string> = {
  '1H': '1小时',
  '24H': '24小时',
  '7D': '7天',
  '30D': '30天',
  PERMANENT: '永久',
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
 * 订单强操作：POST /api/v2/admin/orders（强制退款/放款/完成/取消/关单等同一入口）。
 * skipRetry：4xx 是服务端对这条命令的裁决，重发同一份请求体不会改变结论（与 PC 端 actOnOrder 同口径）；
 * 幂等键由 client 写管线自动生成。reason/approvalId 由调用方逐单收集，本模块不做固定理由兜底。
 */
export function adminActOnOrder(body: AdminOrderActionRequest, options?: RequestOptions): Promise<AdminActionReceipt> {
  return apiClient.post<AdminActionReceipt>('/api/v2/admin/orders', body, { skipRetry: true, ...options })
}
