import { currentIdentityGeneration, generateIdempotencyKey, V2ApiError } from '../services/api/client'
import { me } from '../services/api/identity'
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
export type PaymentOutcome = 'paid' | 'cancelled' | 'pending' | 'intent-only' | 'refunded' | 'partial-refunded' | 'closed'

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

export interface PaymentFlowOptions<B = undefined> {
  bizKey: string
  body?: B
  repeatPurchase?: boolean
  resume?: boolean
  knownPaymentId?: string
  createIntent?: (key: string, body: B) => Promise<PaymentIntentShape>
  h5?: boolean
  timeoutMs?: number
  intervalMs?: number
  lookup?: (paymentId: string) => Promise<PaymentOrder>
  requestPayment?: (params: CashierParams) => Promise<void>
  sleep?: (ms: number) => Promise<void>
  now?: () => number
}

interface Attempt<B> {
  key: string
  body?: B
  paymentId?: string
  status?: string
  updated?: number
  invoked?: boolean
}
const flights = new Map<string, {
  task: Promise<PaymentFlowResult>
  join: (options: PaymentFlowOptions<unknown>) => Promise<PaymentFlowResult>
}>()
export function resetPaymentFlowCache(): void { flights.clear() }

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
  const message = error && typeof error === 'object' && 'errMsg' in error ? String(error.errMsg) : error instanceof Error ? error.message : String(error)
  return /cancel|取消/i.test(message)
}

const STORAGE_PREFIX = 'v2.payment.'

/** 查当前登录账号在本页留下的尝试。调用方可在恢复时查单或提示继续原提交。 */
export async function paymentAttempts(domain: string) {
  const slots = Taro.getStorageInfoSync?.().keys ?? []
  const items: Array<{ bizKey: string; paymentId?: string; updated: number; pending: boolean }> = []
  const signupPrefix = 'v2.signup.'
  if (!slots.some(key => key.startsWith(STORAGE_PREFIX) || (domain === 'activity' && key.startsWith(signupPrefix)))) return items
  const generation = currentIdentityGeneration()
  const viewer = await me({ skipCache: true })
  if (generation !== currentIdentityGeneration()) return items
  for (const slot of slots) {
    if (!slot.startsWith(STORAGE_PREFIX)) continue
    const [user, tenant, bizKey] = JSON.parse(slot.slice(STORAGE_PREFIX.length))
    if (viewer.userId !== user || viewer.tenantId !== tenant || !bizKey.startsWith(domain + ':')) continue
    const item = JSON.parse(Taro.getStorageSync(slot))
    const pending = !['SUCCEEDED', 'PAID', 'FAILED', 'CLOSED', 'REFUNDED', 'PARTIAL_REFUNDED'].includes(item.status)
    items.push({ bizKey, paymentId: item.paymentId, updated: item.updated, pending })
  }
  if (domain === 'activity') {
    for (const slot of slots.filter(key => key.startsWith(signupPrefix))) {
      const [user, tenant] = JSON.parse(slot.slice(signupPrefix.length))
      if (user !== viewer.userId || tenant !== viewer.tenantId) continue
      const signup = JSON.parse(Taro.getStorageSync(slot))
      if (!signup.signupId || !signup.paymentId) continue
      const bizKey = `activity:${signup.signupId}:${signup.paymentId}`
      if (!items.some(row => row.bizKey === bizKey)) items.push({ bizKey, paymentId: signup.paymentId, updated: signup.updated ?? 0, pending: true })
    }
  }
  return items.sort((a, b) => Number(b.pending) - Number(a.pending) || b.updated - a.updated)
}

