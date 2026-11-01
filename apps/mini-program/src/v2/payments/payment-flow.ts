import Taro from '@tarojs/taro'
import { getPayment, type PaymentOrder } from '../services/api/money'

/**
 * 支付意图 → 收银台 → 结果 的共享流程。
 *
 * 服务端建单是异步的：新单首响没有 `gatewayParams`，渠道任务完成后才随
 * `GET /payments/{id}` 下发。页面不能只看首响，否则用户永远看不到收银台；
 * 也不能每次点击都新建意图（担保业务会撞 live 单闸），所以按 `bizKey` 复用同一张支付单。
 */
export type PaymentStatus = PaymentOrder['status']
export type PaymentOutcome = 'paid' | 'cancelled' | 'pending' | 'intent-only'

export interface CashierParams {
  timeStamp: string
  nonceStr: string
  package: string
  signType: 'MD5' | 'HMAC-SHA256' | 'RSA'
  paySign: string
}

export interface PaymentIntentShape {
  paymentId: string
  status?: string
  channel?: string
  gatewayParams?: Record<string, string>
}

export interface PaymentFlowResult {
  outcome: PaymentOutcome
  paymentId: string
  order?: PaymentOrder
  reason?: string
}

export interface PaymentFlowOptions {
  bizKey: string
  createIntent: () => Promise<PaymentIntentShape>
  h5?: boolean
  timeoutMs?: number
  intervalMs?: number
  lookup?: (paymentId: string) => Promise<PaymentOrder>
  requestPayment?: (params: CashierParams) => Promise<void>
  sleep?: (ms: number) => Promise<void>
  now?: () => number
}

const intents = new Map<string, string>()

/** 测试与登出清理用；生产路径不调用。 */
export function resetPaymentFlowCache(): void {
  intents.clear()
}

const TERMINAL_FAILED = new Set(['FAILED', 'CLOSED', 'REFUNDED', 'PARTIAL_REFUNDED'])
const TERMINAL_SUCCESS = new Set(['SUCCEEDED', 'PAID'])

export function cashierParamsOf(params: Record<string, string> | undefined): CashierParams | null {
  if (!params?.timeStamp || !params.nonceStr || !params.package || !params.paySign) return null
  const signType = params.signType
  if (signType !== 'MD5' && signType !== 'HMAC-SHA256' && signType !== 'RSA') return null
  return {
    timeStamp: params.timeStamp,
    nonceStr: params.nonceStr,
    package: params.package,
    signType,
    paySign: params.paySign,
  }
}

function normalize(intent: PaymentIntentShape | PaymentOrder): PaymentIntentShape {
  const row = intent as unknown as {
    id?: string
    paymentId?: string
    status?: string
    state?: string
    channel?: string
    gatewayParams?: Record<string, string>
  }
  return {
    paymentId: row.paymentId ?? row.id ?? '',
    status: row.status ?? row.state,
    channel: row.channel,
    gatewayParams: row.gatewayParams,
  }
}

function isCancel(error: unknown): boolean {
  const message = error instanceof Error ? error.message : String(error)
  return /cancel|取消/i.test(message)
}

async function invokeCashier(
  params: CashierParams,
  options: PaymentFlowOptions,
): Promise<{ outcome: PaymentOutcome; reason?: string }> {
  try {
    const request = options.requestPayment
      ?? ((value: CashierParams) => Taro.requestPayment(value))
    await request(params)
    return { outcome: 'paid' }
  } catch (error) {
    if (isCancel(error)) {
      return {
        outcome: 'cancelled',
        reason: error instanceof Error ? error.message : 'cancelled',
      }
    }
    throw error
  }
}

export async function runPaymentFlow(options: PaymentFlowOptions): Promise<PaymentFlowResult> {
  const lookup = options.lookup ?? ((paymentId: string) => getPayment(paymentId, { skipCache: true }))
  const sleep = options.sleep ?? ((ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms)))
  const now = options.now ?? (() => Date.now())
  const timeoutMs = options.timeoutMs ?? 20_000
  const intervalMs = options.intervalMs ?? 800

  // 缓存只用于跳过建单：命中即查活单，查不到（不存在/已过期）删除缓存允许重建；
  // 之后不再读缓存变量，重建路径直接以 createIntent 的结果为准。
  const cachedId = intents.get(options.bizKey)
  let intent: PaymentIntentShape | null = null
  if (cachedId) {
    try {
      const cached = normalize(await lookup(cachedId))
      if (!TERMINAL_FAILED.has(cached.status ?? '') && !TERMINAL_SUCCESS.has(cached.status ?? '')) {
        intent = cached
      } else {
        intents.delete(options.bizKey)
      }
    } catch {
      // 支付单不存在/已过期：允许重新建单，避免用户被一张坏单永久卡住。
      intents.delete(options.bizKey)
    }
  }
  if (!intent) {
    intent = normalize(await options.createIntent())
    if (!intent.paymentId) throw new Error('支付意图缺少 paymentId')
    intents.set(options.bizKey, intent.paymentId)
  }
  const paymentId = intent.paymentId
  if (!paymentId) throw new Error('支付意图缺少 paymentId')

  if (TERMINAL_SUCCESS.has(intent.status ?? '')) {
    intents.delete(options.bizKey)
    return { outcome: 'paid', paymentId }
  }
  if (TERMINAL_FAILED.has(intent.status ?? '')) {
    intents.delete(options.bizKey)
    return { outcome: 'pending', paymentId, reason: intent.status }
  }
  if (options.h5) {
    return { outcome: 'intent-only', paymentId }
  }
  // 钱包渠道由站内余额扣减，不存在微信收银台；等待渠道参数只会把用户卡在轮询里。
  if (intent.channel === 'WALLET') {
    return { outcome: 'intent-only', paymentId, order: undefined }
  }

  const initialCashier = cashierParamsOf(intent.gatewayParams)
  if (initialCashier) {
    const invoked = await invokeCashier(initialCashier, options)
    return { outcome: invoked.outcome, paymentId, reason: invoked.reason }
  }
  // 参数在场但不完整/签名类型非法：不伪造调起，也不无限轮询；如实回落「意图已创建」。
  if (intent.gatewayParams && !initialCashier) {
    return { outcome: 'intent-only', paymentId }
  }

  const deadline = now() + timeoutMs
  let interval = intervalMs
  while (now() < deadline) {
    await sleep(interval)
    const order = await lookup(paymentId)
    const latest = normalize(order)
    if (TERMINAL_SUCCESS.has(latest.status ?? '')) {
      intents.delete(options.bizKey)
      return { outcome: 'paid', paymentId, order }
    }
    if (TERMINAL_FAILED.has(latest.status ?? '')) {
      intents.delete(options.bizKey)
      return { outcome: 'pending', paymentId, order, reason: latest.status }
    }
    const cashier = cashierParamsOf(latest.gatewayParams)
    if (cashier) {
      const invoked = await invokeCashier(cashier, options)
      return { outcome: invoked.outcome, paymentId, order, reason: invoked.reason }
    }
    interval = Math.min(Math.round(interval * 1.4), 3_000)
  }
  return { outcome: 'pending', paymentId }
}
