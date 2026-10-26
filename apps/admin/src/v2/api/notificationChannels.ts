/**
 * V111 通知渠道配置管理（Admin 端）。
 *
 * 契约事实（packages/api-contract/openapi.yaml，2026-10）：
 *  - GET /api/v2/admin/notification-channels            → { items: AdminNotificationChannelConfig[], count }
 *  - PUT /api/v2/admin/notification-channels/{kind}      → AdminNotificationChannelUpdateResponse
 *
 * 语义：模板 ID 为空 = 该渠道未配置，投递时 fail-closed 降级为仅站内信，绝不伪装成功。
 * channelFlagsJson / fieldMappingJson 是 JSON 对象字符串（服务端 @Pattern 校验 `^{.*}$`），
 * 页面把三个 switch 与两个字段名序列化成 JSON 串再提交。
 *
 * 权限：后端控制器走粗闸（SCHOOL_ADMIN/PLATFORM_ADMIN），细粒度注册表暂未登记该路径；
 * 前端菜单展示层复用 settings.payment 键（与 ad-slots 复用 miniapp.announcements 同一先例）。
 */
import { apiClient, generateIdempotencyKey, type RequestOptions } from './client'
import type { components } from '@api-schema'

type Schemas = components['schemas']

export type NotificationChannelConfig = Schemas['AdminNotificationChannelConfig']
export type NotificationChannelUpdateRequest = Schemas['AdminNotificationChannelUpdateRequest']
export type NotificationChannelUpdateResponse = Schemas['AdminNotificationChannelUpdateResponse']

/** 列表响应是内联对象（契约未命名 schema），这里按 openapi.yaml 8292-8298 行抄出形状。 */
export interface NotificationChannelListResponse {
  items: NotificationChannelConfig[]
  count: number
}

export const NOTIFICATION_CHANNEL_PATHS = {
  list: '/api/v2/admin/notification-channels',
  detail: (kind: string) => `/api/v2/admin/notification-channels/${encodeURIComponent(kind)}`,
} as const

/** 全部 kind 的渠道配置列表（模板 ID 原样返回，供管理端回显）。 */
export function listNotificationChannels(
  options?: RequestOptions,
): Promise<NotificationChannelListResponse> {
  return apiClient.get<NotificationChannelListResponse>(NOTIFICATION_CHANNEL_PATHS.list, undefined, options)
}

/**
 * 更新某 kind 的渠道配置。
 * 模板 ID 传空串 = 清空（该渠道回落到未配置，投递 fail-closed 降级站内信）。
 * channelFlagsJson / fieldMappingJson 必须是 JSON 对象字符串（或空串 = 保持默认）。
 */
export function updateNotificationChannel(
  kind: string,
  body: NotificationChannelUpdateRequest,
  options?: RequestOptions,
): Promise<NotificationChannelUpdateResponse> {
  return apiClient.put<NotificationChannelUpdateResponse>(
    NOTIFICATION_CHANNEL_PATHS.detail(kind),
    body,
    { skipRetry: true, idempotencyKey: generateIdempotencyKey(), ...options },
  )
}
