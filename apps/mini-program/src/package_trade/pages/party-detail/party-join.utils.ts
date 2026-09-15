/**
 * 组局付费加入 — 纯逻辑工具（零 Taro/Vue 依赖，便于 vitest 覆盖）
 *
 * 后端契约（功能A: 组局付费真代收）:
 * - Party.price 语义 = 每人费用；price>0 时加入前必须存在该用户的 PAID 支付
 *   （PayRecord orderType=PARTY、relatedId=partyId，对齐 SIGNUP hasPaidRecord 模式）
 * - 下单: POST /v1/payment/create { bizType: 'PARTY', bizId: partyId }，金额服务端取组局 price
 * - 支付成功回调会代为占名额；前端轮询 PAID 后调 joinParty（补偿/幂等路径）
 */

/** 每人费用解析: price>0 返回数值费用，其余（null/undefined/负数/非数字）返回 0 = 免费组局 */
export function parsePerPersonFee(price: number | string | null | undefined): number {
  if (price === null || price === undefined) return 0
  const n = typeof price === 'string' ? parseFloat(price) : price
  if (!Number.isFinite(n) || n <= 0) return 0
  return n
}

/** 金额展示（两位小数，非法回退 0.00） */
export function formatYuan(price: number | string | null | undefined): string {
  const n = parsePerPersonFee(price)
  return n > 0 ? n.toFixed(2) : (0).toFixed(2)
}

/**
 * 支付状态判定（对齐后端 PayState 枚举与 services/api PAY_STATE 常量）:
 * PAID=1 已支付；REFUNDING=3 / REFUNDED=4 已进退款流程（视为未支付成功，停止轮询）
 */
export const PAY_STATE_PAID = 1
export const PAY_STATE_REFUNDING = 3
export const PAY_STATE_REFUNDED = 4

export function isPaidState(payState?: number): boolean {
  return payState === PAY_STATE_PAID
}

/** 退款态: 轮询时应立即终止（费用已退/退回，不可能再占名额） */
export function isRefundState(payState?: number): boolean {
  return payState === PAY_STATE_REFUNDING || payState === PAY_STATE_REFUNDED
}

/** 支付轮询节奏: 1.5s 间隔、最多 6 次（共 ~9s，覆盖回调典型延迟；超时引导稍后重试） */
export const PAY_POLL_INTERVAL_MS = 1500
export const PAY_POLL_MAX_TIMES = 6

/** 支付描述文案（服务端仅作记录，金额以服务端为准） */
export function buildPaymentDescription(title: string | undefined, fallback: string): string {
  const base = (title || '').trim() || fallback
  return base.length > 40 ? base.substring(0, 40) : base
}

/**
 * v8-r3 C 表 P0: 组局分享卡片标题 — 组局标题 + 时间摘要（"MM-DD HH:mm"），总长 ≤40 字。
 * 空标题回退「肥哥校园 · 组局」；超长在摘要前截断并以省略号收尾。
 */
export function buildPartyShareTitle(detail?: { title?: string; time?: string } | null): string {
  const MAX_LEN = 40
  // 后端 LocalDateTime 以 ISO "T" 分隔（"2026-01-01T12:00:00"）→ 摘要取 "01-01 12:00"
  const time = detail?.time ? String(detail.time).replace('T', ' ').slice(5, 16) : ''
  const suffix = time ? ` ${time}` : ''
  const title = (detail?.title || '').trim()
  const base = title ? `【组局】${title}` : '肥哥校园 · 组局'
  if (base.length + suffix.length <= MAX_LEN) return `${base}${suffix}`
  const keep = Math.max(MAX_LEN - suffix.length - 1, 1)
  return `${base.slice(0, keep)}…${suffix}`
}

/**
 * V5-R1-6: 在线收费支付方式判定 — 新发布页写入 '在线收费'，后端兼容 'ONLINE' 枚举值。
 * 存量旧文案（'AA制'/'到店AA'/'发起人请客'/空等）一律视为线下结算：
 * price 仅保留展示语义，不引导在线支付。
 */
export function isOnlineChargePayType(payType?: string | null): boolean {
  if (!payType) return false
  const pt = String(payType)
  return pt === 'ONLINE' || pt.includes('在线收费')
}

/** 是否"在线收费"组局（需先支付后加入）: 支付方式为在线收费 且 每人费用>0 */
export function isOnlinePaidParty(payType?: string | null, price?: number | string | null): boolean {
  return isOnlineChargePayType(payType) && parsePerPersonFee(price) > 0
}

/**
 * V5-R2-F1: 后端 ORDER_ALREADY_PAID(40002) 错误识别。
 * 已支付用户重试时 create 被服务端拒绝（"已支付过该组局报名费，请直接加入"/"订单已支付"），
 * 前端据此跳过 create 直接调 joinParty（后端 hasPaidRecord 兜底放行），打破 UI 死循环。
 */
export function isOrderAlreadyPaidError(err: unknown): boolean {
  if (!err || typeof err !== 'object') return false
  const e = err as { code?: number | string; message?: string }
  if (e.code !== undefined && Number(e.code) === 40002) return true
  return !!e.message && e.message.includes('已支付')
}
