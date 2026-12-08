import { beforeEach, expect, it, vi } from 'vitest'
import { resetPaymentFlowCache, runPaymentFlow } from './payment-flow'
import type { PaymentOrder } from '../services/api/money'
import { V2ApiError } from '../services/api/client'

const { requestPayment } = vi.hoisted(() => ({ requestPayment: vi.fn() }))
const { store, session } = vi.hoisted(() => ({ store: new Map<string, string>(), session: { generation: 0, tenant: 'tenant', storageFails: false } }))
vi.mock('@tarojs/taro', () => ({ default: { requestPayment, getStorageInfoSync: () => ({ keys: [...store.keys()] }), getStorageSync: (k: string) => store.get(k), setStorageSync: (k: string, v: string) => { if (session.storageFails) throw new Error('storage full'); store.set(k, v) } } }))
vi.mock('../services/api/client', async original => ({
  ...await original<typeof import('../services/api/client')>(),
  currentIdentityGeneration: () => session.generation,
  generateIdempotencyKey: () => crypto.randomUUID(),
}))
vi.mock('../services/api/identity', () => ({ me: async () => ({ userId: 'user', tenantId: session.tenant }) }))

vi.mock('../services/api/money', () => ({ getPayment: vi.fn() }))
beforeEach(() => {
  session.storageFails = false
  session.generation = 0
  session.tenant = 'tenant'
  store.clear()
  resetPaymentFlowCache()
  requestPayment.mockReset().mockResolvedValue(undefined)
})

const current = (status: string) => ({ id: 'same-payment', status, channel: 'WECHAT' }) as PaymentOrder

function unavailablePayment() {
  return new V2ApiError({ code: 'CAPABILITY_NOT_CONFIGURED', number: 10008, httpStatus: 503,
    message: '支付渠道未配置', retryable: false, envelope: true, details: {}, traceId: 'payment-unavailable' })
}

it.each(['errand', 'secondhand'])('%s explicit no-intent rejection stays out of foreground pending recovery and allows a new explicit attempt', async domain => {
  const { recoverLatestPayment, paymentAttempts } = await import('./payment-flow')
  const rejected = unavailablePayment()
  const createIntent = vi.fn().mockRejectedValueOnce(rejected)
    .mockResolvedValueOnce({ paymentId: 'same-payment', status: 'PAYING' })
  const options = { bizKey: `${domain}:unconfigured`, h5: true, createIntent }

  await expect(runPaymentFlow(options)).rejects.toBe(rejected)
  expect(await recoverLatestPayment(domain)).toBeUndefined()
  expect(await paymentAttempts(domain)).toMatchObject([{ pending: false }])
  expect(requestPayment).not.toHaveBeenCalled()
  expect(await runPaymentFlow(options)).toMatchObject({ paymentId: 'same-payment', outcome: 'intent-only' })
  expect(createIntent).toHaveBeenCalledTimes(2)
  expect(createIntent.mock.calls[1][0]).not.toBe(createIntent.mock.calls[0][0])
})

it.each([
  new Error('request timeout after server acceptance'),
  new V2ApiError({ code: 'INTERNAL_ERROR', number: 500, httpStatus: 503,
    message: 'unknown server outcome', retryable: false, envelope: true, details: {}, traceId: 'unknown-503' }),
  new V2ApiError({ code: 'CAPABILITY_NOT_CONFIGURED', number: 10008, httpStatus: 503,
    message: 'retryable capability response', retryable: true, envelope: true, details: {}, traceId: 'retryable-503' }),
])('an unknown or retryable creation retains pending recovery and retries only its original key (%s)', async failure => {
  const { recoverLatestPayment } = await import('./payment-flow')
  const createIntent = vi.fn().mockRejectedValueOnce(failure)
    .mockResolvedValueOnce({ paymentId: 'same-payment', status: 'PAYING' })
  const options = { bizKey: 'errand:unknown-create', h5: true, createIntent }
  await expect(runPaymentFlow(options)).rejects.toBe(failure)
  expect(await recoverLatestPayment('errand')).toMatchObject({ outcome: 'pending' })
  expect(createIntent).toHaveBeenCalledTimes(1)
  expect(await runPaymentFlow(options)).toMatchObject({ paymentId: 'same-payment' })
  expect(createIntent.mock.calls[1][0]).toBe(createIntent.mock.calls[0][0])
})

