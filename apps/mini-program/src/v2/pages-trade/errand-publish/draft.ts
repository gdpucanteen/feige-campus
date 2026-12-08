import Taro from '@tarojs/taro'
import { currentIdentityGeneration, generateIdempotencyKey } from '../../services/api/client'
import { me } from '../../services/api/identity'
import type { createErrandOrder } from '../../services/api/trade'

export type PlacementBody = Parameters<typeof createErrandOrder>[0]
export type PlacementAttempt = { key: string; body: PlacementBody; orderId?: string }

/** Private compose data and unknown POST results share a verified owner and source. */
export async function errandComposeScope(sourceOrderId: string) {
  const generation = currentIdentityGeneration()
  const viewer = await me({ skipCache: true })
  let active = true
  const guard = () => {
    if (!active || generation !== currentIdentityGeneration() || !viewer.userId || !viewer.tenantId) {
      throw new Error('Errand composing session changed')
    }
  }
  guard()
  const owner = JSON.stringify([viewer.userId, viewer.tenantId, sourceOrderId || null])
  const draftKey = 'v2:errand:publish:draft:' + owner
  const attemptKey = 'v2:errand:publish:attempt:' + owner
  function attempt(): PlacementAttempt | null {
    guard()
    const raw = Taro.getStorageSync(attemptKey)
    if (!raw) return null
    const row = JSON.parse(raw)
    if (typeof row?.key !== 'string' || !row.key || !row.body || typeof row.body !== 'object'
      || typeof row.body.pickUpPoint !== 'string' || typeof row.body.deliverToPoint !== 'string'
      || typeof row.body.itemType !== 'string' || row.body.currency !== 'CNY'
      || !Number.isSafeInteger(row.body.feeAmountMinor) || row.body.feeAmountMinor <= 0
      || !Number.isFinite(Date.parse(row.body.serviceWindowStart))
      || !Number.isFinite(Date.parse(row.body.serviceWindowEnd))
      || (sourceOrderId ? row.body.source?.kind !== 'SECONDHAND_ORDER' || row.body.source.id !== sourceOrderId : row.body.source !== null && row.body.source !== undefined)
      || (row.orderId !== undefined && (typeof row.orderId !== 'string' || !row.orderId))) {
      throw new Error('Invalid saved errand request')
    }
    return row as PlacementAttempt
  }
  function saveAttempt(row: PlacementAttempt) {
    guard()
    Taro.setStorageSync(attemptKey, JSON.stringify(row))
    return row
  }
  return {
    guard,
    close() { active = false },
    attempt,
    prepare(body: PlacementBody) {
      return attempt() ?? saveAttempt({ key: generateIdempotencyKey(), body: JSON.parse(JSON.stringify(body)) })
    },
    remember(key: string, orderId: string) {
      const row = attempt()
      if (!row || row.key !== key) throw new Error('Errand request changed')
      return saveAttempt({ ...row, orderId })
    },
    clearAttempt(key: string) { guard(); if (attempt()?.key === key) Taro.removeStorageSync(attemptKey) },
    acknowledgeNavigation(key: string) {
      // Page unload can precede redirect's success callback. Cleanup still
      // belongs to the captured identity and must never remove a newer attempt.
      if (generation !== currentIdentityGeneration()) return
      const raw = Taro.getStorageSync(attemptKey)
      if (raw && JSON.parse(raw)?.key === key) Taro.removeStorageSync(attemptKey)
    },
    readDraft(): Record<string, unknown> | null {
      guard()
      try {
        const raw = Taro.getStorageSync(draftKey)
        if (!raw) return null
        const row = JSON.parse(raw)
        return row && typeof row === 'object' && !Array.isArray(row) ? row : null
      } catch { return null }
    },
    saveDraft(fields: Record<string, unknown>) {
      guard()
      Taro.setStorageSync(draftKey, JSON.stringify(fields))
    },
    clearDraft() { guard(); Taro.removeStorageSync(draftKey) },
  }
}
