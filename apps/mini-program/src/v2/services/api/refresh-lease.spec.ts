import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { acquireRefreshLease, releaseRefreshLease, waitForCrossTabRefresh } from './refresh-lease'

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

  it('waitForCrossTabRefresh：令牌换新即返回 reused（携带新令牌）', async () => {
    let access: string | null = 'old'
    const hooks = { getAccessToken: () => access, tryAcquireLease: async () => false }
    const pending = waitForCrossTabRefresh(hooks, 'old')
    setTimeout(() => { access = 'new' }, 150)
    await expect(pending).resolves.toEqual({ status: 'reused', token: 'new' })
  })

  it('waitForCrossTabRefresh：令牌被清（null）→ dead（同步登出）', async () => {
    let access: string | null = 'old'
    const hooks = { getAccessToken: () => access, tryAcquireLease: async () => false }
    const pending = waitForCrossTabRefresh(hooks, 'old')
    setTimeout(() => { access = null }, 150)
    await expect(pending).resolves.toEqual({ status: 'dead' })
  })

  it('waitForCrossTabRefresh：租约失效可被抢 → takeover（本标签接手，而非登出）', async () => {
    // 持有者已死：令牌一直不变，但租约可被抢到 → 等待方接手自己刷
    const hooks = { getAccessToken: () => 'old' as string | null, tryAcquireLease: async () => true }
    await expect(waitForCrossTabRefresh(hooks, 'old')).resolves.toEqual({ status: 'takeover' })
  })

  it('waitForCrossTabRefresh：租约始终被占且不产出令牌 → unavailable（保留令牌，不登出）', async () => {
    vi.useFakeTimers()
    // 令牌不变、租约抢不到：等满窗口即判 unavailable，而不是误判为 dead
    const hooks = { getAccessToken: () => 'old' as string | null, tryAcquireLease: async () => false }
    const pending = waitForCrossTabRefresh(hooks, 'old')
    await vi.advanceTimersByTimeAsync(6000)
    await expect(pending).resolves.toEqual({ status: 'unavailable' })
  })
})
