import { beforeEach, expect, it, vi } from 'vitest'
import { beginErrandAttempt, finishErrandAttempt, readErrandAttempt } from './errandExecution'

const body = { approvalId: '018f0000-0000-7000-8000-000000000001', reason: '核对违约' }
const operation = 'ERRAND_RIDER_DEFAULT'

beforeEach(() => localStorage.clear())

it.each(['CLOSE', 'FORCE_CANCEL'])('免审批 %s 固化预览版本与影响摘要，拒绝缺失预览的恢复记录', async (action) => {
  vi.stubGlobal('navigator', { locks: { request: (_name: string, run: () => unknown) => Promise.resolve(run()) } })
  try {
    const request = { orderId: 'order', bizType: 'ERRAND', action, reason: '关闭未付款单',
      expectedVersion: 7, impactRevision: 'a'.repeat(64) }
    const attempt = await beginErrandAttempt('session', 'order', action, request)
    expect(readErrandAttempt('session', 'order', action)?.body).toEqual(request)
    await finishErrandAttempt('session', 'order', action, attempt.key)
    const { expectedVersion: _version, ...invalid } = request
    await expect(beginErrandAttempt('session', 'order', action, invalid)).rejects.toThrow()
  } finally { vi.unstubAllGlobals() }
})

it.each([false, true])('预览版本冲突只释放确定首发失败的记录，之前结果未知=%s', async (unknownBeforeConflict) => {
  vi.stubGlobal('navigator', { locks: { request: (_name: string, run: () => unknown) => Promise.resolve(run()) } })
  try {
    const { sendErrandAttempt } = await import('./errandExecution')
    const { V2ApiError } = await import('../../api/client')
    const attempt = await beginErrandAttempt('session', 'order', 'CLOSE', {
      orderId: 'order', bizType: 'ERRAND', action: 'CLOSE', reason: '关闭未付款单',
      expectedVersion: 1, impactRevision: 'b'.repeat(64),
    })
    if (unknownBeforeConflict) await expect(sendErrandAttempt('session', 'order', 'CLOSE', attempt.key,
      async () => { throw new Error('response lost') })).rejects.toThrow()
    const conflict = new V2ApiError({ code: 'OPTIMISTIC_LOCK_CONFLICT', number: 40901, httpStatus: 409,
      message: 'preview changed', traceId: '', retryable: true, details: {}, envelope: true })
    await expect(sendErrandAttempt('session', 'order', 'CLOSE', attempt.key,
      async () => { throw conflict })).rejects.toThrow()
    expect(readErrandAttempt('session', 'order', 'CLOSE')?.key ?? null).toBe(unknownBeforeConflict ? attempt.key : null)
  } finally { vi.unstubAllGlobals() }
})

it('缺少 Web Locks 时拒绝建立执行记录', async () => {
  vi.stubGlobal('navigator', {})
  try {
    await expect(Promise.resolve().then(() => beginErrandAttempt('session', 'order', operation, body))).rejects.toThrow()
    expect(localStorage.length).toBe(0)
  } finally {
    vi.unstubAllGlobals()
  }
})

it('拒绝损坏的恢复方向', () => {
  localStorage.setItem('feige:errand-execution:["session","order"]', JSON.stringify({
    key: 'saved-key', operation: 'ERRAND_CONFIRM_DISPUTE_UPHOLD', body: { ...body, upholdUser: false, resolutionNote: '说明证据' },
  }))
  expect(() => readErrandAttempt('session', 'order', 'ERRAND_CONFIRM_DISPUTE_UPHOLD')).toThrow()
})

it('通过同一 Web Lock 串行归并进入、阻断另一动作并保留新记录', async () => {
  let queue = Promise.resolve()
  const request = vi.fn((_name: string, callback: () => unknown) => {
    const result = queue.then(callback)
    queue = result.then(() => undefined, () => undefined)
    return result
  })
  vi.stubGlobal('navigator', { locks: { request } })
  try {
    const [first, second, different, changed] = await Promise.allSettled([
      beginErrandAttempt('session', 'order', operation, body),
      beginErrandAttempt('session', 'order', operation, { reason: body.reason, approvalId: body.approvalId }),
      Promise.resolve().then(() => beginErrandAttempt('session', 'order', 'ERRAND_CONFIRM_DISPUTE_UPHOLD', {
        ...body, upholdUser: true, resolutionNote: '说明证据',
      })),
      beginErrandAttempt('session', 'order', operation, { ...body, reason: '不同理由' }),
    ])
    expect(first.status).toBe('fulfilled')
    if (first.status !== 'fulfilled') return
    expect(second).toEqual(first)
    expect(different.status).toBe('rejected')
    expect(changed.status).toBe('rejected')
    await finishErrandAttempt('session', 'order', operation, first.value.key)
    const next = await beginErrandAttempt('session', 'order', operation, body)
    await finishErrandAttempt('session', 'order', operation, first.value.key)
    expect(readErrandAttempt('session', 'order', operation)).toEqual(next)
    expect(request).toHaveBeenCalledTimes(7)
    expect(new Set(request.mock.calls.map(([name]) => name)).size).toBe(1)
  } finally {
    vi.unstubAllGlobals()
  }
})
 
it.each([true, false])('串行发送保留未知结果，首发是否明确拒绝=%s', async (firstRejected) => {
  let queue = Promise.resolve()
  vi.stubGlobal('navigator', { locks: {
    request(_name: string, callback: () => unknown) {
      const result = queue.then(callback)
      queue = result.then(() => undefined, () => undefined)
      return result
    },
  } })
  try {
    const { sendErrandAttempt } = await import('./errandExecution')
    const { V2ApiError } = await import('../../api/client')
    const failure = new V2ApiError({ code: 'VALIDATION_FAILED', number: 1000, httpStatus: 400,
      message: 'invalid', traceId: '', retryable: false, details: {}, envelope: true })
    const attempt = await beginErrandAttempt('session', 'order', operation, body)
    let rejectFirst!: (error: unknown) => void
    const firstResponse = new Promise<never>((_resolve, reject) => { rejectFirst = reject })
    const firstSend = vi.fn(() => firstResponse)
    const secondSend = vi.fn(async () => { throw failure })
    expect(sendErrandAttempt).toBeTypeOf('function')
    const first = sendErrandAttempt('session', 'order', operation, attempt.key, firstSend).catch((error) => error)
    const second = sendErrandAttempt('session', 'order', operation, attempt.key, secondSend).catch((error) => error)
    await Promise.resolve()
    expect(firstSend).toHaveBeenCalledOnce()
    expect(secondSend).not.toHaveBeenCalled()
    rejectFirst(firstRejected ? failure : new Error('timeout'))
    await Promise.all([first, second])
    expect(secondSend).toHaveBeenCalledTimes(firstRejected ? 0 : 1)
    expect(readErrandAttempt('session', 'order', operation)?.key ?? null).toBe(firstRejected ? null : attempt.key)
  } finally {
    vi.unstubAllGlobals()
  }
})
