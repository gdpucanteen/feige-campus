/**
 * V2 管理端视图共享格式化工具：金额（*Minor 整数运算）、时间截断、状态文案映射。
 * 只做展示格式化，不做任何业务裁决；全部为纯函数以便单测。
 */
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

/** el-tag 的 type 取值（含 primary：Element Plus 允许，用于"进行中"这类中性偏正的状态）。 */
export type TagType = 'success' | 'warning' | 'info' | 'danger' | 'primary'

/** `*Minor` 整数（分）→ 展示字符串；负数（冲正）保留符号，禁止浮点参与金额。 */
export function formatMoneyMinor(amountMinor: number, currency = 'CNY'): string {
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
const CONTENT_STATE_TEXT: Record<string, string> = {
  DRAFT: '草稿',
  UNDER_REVIEW: '待审核',
  PUBLISHED: '已发布',
  HIDDEN: '已下架',
  DELETED: '已删除',
  ARCHIVED: '已归档',
  // 公开读路径折叠后的词汇（小程序/详情接口走这一套）
  PENDING_REVIEW: '待审核',
  FOLDED: '已折叠',
  REMOVED: '已移除',
}

export function contentStateText(state: string | undefined): string {
  return state ? CONTENT_STATE_TEXT[state] ?? state : '—'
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

/**
 * "发布类"状态文案：一张表服务四张不同的列（announcement / activity / page_template / board）。
 * 四列的真值域不一样（契约里是四枚独立枚举），所以这里取并集；关键约束是
 * <b>只登记服务端真写得出的值</b>——`OFFLINE` 就是历史遗留的一个编造值：
 * 公告到期写 EXPIRED、主动撤回写 WITHDRAWN，全仓没有任何一处写 OFFLINE。
 */
const RELEASE_STATE_TEXT: Record<string, string> = {
  DRAFT: '草稿',
  PUBLISHED: '已发布',
  OFFLINE: '已下线',
  ROLLED_BACK: '已回滚',
  // announcement.state
  EXPIRED: '已到期',
  WITHDRAWN: '已撤回',
  // activity.state（V7 列声明域；活动当前无写入用例）
  OPEN: '进行中',
  FULL: '已满员',
  CLOSED: '已结束',
  CANCELLED: '已取消',
  SETTLED: '已结算',
  // page_template.state
  ARCHIVED: '已归档',
  // board：active 位推导
  ACTIVE: '启用',
  INACTIVE: '停用',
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

/**
 * 键集由契约钉死：`AdminContentKind` 少一格这里就编译不过，多一格也一样（对象字面量的多余键是错）。
 * 这一格曾经是抄公开 `ContentKind` 的八格，于是"五格永远不命中的翻译 + 三格没翻译的英文原文"同时存在。
 */
const CONTENT_KIND_TEXT: Record<AdminSchemas['AdminContentKind'], string> = {
  POST: '图文',
  LOST_AND_FOUND: '失物招领',
  REPOST: '转发',
  POLL: '投票',
  ANNOUNCEMENT: '校方公告',
  DRAFT: '草稿',
}

export function contentKindText(kind: string | undefined): string {
  // 仍保留"陌生值直出"：闸门在服务端管得到的是管理端那一条响应，页面拿到契约外的串
  // 说明有一侧说谎了——这时候看见原文比看见空白更有用（空白会被读成"这一格没填"）。
  return kind ? (CONTENT_KIND_TEXT as Record<string, string>)[kind] ?? kind : '—'
}

/**
 * 订单状态：两台状态机共用一列（`secondhand_order.order_state` ⋃ `errand_order.order_state`），
 * 值域 = {@code AdminOrderState}（TradeOrderState ⋃ ErrandOrderState，二手在前）。
 * 退款与结算<b>不在这一列</b>：它们各有自己的列（payment_state 与 settlement_state），
 * 所以原先这里的 PAYING、AWAITING_ACCEPT、REFUND_REQUESTED、REFUNDING、REFUNDED、SETTLED
 * 六格是 V1 遗留的编造值——
 * 按它们筛服务端会返回空集，按它们显示会把不存在的状态说成事实。未登记的原文直出。
 */
const ORDER_STATE_TEXT: Record<string, string> = {
  // 二手
  CREATED: '待支付',
  RESERVED: '已占单',
  PAID: '已支付',
  SHIPPED: '已发货',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
  CLOSED: '已关闭',
  // 跑腿 V4（PAID/CANCELLED/CREATED 与二手同名；完成态一分为三，DELIVERED/EXPIRED 已废弃）
  ACCEPTED: '已接单',
  PICKED_UP: '已取货',
  DELIVERED_AWAITING_CONFIRMATION: '待确认收货',
  COMPLETED_MANUAL: '骑手收货码完成',
  COMPLETED_AUTO: '系统自动完结',
  COMPLETED_ADMIN: '管理员人工完结',
  DISPUTED: '异议处理中',
  POST_COMPLETION_DISPUTE: '售后处理中',
}

export function orderStateText(state: string | undefined): string {
  return state ? ORDER_STATE_TEXT[state] ?? state : '—'
}

/** 颜色跟着 ORDER_STATE_TEXT 的真值域走（理由同那张表）。 */
const ORDER_STATE_TAG: Record<string, TagType> = {
  CREATED: 'info',
  RESERVED: 'warning',
  PAID: 'success',
  SHIPPED: 'primary',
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
const RATING_STATE_TEXT: Record<string, string> = {
  PUBLISHED: '已发布',
  HIDDEN: '已隐藏',
  DELETED: '已删除',
}

export function ratingStateText(state: string | undefined): string {
  return state ? RATING_STATE_TEXT[state] ?? state : '—'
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
 * （契约 `FeedbackReplyRequest.state` = IN_PROGRESS/RESOLVED/REJECTED），只在弹窗标题里用到，
 * 绝不会出现在列表行上——服务端把 RESOLVED 与 REJECTED 收敛成同一个 CLOSED（能力登记表那条就是它）。
 */
const FEEDBACK_STATE_TEXT: Record<string, string> = {
  OPEN: '待处理',
  HANDLING: '处理中',
  CLOSED: '已结单',
  // 下面三格是**动作入参**的词汇，且给的是它落库之后那一格的中文：受理后行上就是 HANDLING，
  // 结单后就是 CLOSED —— 不给 RESOLVED/REJECTED 编两种说法，服务端把两者收敛成了同一个事实。
  IN_PROGRESS: '处理中',
  RESOLVED: '已结单',
  REJECTED: '已结单',
}

export function feedbackStateText(state: string | undefined): string {
  return state ? FEEDBACK_STATE_TEXT[state] ?? state : '—'
}

const FEEDBACK_STATE_TAG: Record<string, TagType> = {
  OPEN: 'warning',
  HANDLING: 'primary',
  CLOSED: 'success',
  // 下面三格是动作入参词汇，行上不会出现（见 FEEDBACK_STATE_TEXT 的说明）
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
 * {@code CONTENT_KIND_TEXT} 的键集必须逐字等于它，少一格就是审核台上的一串英文原文）。
 * 类型钉来自契约的 AdminContentKind，所以这一份抄本不会与契约各说各话。
 */
export const ADMIN_CONTENT_KIND_DOMAIN: readonly AdminSchemas['AdminContentKind'][] = [
  'POST', 'LOST_AND_FOUND', 'REPOST', 'POLL', 'ANNOUNCEMENT', 'DRAFT',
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
export const ORDER_STATE_DOMAIN: readonly AdminSchemas['AdminOrderState'][] = [
  'CREATED', 'RESERVED', 'PAID', 'SHIPPED', 'COMPLETED', 'CANCELLED', 'CLOSED',
  'UNPAID', 'ACCEPTED', 'PICKED_UP', 'DELIVERED_AWAITING_CONFIRMATION',
  'COMPLETED_MANUAL', 'COMPLETED_AUTO', 'COMPLETED_ADMIN', 'DISPUTED', 'POST_COMPLETION_DISPUTE',
]

/** SLA 任务类型（V4 第四批，契约 ErrandSlaTaskKind）。 */
export const ERRAND_SLA_KIND_DOMAIN: readonly AdminSchemas['ErrandSlaTaskKind'][] = [
  'ACCEPT_OVERDUE', 'AUTO_COMPLETE_BLOCK', 'LOCATION_STALE', 'RECEIPT_LOCKED', 'DISPUTE_IDLE', 'CUSTOM',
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
  'SECONDHAND', 'ERRAND',
]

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

/* ------------------------------------------------------------------ 跑腿工作台（V4 第二批） */

/** 跑腿这台状态机的真值域（契约 `ErrandOrderState`，逐字同序）：AdminOrderState 的真子集，
 *  工作台的下拉只提供跑腿写得出的值——照抄两台机器的并集会让"选了另一台机器的状态"
 *  变成一个诚实的空页，不如一开始就不提供那个选项。 */
export const ERRAND_STATE_DOMAIN: readonly AdminSchemas['AdminOrderState'][] = [
  'UNPAID', 'PAID', 'ACCEPTED', 'PICKED_UP', 'DELIVERED_AWAITING_CONFIRMATION',
  'COMPLETED_MANUAL', 'COMPLETED_AUTO', 'COMPLETED_ADMIN', 'CANCELLED', 'DISPUTED',
  'POST_COMPLETION_DISPUTE',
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

/** 机审结论文案：PASS 是服务端自动结案（不进队列），REVIEW 疑似待复核，BLOCK 命中需高权限放行。 */
const MODERATION_MACHINE_DECISION_TEXT: Record<string, string> = {
  PASS: '机审自动结案',
  REVIEW: '疑似待复核',
  BLOCK: '机审命中',
}

export function machineDecisionText(decision: string | undefined): string {
  return decision ? MODERATION_MACHINE_DECISION_TEXT[decision] ?? decision : '—'
}

/** 媒体对象审核态文案（契约 {@code AdminMediaAuditUrl.moderationState}，四格同序）。 */
const MEDIA_MODERATION_STATE_TEXT: Record<string, string> = {
  PENDING_UPLOAD: '待上传',
  PENDING: '待审核',
  APPROVED: '已通过',
  REJECTED: '已驳回',
}

export function mediaModerationStateText(state: string | undefined): string {
  return state ? MEDIA_MODERATION_STATE_TEXT[state] ?? state : '—'
}

/**
 * 完成方式的文案直接取契约描述里的中文（RIDER_RECEIPT_CODE 骑手提交收货码完成；
 * SYSTEM_AUTO_CONFIRM 到期自动完结；ADMIN_MANUAL 管理员人工完结）。
 * 三种完成可区分是硬要求：完成态一分为三后，"怎么完成的"本身就是处置事实。
 */
const ERRAND_COMPLETION_METHOD_TEXT: Record<string, string> = {
  RIDER_RECEIPT_CODE: '骑手收货码完成',
  SYSTEM_AUTO_CONFIRM: '系统自动完结',
  ADMIN_MANUAL: '管理员人工完结',
}

export function completionMethodText(method: string | undefined): string {
  return method ? ERRAND_COMPLETION_METHOD_TEXT[method] ?? method : '—'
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

const ERRAND_BLOCK_REASON_TEXT: Record<string, string> = {
  NONE: '无阻断',
  HIGH_RISK: '高风险',
  EVIDENCE_INCOMPLETE: '证据不全',
  LOCATION_ANOMALY: '轨迹异常',
  USER_DISPUTE: '用户争议',
  REFUND_PENDING: '退款待处理',
  ARBITRATION_PENDING: '仲裁待处理',
  LOST_OR_DAMAGED: '货损待处理',
  RESPONSIBILITY_UNRESOLVED: '责任未定',
  CONTACT_FAILURE: '联系失败',
  MANUAL_HOLD: '人工搁置',
}

export function blockReasonText(reason: string | undefined): string {
  return reason ? ERRAND_BLOCK_REASON_TEXT[reason] ?? reason : '—'
}

/** NONE 之外一律标红：非 NONE 就在救援队列里，这是工作台的"要人管"信号，不给中间色。 */
export function blockReasonTag(reason: string | undefined): TagType {
  return reason === 'NONE' ? 'info' : 'danger'
}

const ERRAND_RISK_LEVEL_TEXT: Record<string, string> = {
  LOW: '低风险',
  MEDIUM: '中风险',
  HIGH: '高风险',
  CRITICAL: '严重风险',
}

export function riskLevelText(level: string | undefined): string {
  return level ? ERRAND_RISK_LEVEL_TEXT[level] ?? level : '—'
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
const ERRAND_DISPUTE_STATUS_TEXT: Record<string, string> = {
  NONE: '无争议',
  OPEN: '争议中',
  RESOLVED: '争议已裁决',
  REJECTED: '异议已驳回',
}

export function disputeStatusText(status: string | undefined): string {
  return status ? ERRAND_DISPUTE_STATUS_TEXT[status] ?? status : '—'
}

export function disputeStatusTag(status: string | undefined): TagType {
  if (status === 'OPEN') return 'danger'
  if (status === 'RESOLVED' || status === 'REJECTED') return 'info'
  return 'info'
}

/** 关单方式（closeKind，仅 CANCELLED 态携带）：随事实出现，缺省不补。 */
const ERRAND_CLOSE_KIND_TEXT: Record<string, string> = {
  USER_CANCEL: '用户取消',
  ADMIN_CANCEL: '管理员取消',
  EXPIRED_NO_PAYMENT: '超时未支付',
  EXPIRED_NO_RIDER: '超时无人接单',
  RIDER_DEFAULT: '骑手违约',
}

export function closeKindText(kind: string | undefined): string {
  return kind ? ERRAND_CLOSE_KIND_TEXT[kind] ?? kind : '—'
}

const ERRAND_EVIDENCE_STAGE_TEXT: Record<string, string> = {
  PICKUP: '取货阶段',
  DELIVERY: '送达阶段',
}

export function evidenceStageText(stage: string | undefined): string {
  return stage ? ERRAND_EVIDENCE_STAGE_TEXT[stage] ?? stage : '—'
}

/** 阶段证据状态（契约 ErrandEvidenceStatus，逐字同序）：MISSING 是"策略要求但从未提交"，不是"还没传"。 */
const ERRAND_EVIDENCE_STATUS_TEXT: Record<string, string> = {
  PENDING: '待核验',
  ACCEPTED: '合格',
  REJECTED: '已驳回',
  MISSING: '未提交',
  EXPIRED: '已过保留期',
}

export function evidenceStatusText(status: string | undefined): string {
  return status ? ERRAND_EVIDENCE_STATUS_TEXT[status] ?? status : '—'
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
const ERRAND_LOCATION_STATUS_TEXT: Record<string, string> = {
  CONSENT_REQUIRED: '未同意定位',
  ACTIVE: '正常',
  STALE: '长期未更新',
  JUMP_DETECTED: '跳点异常',
  NETWORK_UNAVAILABLE: '网络不可用',
  STOPPED: '已停止上报',
}

export function locationStatusText(status: string | undefined): string {
  return status ? ERRAND_LOCATION_STATUS_TEXT[status] ?? status : '—'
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
  if (millis <= 0) return '已到期'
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
  if (days > 0) return `${days}天${hours}小时`
  if (hours > 0) return `${hours}小时${minutes}分`
  if (minutes > 0) return `${minutes}分钟`
  return '不足1分钟'
}

/* ------------------------------------------------------------------ 提现队列（V77 裁决台） */

/**
 * 提现单状态（契约 AdminWithdrawalState，逐字同序）：settlement_record.state 的 WITHDRAWAL 子集。
 * 这份抄本被 scripts/v2/check-contract-sync.mjs 的 F 段对账——契约改值/改序 ⇒ 闸门红，
 * 页面照它渲染下拉与状态列，不会各说各话。
 */
export const WITHDRAWAL_STATE_DOMAIN: readonly AdminSchemas['AdminWithdrawalState'][] = [
  'PENDING', 'SETTLED', 'FAILED', 'REVERSED',
]

/**
 * 提现单状态中文标签：下拉与状态列共用一张表（键集由 WITHDRAWAL_STATE_DOMAIN 的类型钉住）。
 * FAILED 在管理端队列里的语义就是"驳回"（解冻回可用余额，不出款）；REVERSED 是出款后的红冲。
 */
export const WITHDRAWAL_STATE_LABEL: Record<AdminSchemas['AdminWithdrawalState'], string> = {
  PENDING: '待处理',
  SETTLED: '已放款',
  FAILED: '已驳回',
  REVERSED: '已红冲',
}

/**
 * V74 物品类型中文标签（契约 ErrandItemType，逐字同序）：跑腿处置详情的物品类型格共用。
 */
export const ERRAND_ITEM_TYPE_LABEL: Record<string, string> = {
  CATERING: '餐饮外卖',
  DOCUMENT: '文件',
  FRESH: '生鲜',
  CAKE: '蛋糕',
  FLOWER: '鲜花',
  DIGITAL: '数码',
  CLOTHING: '服饰',
  EXPRESS: '帮取快递',
  OTHER: '其他',
}

export function errandItemTypeText(itemType: string | undefined): string {
  return itemType ? ERRAND_ITEM_TYPE_LABEL[itemType] ?? itemType : '—'
}
