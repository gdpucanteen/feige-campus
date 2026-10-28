/**
 * V126 运营推送（管理后台"消息推送"页）。
 *
 * 契约事实（packages/api-contract/openapi.yaml，2026-10）：
 *  - POST /api/v2/admin/push-tasks                  → 创建推送（dryRun=true 只预览估算，不落库）
 *  - GET  /api/v2/admin/push-tasks                  → 历史推送列表（含送达统计三列）
 *  - GET  /api/v2/admin/push-tasks/{id}             → 单任务详情/统计
 *
 * 语义：站内信必达；订阅消息按用户授权状态尽力而为（未授权/通道关闭自动跳过，不假装送达）。
 * 防滥用：单用户每日最多 3 条运营推送（超限计入 skippedCount）；标题<=120、正文<=2000。
 */
import { apiClient, generateIdempotencyKey, type RequestOptions } from './client'
import type { components } from '@api-schema'

type Schemas = components['schemas']

export type PushTaskView = Schemas['AdminPushTaskView']
export type PushTaskCreateRequest = Schemas['AdminPushTaskCreateRequest']
export type PushTaskListResponse = Schemas['AdminPushTaskListResponse']

export const PUSH_TASK_PATHS = {
  list: '/api/v2/admin/push-tasks',
  detail: (id: string) => `/api/v2/admin/push-tasks/${encodeURIComponent(id)}`,
} as const

/** 历史推送列表（创建时间倒序，含送达统计）。 */
export function listPushTasks(
  options?: RequestOptions,
): Promise<PushTaskListResponse> {
  return apiClient.get<PushTaskListResponse>(PUSH_TASK_PATHS.list, undefined, options)
}

/**
 * 新建推送。dryRun=true 只预览目标估算数（不落库、不发送）；
 * dryRun=false 落 PENDING 任务行，异步分发。
 */
export function createPushTask(
  body: PushTaskCreateRequest,
  options?: RequestOptions,
): Promise<PushTaskView> {
  return apiClient.post<PushTaskView>(PUSH_TASK_PATHS.list, body, {
    skipRetry: true,
    idempotencyKey: generateIdempotencyKey(),
    ...options,
  })
}

/** 单任务详情（送达统计）。 */
export function getPushTask(id: string, options?: RequestOptions): Promise<PushTaskView> {
  return apiClient.get<PushTaskView>(PUSH_TASK_PATHS.detail(id), undefined, options)
}
