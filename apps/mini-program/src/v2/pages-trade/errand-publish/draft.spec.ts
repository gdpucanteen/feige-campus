import { beforeEach, expect, it, vi } from 'vitest'
import { errandComposeScope, type PlacementBody } from './draft'

const state = vi.hoisted(() => ({
  generation: 0, userId: 'a', tenantId: 'school-a', writesFail: false,
  rows: new Map<string, string>(), me: vi.fn(),
}))
vi.mock('../../services/api/client', () => ({
  currentIdentityGeneration: () => state.generation,
  generateIdempotencyKey: () => crypto.randomUUID(),
}))
vi.mock('../../services/api/identity', () => ({ me: state.me }))
vi.mock('@tarojs/taro', () => ({ default: {
  getStorageSync: (key: string) => state.rows.get(key),
  setStorageSync: (key: string, value: string) => {
    if (state.writesFail) throw new Error('storage full')
    state.rows.set(key, value)
  },
  removeStorageSync: (key: string) => state.rows.delete(key),
} }))

beforeEach(() => {
  state.generation = 0; state.userId = 'a'; state.tenantId = 'school-a'; state.writesFail = false
  state.rows.clear()
  state.me.mockReset().mockImplementation(async () => ({ userId: state.userId, tenantId: state.tenantId }))
})

const body = (): PlacementBody => ({
  pickUpPoint: 'library', deliverToPoint: 'dorm', itemType: 'DOCUMENT', currency: 'CNY', feeAmountMinor: 500,
  requiredRiderTier: 1, distanceMeters: 1000,
  serviceWindowStart: '2026-11-29T12:00:00Z', serviceWindowEnd: '2026-11-29T14:00:00Z',
})

it('freezes the first request and finds its key after reopening without recalculating time or fee', async () => {
  const first = await errandComposeScope('')
  const input = body()
  const original = first.prepare(input)
  input.feeAmountMinor = 900
  first.close()
  const restarted = await errandComposeScope('')
  expect(restarted.prepare(input)).toEqual(original)
  expect(restarted.attempt()?.body.feeAmountMinor).toBe(500)
  expect(state.me).toHaveBeenCalledWith({ skipCache: true })
})

it('keeps drafts and requests separate for account, school, ordinary orders and each secondhand source', async () => {
  const ordinary = await errandComposeScope('')
  ordinary.saveDraft({ pickUpPoint: 'private-address' })
  ordinary.prepare(body())
  for (const source of ['sh-1', 'sh-2']) {
    const scoped = await errandComposeScope(source)
    expect(scoped.readDraft()).toBeNull()
    expect(scoped.attempt()).toBeNull()
    scoped.prepare({ ...body(), source: { kind: 'SECONDHAND_ORDER', id: source } })
  }
  state.userId = 'b'; state.generation++
  const otherUser = await errandComposeScope('')
  expect(otherUser.readDraft()).toBeNull()
  expect(otherUser.attempt()).toBeNull()
  state.userId = 'a'; state.tenantId = 'school-b'; state.generation++
  expect((await errandComposeScope('')).readDraft()).toBeNull()
})

it('does not adopt or remove a historical draft with no owner', async () => {
  state.rows.set('v2:errand:publish:draft', JSON.stringify({ pickUpPoint: 'unknown-owner' }))
  const scoped = await errandComposeScope('')
  expect(scoped.readDraft()).toBeNull()
  scoped.clearDraft()
  expect(state.rows.has('v2:errand:publish:draft')).toBe(true)
})

it.each(['{', '{"key":"k"}', JSON.stringify({ key: 'k', body: { ...body(), source: { kind: 'SECONDHAND_ORDER', id: 'another-source' } } })])('refuses corrupt or mismatched saved requests: %s', async raw => {
  const key = 'v2:errand:publish:attempt:' + JSON.stringify(['a', 'school-a', null])
  state.rows.set(key, raw)
  const scoped = await errandComposeScope('')
  expect(() => scoped.prepare(body())).toThrow()
  expect(state.rows.get(key)).toBe(raw)
})

it('does not expose a draft or prepare a request when identity changes during verification', async () => {
  let finish!: (viewer: { userId: string; tenantId: string }) => void
  state.me.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
  const loading = errandComposeScope('')
  state.generation++
  finish({ userId: 'a', tenantId: 'school-a' })
  await expect(loading).rejects.toThrow('session changed')
  expect(state.rows.size).toBe(0)
})

it('never clears or attaches an older page receipt to a newer request', async () => {
  const old = await errandComposeScope('')
  const first = old.prepare(body())
  old.clearAttempt(first.key)
  const current = await errandComposeScope('')
  const next = current.prepare({ ...body(), feeAmountMinor: 800 })
  expect(() => old.remember(first.key, 'old-order')).toThrow('request changed')
  old.acknowledgeNavigation(first.key)
  expect(current.attempt()?.key).toBe(next.key)
})

it('allows successful navigation to acknowledge its receipt after unload and retains it if identity changed', async () => {
  const scoped = await errandComposeScope('')
  const first = scoped.prepare(body())
  scoped.remember(first.key, 'original-order')
  scoped.close()
  expect(() => scoped.attempt()).toThrow('session changed')
  scoped.acknowledgeNavigation(first.key)
  expect((await errandComposeScope('')).attempt()).toBeNull()
  const active = await errandComposeScope('')
  const second = active.prepare(body())
  state.generation++
  active.acknowledgeNavigation(second.key)
  expect((await errandComposeScope('')).attempt()?.key).toBe(second.key)
})

it('refuses preparation if durable storage is unavailable', async () => {
  const scoped = await errandComposeScope('')
  state.writesFail = true
  expect(() => scoped.prepare(body())).toThrow('storage full')
  expect(state.rows.size).toBe(0)
})

it('treats a corrupt ordinary draft as empty while keeping unknown requests strict', async () => {
  const scoped = await errandComposeScope('')
  state.rows.set('v2:errand:publish:draft:' + JSON.stringify(['a', 'school-a', null]), '{')
  expect(scoped.readDraft()).toBeNull()
  expect(scoped.attempt()).toBeNull()
})

it('does not remove a different attempt when an old page acknowledges or clears its key', async () => {
  const scoped = await errandComposeScope('')
  const current = scoped.prepare(body())
  scoped.clearAttempt('old-key')
  scoped.acknowledgeNavigation('old-key')
  expect((await errandComposeScope('')).attempt()?.key).toBe(current.key)
})

it('treats an array draft as empty without changing its storage record', async () => {
  const scoped = await errandComposeScope('')
  const key = 'v2:errand:publish:draft:' + JSON.stringify(['a', 'school-a', null])
  state.rows.set(key, JSON.stringify(['invalid']))
  expect(scoped.readDraft()).toBeNull()
  expect(state.rows.get(key)).toBe(JSON.stringify(['invalid']))
})