export async function signupPaymentScope() {
  const generation = currentIdentityGeneration()
  const viewer = await me({ skipCache: true })
  const guard = () => {
    if (generation !== currentIdentityGeneration() || !viewer.userId || !viewer.tenantId) throw new Error('Payment session changed')
  }
  guard()
  const slot = (activityId: string) => 'v2.signup.' + JSON.stringify([viewer.userId, viewer.tenantId, activityId])
  // Freeze the observations before any async signup query. Another scope may
  // replace an attempt while this query is in flight, even in the same session.
  const observed = new Map<string, unknown>()
  for (const key of Taro.getStorageInfoSync?.().keys ?? []) {
    if (key.startsWith('v2.signup.')) observed.set(key, Taro.getStorageSync(key))
  }
  function unchanged(activityId: string) {
    guard()
    return (Taro.getStorageSync(slot(activityId)) || undefined) === (observed.get(slot(activityId)) || undefined)
  }
  function save(activityId: string, row: object) {
    guard()
    const raw = JSON.stringify(row)
    Taro.setStorageSync(slot(activityId), raw)
    observed.set(slot(activityId), raw)
  }
  function read(activityId: string) {
    guard()
    const raw = Taro.getStorageSync(slot(activityId))
    if (!raw) return
    const row = JSON.parse(raw)
    if (row.activityId !== activityId || !row.key) throw new Error('Invalid signup attempt')
    return row
  }
  function bind(activityId: string, signupId: string, paymentId?: string, originalKey?: string) {
    const row = read(activityId)
    // A receipt belongs to the POST's key. Queries are observations and must
    // still match their original snapshot. Neither can resurrect retired payments.
    if (originalKey ? row?.key !== originalKey : !unchanged(activityId)) return false
    if (paymentId && row?.supersededPaymentIds?.includes(paymentId)) return false
    if (!paymentId) return true
    const attempt = row ?? { activityId, key: generateIdempotencyKey() }
    save(activityId, { ...attempt, signupId, paymentId, updated: Date.now(), revision: (attempt.revision ?? 0) + 1 })
    return true
  }
  return { read, bind, prepare(activityId: string, priorState?: string) {
    if (!unchanged(activityId)) throw new Error('Signup attempt changed')
    let attempt = read(activityId)
    const uncertain = !!attempt && !attempt.signupId
    if (!attempt || (attempt.signupId && (priorState === 'CANCELLED' || priorState === 'EXPIRED'))) {
      const supersededPaymentIds = [...new Set<string>([
        ...(attempt?.supersededPaymentIds ?? []), ...(attempt?.paymentId ? [attempt.paymentId] : []),
      ])]
      attempt = { key: generateIdempotencyKey(), activityId, supersededPaymentIds }
      save(activityId, attempt)
    }
    const key = attempt.key as string
    return {
      confirmRetry: uncertain && (priorState === 'CANCELLED' || priorState === 'EXPIRED'),
      key, activityId,
      remember: (signupId: string, paymentId?: string) => bind(activityId, signupId, paymentId, key),
    }
  } }
}

export async function preparePaidSignup(activityId: string, priorState?: string) {
  return (await signupPaymentScope()).prepare(activityId, priorState)
}

/** 页面前台恢复只读原单，不发起支付。 */
export async function recoverLatestPayment(domain: string) {
  const generation = currentIdentityGeneration()
  const attempts = await paymentAttempts(domain)
  // 明确拒绝且未创建支付单的尝试没有可查询的支付，不能恢复成“支付中”。
  // 无结果的网络请求仍pending；已有paymentId即使曾失败也继续查询原单。
  const attempt = attempts.find(row => row.paymentId || row.pending)
  if (!attempt || generation !== currentIdentityGeneration()) return
  let outcome: PaymentOutcome = 'pending'
  if (attempt.paymentId) {
    const receipt = await runPaymentFlow({ bizKey: attempt.bizKey, knownPaymentId: attempt.paymentId, resume: true }).catch(() => undefined)
    if (generation !== currentIdentityGeneration()) return
    outcome = receipt?.outcome ?? 'pending'
  }
  return { ...attempt, outcome, pendingAttempts: attempts.filter(row => row.pending) }
}

export function paymentOutcomeText(outcome: PaymentOutcome, t: (key: string) => string): string {
  switch (outcome) {
    case 'paid': return t('mini.payments.status.succeeded')
    case 'refunded': return t('mini.payments.status.refunded')
    case 'partial-refunded': return t('mini.payments.status.partialRefunded')
    case 'closed': return t('mini.payments.status.closed')
    case 'cancelled': return t('mini.campus.paymentCancelled')
    default: return t('mini.payments.status.paying')
  }
}

export function runPaymentFlow<B>(options: PaymentFlowOptions<B>): Promise<PaymentFlowResult> {
  const generation = currentIdentityGeneration()
  const flightKey = JSON.stringify([generation, options.bizKey])
  const existing = flights.get(flightKey)
  if (existing) {
    return existing.join(options as PaymentFlowOptions<unknown>)
  }
  let active = options.resume ? undefined : options
  let initialStatus: string | undefined
  let nextPurchase: Promise<PaymentFlowResult> | undefined
  const guard = () => {
    if (generation !== currentIdentityGeneration()) throw new Error('Payment session changed')
  }
  const task = execute(options, guard, () => active, status => { initialStatus = status }).finally(() => {
    if (flights.get(flightKey)?.task === task) flights.delete(flightKey)
  })
  flights.set(flightKey, {
    task,
    join(next) {
      if (next.resume) return task
      active = next as PaymentFlowOptions<B>
      if (!options.resume || !next.repeatPurchase) return task
      // A click while reading an already completed purchase belongs to a new purchase.
      nextPurchase ??= task.then(result => {
        guard()
        if (['PAID', 'SUCCEEDED'].includes(initialStatus ?? '') && result.outcome === 'paid') {
          return runPaymentFlow(next)
        }
        return result
      })
      return nextPurchase
    },
  })
  return task
}

