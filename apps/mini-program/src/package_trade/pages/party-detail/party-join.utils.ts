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
