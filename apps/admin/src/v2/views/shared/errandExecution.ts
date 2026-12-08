import { generateIdempotencyKey, V2ApiError } from '../../api/client'

type Attempt<T> = { key: string; body: T; operation: string; sent?: boolean }

function slot(session: string, orderId: string): string {
  if (!session) throw new Error('Approval session unavailable')
  return 'feige:errand-execution:' + JSON.stringify([session, orderId])
}

export const ERRAND_DISPUTE_OPERATIONS = [
  'ERRAND_CONFIRM_DISPUTE_UPHOLD', 'ERRAND_CONFIRM_DISPUTE_REJECT',
  'ERRAND_POSTSALE_DISPUTE_UPHOLD', 'ERRAND_POSTSALE_DISPUTE_REJECT',
] as const

const orderActions = new Set(['FORCE_CANCEL', 'FORCE_REFUND', 'FORCE_COMPLETE', 'FORCE_RELEASE_ESCROW', 'CLOSE'])
const uuidV7 = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i

function validBody(body: object, operation: string, orderId: string): boolean {
  const value = body as Record<string, unknown>
  const validText = (text: unknown) => typeof text === 'string' && text === text.trim()
    && text.length >= 2 && text.length <= 500
  if (!validText(value.reason)) return false
  const noApproval = value.approvalId === undefined
  if (noApproval) {
    if (!['CLOSE', 'FORCE_CANCEL'].includes(operation)
      || typeof value.expectedVersion !== 'number' || !Number.isSafeInteger(value.expectedVersion) || value.expectedVersion < 0
      || typeof value.impactRevision !== 'string' || !/^[a-f0-9]{64}$/.test(value.impactRevision)) return false
  } else if (typeof value.approvalId !== 'string' || !uuidV7.test(value.approvalId)) return false
  if (operation === 'ERRAND_RIDER_DEFAULT') return true
  if (ERRAND_DISPUTE_OPERATIONS.some((action) => action === operation)) {
    return value.upholdUser === operation.endsWith('_UPHOLD') && validText(value.resolutionNote)
  }
  if (!orderActions.has(operation) || value.orderId !== orderId || value.bizType !== 'ERRAND'
    || value.action !== operation) return false
  return operation !== 'FORCE_REFUND' || (typeof value.amountMinor === 'number'
    && Number.isSafeInteger(value.amountMinor) && value.amountMinor > 0
    && typeof value.currency === 'string' && /^[A-Z]{3}$/.test(value.currency))
}

function withSlotLock<T>(storageKey: string, callback: () => T | Promise<T>): Promise<T> {
  if (!navigator.locks?.request) return Promise.reject(new Error('Web Locks are required for errand execution'))
  return navigator.locks.request(storageKey, callback)
}

function readAttempt<T>(session: string, orderId: string): Attempt<T> | null {
  const raw = localStorage.getItem(slot(session, orderId))
  if (raw === null) return null
  const entry = JSON.parse(raw)
  if (!entry || typeof entry.operation !== 'string' || typeof entry.key !== 'string'
    || !/^[A-Za-z0-9_-]{8,64}$/.test(entry.key) || !entry.body
    || typeof entry.body !== 'object' || Array.isArray(entry.body)
    || !validBody(entry.body, entry.operation, orderId)) {
    throw new Error('Stored execution attempt is invalid')
  }
  return entry
}

export function readErrandOperation(session: string, orderId: string): string | null {
  return readAttempt(session, orderId)?.operation ?? null
}

export function readErrandAttempt<T>(session: string, orderId: string, operation: string): Attempt<T> | null {
  const attempt = readAttempt<T>(session, orderId)
  return attempt?.operation === operation ? attempt : null
}

export async function beginErrandAttempt<T extends object>(session: string, orderId: string, operation: string,
                                                          body: T): Promise<Attempt<T>> {
  const storageKey = slot(session, orderId)
  return withSlotLock(storageKey, () => {
    const existing = readAttempt<T>(session, orderId)
    if (existing?.operation === operation
      && JSON.stringify(Object.entries(existing.body).sort()) === JSON.stringify(Object.entries(body).sort())) {
      return existing
    }
    if (existing) throw new Error('Another execution attempt is pending')
    if (!validBody(body, operation, orderId)) throw new Error('Execution request is invalid')
    const attempt = { key: generateIdempotencyKey(), operation, body, sent: false }
    localStorage.setItem(storageKey, JSON.stringify(attempt))
    return attempt
  })
}

export async function finishErrandAttempt(session: string, orderId: string, operation: string, key: string): Promise<void> {
  const storageKey = slot(session, orderId)
  await withSlotLock(storageKey, () => {
    if (readErrandAttempt(session, orderId, operation)?.key === key) localStorage.removeItem(storageKey)
  })
}

export function canReleaseErrandAttempt(error: unknown): boolean {
  return error instanceof V2ApiError && error.envelope
    && ([400, 422].includes(error.httpStatus)
      || (error.httpStatus === 409 && error.code === 'OPTIMISTIC_LOCK_CONFLICT'))
}

export async function sendErrandAttempt<T>(session: string, orderId: string, operation: string, key: string,
                                           send: () => Promise<T>): Promise<T> {
  const storageKey = slot(session, orderId)
  return withSlotLock(storageKey, async () => {
    const attempt = readErrandAttempt(session, orderId, operation)
    if (!attempt || attempt.key !== key) throw new Error('Execution attempt is no longer current')
    localStorage.setItem(storageKey, JSON.stringify({ ...attempt, sent: true }))
    let receipt: T
    try {
      receipt = await send()
    } catch (cause) {
      if (attempt.sent === false && canReleaseErrandAttempt(cause)) localStorage.removeItem(storageKey)
      throw cause
    }
    localStorage.removeItem(storageKey)
    return receipt
  })
}
