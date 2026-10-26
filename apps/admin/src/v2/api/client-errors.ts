/**
 * V120 客户端错误上报查看（Admin 端 monitoring/errors）。
 *
 * 契约事实（packages/api-contract/openapi.yaml）：
 *  - GET   /api/v2/admin/client-errors                 → ClientErrorReportListResponse（游标分页）
 *  - PATCH /api/v2/admin/client-errors/{id}/resolve      → ClientErrorReport（OPEN→RESOLVED）
 *
 * 只读 + 标记已处理；不回全量堆栈与原始账号（契约行里只有 stack_summary 与 user_id_masked）。
 */
import { apiClient, type CursorPage } from './client'
import type { components } from '@api-schema'

type Schemas = components['schemas']

export type ClientErrorReport = Schemas['ClientErrorReport']
export type ClientErrorReportType = Schemas['ClientErrorReportType']
export type ClientErrorReportStatus = Schemas['ClientErrorReportStatus']

export const CLIENT_ERROR_PATHS = {
  list: '/api/v2/admin/client-errors',
  resolve: (id: string) => `/api/v2/admin/client-errors/${id}/resolve`,
} as const

export interface ClientErrorQuery {
  errorType?: ClientErrorReportType
  pagePath?: string
  status?: ClientErrorReportStatus
  from?: string
  to?: string
  cursor?: string
  limit?: number
}

/** 错误上报游标分页。规整 nextCursor 为非可选 null，对齐 useCursorList 的 CursorPage 形状。 */
export async function listClientErrors(query: ClientErrorQuery = {}): Promise<CursorPage<ClientErrorReport>> {
  const { cursor, limit, ...rest } = query
  const resp = await apiClient.get<Schemas['ClientErrorReportListResponse']>(CLIENT_ERROR_PATHS.list, {
    ...rest,
    ...(cursor ? { cursor } : {}),
    ...(limit ? { limit } : {}),
  })
  return { items: resp.items ?? [], nextCursor: resp.nextCursor ?? null, hasMore: resp.hasMore ?? false }
}

/** 标记已处理（OPEN→RESOLVED，幂等，落审计）。 */
export function resolveClientError(id: string, reason: string): Promise<ClientErrorReport> {
  return apiClient.patch<ClientErrorReport>(CLIENT_ERROR_PATHS.resolve(id), { reason })
}
