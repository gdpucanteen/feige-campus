import { beforeEach, expect, it, vi } from 'vitest'
import { errandUrgeScope } from './urge-recovery'

const state = vi.hoisted(() => ({
  generation: 0, userId: 'user-a', tenantId: 'school-a', writesFail: false, keyNumber: 0,
  rows: new Map<string, string>(), me: vi.fn(), generate: vi.fn(() => `urge-key-${String(++state.keyNumber).padStart(8, '0')}`),
}))

vi.mock('../../services/api/client', () => ({
  currentIdentityGeneration: () => state.generation,
  generateIdempotencyKey: state.generate,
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
  state.generation = 0
  state.userId = 'user-a'
  state.tenantId = 'school-a'
  state.writesFail = false
  state.keyNumber = 0
  state.rows.clear()
  state.generate.mockReset().mockImplementation(() => `urge-key-${String(++state.keyNumber).padStart(8, '0')}`)
  state.me.mockReset().mockImplementation(async () => ({ userId: state.userId, tenantId: state.tenantId }))
})

it('persists one key per order and recovers it after page recreation until acknowledged', async () => {
  const firstPage = await errandUrgeScope('order-a')
  const firstKey = firstPage.prepare()
  firstPage.close()

  const reopened = await errandUrgeScope('order-a')
  expect(reopened.prepare()).toBe(firstKey)
  reopened.clear(firstKey)
  expect((await errandUrgeScope('order-a')).prepare()).not.toBe(firstKey)
})

it('isolates pending keys by order, account, and school', async () => {
  const first = await errandUrgeScope('order-a')
  const firstKey = first.prepare()
  expect((await errandUrgeScope('order-b')).prepare()).not.toBe(firstKey)

  state.userId = 'user-b'
  state.generation++
  expect((await errandUrgeScope('order-a')).prepare()).not.toBe(firstKey)
  state.userId = 'user-a'
  state.tenantId = 'school-b'
  state.generation++
  expect((await errandUrgeScope('order-a')).prepare()).not.toBe(firstKey)
})

it('fails closed when durable storage cannot retain the request key', async () => {
  const scope = await errandUrgeScope('order-a')
  state.writesFail = true
  expect(() => scope.prepare()).toThrow('storage full')
  expect(state.rows.size).toBe(0)
})

it('refuses corrupt pending keys and never deletes them silently', async () => {
  state.rows.set('v2:errand:urge:attempt:["user-a","school-a","order-a"]', '{')
  const scope = await errandUrgeScope('order-a')
  expect(() => scope.prepare()).toThrow('Invalid saved errand urge')
  expect(state.rows.get('v2:errand:urge:attempt:["user-a","school-a","order-a"]')).toBe('{')
})

it('does not let an old identity scope clear a newer identity receipt', async () => {
  const old = await errandUrgeScope('order-a')
  const oldKey = old.prepare()
  state.userId = 'user-b'
  state.generation++
  const current = await errandUrgeScope('order-a')
  const newKey = current.prepare()
  old.acknowledge(oldKey)
  expect(current.prepare()).toBe(newKey)
})
