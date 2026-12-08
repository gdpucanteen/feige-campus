/**
 * V2 管理端视图共享格式化工具：金额（*Minor 整数运算）、时间截断、状态文案映射。
 * 只做展示格式化，不做任何业务裁决；全部为纯函数以便单测。
 */
import i18n from '@feige/i18n'
import type { components } from '@api-schema'

/**
 * 文案一律走 i18n：映射表存键路径，未命中枚举值原样回退（t 未知键返回键本身）。
 *
 * 这里必须包一层，理由有二：
 * ① `i18n.global.t` 在 vue-i18n 里是**联合签名**（Composer | Legacy 两条重载互不兼容），
 *    TS 直接判"不可调用"，与本包 main.ts 收窄 locale 的写法同一路数，先收窄再调；
 * ② 调用方会传 `xxx ?? ''`（如 orders 弹窗标题里的 bizType 缺省）或未登记枚举的原文，
 *    而 vue-i18n 对**非字符串 key** 直接抛 INVALID_ARGUMENT（实测 `t('')` 把整张表打成
 *    未处理拒绝）。空/非字符串一律按缺省给「—」，与兄弟函数（orderStateText 等）口径一致。
 */
type TranslateFn = (key: string, params?: Record<string, unknown>) => string
const translate = i18n.global.t as unknown as TranslateFn

function t(key: string | undefined | null, params?: Record<string, unknown>): string {
  if (typeof key !== 'string' || key === '') return '—'
  return params ? translate(key, params) : translate(key)
}

/** el-tag 的 type 取值（含 primary：Element Plus 允许，用于"进行中"这类中性偏正的状态）。 */
export type TagType = 'success' | 'warning' | 'info' | 'danger' | 'primary'

/** 仲裁案件状态与裁决结论：都取自契约，页面不许自己另抄一份枚举。 */
export type ArbitrationCaseState = AdminSchemas['ArbitrationCaseState']
export type ArbitrationRuling = AdminSchemas['ArbitrationRuling']

/** `*Minor` 整数（分）→ 展示字符串；负数（冲正）保留符号，禁止浮点参与金额。 */
export function formatMoneyMinor(amountMinor: number | undefined | null, currency = 'CNY'): string {
  // 缺字段 / NaN / 非有限数不渲染 `NaN`，与 formatBps 同一兜底口径（AC-12）。
  if (amountMinor === undefined || amountMinor === null || !Number.isFinite(amountMinor)) return '—'
  const sign = amountMinor < 0 ? '-' : ''
  const abs = Math.abs(Math.trunc(amountMinor))
  const symbol = currency === 'CNY' ? '¥' : `${currency} `
  return `${sign}${symbol}${Math.floor(abs / 100)}.${(abs % 100).toString().padStart(2, '0')}`
}

/**
 * RFC3339（契约约定为带时区偏移的 UTC 时间戳）→ `YYYY-MM-DD HH:mm`。
 *
 * 必须按浏览器本地时区换算：契约下发的是 UTC（如 `...T04:00:00Z`），直接截断字符串会把
 * 东八区用户看到的时间整体慢 8 小时，且与同页基于 `Date.parse` 绝对时刻的倒计时自相矛盾。
 * 解析失败（非法串）时原样回退，避免吞掉错误。
 */
