/**
 * 二手订单展示词表（2026-11-11）。
 *
 * 只做「枚举值 → 既有 i18n 键」的映射，不复制任何文案：
 * - 状态键与原生页 `STATE_LABELS` 同源（`mini.enums.data.*`）；
 * - 交付方式复用原生发货表单的四个键（`mini.tpl.*`）；
 * - 仲裁态用 `mini.secondhandOrder.*` 三条新键（原生页此前不展示该字段）。
 *
 * 原生 `pages-trade/secondhand-order/index.vue` 与低代码 `secondhand-order-card` 共用本文件，
 * 页内不再保留 `STATE_LABELS` / `LISTING_STATE_LABELS` / `DELIVERY_MODE_LABELS` 三份 Record。
 */
type Translate = (key: string, params?: Record<string, string | number>) => string

export const SECONDHAND_LISTING_STATE_KEYS: Readonly<Record<string, string>> = {
  DRAFT: 'mini.enums.data.draft',
  REVIEWING: 'mini.common.pendingReview',
  ON_SALE: 'mini.enums.data.on-sale',
  LOCKED: 'mini.enums.data.in-trade',
  SOLD: 'mini.enums.data.sold',
  REMOVED: 'mini.enums.data.removed',
  REJECTED: 'mini.enums.data.review-rejected',
}

export const SECONDHAND_ORDER_STATE_KEYS: Readonly<Record<string, string>> = {
  CREATED: 'mini.enums.data.created',
  AWAITING_PAYMENT: 'mini.enums.data.awaiting-payment',
  PAID: 'mini.enums.data.paid',
  SHIPPED: 'mini.enums.data.shipped',
  CONFIRMED: 'mini.enums.data.confirmed',
  REFUND_REQUESTED: 'mini.enums.data.refunding',
  REFUNDED: 'mini.enums.data.refunded',
  COMPLETED: 'mini.enums.data.completed',
  CLOSED: 'mini.enums.data.closed-2',
}

export const SECONDHAND_DELIVERY_KEYS: Readonly<Record<string, string>> = {
  CAMPUS_PICKUP: 'mini.tpl.campus-pickup',
  EXPRESS: 'mini.tpl.delivery',
  IN_PERSON: 'mini.tpl.in-person',
  ERRAND: 'mini.tpl.ship-mode-errand',
}

export const SECONDHAND_ARBITRATION_KEYS: Readonly<Record<string, string>> = {
  OPEN: 'mini.secondhandOrder.arbitrationOpen',
  RESOLVED: 'mini.secondhandOrder.arbitrationResolved',
  REJECTED: 'mini.secondhandOrder.arbitrationRejected',
}

/**
 * 到账期文案（V179，行业对齐）：货款已在卖家账户但未到解冻时刻 → "货款到账期至某时（期满可提现）"；
 * 已过点但后台还没解冻 → "已到账期，待解冻后可提现"；缺失/脏值返回空串，调用方不展示也不猜时间。
 *
 * <p>原生订单页与低代码订单卡共用这一份判断，`now` 可注入以便测试"已过点"那一档。
 */
export function payoutHoldTextOf(
  value: unknown,
  t: Translate,
  formatTime: (iso: string) => string,
  now: number = Date.now(),
): string {
  const iso = typeof value === 'string' ? value.trim() : ''
  if (!iso) return ''
  const at = new Date(iso)
  if (Number.isNaN(at.getTime())) return ''
  return at.getTime() > now
    ? t('mini.secondhandOrder.payoutHoldUntil', { time: formatTime(iso) })
    : t('mini.secondhandOrder.payoutHoldOver')
}

/** 未知枚举值原样返回（不吞、不猜），由调用方决定是否展示。 */
export function secondhandLabelOf(
  table: Readonly<Record<string, string>>,
  code: string,
  t: Translate,
): string {
  const key = table[code]
  return key ? t(key) : ''
}

