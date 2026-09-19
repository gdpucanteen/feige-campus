/**
 * V2 管理端视图共享格式化工具：金额（*Minor 整数运算）、时间截断、状态文案映射。
 * 只做展示格式化，不做任何业务裁决；全部为纯函数以便单测。
 */

/** `*Minor` 整数（分）→ 展示字符串；负数（冲正）保留符号，禁止浮点参与金额。 */
export function formatMoneyMinor(amountMinor: number, currency = 'CNY'): string {
  const sign = amountMinor < 0 ? '-' : ''
  const abs = Math.abs(Math.trunc(amountMinor))
  const symbol = currency === 'CNY' ? '¥' : `${currency} `
  return `${sign}${symbol}${Math.floor(abs / 100)}.${(abs % 100).toString().padStart(2, '0')}`
}

/** RFC3339 → `YYYY-MM-DD HH:mm`（本地展示截断，不做时区换算承诺）。 */
export function formatRfc3339(value: string | undefined): string {
  if (!value) return ''
  return value.slice(0, 16).replace('T', ' ')
}

const CONTENT_STATE_TEXT: Record<string, string> = {
  PENDING_REVIEW: '待审核',
  PUBLISHED: '已发布',
  FOLDED: '已折叠',
  REMOVED: '已移除',
  DELETED: '已删除',
}

export function contentStateText(state: string): string {
  return CONTENT_STATE_TEXT[state] ?? state
}

const CONTENT_STATE_TAG: Record<string, 'success' | 'warning' | 'info' | 'danger'> = {
  PENDING_REVIEW: 'warning',
  PUBLISHED: 'success',
  FOLDED: 'info',
  REMOVED: 'danger',
  DELETED: 'danger',
}

export function contentStateTag(state: string): 'success' | 'warning' | 'info' | 'danger' {
  return CONTENT_STATE_TAG[state] ?? 'info'
}

const VERIFICATION_STATUS_TEXT: Record<string, string> = {
  UNVERIFIED: '未认证',
  PENDING: '待审核',
  VERIFIED: '已认证',
  REJECTED: '已驳回',
  EXPIRED: '已过期',
  REVOKED: '已撤销',
}

export function verificationStatusText(status: string): string {
  return VERIFICATION_STATUS_TEXT[status] ?? status
}

const VERIFICATION_STATUS_TAG: Record<string, 'success' | 'warning' | 'info' | 'danger'> = {
  UNVERIFIED: 'info',
  PENDING: 'warning',
  VERIFIED: 'success',
  REJECTED: 'danger',
  EXPIRED: 'info',
  REVOKED: 'danger',
}

export function verificationStatusTag(status: string): 'success' | 'warning' | 'info' | 'danger' {
  return VERIFICATION_STATUS_TAG[status] ?? 'info'
}

const BIZ_TYPE_TEXT: Record<string, string> = {
  SECONDHAND: '二手交易',
  ERRAND: '跑腿',
}

export function bizTypeText(bizType: string): string {
  return BIZ_TYPE_TEXT[bizType] ?? bizType
}