it('an unavailable lookup for an existing payment keeps the original id and cannot create a new charge', async () => {
  const { recoverLatestPayment } = await import('./payment-flow')
  const { getPayment } = await import('../services/api/money')
  const createIntent = vi.fn().mockResolvedValue({ paymentId: 'same-payment', status: 'PAYING' })
  const options = { bizKey: 'secondhand:known-unavailable', h5: true, createIntent }
  await runPaymentFlow(options)
  vi.mocked(getPayment).mockRejectedValueOnce(unavailablePayment())
  expect(await recoverLatestPayment('secondhand')).toMatchObject({ paymentId: 'same-payment', outcome: 'pending' })
  await expect(runPaymentFlow({ ...options, lookup: async () => { throw unavailablePayment() } })).rejects.toThrow()
  expect(createIntent).toHaveBeenCalledTimes(1)
})

it('known payment lookup failure must not create another intent', async () => {
  const createIntent = vi.fn().mockResolvedValueOnce({ paymentId: 'same-payment', status: 'PAYING' })
    .mockResolvedValueOnce({ paymentId: 'another-payment', status: 'PAYING' })
  await runPaymentFlow({ bizKey: 'errand:lost-lookup', h5: true, createIntent })
  await runPaymentFlow({ bizKey: 'errand:lost-lookup', h5: true, createIntent,
    lookup: async () => { throw new Error('network timeout while reading known payment') },
  }).catch(() => undefined)
  expect(createIntent).toHaveBeenCalledTimes(1)
})

it('a successful known payment must return the original result without creating another intent', async () => {
  const createIntent = vi.fn().mockResolvedValueOnce({ paymentId: 'same-payment', status: 'PAYING' })
    .mockResolvedValueOnce({ paymentId: 'another-payment', status: 'PAYING' })
  await runPaymentFlow({ bizKey: 'errand:late-success', h5: true, createIntent })
  const result = await runPaymentFlow({ bizKey: 'errand:late-success', h5: true, createIntent,
    lookup: async () => current('SUCCEEDED'),
  })
  expect(createIntent).toHaveBeenCalledTimes(1)
  expect(result).toMatchObject({ outcome: 'paid', paymentId: 'same-payment' })
  expect(requestPayment).not.toHaveBeenCalled()
})

it('cashier completion without a server receipt remains pending', async () => {
  const result = await runPaymentFlow({ bizKey: 'errand:cashier-return', timeoutMs: 0,
    now: () => 0, lookup: async () => current('PAYING'),
    createIntent: async () => ({ paymentId: 'same-payment', status: 'PAYING', channel: 'WECHAT',
      gatewayParams: { timeStamp: '1730000000', nonceStr: 'nonce', package: 'prepay_id=example', signType: 'RSA', paySign: 'example' },
    }),
  })
  expect(result).toMatchObject({ outcome: 'pending', paymentId: 'same-payment' })
  expect(requestPayment).toHaveBeenCalledTimes(1)
})


it('replays the original key and frozen purchase after a process restart', async () => {
  const createIntent = vi.fn().mockRejectedValueOnce(new Error('response lost'))
    .mockResolvedValueOnce({ paymentId: 'same-payment', status: 'PAYING' })
  const options = { bizKey: 'wallet:one', body: { amountMinor: 100 }, h5: true, createIntent }
  await expect(runPaymentFlow(options)).rejects.toThrow('response lost')
  const [originalKey] = createIntent.mock.calls[0]!
  vi.resetModules()
  const restarted = await import('./payment-flow')
  await restarted.runPaymentFlow({ ...options, body: { amountMinor: 200 } })
  expect(createIntent.mock.calls).toEqual([[originalKey, { amountMinor: 100 }], [originalKey, { amountMinor: 100 }]])
  expect(requestPayment).not.toHaveBeenCalled()
})

