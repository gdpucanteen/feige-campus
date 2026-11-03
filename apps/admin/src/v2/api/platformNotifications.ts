/**
 * 管理端「平台通知收件箱」。
 *
 * 三条端点都在既有契约与控制器里（`V2NotificationController.listPlatform/markPlatformRead/markAllPlatformRead`），
 * 本卡片只补控制台这一侧的读入口，不动契约、不加迁移。
 *
 * 契约事实（packages/api-contract/openapi.yaml，`/api/v2/notifications/platform*`）：
 *  - GET  /api/v2/notifications/platform?cursor&limit&unreadOnly&category → NotificationListResponse
 *  - PUT  /api/v2/notifications/platform/{id}/read      → Notification（需 Idempotency-Key）
 *  - PUT  /api/v2/notifications/platform/read-all       → NotificationReadAllReceipt（需 Idempotency-Key）
 *
 * <b>这是"本人收件箱"，不是"全校通知总览"</b>：这三个端点的收件人取自签名态的 actorId，
 * 服务端只按 `recipient_id + tenant_id` 出行，没有任何"读别人的收件箱"的通道。管理员在控制台
 * 看到的是**自己账号**收到的平台事实（安全告警、审批结论、交易/跑腿/审核回执等）。
 *
 * <b>为什么不走 /api/v2/admin/**</b>：这批端点是既有用户侧收件箱（小程序同一套），
 * 复制一份管理端专用路由会变成两条读路径各自演化——同一份 `notification_fact` 有两个口径。
 * 代价是这类用户侧路径不在 `AdminPermissionInterceptor` 的挂载面（它只管 `/api/v2/admin/**`），
 * 所以菜单权限键 `miniapp.notifications` 在这里只是**显示闸门**，不是授权边界；
 * 真正的边界是"收件人只能是自己"，这一条由服务端写死，前端改不动。
 *
 * category 词表与契约逐字对齐（[TRADE, SYSTEM, VERIFICATION, REMINDER]，读取时由 kind 派生）。
 */
import { apiClient, generateIdempotencyKey, type RequestOptions } from './client'
import type { components } from '@api-schema'

type Schemas = components['schemas']

export type PlatformNotification = Schemas['Notification']
export type PlatformNotificationListResponse = Schemas['NotificationListResponse']
export type NotificationReadAllReceipt = Schemas['NotificationReadAllReceipt']
/**
 * 查询串里的 category 用 GET 的内联枚举（TRADE/SYSTEM/VERIFICATION/REMINDER），
 * 而行的 `category` 字段类型是共用的 `NotificationCategory`（还含 COMMENT/REPLY/REACTION/FOLLOW/DM）。
 * 两枚词表不齐：本端点的行由 `PlatformNotificationInboxService.categoryOf(kind)` 派生，只落在那 4 枚里，
 * 但类型系统管不到派生结果——所以页面的 categoryText 对陌生值原样回显，不兜底成一个看起来正常的旧标签。
 */
export type PlatformNotificationCategory = 'TRADE' | 'SYSTEM' | 'VERIFICATION' | 'REMINDER'

export const PLATFORM_NOTIFICATION_CATEGORIES: PlatformNotificationCategory[] =
  ['TRADE', 'SYSTEM', 'VERIFICATION', 'REMINDER']

export interface PlatformNotificationQuery {
  category?: PlatformNotificationCategory
  unreadOnly?: boolean
}

export const PLATFORM_NOTIFICATION_PATHS = {
  inbox: '/api/v2/notifications/platform',
  read: (id: string) => `/api/v2/notifications/platform/${encodeURIComponent(id)}/read`,
  readAll: '/api/v2/notifications/platform/read-all',
} as const

/**
 * 一页收件箱。返回**整份信封**而不是 `CursorPage`：`unreadCount` 只在信封里，
 * 而 `apiClient.page()` 的归一化会把它丢掉（那是给纯列表用的窄接口）。
 * 未读数因此与列表同一次往返拿到，不为一个角标再打一发。
 */
export function listPlatformNotifications(
  query: PlatformNotificationQuery & { cursor?: string; limit: number },
  options?: RequestOptions,
): Promise<PlatformNotificationListResponse> {
  // 逐格展开而不是 `query as QueryParams`：这一处同时是"哪些参数允许出前端"的清单，
  // 整体 cast 会让以后加进来的字段静默跟着上送。
  return apiClient.get<PlatformNotificationListResponse>(PLATFORM_NOTIFICATION_PATHS.inbox, {
    category: query.category,
    unreadOnly: query.unreadOnly,
    cursor: query.cursor,
    limit: query.limit,
  }, options)
}

/** 标记一条已读；重放安全（已读的行再点仍返回该行，不报错）。 */
export function markPlatformNotificationRead(id: string, options?: RequestOptions): Promise<PlatformNotification> {
  return apiClient.put<PlatformNotification>(PLATFORM_NOTIFICATION_PATHS.read(id), undefined,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}

/** 本人全部未读一次置为已读；幂等重放 markedCount=0。 */
export function markAllPlatformNotificationsRead(options?: RequestOptions): Promise<NotificationReadAllReceipt> {
  return apiClient.put<NotificationReadAllReceipt>(PLATFORM_NOTIFICATION_PATHS.readAll, undefined,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options })
}