async function execute<B>(options: PaymentFlowOptions<B>, guard: () => void, active: () => PaymentFlowOptions<B> | undefined, didRead: (status?: string) => void): Promise<PaymentFlowResult> {
  const viewer = await me({ skipCache: true })
  guard()
  if (!viewer.userId || !viewer.tenantId) throw new Error('Missing payment identity')
  const slot = STORAGE_PREFIX + JSON.stringify([viewer.userId, viewer.tenantId, options.bizKey])
  const raw = Taro.getStorageSync(slot)
  let attempt: Attempt<B> = raw ? JSON.parse(raw) : undefined
  if (raw && !attempt?.key) throw new Error('Invalid payment attempt')
  const save = () => {
    guard()
    attempt.updated = Date.now()
    Taro.setStorageSync(slot, JSON.stringify(attempt))
  }
  const lookup = options.lookup ?? ((id: string) => getPayment(id, { skipCache: true }))
  if (options.knownPaymentId && attempt?.paymentId && options.knownPaymentId !== attempt.paymentId) throw new Error('Payment reference changed')
  didRead(attempt?.status)
  const retryClosed = ['CLOSED', 'FAILED'].includes(attempt?.status ?? '')
  const newPurchase = options.repeatPurchase && ['SUCCEEDED', 'PAID'].includes(attempt?.status ?? '')
  if (!attempt || (!options.resume && (retryClosed || newPurchase))) {
    if (options.resume && !attempt && !options.knownPaymentId) throw new Error('No payment attempt')
    if (attempt) {
      const archived = 'v2.purchase.' + JSON.stringify([viewer.userId, viewer.tenantId, options.bizKey, attempt.key])
      Taro.setStorageSync(archived, JSON.stringify(attempt))
    }
    attempt = { key: generateIdempotencyKey(), body: options.body === undefined ? undefined : JSON.parse(JSON.stringify(options.body)), paymentId: options.knownPaymentId }
    save()
  }
  let order: PaymentOrder | undefined
  let cashierReturned = false
  let intent: PaymentIntentShape
  if (attempt.paymentId) {
    order = await lookup(attempt.paymentId)
    intent = normalize(order)
  } else {
    if (!options.createIntent) throw new Error('Missing payment creation callback')
    try {
      intent = normalize(await options.createIntent(attempt.key, attempt.body as B))
    } catch (error) {
      guard()
      // 仅明确的渠道未配置拒绝能证明没有创建支付；超时/普通5xx不能作此推断，保留原key。
      if (error instanceof V2ApiError && error.envelope && error.httpStatus === 503
        && error.code === 'CAPABILITY_NOT_CONFIGURED' && !error.retryable) {
        attempt.status = 'FAILED'
        save()
      }
      throw error
    }
  }
  guard()
  if (!intent.paymentId || (attempt.paymentId && intent.paymentId !== attempt.paymentId)) throw new Error('Invalid payment id')
  const paymentId = intent.paymentId
  attempt.paymentId = paymentId
  const now = options.now ?? Date.now
  const deadline = now() + (options.timeoutMs ?? 20000)
  const sleep = options.sleep ?? ((ms: number) => new Promise<void>(resolve => setTimeout(resolve, ms)))
  let interval = options.intervalMs ?? 800
  for (;;) {
    guard()
    attempt.status = intent.status
    save()
    switch (intent.status) {
      case 'PAID': case 'SUCCEEDED': return { outcome: 'paid', paymentId, order }
      case 'REFUNDED': return { outcome: 'refunded', paymentId, order }
      case 'PARTIAL_REFUNDED': return { outcome: 'partial-refunded', paymentId, order }
      case 'CLOSED': case 'FAILED': return { outcome: 'closed', paymentId, order }
    }
    const authorization = active()
    if (!authorization || cashierReturned) return { outcome: 'pending', paymentId, order }
    options = authorization
    if (options.h5 || intent.channel === 'WALLET') return { outcome: 'intent-only', paymentId, order }
    const params = cashierParamsOf(intent.gatewayParams)
    if (params) {
      attempt.invoked = true
      save()
      try {
        await (options.requestPayment ?? (value => Taro.requestPayment(value)))(params)
      } catch (error) {
        guard()
        if (isCancel(error)) return { outcome: 'cancelled', paymentId, order }
      }
      guard()
      try {
        order = await lookup(paymentId)
        intent = normalize(order)
      } catch {
        guard()
        return { outcome: 'pending', paymentId, order }
      }
      guard()
      if (intent.paymentId !== paymentId) throw new Error('Invalid payment id')
      cashierReturned = true
      continue
    }
    if (intent.gatewayParams) return { outcome: 'intent-only', paymentId, order }
    if (now() >= deadline) return { outcome: 'pending', paymentId, order }
    await sleep(interval)
    guard()
    order = await lookup(paymentId)
        intent = normalize(order)
    guard()
    if (intent.paymentId !== paymentId) throw new Error('Invalid payment id')
    interval = Math.min(Math.round(interval * 1.4), 3000)
  }
}