it('shares a promise and blocks a late response after A→B→A', async () => {
  let resolve!: (intent: { paymentId: string }) => void
  const createIntent = vi.fn(() => new Promise<{ paymentId: string }>(done => { resolve = done }))
  const options = { bizKey: 'errand:ABA', createIntent, h5: true }
  const first = runPaymentFlow(options)
  expect(runPaymentFlow(options)).toBe(first)
  await vi.waitFor(() => expect(createIntent).toHaveBeenCalledTimes(1))
  session.generation += 2
  resolve({ paymentId: 'late-id' })
  await expect(first).rejects.toThrow('session changed')
  expect([...store.values()].join('')).not.toContain('late-id')
  expect(requestPayment).not.toHaveBeenCalled()
})

it.each([['REFUNDED', 'refunded'], ['PARTIAL_REFUNDED', 'partial-refunded']])('restores %s without charging again', async (status, outcome) => {
  const createIntent = vi.fn().mockResolvedValue({ paymentId: 'same-payment', status })
  const lookup = vi.fn().mockResolvedValue(current(status))
  const options = { bizKey: 'wallet:refund', createIntent, repeatPurchase: true, lookup }
  await runPaymentFlow(options)
  expect(await runPaymentFlow(options)).toMatchObject({ outcome })
  expect(createIntent).toHaveBeenCalledTimes(1)
  expect(lookup).toHaveBeenCalledTimes(1)
  expect(requestPayment).not.toHaveBeenCalled()
})

it.each(['membership:MONTHLY', 'wallet-top-up:100'])('starts another explicit purchase for %s after confirmed success', async bizKey => {
  const createIntent = vi.fn().mockResolvedValue({ paymentId: 'same-payment', status: 'SUCCEEDED' })
  const lookup = vi.fn().mockResolvedValue(current('SUCCEEDED'))
  const options = { bizKey, createIntent, lookup, repeatPurchase: true }
  await runPaymentFlow(options)
  await runPaymentFlow({ ...options, resume: true })
  await runPaymentFlow(options)
  expect(createIntent).toHaveBeenCalledTimes(2)
  expect(createIntent.mock.calls[0]![0]).not.toBe(createIntent.mock.calls[1]![0])
  expect(lookup).toHaveBeenCalledTimes(1)
})

it('keeps the cashier invocation marker across restart and queries without relaunch', async () => {
  const launch = vi.fn(async () => {
    expect([...store.values()].some(record => JSON.parse(record).invoked)).toBe(true)
    throw new Error('host stopped')
  })
  const createIntent = vi.fn().mockResolvedValue({
    paymentId: 'same-payment', status: 'PAYING',
    gatewayParams: { timeStamp: '1', nonceStr: 'n', package: 'sensitive-package', paySign: 'sensitive-sign', signType: 'RSA' },
  })
  const lookup = vi.fn().mockResolvedValue(current('PAYING'))
  const options = { bizKey: 'errand:restart', createIntent, lookup, requestPayment: launch }
  await runPaymentFlow(options)
  vi.resetModules()
  const restarted = await import('./payment-flow')
  expect(await restarted.runPaymentFlow({ ...options, resume: true })).toMatchObject({ outcome: 'pending' })
  expect(launch).toHaveBeenCalledTimes(1)
  expect(lookup).toHaveBeenCalledTimes(2)
  expect(createIntent).toHaveBeenCalledTimes(1)
  expect([...store.values()].join('')).not.toContain('sensitive-')
})

it('refuses the first POST when the attempt cannot be saved', async () => {
  session.storageFails = true
  const createIntent = vi.fn()
  await expect(runPaymentFlow({ bizKey: 'errand:no-disk', createIntent })).rejects.toThrow('storage full')
  expect(createIntent).not.toHaveBeenCalled()
  expect(requestPayment).not.toHaveBeenCalled()
})

