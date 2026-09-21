/**
 * V2 管理端视图共享格式化工具：金额（*Minor 整数运算）、时间截断、状态文案映射。
 * 只做展示格式化，不做任何业务裁决；全部为纯函数以便单测。
 */

/** el-tag 的 type 取值（含 primary：Element Plus 允许，用于"进行中"这类中性偏正的状态）。 */
export type TagType = 'success' | 'warning' | 'info' | 'danger' | 'primary'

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

/**
 * 契约 `DateTimeRfc3339` 的形状校验（必须带时区偏移）。
 *
 * 时刻输入框一律用它把住，而不是放一个日期选择器再由浏览器补时区：
 * 本项目已经在真库 IT 上踩过"东八度机器种下的行比谓词晚 8 小时"，
 * 让管理员显式写清偏移量比替他猜一个时区安全。
 */
const RFC3339 = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?(Z|[+-]\d{2}:\d{2})$/

/**
 * 契约 UuidV7 的边界形状。客户端必须先判：服务端对形状不合法的 actorId 不是 400 而是 500
 * （真进程复现：`actorId=not-a-uuid` → INTERNAL_ERROR 服务内部错误），
 * 管理员的一个笔误就会打出一条 5xx。
 */
const UUID_V7 = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i

export function isUuidV7(value: string): boolean {
  return UUID_V7.test(value)
}

export function isRfc3339(value: string): boolean {
  return RFC3339.test(value)
}

const CONTENT_STATE_TEXT: Record<string, string> = {
  PENDING_REVIEW: '待审核',
  PUBLISHED: '已发布',
  FOLDED: '已折叠',
  REMOVED: '已移除',
  DELETED: '已删除',
}

export function contentStateText(state: string | undefined): string {
  return state ? CONTENT_STATE_TEXT[state] ?? state : '—'
}

const CONTENT_STATE_TAG: Record<string, TagType> = {
  PENDING_REVIEW: 'warning',
  PUBLISHED: 'success',
  FOLDED: 'info',
  REMOVED: 'danger',
  DELETED: 'danger',
}

export function contentStateTag(state: string | undefined): TagType {
  return state ? CONTENT_STATE_TAG[state] ?? 'info' : 'info'
}

const VERIFICATION_STATUS_TEXT: Record<string, string> = {
  UNVERIFIED: '未认证',
  PENDING: '待审核',
  VERIFIED: '已认证',
  REJECTED: '已驳回',
  EXPIRED: '已过期',
  REVOKED: '已撤销',
}

export function verificationStatusText(status: string | undefined): string {
  return status ? VERIFICATION_STATUS_TEXT[status] ?? status : '—'
}

const VERIFICATION_STATUS_TAG: Record<string, TagType> = {
  UNVERIFIED: 'info',
  PENDING: 'warning',
  VERIFIED: 'success',
  REJECTED: 'danger',
  EXPIRED: 'info',
  REVOKED: 'danger',
}

export function verificationStatusTag(status: string | undefined): TagType {
  return status ? VERIFICATION_STATUS_TAG[status] ?? 'info' : 'info'
}

const BIZ_TYPE_TEXT: Record<string, string> = {
  SECONDHAND: '二手交易',
  ERRAND: '跑腿',
}

export function bizTypeText(bizType: string): string {
  return BIZ_TYPE_TEXT[bizType] ?? bizType
}

/** 所有映射函数的入参都收成 `string | undefined`：列表行来自服务端，缺字段就是缺，
 *  不能靠调用方每个 `?? ''` 兜一遍——空值本身就是要显示成「—」的事实。 */

const RELEASE_STATE_TEXT: Record<string, string> = {
  DRAFT: '草稿',
  PUBLISHED: '已发布',
  OFFLINE: '已下线',
  ROLLED_BACK: '已回滚',
}

export function releaseStateText(state: string | undefined): string {
  return state ? RELEASE_STATE_TEXT[state] ?? state : '—'
}

const RELEASE_STATE_TAG: Record<string, TagType> = {
  DRAFT: 'info',
  PUBLISHED: 'success',
  OFFLINE: 'warning',
  ROLLED_BACK: 'danger',
}

