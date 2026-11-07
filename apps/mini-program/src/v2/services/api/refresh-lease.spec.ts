import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  acquireRefreshLease,
  releaseRefreshLease,
  startRefreshLeaseHeartbeat,
  waitForCrossTabRefresh,
} from './refresh-lease'

// 最小 localStorage/sessionStorage 替身：按 tab 分库模拟"同源多标签各自一套会话存储"
function makeStorage() {
  const map = new Map<string, string>()
  return {
    getItem: (k: string) => (map.has(k) ? (map.get(k) as string) : null),
    setItem: (k: string, v: string) => void map.set(k, String(v)),
    removeItem: (k: string) => void map.delete(k),
    clear: () => map.clear(),
  }
}

describe('refresh-lease（跨标签刷新单飞）', () => {
  beforeEach(() => {
    vi.stubGlobal('window', {})
    vi.stubGlobal('localStorage', makeStorage())
    vi.stubGlobal('sessionStorage', makeStorage())
    vi.stubGlobal('performance', { now: () => Date.now() })
  })
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })

  it('首抢成功后：同标签可复用；TTL 内他人标签等待；过期可被抢', async () => {
    // 假时间驱动（确定性）：租约 TTL 10s，跨标签等待/过期判定都依赖 Date.now
    vi.useFakeTimers()
    vi.setSystemTime(1700000000000)
    expect(await acquireRefreshLease()).toBe(true)
    expect(await acquireRefreshLease()).toBe(true) // 同标签串行刷新：持有者本人可复用
    // 模拟另一标签：sessionStorage 换新（不同 tabId）；localStorage（租约所在）同源共享不变
    vi.stubGlobal('sessionStorage', makeStorage())
    vi.setSystemTime(1700000000000 + 5000)
    expect(await acquireRefreshLease()).toBe(false) // TTL 内：他人标签等待
    vi.setSystemTime(1700000000000 + 10001)
    expect(await acquireRefreshLease()).toBe(true) // TTL 过：租约可被抢走
  })

  it('P2-15 回归：Web Locks 可用时获取原子化——并发双抢只有一方持有', async () => {
    // 模拟 Web Locks：把回调串行化（真实实现按抢锁顺序排队）
    const seq = <T,>(body: () => Promise<T>): Promise<T> => body()
    vi.stubGlobal('navigator', { locks: { request: vi.fn((name: string, cb: () => Promise<boolean>) => seq(cb)) } })

    // tabId 由 Date.now+performance 派生——同毫秒会碰撞，用假时间步进区分各步身份
    vi.useFakeTimers()
    vi.setSystemTime(1750000000000)
    const storageA = sessionStorage
    await expect(acquireRefreshLease()).resolves.toBe(true)
    // 换标签 B 身份（整体换 sessionStorage 存根 + 时间步进）：TTL 内他人持有 → false
    vi.setSystemTime(1750000000000 + 1000)
    vi.stubGlobal('sessionStorage', makeStorage())
    await expect(acquireRefreshLease()).resolves.toBe(false)
    // A 释放后 B 可抢：释放必须以持有者身份执行
    vi.setSystemTime(1750000000000 + 2000)
    vi.stubGlobal('sessionStorage', storageA)
    releaseRefreshLease()
    vi.setSystemTime(1750000000000 + 3000)
    vi.stubGlobal('sessionStorage', makeStorage())
    await expect(acquireRefreshLease()).resolves.toBe(true)
    vi.useRealTimers()
    expect(navigator.locks.request).toHaveBeenCalledWith('feige-refresh-lease', expect.any(Function))
    vi.unstubAllGlobals()
  })

  it('release 后租约可被他人获得', async () => {
    expect(await acquireRefreshLease()).toBe(true)
    releaseRefreshLease()
    vi.stubGlobal('sessionStorage', makeStorage())
    expect(await acquireRefreshLease()).toBe(true)
  })

  it('过期租约（>10s）可被抢走', async () => {
    vi.useFakeTimers()
    expect(await acquireRefreshLease()).toBe(true)
    vi.advanceTimersByTime(10001)
    vi.stubGlobal('sessionStorage', makeStorage())
    expect(await acquireRefreshLease()).toBe(true)
  })

  it('waitForCrossTabRefresh：令牌换新 → rotated（复用持有者写入的新令牌）', async () => {
    // 前提：确有他人持租约（否则第一拍就判 lease-freed 交还调用方接手）
    localStorage.setItem('feige_refresh_lease', JSON.stringify({ tab: 'tab-other', startedAt: Date.now() }))
    let access: string | null = 'old'
    const hooks = { getAccessToken: () => access }
    const pending = waitForCrossTabRefresh(hooks, 'old')
    setTimeout(() => { access = 'new' }, 150)
    await expect(pending).resolves.toEqual({ kind: 'rotated', accessToken: 'new' })
  })

  it('waitForCrossTabRefresh：令牌被清 → cleared（只有这种结局才允许登出）', async () => {
    localStorage.setItem('feige_refresh_lease', JSON.stringify({ tab: 'tab-other', startedAt: Date.now() }))
    let access: string | null = 'old'
    const hooks = { getAccessToken: () => access }
    const pending = waitForCrossTabRefresh(hooks, 'old')
    setTimeout(() => { access = null }, 150)
    await expect(pending).resolves.toEqual({ kind: 'cleared' })
  })

  it('waitForCrossTabRefresh：已无租约 → lease-freed，立刻交还调用方接手（不拖满窗口）', async () => {
    const started = Date.now()
    await expect(
      waitForCrossTabRefresh({ getAccessToken: () => 'old' }, 'old'),
    ).resolves.toEqual({ kind: 'lease-freed' })
    expect(Date.now() - started).toBeLessThan(2000)
  })

  it('waitForCrossTabRefresh：他人持租约且令牌一直不变 → 等租约过期后lease-freed（不是登出）', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(1700000000000)
    localStorage.setItem('feige_refresh_lease', JSON.stringify({ tab: 'tab-other', startedAt: Date.now() }))
    const pending = waitForCrossTabRefresh({ getAccessToken: () => 'old' }, 'old')
    // TTL 10s（+600ms 抖动容忍）之前不能判死，否则又变成"另一个标签慢一点就被登出"
    await vi.advanceTimersByTimeAsync(9000)
    await vi.advanceTimersByTimeAsync(2000)
    await expect(pending).resolves.toEqual({ kind: 'lease-freed' })
  })

  it('心跳续期：持有者刷新期间租约不过期，他人抢不走（防并发刷新误判）', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(1700000000000)
    expect(await acquireRefreshLease()).toBe(true)
    const stop = startRefreshLeaseHeartbeat()
    await vi.advanceTimersByTimeAsync(12000) // 超过一个 TTL
    vi.stubGlobal('sessionStorage', makeStorage())
    expect(await acquireRefreshLease()).toBe(false) // 心跳把租约一直顶在有效期
    stop()
    await vi.advanceTimersByTimeAsync(11000) // 停跳后不再续期
    expect(await acquireRefreshLease()).toBe(true)
  })
})