it('keeps the same business id isolated between verified schools', async () => {
  const createIntent = vi.fn().mockResolvedValue({ paymentId: 'same-payment', status: 'PAYING' })
  const options = { bizKey: 'secondhand:shared-id', createIntent, h5: true }
  await runPaymentFlow(options)
  session.tenant = 'other-school'
  session.generation++
  await runPaymentFlow(options)
  expect(createIntent).toHaveBeenCalledTimes(2)
  expect([...store.keys()].filter(key => key.startsWith('v2.payment.'))).toHaveLength(2)
  expect(createIntent.mock.calls[0]![0]).not.toBe(createIntent.mock.calls[1]![0])
})
it.each(['{', '{"paymentId":"known"}'])('fails closed on damaged saved data', async raw => {
  store.set('v2.payment.' + JSON.stringify(['user', 'tenant', 'activity:known']), raw)
  const createIntent = vi.fn()
  const lookup = vi.fn()
  await expect(runPaymentFlow({ bizKey: 'activity:known', createIntent, lookup })).rejects.toThrow()
  expect(createIntent).not.toHaveBeenCalled()
  expect(lookup).not.toHaveBeenCalled()
  expect(requestPayment).not.toHaveBeenCalled()
})

it.each(['FAILED', 'CLOSED'])('queries %s passively and archives the closed attempt only on explicit retry', async status => {
  const createIntent = vi.fn().mockResolvedValueOnce({ paymentId: 'same-payment', status })
    .mockResolvedValueOnce({ paymentId: 'new-payment', status: 'SUCCEEDED' })
  const lookup = vi.fn().mockResolvedValue(current(status))
  const options = { bizKey: 'secondhand:order', lookup, createIntent }
  expect(await runPaymentFlow(options)).toMatchObject({ outcome: 'closed' })
  expect(await runPaymentFlow({ ...options, resume: true })).toMatchObject({ outcome: 'closed' })
  expect(await runPaymentFlow(options)).toMatchObject({ outcome: 'paid', paymentId: 'new-payment' })
  expect(lookup).toHaveBeenCalledTimes(1)
  expect(createIntent).toHaveBeenCalledTimes(2)
  expect([...store.entries()].filter(([k]) => k.startsWith('v2.purchase.')).map(([,v]) => JSON.parse(v).paymentId)).toEqual(['same-payment'])
})

it('selects only the current school and domain when finding the latest unfinished attempt', async () => {
  const { recoverLatestPayment } = await import('./payment-flow')
  const createIntent = vi.fn().mockRejectedValue(new Error('lost reply'))
  const options = { bizKey: 'wallet-top-up:100', createIntent }
  await expect(runPaymentFlow(options)).rejects.toThrow()
  session.generation++
  session.tenant = 'other-school'
  expect(await recoverLatestPayment('wallet-top-up')).toBeUndefined()
  session.tenant = 'tenant'
  session.generation++
  expect(await recoverLatestPayment('membership')).toBeUndefined()
  await expect(recoverLatestPayment('wallet-top-up')).resolves.toMatchObject({ bizKey: options.bizKey, outcome: 'pending' })
  expect(createIntent).toHaveBeenCalledTimes(1)
  expect(requestPayment).not.toHaveBeenCalled()
})

it('requires explicit continue after a cancelled cashier, then checks the original payment', async () => {
  const params = { timeStamp: '8', nonceStr: 'n', package: 'p', paySign: 's', signType: 'RSA' }
  const createIntent = vi.fn().mockResolvedValue({ paymentId: 'same-payment', status: 'PAYING', gatewayParams: params })
  const lookup = vi.fn().mockResolvedValueOnce(current('PAYING'))
    .mockResolvedValueOnce({ ...current('PAYING'), gatewayParams: params }).mockResolvedValueOnce(current('SUCCEEDED'))
  requestPayment.mockRejectedValueOnce({ errMsg: 'requestPayment:fail cancel' }).mockResolvedValueOnce(undefined)
  const options = { bizKey: 'errand:cancel', createIntent, lookup }
  expect(await runPaymentFlow(options)).toMatchObject({ outcome: 'cancelled' })
  expect(await runPaymentFlow({ ...options, resume: true })).toMatchObject({ outcome: 'pending' })
  expect(requestPayment).toHaveBeenCalledTimes(1)
  expect(await runPaymentFlow(options)).toMatchObject({ outcome: 'paid' })
  expect(requestPayment).toHaveBeenCalledTimes(2)
  expect(lookup).toHaveBeenCalledTimes(3)
  expect(createIntent).toHaveBeenCalledTimes(1)
})
it('prioritizes unresolved attempts over a later succeeded purchase, retaining the id on GET failure', async () => {
  const { recoverLatestPayment } = await import('./payment-flow')
  await runPaymentFlow({ bizKey: 'wallet:100', h5: true, createIntent: async () => ({paymentId: 'p100', status: 'PAYING'}) })
  await runPaymentFlow({ bizKey: 'wallet:200', h5: true, createIntent: async () => ({paymentId: 'p200', status: 'SUCCEEDED'}) })
  const { getPayment } = await import('../services/api/money')
  vi.mocked(getPayment).mockRejectedValueOnce(new Error('offline'))
  expect(await recoverLatestPayment('wallet')).toMatchObject({bizKey:'wallet:100', paymentId:'p100', outcome:'pending'})
  expect(getPayment).toHaveBeenCalledWith('p100', {skipCache:true})
})