/**
 * 仲裁举证截止文案（V183）：举证时长是校园后台可配的（1~168 小时，默认 48），
 * 立案那一刻算死并随案件落库——事后改配置不回改已开案件，所以这里只播报服务端给的那个时刻。
 *
 * <p>`evidenceDeadline` 缺席 = 这单现在没有开放中的案子（服务端只对 arbitrationState=OPEN 下发），
 * 这时返回空串、调用方不展示：不给当事人一个早已过去的"倒计时"。
 */
export function evidenceDeadlineTextOf(
  value: unknown,
  t: Translate,
  formatTime: (iso: string) => string,
): string {
  const iso = typeof value === 'string' ? value.trim() : ''
  if (!iso) return ''
  if (Number.isNaN(new Date(iso).getTime())) return ''
  return t('mini.secondhandOrder.evidenceDeadline', { time: formatTime(iso) })
}

/**
 * 付款截止文案（V184）：窗口是校园后台可配的（{@code commerce.trade.paymentWindowMinutes}，默认 30 分钟），
 * 截止时刻由服务端按当前配置算出来下发——客户端只播报，不自己加分钟数。
 *
 * <p>缺席 = 后台设成"不自动关单"，这时返回空串、调用方不展示：不给买家一个到点也不会发生任何事的倒计时。
 */
export function paymentDeadlineTextOf(
  value: unknown,
  t: Translate,
  formatTime: (iso: string) => string,
): string {
  const iso = typeof value === 'string' ? value.trim() : ''
  if (!iso) return ''
  if (Number.isNaN(new Date(iso).getTime())) return ''
  return t('mini.secondhandOrder.paymentDeadline', { time: formatTime(iso) })
}

/**
 * 发货截止文案：窗口是后台可配的（{@code commerce.trade.shipDeadlineHours}，默认 72 小时）。
 * 缺席 = 后台设成 0（不自动关单），返回空串、调用方不展示。
 */
export function shipmentDeadlineTextOf(
  value: unknown,
  t: Translate,
  formatTime: (iso: string) => string,
): string {
  const iso = typeof value === 'string' ? value.trim() : ''
  if (!iso) return ''
  if (Number.isNaN(new Date(iso).getTime())) return ''
  return t('mini.secondhandOrder.shipmentDeadline', { time: formatTime(iso) })
}

/**
 * 兜底放款截止文案（V183 的"兜底放款等待"外显）：确认收货后钱还压在担保里，
 * 卖家最迟何时会被系统自动放款（{@code receivedAt + 后台配置天数}，默认 7 天）。
 *
 * <p>缺席 = 已放款 / 退款在途 / 结算已提交，这时返回空串、调用方不展示——
 * 不给卖家一个"并不存在放款动作"的时刻。这是**预计**时刻：卖家手动点"放款"可以更早拿到钱。
 */
export function autoReleaseTextOf(
  value: unknown,
  t: Translate,
  formatTime: (iso: string) => string,
): string {
  const iso = typeof value === 'string' ? value.trim() : ''
  if (!iso) return ''
  if (Number.isNaN(new Date(iso).getTime())) return ''
  return t('mini.secondhandOrder.autoReleaseBefore', { time: formatTime(iso) })
}

/**
 * 评价截止文案（2026-11-14）：订单完结后后台配置的评价窗口（{@code commerce.trade.ratingWindowDays}，
 * 默认 15 天，0=不设限）走完就不能再评，端点会直接拒绝。
 *
 * <p>缺席两种含义：还没完结，或运营把窗口设成 0（不设限）。两者都不该给当事人一个"倒计时"，
 * 因此返回空串、调用方不展示；有值时才提示"可在何时前完成评价"。
 */
export function ratingDeadlineTextOf(
  value: unknown,
  t: Translate,
  formatTime: (iso: string) => string,
): string {
  const iso = typeof value === 'string' ? value.trim() : ''
  if (!iso) return ''
  if (Number.isNaN(new Date(iso).getTime())) return ''
  return t('mini.secondhandOrder.ratingDeadline', { time: formatTime(iso) })
}
