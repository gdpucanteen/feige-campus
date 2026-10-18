export const API_V2_PREFIX = '/api/v2'
export const IDEMPOTENCY_KEY_HEADER = 'Idempotency-Key'
export const CLIENT_VERSION_HEADER = 'X-Client-Version'
/** 与 server-v2 IdempotencyKey.ALLOWED 完全一致。 */
export const IDEMPOTENCY_KEY_PATTERN = '[A-Za-z0-9_-]{8,64}'
export const IDEMPOTENCY_KEY_REGEX = /^[A-Za-z0-9_-]{8,64}$/
/** 安全判定禁用字段：租户上下文只能来自服务端签发的 access token。 */
export const FORBIDDEN_TENANT_FIELDS = ['schoolId', 'school_id', 'targetSchoolId'] as const
/** 分页禁用字段：V2 只有 cursor + limit。 */
export const FORBIDDEN_PAGINATION_FIELDS = ['page', 'pageNum', 'pageSize', 'size', 'offset', 'total', 'pageToken', 'nextPageToken'] as const
export const CURSOR_PAGE_FIELDS = ['items', 'nextCursor', 'hasMore'] as const

/** ErrorCode 中 retryable=true 的稳定码（与 server-v2 feige-kernel ErrorCode 对齐）。 */
export const RETRYABLE_ERROR_CODES: ReadonlySet<string> = new Set([
  'INTERNAL_ERROR',
  'MAINTENANCE_MODE',
  'WRITE_FROZEN',
  'AUTH_TOKEN_EXPIRED',
  'OPTIMISTIC_LOCK_CONFLICT',
  'PAYMENT_GATEWAY_UNAVAILABLE',
  'RATE_LIMITED',
])

/** 必须触发客户端强更的稳定码。 */
export const UPGRADE_ERROR_CODE = 'CLIENT_UPGRADE_REQUIRED'
/** 401 家族：进入单飞刷新队列。 */
export const UNAUTHORIZED_ERROR_CODES: ReadonlySet<string> = new Set([
  'AUTH_TOKEN_EXPIRED',
  'AUTH_TOKEN_REVOKED',
  'AUTH_REFRESH_REPLAY',
  'AUTH_MFA_INVALID',
  'TENANT_CONTEXT_MISSING',
])

export type { components, operations, paths } from '../generated/typescript/schema'
export * from './lowcode/page-schema-v3'
export * from './lowcode/component-registry'
export * from './lowcode/templates'
export * from './lowcode/data-source-registry'
export * from './lowcode/route-registry'
export * from './lowcode/theme-registry'

export * from './lowcode/preview-channel-v3'