it('upgrades an in-flight recovery lookup when the user explicitly continues', async () => {
  await runPaymentFlow({ bizKey:'errand:continue', h5:true, createIntent:async () => ({paymentId:'same-payment',status:'PAYING'}) })
  let done!: (value: PaymentOrder) => void
  const lookup = vi.fn().mockImplementationOnce(() => new Promise<PaymentOrder>(r => { done = r })).mockResolvedValue(current('SUCCEEDED'))
  const options = {bizKey:'errand:continue', lookup}
  const resume = runPaymentFlow({...options,resume:true})
  await vi.waitFor(() => expect(lookup).toHaveBeenCalledTimes(1))
  const active = runPaymentFlow(options)
  done({...current('PAYING'), gatewayParams:{timeStamp:'1',nonceStr:'n',paySign:'s',package:'p',signType:'RSA'}})
  expect(await active).toMatchObject({outcome:'paid',order:{id:'same-payment'}})
  await resume
  expect(requestPayment).toHaveBeenCalledTimes(1)
  expect(lookup).toHaveBeenCalledTimes(2)
})
it('persists the signup key before POST, preserves unknown replies and refuses stale writes', async () => {
  const { preparePaidSignup } = await import('./payment-flow')
  session.storageFails = true
  const post = vi.fn()
  await expect(preparePaidSignup('event').then(post)).rejects.toThrow('storage full')
  expect(post).not.toHaveBeenCalled()
  session.storageFails = false
  const first = await preparePaidSignup('event', 'CANCELLED')
  expect(first.confirmRetry).toBe(false)
  const retry = await preparePaidSignup('event', 'CANCELLED')
  expect(retry).toMatchObject({key:first.key,activityId:'event',confirmRetry:true})
  session.generation++
  expect(() => first.remember('old-signup', 'old-payment')).toThrow('session changed')
  expect([...store.values()].join('')).not.toContain('old-signup')
  const live = await preparePaidSignup('event')
  live.remember('signup-1','pay-1')
  expect((await preparePaidSignup('event', 'CANCELLED')).key).not.toBe(live.key)
})
it.each(['wallet-top-up:100','membership:MONTHLY'])('keeps new purchase distinct from overlapping recovery of completed %s', async bizKey => {
  const createIntent = vi.fn().mockResolvedValueOnce({paymentId:'p1',status:'SUCCEEDED'}).mockResolvedValueOnce({paymentId:'p2',status:'SUCCEEDED'})
  await runPaymentFlow({bizKey,createIntent,repeatPurchase:true})
  let finish!: (value: unknown) => void
  const lookup = vi.fn().mockImplementationOnce(()=>new Promise(done=>{finish=done}))
  const passive = runPaymentFlow({bizKey,resume:true,lookup})
  await vi.waitFor(()=>expect(lookup).toHaveBeenCalledTimes(1))
  const options = {bizKey,createIntent,repeatPurchase:true,lookup}
  const active = runPaymentFlow(options)
  const duplicate = runPaymentFlow(options)
  finish({id:'p1',status:'SUCCEEDED'})
  expect(await passive).toMatchObject({paymentId:'p1'})
  expect(await active).toMatchObject({paymentId:'p2'})
  expect(await duplicate).toMatchObject({paymentId:'p2'})
  expect(createIntent).toHaveBeenCalledTimes(2)
  expect(createIntent.mock.calls[0]![0]).not.toEqual(createIntent.mock.calls[1]![0])
})
it('recovers a remembered signup payment before a payment attempt has been attached', async () => {
  const {preparePaidSignup}=await import('./payment-flow')
  const signup=await preparePaidSignup('event')
  signup.remember('signup1','p3')
  vi.resetModules()
  const {getPayment}=await import('../services/api/money')
  vi.mocked(getPayment).mockResolvedValueOnce({...current('PAYING'),id:'p3'})
  const {recoverLatestPayment}=await import('./payment-flow')
  expect(await recoverLatestPayment('activity')).toMatchObject({paymentId:'p3',outcome:'pending'})
  expect(getPayment).toHaveBeenCalledWith('p3',{skipCache:true})
  expect(requestPayment).not.toHaveBeenCalled()
})