export function releaseStateTag(state: string | undefined): TagType {
  return state ? RELEASE_STATE_TAG[state] ?? 'info' : 'info'
}

const ACTOR_ROLE_TEXT: Record<string, string> = {
  ANONYMOUS: '访客',
  STUDENT: '学生',
  MODERATOR: '版主',
  SCHOOL_ADMIN: '校方管理员',
  PLATFORM_ADMIN: '平台管理员',
  FINANCE_OPERATOR: '资金操作员',
}

export function actorRoleText(role: string | undefined): string {
  return role ? ACTOR_ROLE_TEXT[role] ?? role : '—'
}

const ACCOUNT_STATUS_TEXT: Record<string, string> = {
  ACTIVE: '正常',
  DISABLED: '已封禁',
  DELETED: '已注销',
}

export function accountStatusText(status: string | undefined): string {
  return status ? ACCOUNT_STATUS_TEXT[status] ?? status : '—'
}

const ACCOUNT_STATUS_TAG: Record<string, TagType> = {
  ACTIVE: 'success',
  DISABLED: 'danger',
  DELETED: 'info',
}

export function accountStatusTag(status: string | undefined): TagType {
  return status ? ACCOUNT_STATUS_TAG[status] ?? 'info' : 'info'
}

const CONTENT_KIND_TEXT: Record<string, string> = {
  POST: '图文',
  PHOTO: '图片',
  QUESTION: '提问',
  ANSWER: '回答',
  POLL: '投票',
  REPOST: '转发',
  SECONDHAND: '二手',
  ERRAND: '跑腿',
}

export function contentKindText(kind: string | undefined): string {
  return kind ? CONTENT_KIND_TEXT[kind] ?? kind : '—'
}

/** 订单状态是自由字符串（两套状态机共用一列），未登记的原文直出，不做"看起来对"的翻译。 */
const ORDER_STATE_TEXT: Record<string, string> = {
  CREATED: '待支付',
  PAYING: '支付中',
  PAID: '已支付',
  AWAITING_ACCEPT: '待接单',
  ACCEPTED: '已接单',
  PICKED_UP: '已取货',
  DELIVERED: '已送达',
  SHIPPED: '已发货',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
  CLOSED: '已关闭',
  REFUND_REQUESTED: '申请退款',
  REFUNDING: '退款中',
  REFUNDED: '已退款',
  SETTLED: '已结算',
}

export function orderStateText(state: string | undefined): string {
  return state ? ORDER_STATE_TEXT[state] ?? state : '—'
}

const ORDER_STATE_TAG: Record<string, TagType> = {
  CREATED: 'info',
  PAYING: 'warning',
  PAID: 'success',
  AWAITING_ACCEPT: 'warning',
  ACCEPTED: 'primary',
  PICKED_UP: 'primary',
  DELIVERED: 'success',
  SHIPPED: 'primary',
  COMPLETED: 'success',
  CANCELLED: 'info',
  CLOSED: 'info',
  REFUND_REQUESTED: 'warning',
  REFUNDING: 'warning',
  REFUNDED: 'danger',
  SETTLED: 'success',
}

export function orderStateTag(state: string | undefined): TagType {
  return state ? ORDER_STATE_TAG[state] ?? 'info' : 'info'
}

const FEEDBACK_STATE_TEXT: Record<string, string> = {
  OPEN: '待处理',
  IN_PROGRESS: '处理中',
  RESOLVED: '已解决',
  REJECTED: '已驳回',
}

export function feedbackStateText(state: string | undefined): string {
  return state ? FEEDBACK_STATE_TEXT[state] ?? state : '—'
}

const FEEDBACK_STATE_TAG: Record<string, TagType> = {
  OPEN: 'warning',
  IN_PROGRESS: 'primary',
  RESOLVED: 'success',
  REJECTED: 'info',
}

export function feedbackStateTag(state: string | undefined): TagType {
  return state ? FEEDBACK_STATE_TAG[state] ?? 'info' : 'info'
}

const FEEDBACK_CATEGORY_TEXT: Record<string, string> = {
  BUG: '功能异常',
  SUGGESTION: '建议',
  ABUSE: '举报滥用',
  PAYMENT: '支付问题',
  OTHER: '其他',
}

