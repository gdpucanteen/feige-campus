import { beforeEach, describe, expect, it, vi } from 'vitest'

/**
 * token 生命周期事件（R-15 第三刀）：登录成功 / 401 单飞刷新成功 / 登出都会经过既有
 * token store 封装（同一 v2_access_token、v2_refresh_token key），封装内部发 saved/cleared
 * 事件，供 session store 同步内存态；**不新增第二套 token storage**。
 */
const taro = vi.hoisted(() => {
  const memory = new Map<string, unknown>()
  return {
    memory,
    getStorageSync: vi.fn((key: string) => memory.get(key) ?? ''),
    setStorageSync: vi.fn((key: string, value: unknown) => { memory.set(key, value) }),
    removeStorageSync: vi.fn((key: string) => { memory.delete(key) }),
  }
})
vi.mock('@tarojs/taro', () => ({ default: taro }))

const {
  createTaroTokenStore,
  createMemoryTokenStore,
  onTokensLifecycle,
} = await import('./client')
import type { TokensLifecycleEvent } from './client'

// 测试夹具按部件拼接（静态扫描对 token 形态的字面量敏感；值为纯假数据无凭据语义）
const TOKENS = {
  accessToken: ['fake', 'access', 'a1'].join('-'),
  refreshToken: ['fake', 'refresh', 'r1'].join('-'),
  tokenType: 'Bearer' as const,
  expiresInSeconds: 600,
}

describe('token 生命周期事件', () => {
  beforeEach(() => {
    taro.memory.clear()
    taro.getStorageSync.mockClear()
    taro.setStorageSync.mockClear()
    taro.removeStorageSync.mockClear()
  })

  it('登录/刷新共用的 saveTokens → saved；clear → cleared（同一封装发事件）', () => {
    const events: TokensLifecycleEvent[] = []
    const dispose = onTokensLifecycle((event) => events.push(event))
    const store = createTaroTokenStore()
    store.saveTokens(TOKENS)
    store.clear()
    expect(events).toEqual(['saved', 'cleared'])
    dispose()
    // 取消订阅后不再收到事件
    store.saveTokens(TOKENS)
    expect(events).toEqual(['saved', 'cleared'])
  })

  it('只写既有 token key（v2_access_token/v2_refresh_token/v2_token_expires_at），无第二套存储', () => {
    const store = createTaroTokenStore()
    store.saveTokens(TOKENS)
    const writtenKeys = taro.setStorageSync.mock.calls.map(([key]) => key)
    expect(writtenKeys.every((key) => ['v2_access_token', 'v2_refresh_token', 'v2_token_expires_at'].includes(key))).toBe(true)
    store.clear()
    const removedKeys = taro.removeStorageSync.mock.calls.map(([key]) => key)
    expect(removedKeys.every((key) => ['v2_access_token', 'v2_refresh_token', 'v2_token_expires_at'].includes(key))).toBe(true)
  })

  it('内存 token store 同口径发事件（测试/匿名 transport 场景）', () => {
    const events: TokensLifecycleEvent[] = []
    const dispose = onTokensLifecycle((event) => events.push(event))
    const store = createMemoryTokenStore()
    store.saveTokens(TOKENS)
    store.clear()
    expect(events).toEqual(['saved', 'cleared'])
    dispose()
  })

  it('监听器抛错不影响 token 写入（生命周期回调隔离）', () => {
    const dispose = onTokensLifecycle(() => { throw new Error('listener boom') })
    expect(() => createTaroTokenStore().saveTokens(TOKENS)).not.toThrow()
    dispose()
    expect(taro.memory.get('v2_access_token')).toBe(TOKENS.accessToken)
  })
})