it('rejects stale signup observations from another scope after a replacement attempt', async () => {
  const { signupPaymentScope } = await import('./payment-flow')
  const initial = await signupPaymentScope()
  const first = initial.prepare('event')
  first.remember('old-signup', 'old-payment')
  const stale = await signupPaymentScope()
  const active = await signupPaymentScope()
  const next = active.prepare('event', 'CANCELLED')
  next.remember('new-signup', 'new-payment')
  expect(stale.bind('event', 'old-signup', 'old-payment')).toBe(false)
  expect(active.read('event')).toMatchObject({ key: next.key, paymentId: 'new-payment' })
})

it('refuses a late signup receipt after its attempt was replaced in the same scope', async () => {
  const { signupPaymentScope } = await import('./payment-flow')
  const scope = await signupPaymentScope()
  const first = scope.prepare('event')
  first.remember('old-signup', 'old-payment')
  const next = scope.prepare('event', 'CANCELLED')
  next.remember('new-signup', 'new-payment')
  expect(first.remember('old-signup', 'old-payment')).toBe(false)
  expect(scope.read('event')).toMatchObject({ key: next.key, paymentId: 'new-payment' })
})

it('keeps a late first list from attaching an old payment to a new unresolved attempt', async () => {
  const { signupPaymentScope } = await import('./payment-flow')
  const stale = await signupPaymentScope()
  const active = await signupPaymentScope()
  const next = active.prepare('event')
  expect(stale.bind('event', 'old-signup', 'old-payment')).toBe(false)
  expect(active.read('event')).toMatchObject({ key: next.key })
  expect(active.read('event').paymentId).toBeUndefined()
})

it('keeps an in-flight replacement owned by its original key when a later list still returns the prior payment', async () => {
  const { signupPaymentScope } = await import('./payment-flow')
  const active = await signupPaymentScope()
  active.prepare('event').remember('same-signup', 'old-payment')
  const next = active.prepare('event', 'CANCELLED')
  const laterList = await signupPaymentScope()
  expect(laterList.bind('event', 'same-signup', 'old-payment')).toBe(false)
  expect(next.remember('same-signup', 'new-payment')).toBe(true)
  expect((await signupPaymentScope()).read('event')).toMatchObject({ key: next.key, paymentId: 'new-payment' })
})

it('accepts its original receipt after a fresh query has already discovered that same new payment', async () => {
  const { signupPaymentScope } = await import('./payment-flow')
  const active = await signupPaymentScope()
  active.prepare('event').remember('same-signup', 'old-payment')
  const next = active.prepare('event', 'CANCELLED')
  const laterList = await signupPaymentScope()
  expect(laterList.bind('event', 'same-signup', 'new-payment')).toBe(true)
  expect(next.remember('same-signup', 'new-payment')).toBe(true)
  expect(active.read('event')).toMatchObject({ key: next.key, paymentId: 'new-payment' })
})

it.each([
  ['paid', 'mini.payments.status.succeeded'], ['refunded', 'mini.payments.status.refunded'],
  ['partial-refunded', 'mini.payments.status.partialRefunded'], ['closed', 'mini.payments.status.closed'],
  ['cancelled', 'mini.campus.paymentCancelled'], ['pending', 'mini.payments.status.paying'],
  ['intent-only', 'mini.payments.status.paying'],
] as const)('describes %s using the actual server outcome', async (outcome, key) => {
  const { paymentOutcomeText } = await import('./payment-flow')
  expect(paymentOutcomeText(outcome, key => `translated:${key}`)).toBe(`translated:${key}`)
})