export function formatRfc3339(value: string | undefined): string {
  if (!value) return ''
  const d = new Date(value)
  if (Number.isNaN(d.getTime())) return value
  const pad = (n: number) => n.toString().padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

/**
 * 列表项拼接：分隔符随当前语言（中文/日文顿号，英文逗号空格），空串/空值先剔除。
 * 不再在调用点写死「、」，避免非中文环境仍用顿号。
 */
export function listJoin(items: Array<string | null | undefined>): string {
  const separator = translate('admin.v2.common.listSeparator')
  const cleaned = items.filter((x): x is string => typeof x === 'string' && x.trim() !== '')
  return cleaned.join(separator)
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

/**
 * 内容状态文案。两套词汇共用一张表：
 *  - 公开读路径（契约 `ContentState`）把六个领域态折叠成五个（DRAFT/UNDER_REVIEW→PENDING_REVIEW，
 *    HIDDEN/ARCHIVED→REMOVED），出处 `V2ContentController#toContractState`；
 *  - 管理端列表（契约 `AdminContentState`）下发的是 `content.state` 原文，六个值都在。
 * 未登记的值一律原文直出——翻译一个服务端写不出的状态，等于替它编一个事实。
 */
const CONTENT_STATE_KEY: Record<string, string> = {
  DRAFT: 'admin.v2.domain.contentState.DRAFT',
  UNDER_REVIEW: 'admin.v2.domain.contentState.UNDER_REVIEW',
  PUBLISHED: 'admin.v2.domain.contentState.PUBLISHED',
  HIDDEN: 'admin.v2.domain.contentState.HIDDEN',
  DELETED: 'admin.v2.domain.contentState.DELETED',
  ARCHIVED: 'admin.v2.domain.contentState.ARCHIVED',
  // 公开读路径折叠后的词汇（小程序/详情接口走这一套）
  PENDING_REVIEW: 'admin.v2.domain.contentState.PENDING_REVIEW',
  FOLDED: 'admin.v2.domain.contentState.FOLDED',
  REMOVED: 'admin.v2.domain.contentState.REMOVED',
}

export function contentStateText(state: string | undefined): string {
  return state ? t(CONTENT_STATE_KEY[state] ?? state) : '—'
}

const CONTENT_STATE_TAG: Record<string, TagType> = {
  DRAFT: 'info',
  UNDER_REVIEW: 'warning',
  PUBLISHED: 'success',
  HIDDEN: 'danger',
  DELETED: 'danger',
  ARCHIVED: 'info',
  PENDING_REVIEW: 'warning',
  FOLDED: 'info',
  REMOVED: 'danger',
}

export function contentStateTag(state: string | undefined): TagType {
  return state ? CONTENT_STATE_TAG[state] ?? 'info' : 'info'
}

const VERIFICATION_STATUS_KEY: Record<string, string> = {
  UNVERIFIED: 'admin.v2.domain.verificationStatus.UNVERIFIED',
  PENDING: 'admin.v2.domain.verificationStatus.PENDING',
  VERIFIED: 'admin.v2.domain.verificationStatus.VERIFIED',
  REJECTED: 'admin.v2.domain.verificationStatus.REJECTED',
  EXPIRED: 'admin.v2.domain.verificationStatus.EXPIRED',
  REVOKED: 'admin.v2.domain.verificationStatus.REVOKED',
}

export function verificationStatusText(status: string | undefined): string {
  return status ? t(VERIFICATION_STATUS_KEY[status] ?? status) : '—'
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

const BIZ_TYPE_KEY: Record<string, string> = {
  SECONDHAND: 'admin.v2.domain.bizType.SECONDHAND',
  ERRAND: 'admin.v2.domain.bizType.ERRAND',
  VIP: 'admin.v2.domain.bizType.VIP',
}

export function bizTypeText(bizType: string): string {
  return t(BIZ_TYPE_KEY[bizType] ?? bizType)
}

/** 所有映射函数的入参都收成 `string | undefined`：列表行来自服务端，缺字段就是缺，
 *  不能靠调用方每个 `?? ''` 兜一遍——空值本身就是要显示成「—」的事实。 */

/**
 * "发布类"状态文案：一张表服务四张不同的列（announcement / activity / page_template / board）。
 * 四列的真值域不一样（契约里是四枚独立枚举），所以这里取并集；关键约束是
 * <b>只登记服务端真写得出的值</b>——`OFFLINE` 就是历史遗留的一个编造值：
 * 公告到期写 EXPIRED、主动撤回写 WITHDRAWN，全仓没有任何一处写 OFFLINE。
 */
const RELEASE_STATE_KEY: Record<string, string> = {
  DRAFT: 'admin.v2.domain.releaseState.DRAFT',
  PUBLISHED: 'admin.v2.domain.releaseState.PUBLISHED',
  ROLLED_BACK: 'admin.v2.domain.releaseState.ROLLED_BACK',
  // announcement.state
  EXPIRED: 'admin.v2.domain.releaseState.EXPIRED',
  WITHDRAWN: 'admin.v2.domain.releaseState.WITHDRAWN',
  // activity.state（V7 列声明域；活动当前无写入用例）
  OPEN: 'admin.v2.domain.releaseState.OPEN',
  FULL: 'admin.v2.domain.releaseState.FULL',
  CLOSED: 'admin.v2.domain.releaseState.CLOSED',
  CANCELLED: 'admin.v2.domain.releaseState.CANCELLED',
  SETTLED: 'admin.v2.domain.releaseState.SETTLED',
  // page_template.state
  ARCHIVED: 'admin.v2.domain.releaseState.ARCHIVED',
  // board：active 位推导
  ACTIVE: 'admin.v2.domain.releaseState.ACTIVE',
  INACTIVE: 'admin.v2.domain.releaseState.INACTIVE',
}

export function releaseStateText(state: string | undefined): string {
  return state ? t(RELEASE_STATE_KEY[state] ?? state) : '—'
}

const RELEASE_STATE_TAG: Record<string, TagType> = {
  DRAFT: 'info',
  PENDING: 'warning',
  RENDERING: 'warning',
  PUBLISHED: 'success',
  FAILED: 'danger',
  ROLLED_BACK: 'danger',
}

export function releaseStateTag(state: string | undefined): TagType {
  return state ? RELEASE_STATE_TAG[state] ?? 'info' : 'info'
}

const ACTOR_ROLE_KEY: Record<string, string> = {
  ANONYMOUS: 'admin.v2.domain.actorRole.ANONYMOUS',
  STUDENT: 'admin.v2.domain.actorRole.STUDENT',
  MODERATOR: 'admin.v2.domain.actorRole.MODERATOR',
  SCHOOL_ADMIN: 'admin.v2.domain.actorRole.SCHOOL_ADMIN',
  PLATFORM_ADMIN: 'admin.v2.domain.actorRole.PLATFORM_ADMIN',
  FINANCE_OPERATOR: 'admin.v2.domain.actorRole.FINANCE_OPERATOR',
}

export function actorRoleText(role: string | undefined): string {
  return role ? t(ACTOR_ROLE_KEY[role] ?? role) : '—'
}

const ACCOUNT_STATUS_KEY: Record<string, string> = {
  ACTIVE: 'admin.v2.domain.accountStatus.ACTIVE',
  DISABLED: 'admin.v2.domain.accountStatus.DISABLED',
  DELETED: 'admin.v2.domain.accountStatus.DELETED',
}

export function accountStatusText(status: string | undefined): string {
  return status ? t(ACCOUNT_STATUS_KEY[status] ?? status) : '—'
}

const ACCOUNT_STATUS_TAG: Record<string, TagType> = {
  ACTIVE: 'success',
  DISABLED: 'danger',
  DELETED: 'info',
}

export function accountStatusTag(status: string | undefined): TagType {
  return status ? ACCOUNT_STATUS_TAG[status] ?? 'info' : 'info'
}

/**
 * 键集由契约钉死：`AdminContentKind` 少一格这里就编译不过，多一格也一样（对象字面量的多余键是错）。
 * 这一格曾经是抄公开 `ContentKind` 的八格，于是"五格永远不命中的翻译 + 三格没翻译的英文原文"同时存在。
 */
const CONTENT_KIND_KEY: Record<AdminSchemas['AdminContentKind'], string> = {
  POST: 'admin.v2.domain.contentKind.POST',
  QUESTION: 'admin.v2.domain.contentKind.QUESTION',
  VENT: 'admin.v2.domain.contentKind.VENT',
  PHOTO: 'admin.v2.domain.contentKind.PHOTO',
  LOST_AND_FOUND: 'admin.v2.domain.contentKind.LOST_AND_FOUND',
  REPOST: 'admin.v2.domain.contentKind.REPOST',
  POLL: 'admin.v2.domain.contentKind.POLL',
  PARTY: 'admin.v2.domain.contentKind.PARTY',
  ANNOUNCEMENT: 'admin.v2.domain.contentKind.ANNOUNCEMENT',
  DRAFT: 'admin.v2.domain.contentKind.DRAFT',
}

export function contentKindText(kind: string | undefined): string {
  // 仍保留"陌生值直出"：闸门在服务端管得到的是管理端那一条响应，页面拿到契约外的串
  // 说明有一侧说谎了——这时候看见原文比看见空白更有用（空白会被读成"这一格没填"）。
  return kind ? t((CONTENT_KIND_KEY as Record<string, string>)[kind] ?? kind) : '—'
}

/**
 * 订单状态：两台状态机共用一列（`secondhand_order.order_state` ⋃ `errand_order.order_state`），
 * 值域 = {@code AdminOrderState}（TradeOrderState ⋃ ErrandOrderState，二手在前）。
 * 退款与结算<b>不在这一列</b>：它们各有自己的列（payment_state 与 settlement_state），
 * 所以原先这里的 PAYING、AWAITING_ACCEPT、REFUND_REQUESTED、REFUNDING、REFUNDED、SETTLED
 * 六格是 V1 遗留的编造值——
 * 按它们筛服务端会返回空集，按它们显示会把不存在的状态说成事实。未登记的原文直出。
 */
const ORDER_STATE_KEY: Record<string, string> = {
  // 二手
  CREATED: 'admin.v2.domain.orderState.CREATED',
  RESERVED: 'admin.v2.domain.orderState.RESERVED',
  PAID: 'admin.v2.domain.orderState.PAID',
  SHIPPED: 'admin.v2.domain.orderState.SHIPPED',
  UNPAID: 'admin.v2.domain.orderState.UNPAID',
  COMPLETED: 'admin.v2.domain.orderState.COMPLETED',
  CANCELLED: 'admin.v2.domain.orderState.CANCELLED',
  CLOSED: 'admin.v2.domain.orderState.CLOSED',
  // 跑腿 V4（PAID/CANCELLED/CREATED 与二手同名；完成态一分为三，DELIVERED/EXPIRED 已废弃）
  ACCEPTED: 'admin.v2.domain.orderState.ACCEPTED',
  PICKED_UP: 'admin.v2.domain.orderState.PICKED_UP',
  DELIVERED_AWAITING_CONFIRMATION: 'admin.v2.domain.orderState.DELIVERED_AWAITING_CONFIRMATION',
  COMPLETED_MANUAL: 'admin.v2.domain.orderState.COMPLETED_MANUAL',
  COMPLETED_AUTO: 'admin.v2.domain.orderState.COMPLETED_AUTO',
  COMPLETED_ADMIN: 'admin.v2.domain.orderState.COMPLETED_ADMIN',
  DISPUTED: 'admin.v2.domain.orderState.DISPUTED',
  POST_COMPLETION_DISPUTE: 'admin.v2.domain.orderState.POST_COMPLETION_DISPUTE',
}

export function orderStateText(state: string | undefined): string {
  return state ? t(ORDER_STATE_KEY[state] ?? state) : '—'
}

/** 颜色跟着 ORDER_STATE_KEY 的真值域走（理由同那张表）。 */
const ORDER_STATE_TAG: Record<string, TagType> = {
  CREATED: 'info',
  RESERVED: 'warning',
  PAID: 'success',
  SHIPPED: 'primary',
  UNPAID: 'warning',
  COMPLETED: 'success',
  CANCELLED: 'info',
  CLOSED: 'info',
  ACCEPTED: 'primary',
  PICKED_UP: 'primary',
  DELIVERED_AWAITING_CONFIRMATION: 'warning',
  COMPLETED_MANUAL: 'success',
  COMPLETED_AUTO: 'success',
  COMPLETED_ADMIN: 'success',
  DISPUTED: 'danger',
  POST_COMPLETION_DISPUTE: 'danger',
}

export function orderStateTag(state: string | undefined): TagType {
  return state ? ORDER_STATE_TAG[state] ?? 'info' : 'info'
}

/**
 * 评价状态：`course_rating.state` 只有三格（PUBLISHED/HIDDEN/DELETED，出处
 * platform/rating/CourseRating 常量）。原先这里跟内容共用一张表并按契约的 `ContentState`
 * 提供"待审核/已移除"，两格都是评价这台状态机里没有的——被拒的评价没有"驳回"态，管理员隐藏写的是 HIDDEN。
 */
const RATING_STATE_KEY: Record<string, string> = {
  PUBLISHED: 'admin.v2.domain.ratingState.PUBLISHED',
  HIDDEN: 'admin.v2.domain.ratingState.HIDDEN',
  DELETED: 'admin.v2.domain.ratingState.DELETED',
}

export function ratingStateText(state: string | undefined): string {
  return state ? t(RATING_STATE_KEY[state] ?? state) : '—'
}

const RATING_STATE_TAG: Record<string, TagType> = {
  PUBLISHED: 'success',
  HIDDEN: 'warning',
  DELETED: 'danger',
}

export function ratingStateTag(state: string | undefined): TagType {
  return state ? RATING_STATE_TAG[state] ?? 'info' : 'info'
}

/**
 * 反馈工单状态文案。行上真能出现的只有前三格（`feedback_ticket.state` = OPEN/HANDLING/CLOSED，
 * 出处 platform/operation/FeedbackTicket 常量）；后三格是**动作入参**的词汇
 * （契约 `FeedbackReplyRequest.state` = IN_PROGRESS/RESOLVED/REJECTED），只在弹窗标题里用到。
 * 结单结论（RESOLVED/REJECTED）另由 `feedback_ticket.outcome` 承载，页面用 outcomeResolved/
 * outcomeRejected 两枚独立文案渲染，不再把两者说成同一个 CLOSED。
 */
const FEEDBACK_STATE_KEY: Record<string, string> = {
  OPEN: 'admin.v2.domain.feedbackState.OPEN',
  HANDLING: 'admin.v2.domain.feedbackState.HANDLING',
  CLOSED: 'admin.v2.domain.feedbackState.CLOSED',
  // 下面三格是**动作入参**的词汇：受理后行上就是 HANDLING，结单后就是 CLOSED；
  // 结单的两种结论不再走这里，统一读 Feedback.outcome。
  IN_PROGRESS: 'admin.v2.domain.feedbackState.IN_PROGRESS',
  RESOLVED: 'admin.v2.domain.feedbackState.RESOLVED',
  REJECTED: 'admin.v2.domain.feedbackState.REJECTED',
}

export function feedbackStateText(state: string | undefined): string {
  return state ? t(FEEDBACK_STATE_KEY[state] ?? state) : '—'
}

const FEEDBACK_STATE_TAG: Record<string, TagType> = {
  OPEN: 'warning',
  HANDLING: 'primary',
  CLOSED: 'success',
  // 下面三格是动作入参词汇，行上不会出现（见 FEEDBACK_STATE_KEY 的说明）
  IN_PROGRESS: 'primary',
  RESOLVED: 'success',
  REJECTED: 'info',
}

export function feedbackStateTag(state: string | undefined): TagType {
  return state ? FEEDBACK_STATE_TAG[state] ?? 'info' : 'info'
}

const FEEDBACK_CATEGORY_KEY: Record<string, string> = {
  BUG: 'admin.v2.domain.feedbackCategory.BUG',
  SUGGESTION: 'admin.v2.domain.feedbackCategory.SUGGESTION',
  ABUSE: 'admin.v2.domain.feedbackCategory.ABUSE',
  PAYMENT: 'admin.v2.domain.feedbackCategory.PAYMENT',
  OTHER: 'admin.v2.domain.feedbackCategory.OTHER',
  // 账号封禁申诉（公开端点写入 APPEAL，管理端与普通反馈同队列处置）
  APPEAL: 'admin.v2.domain.feedbackCategory.APPEAL',
}

export function feedbackCategoryText(category: string | undefined): string {
  return category ? t(FEEDBACK_CATEGORY_KEY[category] ?? category) : '—'
}

const AUDIT_STATE_KEY: Record<string, string> = {
  APPLIED: 'admin.v2.domain.auditState.APPLIED',
  DENIED: 'admin.v2.domain.auditState.DENIED',
  FAILED: 'admin.v2.domain.auditState.FAILED',
  // 不是"已执行"的别名：这一格只用于 V28 补列之前写入的审计行，库里没留下结论。
  UNKNOWN: 'admin.v2.domain.auditState.UNKNOWN',
}

export function auditStateText(state: string | undefined): string {
  return state ? t(AUDIT_STATE_KEY[state] ?? state) : '—'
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

const EXPORT_STATE_KEY: Record<string, string> = {
  QUEUED: 'admin.v2.domain.exportState.QUEUED',
  RUNNING: 'admin.v2.domain.exportState.RUNNING',
  SUCCEEDED: 'admin.v2.domain.exportState.SUCCEEDED',
  FAILED: 'admin.v2.domain.exportState.FAILED',
  EXPIRED: 'admin.v2.domain.exportState.EXPIRED',
}

export function exportStateText(state: string | undefined): string {
  return state ? t(EXPORT_STATE_KEY[state] ?? state) : '—'
}

const RELEASE_RECEIPT_STATE_KEY: Record<string, string> = {
  PENDING: 'admin.v2.domain.releaseReceiptState.PENDING',
  RENDERING: 'admin.v2.domain.releaseReceiptState.RENDERING',
  PUBLISHED: 'admin.v2.domain.releaseReceiptState.PUBLISHED',
  FAILED: 'admin.v2.domain.releaseReceiptState.FAILED',
  ROLLED_BACK: 'admin.v2.domain.releaseReceiptState.ROLLED_BACK',
}

export function releaseReceiptStateText(state: string | undefined): string {
  return state ? t(RELEASE_RECEIPT_STATE_KEY[state] ?? state) : '—'
}

const ACTION_RECEIPT_STATE_KEY: Record<string, string> = {
  APPLIED: 'admin.v2.domain.actionReceiptState.APPLIED',
  PENDING_APPROVAL: 'admin.v2.domain.actionReceiptState.PENDING_APPROVAL',
  REJECTED: 'admin.v2.domain.actionReceiptState.REJECTED',
  NO_OP: 'admin.v2.domain.actionReceiptState.NO_OP',
}

export function actionReceiptStateText(state: string | undefined): string {
  return state ? t(ACTION_RECEIPT_STATE_KEY[state] ?? state) : '—'
}

const RATING_APPEAL_STATE_KEY: Record<string, string> = {
  NONE: 'admin.v2.domain.ratingAppealState.NONE',
  OPEN: 'admin.v2.domain.ratingAppealState.OPEN',
  UPHeld: 'admin.v2.domain.ratingAppealState.UPHeld',
  REMOVED: 'admin.v2.domain.ratingAppealState.REMOVED',
}

/** 契约里 `UPHeld` 是历史大小写（不是本项目笔误改不动的字段：改它要同步 D/E 段与生成类型）。 */
export function ratingAppealStateText(state: string | undefined): string {
  return state ? t(RATING_APPEAL_STATE_KEY[state] ?? state) : '—'
}

const IMPORT_STATE_KEY: Record<string, string> = {
  RUNNING: 'admin.v2.domain.importState.RUNNING',
  SUCCEEDED: 'admin.v2.domain.importState.SUCCEEDED',
  PARTIAL: 'admin.v2.domain.importState.PARTIAL',
  FAILED: 'admin.v2.domain.importState.FAILED',
}

export function importStateText(state: string | undefined): string {
  return state ? t(IMPORT_STATE_KEY[state] ?? state) : '—'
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

/* ------------------------------------------------------------------ 列表筛选的值域 */

/**
 * 各张状态下拉的候选值，类型直接取契约生成的联合类型 ⇒ **写一个服务端写不出的状态会在
 * `check:ts` 阶段就失败**，而不是到运行时变成一个"筛得动但永远空"的选项。
 *
 * 为什么不在页面里各写一份：本切片之前六条路由里有四条的选项是照着手感敲的字符串
 * （activities 的 PUBLISHED/OFFLINE、feedback 的 RESOLVED/REJECTED、ratings 的 REMOVED、
 * announcements 的 OFFLINE），而 state 参数接进 SQL 之后，这些值不再被本地谓词"蒙对"，
 * 而是变成一个诚实的空页。集中一份 + 类型钉住，才有地方放那条"域外值 400"的对照断言。
 */
type AdminSchemas = components['schemas']

export const CONTENT_STATE_DOMAIN: readonly AdminSchemas['AdminContentState'][] = [
  'DRAFT', 'UNDER_REVIEW', 'PUBLISHED', 'HIDDEN', 'DELETED', 'ARCHIVED',
]

/**
 * 管理端内容类型那一格的值域（不是下拉——列表路由没有 kind 参数——而是**标签表的定义域**：
 * {@code CONTENT_KIND_KEY} 的键集必须逐字等于它，少一格就是审核台上的一串英文原文）。
 * 类型钉来自契约的 AdminContentKind，所以这一份抄本不会与契约各说各话。
 */
export const ADMIN_CONTENT_KIND_DOMAIN: readonly AdminSchemas['AdminContentKind'][] = [
  'POST', 'QUESTION', 'VENT', 'PHOTO', 'LOST_AND_FOUND', 'REPOST', 'POLL', 'PARTY', 'ANNOUNCEMENT', 'DRAFT',
]

export const ANNOUNCEMENT_STATE_DOMAIN: readonly AdminSchemas['AdminAnnouncementState'][] = [
  'DRAFT', 'PUBLISHED', 'EXPIRED', 'WITHDRAWN',
]

export const PAGE_STATE_DOMAIN: readonly AdminSchemas['AdminPageState'][] = [
  'DRAFT', 'PUBLISHED', 'ARCHIVED',
]

/**
 * 活动状态词表。
 * （2026-10-12 全维度审查修正：这里原写"活动没有任何写入用例，`POST /admin/activities` 恒 503，
 * 这张队列在生产里必然为空"——**与事实相反**。`V2AdminOperationController#POST /activities`
 * 走 `ActivityApplicationService` 已装配，capability.ts 的 action 登记也早已摘除。
 * 同一句过时声明当时同时存在于本文件、dashboard 的覆盖矩阵、capability.ts 三处用户可见面。）
 */
export const ACTIVITY_STATE_DOMAIN: readonly AdminSchemas['AdminActivityState'][] = [
  'DRAFT', 'OPEN', 'FULL', 'CLOSED', 'CANCELLED', 'SETTLED',
]

export const FEEDBACK_STATE_DOMAIN: readonly AdminSchemas['AdminFeedbackState'][] = [
  'OPEN', 'HANDLING', 'CLOSED',
]

export const RATING_STATE_DOMAIN: readonly AdminSchemas['AdminRatingState'][] = [
  'PUBLISHED', 'HIDDEN', 'DELETED',
]

/** 两台状态机共用一列：并集，按 bizType 收窄才有意义（值合法但属于另一台机器时就是空集）。 */
// 二手商品审核队列（V43）的筛选值域抄本：DRAFT 保留枚举但无入口，不在筛选域
export const SECONDHAND_LISTING_STATE_DOMAIN: readonly AdminSchemas['AdminSecondhandListingState'][] = [
  'REVIEWING', 'ON_SALE', 'LOCKED', 'SOLD', 'REMOVED', 'REJECTED',
]
export const SECONDHAND_LEGACY_POLICY_APPROVAL_STATE_DOMAIN:
  readonly AdminSchemas['AdminSecondhandLegacyPolicyApprovalState'][] = [
    'PENDING', 'APPROVED', 'REJECTED', 'EXPIRED',
  ]
export const ORDER_STATE_DOMAIN: readonly AdminSchemas['AdminOrderState'][] = [
  'CREATED', 'RESERVED', 'PAID', 'SHIPPED', 'COMPLETED', 'CANCELLED', 'CLOSED',
  'UNPAID', 'ACCEPTED', 'PICKED_UP', 'DELIVERED_AWAITING_CONFIRMATION',
  'COMPLETED_MANUAL', 'COMPLETED_AUTO', 'COMPLETED_ADMIN', 'DISPUTED', 'POST_COMPLETION_DISPUTE',
]
/** 审批单状态机（V129，契约 AdminApprovalState）：顺序即下拉显示顺序。 */
export const APPROVAL_STATE_DOMAIN: readonly AdminSchemas['AdminApprovalState'][] = [
  'PENDING', 'APPROVED', 'REJECTED', 'EXECUTED', 'EXPIRED',
]
/** 可审批的订单强操作（V129，契约 AdminApprovalAction）：与审计动作目录同词表。
 * P1-03/D2：跑腿争议裁决与骑手违约回退也是真资金动作，纳入可建单集合。 */
export const APPROVAL_ACTION_DOMAIN: readonly AdminSchemas['AdminApprovalAction'][] = [
  'FORCE_REFUND', 'ESCROW_RELEASE', 'ORDER_FORCE_COMPLETE', 'ORDER_FORCE_CANCEL', 'ORDER_CLOSE',
  'ARBITRATION_RULE', 'ARBITRATION_EXECUTE', 'ERRAND_DISPUTE_RESOLVE', 'ERRAND_RIDER_DEFAULT',
  'ERRAND_CONFIRM_DISPUTE_UPHOLD', 'ERRAND_CONFIRM_DISPUTE_REJECT',
  'ERRAND_POSTSALE_DISPUTE_UPHOLD', 'ERRAND_POSTSALE_DISPUTE_REJECT',
]

/** 积分奖励目录上下架（V135，契约 AdminRewardState）：在架在前，即下拉显示顺序。 */
export const REWARD_STATE_DOMAIN: readonly AdminSchemas['AdminRewardState'][] = ['ACTIVE', 'CLOSED']
/** 积分兑换状态机（V135，契约 AdminRewardRedemptionState）：待核销 → 已核销 / 已撤销。 */
export const REWARD_REDEMPTION_STATE_DOMAIN: readonly AdminSchemas['AdminRewardRedemptionState'][] = [
  'REDEEMED', 'FULFILLED', 'CANCELLED',
]

/** SLA 任务类型（V4 第四批，契约 ErrandSlaTaskKind）。 */
export const ERRAND_PREVIEW_ACTION_DOMAIN: readonly AdminSchemas['AdminErrandPreviewAction'][] = [
  'FORCE_REFUND', 'ORDER_CLOSE', 'ORDER_FORCE_CANCEL', 'ORDER_FORCE_COMPLETE', 'ESCROW_RELEASE',
  'ERRAND_RIDER_DEFAULT', 'ERRAND_CONFIRM_DISPUTE_UPHOLD', 'ERRAND_CONFIRM_DISPUTE_REJECT',
  'ERRAND_POSTSALE_DISPUTE_UPHOLD', 'ERRAND_POSTSALE_DISPUTE_REJECT',
]

export const ERRAND_SLA_KIND_DOMAIN: readonly AdminSchemas['ErrandSlaTaskKind'][] = [
  'ACCEPT_OVERDUE', 'DELIVERY_OVERDUE', 'AUTO_COMPLETE_BLOCK', 'LOCATION_STALE', 'RECEIPT_LOCKED',
  'DISPUTE_IDLE', 'ACCEPT_DUE_SOON', 'PICKUP_OVERDUE', 'PAYMENT_UNCONFIRMED',
  'REFUND_UNCONFIRMED', 'HANDOFF_INTERRUPTED', 'SOURCE_ABNORMAL', 'DISPUTE_OPEN', 'CUSTOM',
]
/** SLA 分层（V4 第四批，契约 ErrandSlaLayer）。 */
export const ERRAND_SLA_LAYER_DOMAIN: readonly AdminSchemas['ErrandSlaLayer'][] = ['WARN', 'BREACH', 'CRITICAL']
/** SLA 任务状态（V4 第四批，契约 ErrandSlaTaskStatus）。 */
export const ERRAND_SLA_STATUS_DOMAIN: readonly AdminSchemas['ErrandSlaTaskStatus'][] = [
  'OPEN', 'DONE', 'CANCELLED',
]
/** 申诉状态（V4 第四批，契约 ErrandRiskAppealStatus）。 */
export const ERRAND_APPEAL_STATUS_DOMAIN: readonly AdminSchemas['ErrandRiskAppealStatus'][] = [
  'PENDING', 'UPHELD', 'OVERTURNED',
]

export const ORDER_BIZ_TYPE_DOMAIN: readonly AdminSchemas['AdminOrderRecord']['bizType'][] = [
  'SECONDHAND', 'ERRAND', 'VIP',
]

/**
 * 资金流水的三枚值域（契约 LedgerSourceType / LedgerDirection / LedgerSlot）：
 * 来源/方向/槽位都是 money 域枚举在分录落账时固化的值，管理端只读——
 * 这张抄本与契约、服务端 AdminStateVocabulary 三方对账（check-contract-sync F/H 段）。
 */
export const LEDGER_SOURCE_TYPE_DOMAIN: readonly AdminSchemas['LedgerSourceType'][] = [
  'OPENING', 'TOP_UP', 'PAYMENT_CAPTURE', 'REFUND', 'SETTLEMENT', 'WITHDRAWAL',
  'FREEZE', 'UNFREEZE', 'REVERSAL',
]
export const LEDGER_DIRECTION_DOMAIN: readonly AdminSchemas['LedgerDirection'][] = ['DEBIT', 'CREDIT']
export const LEDGER_SLOT_DOMAIN: readonly AdminSchemas['LedgerSlot'][] = ['AVAILABLE', 'FROZEN']

const LEDGER_SOURCE_TEXT_KEY: Record<string, string> = {
  OPENING: 'admin.v2.fundsLedger.source.OPENING',
  TOP_UP: 'admin.v2.fundsLedger.source.TOP_UP',
  PAYMENT_CAPTURE: 'admin.v2.fundsLedger.source.PAYMENT_CAPTURE',
  REFUND: 'admin.v2.fundsLedger.source.REFUND',
  SETTLEMENT: 'admin.v2.fundsLedger.source.SETTLEMENT',
  WITHDRAWAL: 'admin.v2.fundsLedger.source.WITHDRAWAL',
  FREEZE: 'admin.v2.fundsLedger.source.FREEZE',
  UNFREEZE: 'admin.v2.fundsLedger.source.UNFREEZE',
  REVERSAL: 'admin.v2.fundsLedger.source.REVERSAL',
}

/** 账本来源类型（LedgerSourceType）本地化；未登记键原样回退枚举原文，不兜底固定标签。 */
export function ledgerSourceTypeText(value: string | undefined): string {
  return value ? t(LEDGER_SOURCE_TEXT_KEY[value] ?? value) : '—'
}

/**
 * 审计结论的筛选值域：服务端把参数直接绑到端口枚举 `OperationAuditGateway.StateFilter`，
 * 域外值是 Spring 的 400。响应枚举 `AuditLog.state` 比它多一格 FAILED（今天没有写入方），
 * 所以这一张下拉**故意少一项**——按一个库里写不出来的值筛，等于替没发生过的事出具"查过了"。
 */
export const AUDIT_FILTER_STATE_DOMAIN: readonly AdminSchemas['AdminAuditFilterState'][] = [
  'APPLIED', 'DENIED', 'UNKNOWN',
]

/**
 * 认证状态的候选值：这一枚枚举是公开侧与管理员侧共用的事实（`VerificationStatus`），
 * 不是管理端某一列的取值域，所以它不进 F 段的 Admin*State 对账，只由类型钉住
 *（契约改值 ⇒ `check:ts` 红）＋用户页的 option 整排相等断言。
 */
export const VERIFICATION_EVIDENCE_PROGRESS_DOMAIN: readonly AdminSchemas['VerificationEvidenceProgress'][] = [
    'MISSING', 'UPLOADING', 'READY', 'NOT_REQUIRED', 'LEGACY_UNCONFIRMED', 'PURGED',
]

export const VERIFICATION_STATUS_DOMAIN: readonly AdminSchemas['VerificationStatus'][] = [
    'UNVERIFIED', 'PENDING', 'VERIFIED', 'REJECTED', 'EXPIRED', 'REVOKED',
]

/** 骑手生命周期派生态（契约 AdminRiderState；骑手列表下拉与状态标签的定义域抄本）。 */
export const RIDER_STATE_DOMAIN: readonly AdminSchemas['AdminRiderState'][] = [
    'PENDING',
    'ACTIVE',
    'SUSPENDED',
    'DENIED',
]

/** 骑手状态文案键：列表状态列、筛选下拉、收益页骑手选项共用一张表（#134 抽共享，避免枚举原文直出）。 */
const RIDER_STATE_KEY: Record<AdminSchemas['AdminRiderState'], string> = {
  PENDING: 'admin.v2.riders.statePending',
  ACTIVE: 'admin.v2.riders.stateActive',
  SUSPENDED: 'admin.v2.riders.stateSuspended',
  DENIED: 'admin.v2.riders.stateDenied',
}

export function riderStateText(state: string | undefined): string {
  return state ? t(RIDER_STATE_KEY[state as AdminSchemas['AdminRiderState']] ?? state) : '—'
}

const RIDER_STATE_TAG: Record<string, TagType> = {
  PENDING: 'warning',
  ACTIVE: 'success',
  SUSPENDED: 'danger',
  DENIED: 'danger',
}

export function riderStateTag(state: string | undefined): TagType {
  return state ? RIDER_STATE_TAG[state] ?? 'info' : 'info'
}

/**
 * 骑手资质等级（P1-13；契约把这一枚枚举内联在 AdminRiderRow.qualificationLevel 与
 * AdminErrandUserProfile.rider.qualificationLevel 两处，没有独立命名 schema，
 * 所以这里以行视图的可选列取非空类型做锚）。与订单 requiredRiderTier 同一尺度：
 * BASIC(1) → VERIFIED(2) → PRO(3)，调整入口见骑手列表「调整资质」。
 */
export const RIDER_QUALIFICATION_LEVEL_DOMAIN: readonly NonNullable<AdminSchemas['AdminRiderRow']['qualificationLevel']>[] = [
    'BASIC',
    'VERIFIED',
    'PRO',
]

/** 资质等级文案键：列表等级列、档案侧栏、邀请下拉后缀共用一张表（AC-1/AC-3 收口，避免枚举原文外显）。 */
const RIDER_LEVEL_KEY: Record<NonNullable<AdminSchemas['AdminRiderRow']['qualificationLevel']>, string> = {
  BASIC: 'admin.v2.riders.levelBasic',
  VERIFIED: 'admin.v2.riders.levelVerified',
  PRO: 'admin.v2.riders.levelPro',
}

export function qualificationLevelText(level: string | undefined): string {
  return level ? t(RIDER_LEVEL_KEY[level as NonNullable<AdminSchemas['AdminRiderRow']['qualificationLevel']>] ?? level) : '—'
}

/* ------------------------------------------------------------------ 跑腿工作台（V4 第二批） */

export const SECONDHAND_CHANNEL_COMPLAINT_CHANNEL_DOMAIN:
  readonly AdminSchemas['SecondhandChannelComplaintChannel'][] = ['WECHAT', 'TIANQUE']

/** 跑腿这台状态机的真值域（契约 `ErrandOrderState`，逐字同序）：AdminOrderState 的真子集，
 *  工作台的下拉只提供跑腿写得出的值——照抄两台机器的并集会让"选了另一台机器的状态"
 *  变成一个诚实的空页，不如一开始就不提供那个选项。 */
export const ERRAND_STATE_DOMAIN: readonly AdminSchemas['AdminOrderState'][] = [
  'UNPAID', 'PAID', 'ACCEPTED', 'PICKED_UP', 'DELIVERED_AWAITING_CONFIRMATION',
  'COMPLETED_MANUAL', 'COMPLETED_AUTO', 'COMPLETED_ADMIN', 'CANCELLED', 'DISPUTED',
  'POST_COMPLETION_DISPUTE',
]

export const ADMIN_ERRAND_HANDOFF_STAGE_DOMAIN: readonly AdminSchemas['AdminErrandHandoffStage'][] = [
  'ACCEPTED', 'PICKED_UP',
]

export const ERRAND_COMPLETION_METHOD_DOMAIN: readonly AdminSchemas['ErrandCompletionMethod'][] = [
  'RIDER_RECEIPT_CODE', 'SYSTEM_AUTO_CONFIRM', 'ADMIN_MANUAL',
]

export const ERRAND_BLOCK_REASON_DOMAIN: readonly AdminSchemas['ErrandAutoCompletionBlockReason'][] = [
  'NONE', 'HIGH_RISK', 'EVIDENCE_INCOMPLETE', 'LOCATION_ANOMALY', 'USER_DISPUTE', 'REFUND_PENDING',
  'ARBITRATION_PENDING', 'LOST_OR_DAMAGED', 'RESPONSIBILITY_UNRESOLVED', 'CONTACT_FAILURE', 'MANUAL_HOLD',
]

export const ERRAND_RISK_LEVEL_DOMAIN: readonly AdminSchemas['ErrandRiskLevel'][] = [
  'LOW', 'MEDIUM', 'HIGH', 'CRITICAL',
]

/**
 * 跑腿来源类型筛选值域（契约 `AdminErrandOrderSourceKind`，V154，逐字同序）。
 *
 * <p>`NONE` 是"这一单不来自任何别的业务"（直接发单与 V154 之前的历史单），它不是缺失值——
 * 契约把这一格写进了行必发清单，所以每一行都说得清自己是哪种来源。来源是**事实投影**而不是
 * 新的状态轴：它不参与状态机、也不驱动资金。后台按 SECONDHAND_ORDER 筛出"二手成交那批叫了跑腿的单"，
 * 再用行上的来源单号与二手订单对齐。
 */
export const ERRAND_SOURCE_KIND_DOMAIN: readonly AdminSchemas['AdminErrandOrderSourceKind'][] = [
  'NONE', 'SECONDHAND_ORDER',
]

const ERRAND_SOURCE_KIND_KEY: Record<string, string> = {
  NONE: 'admin.v2.errand.sourceNone',
  SECONDHAND_ORDER: 'admin.v2.errand.sourceSecondhandOrder',
}

/** 来源类型文案；未知词原样回显（新增来源忘了加文案时看得见，而不是空白）。 */
export function errandSourceKindText(kind: string | undefined): string {
  return kind ? t(ERRAND_SOURCE_KIND_KEY[kind] ?? kind) : '—'
}

/**
 * 媒体审核队列的机审结论筛选值域（契约 {@code ModerationMachineDecision}）。
 *
 * <p>三枚都在下拉里，但只有 REVIEW / BLOCK 会捞得出东西：机审 PASS 的条目由服务端直接结案，
 * 从不进人工队列。把 PASS 一并显出来会让管理员筛一次得到空页、以为"队列被清空了"——
 * 值域抄本必须与契约一致（这是抄本，不是裁剪版），所以三枚都留着，由页面把 PASS 标注成
 * 「自动结案」而不是藏起来。
 */
export const MODERATION_MACHINE_DECISION_DOMAIN: readonly AdminSchemas['ModerationMachineDecision'][] = [
  'PASS', 'REVIEW', 'BLOCK',
]

/** V120 客户端错误类型筛选值域（与契约 ClientErrorReportType 逐字同序）。 */
export const CLIENT_ERROR_TYPE_DOMAIN: readonly AdminSchemas['ClientErrorReportType'][] = [
  'JS_ERROR', 'API_FAILURE', 'RENDER_ERROR', 'UNHANDLED_REJECTION',
]

/** V120 客户端错误处理状态筛选值域（与契约 ClientErrorReportStatus 逐字同序）。 */
export const CLIENT_ERROR_STATUS_DOMAIN: readonly AdminSchemas['ClientErrorReportStatus'][] = [
  'OPEN', 'RESOLVED',
]

/** 机审结论文案：PASS 是服务端自动结案（不进队列），REVIEW 疑似待复核，BLOCK 命中需高权限放行。 */
const MODERATION_MACHINE_DECISION_KEY: Record<string, string> = {
  PASS: 'admin.v2.domain.moderationMachineDecision.PASS',
  REVIEW: 'admin.v2.domain.moderationMachineDecision.REVIEW',
  BLOCK: 'admin.v2.domain.moderationMachineDecision.BLOCK',
}

export function machineDecisionText(decision: string | undefined): string {
  return decision ? t(MODERATION_MACHINE_DECISION_KEY[decision] ?? decision) : '—'
}

/**
 * 内容列表机审结论（契约 {@code AdminContentRecord.machineDecision} = [PASS, RISKY, ERROR]）。
 *
 * <p>与媒体队列的 {@code ModerationMachineDecision}（PASS/REVIEW/BLOCK）同形但**不同源**：
 * 服务端 AdminStateVocabulary 明确这两套是不同域的词汇表，不能共用一张翻译表——
 * 内容域的 RISKY/ERROR 之前落不到任何键上，管理台直接把英文枚举原样显示。
 */
const CONTENT_MACHINE_DECISION_KEY: Record<string, string> = {
  PASS: 'admin.v2.domain.contentMachineDecision.PASS',
  RISKY: 'admin.v2.domain.contentMachineDecision.RISKY',
  ERROR: 'admin.v2.domain.contentMachineDecision.ERROR',
}

export function contentMachineDecisionText(decision: string | undefined): string {
  return decision ? t(CONTENT_MACHINE_DECISION_KEY[decision] ?? decision) : '—'
}

const CONTENT_MACHINE_DECISION_TAG: Record<string, TagType> = {
  PASS: 'success',
  RISKY: 'warning',
  ERROR: 'info',
}

export function contentMachineDecisionTag(decision: string | undefined): TagType {
  return decision ? CONTENT_MACHINE_DECISION_TAG[decision] ?? 'info' : 'info'
}

/** 媒体对象审核态文案（契约 {@code AdminMediaAuditUrl.moderationState}，四格同序）。 */
const MEDIA_MODERATION_STATE_KEY: Record<string, string> = {
  PENDING_UPLOAD: 'admin.v2.domain.mediaModerationState.PENDING_UPLOAD',
  PENDING: 'admin.v2.domain.mediaModerationState.PENDING',
  APPROVED: 'admin.v2.domain.mediaModerationState.APPROVED',
  REJECTED: 'admin.v2.domain.mediaModerationState.REJECTED',
}

export function mediaModerationStateText(state: string | undefined): string {
  return state ? t(MEDIA_MODERATION_STATE_KEY[state] ?? state) : '—'
}

/**
 * 完成方式的文案直接取契约描述里的中文（RIDER_RECEIPT_CODE 骑手提交收货码完成；
 * SYSTEM_AUTO_CONFIRM 到期自动完结；ADMIN_MANUAL 管理员人工完结）。
 * 三种完成可区分是硬要求：完成态一分为三后，"怎么完成的"本身就是处置事实。
 */
const ERRAND_COMPLETION_METHOD_KEY: Record<string, string> = {
  RIDER_RECEIPT_CODE: 'admin.v2.domain.errandCompletionMethod.RIDER_RECEIPT_CODE',
  SYSTEM_AUTO_CONFIRM: 'admin.v2.domain.errandCompletionMethod.SYSTEM_AUTO_CONFIRM',
  ADMIN_MANUAL: 'admin.v2.domain.errandCompletionMethod.ADMIN_MANUAL',
}

export function completionMethodText(method: string | undefined): string {
  return method ? t(ERRAND_COMPLETION_METHOD_KEY[method] ?? method) : '—'
}

/** 三种完成各给一色：骑手码（人证）绿、系统自动（时钟裁）蓝、人工（人裁）黄。 */
const ERRAND_COMPLETION_METHOD_TAG: Record<string, TagType> = {
  RIDER_RECEIPT_CODE: 'success',
  SYSTEM_AUTO_CONFIRM: 'primary',
  ADMIN_MANUAL: 'warning',
}

export function completionMethodTag(method: string | undefined): TagType {
  return method ? ERRAND_COMPLETION_METHOD_TAG[method] ?? 'info' : 'info'
}

const ERRAND_BLOCK_REASON_KEY: Record<string, string> = {
  NONE: 'admin.v2.domain.errandBlockReason.NONE',
  HIGH_RISK: 'admin.v2.domain.errandBlockReason.HIGH_RISK',
  EVIDENCE_INCOMPLETE: 'admin.v2.domain.errandBlockReason.EVIDENCE_INCOMPLETE',
  LOCATION_ANOMALY: 'admin.v2.domain.errandBlockReason.LOCATION_ANOMALY',
  USER_DISPUTE: 'admin.v2.domain.errandBlockReason.USER_DISPUTE',
  REFUND_PENDING: 'admin.v2.domain.errandBlockReason.REFUND_PENDING',
  ARBITRATION_PENDING: 'admin.v2.domain.errandBlockReason.ARBITRATION_PENDING',
  LOST_OR_DAMAGED: 'admin.v2.domain.errandBlockReason.LOST_OR_DAMAGED',
  RESPONSIBILITY_UNRESOLVED: 'admin.v2.domain.errandBlockReason.RESPONSIBILITY_UNRESOLVED',
  CONTACT_FAILURE: 'admin.v2.domain.errandBlockReason.CONTACT_FAILURE',
  MANUAL_HOLD: 'admin.v2.domain.errandBlockReason.MANUAL_HOLD',
}

export function blockReasonText(reason: string | undefined): string {
  return reason ? t(ERRAND_BLOCK_REASON_KEY[reason] ?? reason) : '—'
}

/** NONE 之外一律标红：非 NONE 就在救援队列里，这是工作台的"要人管"信号，不给中间色。 */
export function blockReasonTag(reason: string | undefined): TagType {
  return reason === 'NONE' ? 'info' : 'danger'
}

const ERRAND_RISK_LEVEL_KEY: Record<string, string> = {
  LOW: 'admin.v2.domain.errandRiskLevel.LOW',
  MEDIUM: 'admin.v2.domain.errandRiskLevel.MEDIUM',
  HIGH: 'admin.v2.domain.errandRiskLevel.HIGH',
  CRITICAL: 'admin.v2.domain.errandRiskLevel.CRITICAL',
}

export function riskLevelText(level: string | undefined): string {
  return level ? t(ERRAND_RISK_LEVEL_KEY[level] ?? level) : '—'
}

const ERRAND_RISK_LEVEL_TAG: Record<string, TagType> = {
  LOW: 'success',
  MEDIUM: 'warning',
  HIGH: 'danger',
  CRITICAL: 'danger',
}

export function riskLevelTag(level: string | undefined): TagType {
  return level ? ERRAND_RISK_LEVEL_TAG[level] ?? 'info' : 'info'
}

/**
 * 争议状态：OPEN 阻断自动完结（契约注明）。RESOLVED/REJECTED 是裁决的两个出口，
 * 文案只说"裁了、结果方向"，不替服务端编"谁赢"——支持/驳回是同一事实的两种说法，
 * 具体结论看详情里的 resolution 原文。
 */
const ERRAND_DISPUTE_STATUS_KEY: Record<string, string> = {
  NONE: 'admin.v2.domain.errandDisputeStatus.NONE',
  OPEN: 'admin.v2.domain.errandDisputeStatus.OPEN',
  RESOLVED: 'admin.v2.domain.errandDisputeStatus.RESOLVED',
  REJECTED: 'admin.v2.domain.errandDisputeStatus.REJECTED',
}

export function disputeStatusText(status: string | undefined): string {
  return status ? t(ERRAND_DISPUTE_STATUS_KEY[status] ?? status) : '—'
}

export function disputeStatusTag(status: string | undefined): TagType {
  if (status === 'OPEN') return 'danger'
  if (status === 'RESOLVED' || status === 'REJECTED') return 'info'
  return 'info'
}

/**
 * 关单方式筛选值域（V155，契约 {@code AdminErrandOrderCloseKind}）。
 *
 * <p>前置 {@code NONE} 不是"第七种关法"，而是"这单还没被关"——这一格必须每行下发，
 * 非取消态只能发哨兵。抄本必须与契约逐字同序（顺序同时是下拉的显示顺序），漂移就是门禁红。
 */
export const ERRAND_CLOSE_KIND_DOMAIN: readonly AdminSchemas['AdminErrandOrderCloseKind'][] = [
  'NONE', 'USER_CANCEL', 'ADMIN_CANCEL', 'EXPIRED_NO_PAYMENT', 'EXPIRED_NO_RIDER', 'RIDER_DEFAULT',
  'SOURCE_INVALIDATED',
]

/** 关单方式文案（NONE = 未被关闭）。 */
const ERRAND_CLOSE_KIND_KEY: Record<string, string> = {
  NONE: 'admin.v2.domain.errandCloseKind.NONE',
  USER_CANCEL: 'admin.v2.domain.errandCloseKind.USER_CANCEL',
  ADMIN_CANCEL: 'admin.v2.domain.errandCloseKind.ADMIN_CANCEL',
  EXPIRED_NO_PAYMENT: 'admin.v2.domain.errandCloseKind.EXPIRED_NO_PAYMENT',
  EXPIRED_NO_RIDER: 'admin.v2.domain.errandCloseKind.EXPIRED_NO_RIDER',
  RIDER_DEFAULT: 'admin.v2.domain.errandCloseKind.RIDER_DEFAULT',
  SOURCE_INVALIDATED: 'admin.v2.domain.errandCloseKind.SOURCE_INVALIDATED',
}

export function closeKindText(kind: string | undefined): string {
  return kind ? t(ERRAND_CLOSE_KIND_KEY[kind] ?? kind) : '—'
}

const ERRAND_EVIDENCE_STAGE_KEY: Record<string, string> = {
  PICKUP: 'admin.v2.domain.errandEvidenceStage.PICKUP',
  DELIVERY: 'admin.v2.domain.errandEvidenceStage.DELIVERY',
}

export function evidenceStageText(stage: string | undefined): string {
  return stage ? t(ERRAND_EVIDENCE_STAGE_KEY[stage] ?? stage) : '—'
}

/** 阶段证据状态（契约 ErrandEvidenceStatus，逐字同序）：MISSING 是"策略要求但从未提交"，不是"还没传"。 */
const ERRAND_EVIDENCE_STATUS_KEY: Record<string, string> = {
  PENDING: 'admin.v2.domain.errandEvidenceStatus.PENDING',
  ACCEPTED: 'admin.v2.domain.errandEvidenceStatus.ACCEPTED',
  REJECTED: 'admin.v2.domain.errandEvidenceStatus.REJECTED',
  MISSING: 'admin.v2.domain.errandEvidenceStatus.MISSING',
  EXPIRED: 'admin.v2.domain.errandEvidenceStatus.EXPIRED',
}

export function evidenceStatusText(status: string | undefined): string {
  return status ? t(ERRAND_EVIDENCE_STATUS_KEY[status] ?? status) : '—'
}

const ERRAND_EVIDENCE_STATUS_TAG: Record<string, TagType> = {
  PENDING: 'warning',
  ACCEPTED: 'success',
  REJECTED: 'danger',
  MISSING: 'danger',
  EXPIRED: 'info',
}

export function evidenceStatusTag(status: string | undefined): TagType {
  return status ? ERRAND_EVIDENCE_STATUS_TAG[status] ?? 'info' : 'info'
}

/** 轨迹状态（契约 ErrandLocationStatus）：异常态必须透出，不给"正常"色。 */
const ERRAND_LOCATION_STATUS_KEY: Record<string, string> = {
  CONSENT_REQUIRED: 'admin.v2.domain.errandLocationStatus.CONSENT_REQUIRED',
  ACTIVE: 'admin.v2.domain.errandLocationStatus.ACTIVE',
  STALE: 'admin.v2.domain.errandLocationStatus.STALE',
  JUMP_DETECTED: 'admin.v2.domain.errandLocationStatus.JUMP_DETECTED',
  NETWORK_UNAVAILABLE: 'admin.v2.domain.errandLocationStatus.NETWORK_UNAVAILABLE',
  STOPPED: 'admin.v2.domain.errandLocationStatus.STOPPED',
}

export function locationStatusText(status: string | undefined): string {
  return status ? t(ERRAND_LOCATION_STATUS_KEY[status] ?? status) : '—'
}

export function locationStatusTag(status: string | undefined): TagType {
  if (status === 'ACTIVE') return 'success'
  if (status === 'CONSENT_REQUIRED' || status === 'STOPPED') return 'info'
  return 'danger'
}

/**
 * 倒计时/队列年龄：`*At` 与当前时刻的差。列表行与详情都**没有** serverTime 字段，
 * 所以"现在"只能取浏览器时钟——文案明确标注仅供参考，不做倒计时精度的承诺。
 * 负差（已过期）如实说"已到期/已超时"，不藏。
 */
export function remainingText(deadline: string | undefined, now: number = Date.now()): string {
  if (!deadline) return '—'
  const millis = Date.parse(deadline) - now
  if (!Number.isFinite(millis)) return '—'
  if (millis <= 0) return t('admin.v2.domain.deadlineExpired')
  return durationText(millis)
}

/** 队列年龄：从 createdAt（或任一起点）到现在过了多久。 */
export function elapsedText(since: string | undefined, now: number = Date.now()): string {
  if (!since) return '—'
  const millis = now - Date.parse(since)
  if (!Number.isFinite(millis) || millis < 0) return '—'
  return durationText(millis)
}

function durationText(millis: number): string {
  const totalMinutes = Math.floor(millis / 60_000)
  const days = Math.floor(totalMinutes / 1_440)
  const hours = Math.floor((totalMinutes % 1_440) / 60)
  const minutes = totalMinutes % 60
  if (days > 0) return t('admin.v2.domain.durationDaysHours', { days, hours })
  if (hours > 0) return t('admin.v2.domain.durationHoursMinutes', { hours, minutes })
  if (minutes > 0) return t('admin.v2.domain.durationMinutes', { minutes })
  return t('admin.v2.domain.durationUnderMinute')
}

/* ------------------------------------------------------------------ 提现队列（V77 裁决台） */

/**
 * 提现单状态 i18n 键（契约 AdminWithdrawalState，逐字同序）：settlement_record.state 的 WITHDRAWAL 子集。
 * 这份抄本被 scripts/v2/check-contract-sync.mjs 的 F 段对账——契约改值/改序 ⇒ 闸门红，
 * 页面照它渲染下拉与状态列，不会各说各话。渲染处包 t()（未命中枚举原样回退）。
 */
/** 补偿工单状态（契约 CompensationCaseState）：下拉显示顺序即契约顺序。 */
export const COMPENSATION_STATE_DOMAIN: readonly AdminSchemas['CompensationCaseState'][] = [
  'OPEN', 'IN_REVIEW', 'RESOLVED', 'REJECTED',
]

/** 补偿工单状态文案键：下拉与状态列共用，币种代码/类别仍保留服务端原文。 */
export const COMPENSATION_STATE_KEY: Record<AdminSchemas['CompensationCaseState'], string> = {
  OPEN: 'admin.v2.domain.compensationState.OPEN',
  IN_REVIEW: 'admin.v2.domain.compensationState.IN_REVIEW',
  RESOLVED: 'admin.v2.domain.compensationState.RESOLVED',
  REJECTED: 'admin.v2.domain.compensationState.REJECTED',
}

export function compensationStateText(state: string | undefined): string {
  return state ? t(COMPENSATION_STATE_KEY[state as AdminSchemas['CompensationCaseState']] ?? state) : '—'
}

export const WITHDRAWAL_STATE_DOMAIN: readonly AdminSchemas['AdminWithdrawalState'][] = [
  'PENDING', 'PAYOUT_ACCEPTED', 'STUCK', 'SETTLED', 'FAILED', 'REVERSED',
]

/** 提现单状态标签键：下拉与状态列共用一张表（键集由 WITHDRAWAL_STATE_DOMAIN 的类型钉住）。
 * PENDING = 待放款/可驳回；PAYOUT_ACCEPTED = 渠道已受理待对账（冻结保持，P0-04）；
 * STUCK = 受理后无终态转人工核实（冻结保持）；FAILED 在管理端队列里的语义就是"驳回/确认失败"
 * （解冻回可用余额，不出款）；REVERSED 是出款后的红冲。 */
export const WITHDRAWAL_STATE_KEY: Record<AdminSchemas['AdminWithdrawalState'], string> = {
  PENDING: 'admin.v2.domain.withdrawalState.PENDING',
  PAYOUT_ACCEPTED: 'admin.v2.domain.withdrawalState.PAYOUT_ACCEPTED',
  STUCK: 'admin.v2.domain.withdrawalState.STUCK',
  SETTLED: 'admin.v2.domain.withdrawalState.SETTLED',
  FAILED: 'admin.v2.domain.withdrawalState.FAILED',
  REVERSED: 'admin.v2.domain.withdrawalState.REVERSED',
}

/** V74 物品类型标签键（契约 ErrandItemType，逐字同序）：跑腿处置详情的物品类型格共用。 */
export const ERRAND_ITEM_TYPE_KEY: Record<string, string> = {
  CATERING: 'admin.v2.domain.errandItemType.CATERING',
  DOCUMENT: 'admin.v2.domain.errandItemType.DOCUMENT',
  FRESH: 'admin.v2.domain.errandItemType.FRESH',
  CAKE: 'admin.v2.domain.errandItemType.CAKE',
  FLOWER: 'admin.v2.domain.errandItemType.FLOWER',
  DIGITAL: 'admin.v2.domain.errandItemType.DIGITAL',
  CLOTHING: 'admin.v2.domain.errandItemType.CLOTHING',
  EXPRESS: 'admin.v2.domain.errandItemType.EXPRESS',
  OTHER: 'admin.v2.domain.errandItemType.OTHER',
}

export function errandItemTypeText(itemType: string | undefined): string {
  return itemType ? t(ERRAND_ITEM_TYPE_KEY[itemType] ?? itemType) : '—'
}

/**
 * 提现单状态文案。**必须走这里而不是在模板里直接 `t(KEY[state] ?? state)`**：
 * 模板里的 t 来自 `useI18n()`，vue-i18n 对非字符串 key 直接抛 INVALID_ARGUMENT，
 * 而 `undefined`（脏行/测试替身行）正是这种入参——视图会整片渲染失败。
 */
export function withdrawalStateText(
  state: AdminSchemas['AdminWithdrawalState'] | undefined,
): string {
  return state ? t(WITHDRAWAL_STATE_KEY[state] ?? state) : '—'
}

// ---------- 仲裁工作台（2026-11-28）：案件状态 / 裁决结论 / 交付方式 ----------

/** 仲裁案件状态值域（与契约 ArbitrationCaseState 逐字同序）：待裁决 / 待执行 / 已执行。 */
export const ARBITRATION_CASE_STATE_DOMAIN: readonly ArbitrationCaseState[] = [
  'FILED', 'RULED', 'EXECUTED',
]

const ARBITRATION_CASE_STATE_KEY: Record<ArbitrationCaseState, string> = {
  FILED: 'admin.v2.domain.arbitrationCaseState.FILED',
  RULED: 'admin.v2.domain.arbitrationCaseState.RULED',
  EXECUTED: 'admin.v2.domain.arbitrationCaseState.EXECUTED',
}

export function arbitrationCaseStateText(state: string | undefined): string {
  // 入参是契约宽化后的 string（来自响应体）：先查表，查不到就把原值原样显示，不编造译名。
  return state ? t(ARBITRATION_CASE_STATE_KEY[state as ArbitrationCaseState] ?? state) : '—'
}

export function arbitrationCaseStateTag(state: string | undefined): TagType {
  if (state === 'FILED') return 'warning'
  if (state === 'RULED') return 'primary'
  return 'info'
}

/** 裁决结论值域（与契约 ArbitrationRuling 逐字同序，顺序就是裁决面板的显示顺序）。 */
export const ARBITRATION_RULING_DOMAIN: readonly ArbitrationRuling[] = [
  'CONTINUE_PERFORMANCE', 'REFUND_FULL', 'REFUND_PARTIAL', 'RELEASE_ESCROW', 'DISMISS_CLAIM', 'MEDIATED',
]

const ARBITRATION_RULING_KEY: Record<ArbitrationRuling, string> = {
  CONTINUE_PERFORMANCE: 'admin.v2.domain.arbitrationRuling.CONTINUE_PERFORMANCE',
  REFUND_FULL: 'admin.v2.domain.arbitrationRuling.REFUND_FULL',
  REFUND_PARTIAL: 'admin.v2.domain.arbitrationRuling.REFUND_PARTIAL',
  RELEASE_ESCROW: 'admin.v2.domain.arbitrationRuling.RELEASE_ESCROW',
  DISMISS_CLAIM: 'admin.v2.domain.arbitrationRuling.DISMISS_CLAIM',
  MEDIATED: 'admin.v2.domain.arbitrationRuling.MEDIATED',
}

export function arbitrationRulingText(ruling: string | undefined): string {
  return ruling ? t(ARBITRATION_RULING_KEY[ruling as ArbitrationRuling] ?? ruling) : '—'
}

/**
 * 这次裁决/已裁决的案件会不会让钱移动：退给买家（全额/部分）或放款给卖家。
 * 会动钱的动作，裁决与执行都要过审批单与二次因子。入参放宽到 string：队列行/表单模型里
 * 结论可能是空串（未选）或脏值，按"不动钱"处理即可——服务端是终审。
 */
export function rulingMovesFunds(ruling: string | undefined | null): boolean {
  return ruling === 'REFUND_FULL' || ruling === 'REFUND_PARTIAL' || ruling === 'RELEASE_ESCROW'
}

/**
 * 二手订单的交付方式：发货时冻结进订单的 carrierCode，与契约 SecondhandShipRequest.deliveryMode 四格同源。
 * 业务口径只做前三格（校内自取 / 当面交付 / 校园跑腿代送）；EXPRESS 是历史保留，如实显示不隐藏。
 */
const DELIVERY_MODE_KEY: Record<string, string> = {
  CAMPUS_PICKUP: 'admin.v2.domain.deliveryMode.CAMPUS_PICKUP',
  IN_PERSON: 'admin.v2.domain.deliveryMode.IN_PERSON',
  ERRAND: 'admin.v2.domain.deliveryMode.ERRAND',
  EXPRESS: 'admin.v2.domain.deliveryMode.EXPRESS',
}

export function deliveryModeText(mode: string | undefined): string {
  return mode ? t(DELIVERY_MODE_KEY[mode] ?? mode) : '—'
}
