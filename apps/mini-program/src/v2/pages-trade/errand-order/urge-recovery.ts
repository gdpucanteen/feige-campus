import Taro from '@tarojs/taro'
import { currentIdentityGeneration, generateIdempotencyKey } from '../../services/api/client'
import { me } from '../../services/api/identity'

type UrgeAttempt = { orderId: string; key: string }

/** Durable, owner-scoped command key so a lost HTTP response can be retried verbatim. */
export async function errandUrgeScope(orderId: string) {
  const generation = currentIdentityGeneration()
  const viewer = await me({ skipCache: true })
  let active = true
  const storageKey = 'v2:errand:urge:attempt:' + JSON.stringify([viewer.userId, viewer.tenantId, orderId])
  const guard = () => {
    if (!active || generation !== currentIdentityGeneration() || !viewer.userId || !viewer.tenantId) {
      throw new Error('Errand urge session changed')
    }
  }
  guard()
  const read = (): UrgeAttempt | null => {
    guard()
    const raw = Taro.getStorageSync(storageKey)
    if (!raw) return null
    let row: unknown
    try { row = JSON.parse(raw) } catch { throw new Error('Invalid saved errand urge') }
    if (!row || typeof row !== 'object' || (row as UrgeAttempt).orderId !== orderId
      || typeof (row as UrgeAttempt).key !== 'string'
      || !/^[A-Za-z0-9_-]{8,64}$/.test((row as UrgeAttempt).key)) {
      throw new Error('Invalid saved errand urge')
    }
    return row as UrgeAttempt
  }
  return {
    close() { active = false },
    prepare(): string {
      return read()?.key ?? (() => {
        const attempt = { orderId, key: generateIdempotencyKey() }
        Taro.setStorageSync(storageKey, JSON.stringify(attempt))
        return attempt.key
      })()
    },
    clear(key: string) {
      if (read()?.key === key) Taro.removeStorageSync(storageKey)
    },
    acknowledge(key: string) {
      if (generation !== currentIdentityGeneration()) return
      const raw = Taro.getStorageSync(storageKey)
      if (!raw) return
      try {
        if ((JSON.parse(raw) as UrgeAttempt)?.key === key) Taro.removeStorageSync(storageKey)
      } catch { /* preserve corrupt evidence for explicit recovery */ }
    },
  }
}