export function feedbackCategoryText(category: string | undefined): string {
  return category ? FEEDBACK_CATEGORY_TEXT[category] ?? category : '—'
}

const AUDIT_STATE_TEXT: Record<string, string> = {
  APPLIED: '已执行',
  DENIED: '被拒绝',
  FAILED: '执行失败',
  // 不是"已执行"的别名：这一格只用于 V28 补列之前写入的审计行，库里没留下结论。
  UNKNOWN: '结论不可考（早于 V28）',
}

export function auditStateText(state: string | undefined): string {
  return state ? AUDIT_STATE_TEXT[state] ?? state : '—'
}

const AUDIT_STATE_TAG: Record<string, TagType> = {
  APPLIED: 'success',
  DENIED: 'warning',
  FAILED: 'danger',
  // 刻意用中性色：不可考既不是成功也不是被拒，给个绿/黄都会把它读成结论。
  UNKNOWN: 'info',
}

export function auditStateTag(state: string | undefined): TagType {
  return state ? AUDIT_STATE_TAG[state] ?? 'info' : 'info'
}

const EXPORT_STATE_TEXT: Record<string, string> = {
  QUEUED: '排队中',
  RUNNING: '生成中',
  SUCCEEDED: '可下载',
  FAILED: '失败',
  EXPIRED: '链接已过期',
}

export function exportStateText(state: string | undefined): string {
  return state ? EXPORT_STATE_TEXT[state] ?? state : '—'
}

const RELEASE_RECEIPT_STATE_TEXT: Record<string, string> = {
  PENDING: '受理中',
  RENDERING: '渲染中',
  PUBLISHED: '已生效',
  FAILED: '失败',
  ROLLED_BACK: '已回滚',
}

export function releaseReceiptStateText(state: string | undefined): string {
  return state ? RELEASE_RECEIPT_STATE_TEXT[state] ?? state : '—'
}

const ACTION_RECEIPT_STATE_TEXT: Record<string, string> = {
  APPLIED: '已执行',
  PENDING_APPROVAL: '待二次审批',
  REJECTED: '被拒绝',
  NO_OP: '无需变更（同键重放）',
}

export function actionReceiptStateText(state: string | undefined): string {
  return state ? ACTION_RECEIPT_STATE_TEXT[state] ?? state : '—'
}

const RATING_APPEAL_STATE_TEXT: Record<string, string> = {
  NONE: '无申诉',
  OPEN: '申诉中',
  UPHeld: '申诉成立',
  REMOVED: '已删除',
}

/** 契约里 `UPHeld` 是历史大小写（不是本项目笔误改不动的字段：改它要同步 D/E 段与生成类型）。 */
export function ratingAppealStateText(state: string | undefined): string {
  return state ? RATING_APPEAL_STATE_TEXT[state] ?? state : '—'
}

const IMPORT_STATE_TEXT: Record<string, string> = {
  RUNNING: '执行中（试算）',
  SUCCEEDED: '成功',
  PARTIAL: '部分成功',
  FAILED: '失败',
}

export function importStateText(state: string | undefined): string {
  return state ? IMPORT_STATE_TEXT[state] ?? state : '—'
}

/**
 * `creditBps` / `scoreBps` 的整数口径：学分 ×100、评分 ×1000，禁止浮点参与展示计算。
 * 小数位数按基数给足（×100 两位、×1000 三位）且不裁尾零：裁掉的就是信息，
 * 4.500 与 4.550 在评分统计口径里不是同一个数。
 */
export function formatBps(value: number | undefined, divisor: 100 | 1000): string {
  if (value === undefined || !Number.isFinite(value)) return '—'
  const sign = value < 0 ? '-' : ''
  const abs = Math.abs(Math.trunc(value))
  const base = divisor
  const fractionDigits = base === 100 ? 2 : 3
  const whole = Math.floor(abs / base)
  const fraction = (abs % base).toString().padStart(fractionDigits, '0')
  return `${sign}${whole}.${fraction}`
}

/** 掩码值（手机号/学号/IP 前缀）原样显示，绝不参与比较或再加工。 */
export function maskedOrDash(value: string | undefined): string {
  return value === undefined || value === '' ? '—' : value
}
