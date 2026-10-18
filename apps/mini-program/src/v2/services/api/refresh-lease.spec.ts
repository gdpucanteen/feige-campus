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

  it('waitForCrossTabRefresh：令牌换新即返回新值', async () => {
    let access: string | null = 'old'
    const hooks = { getAccessToken: () => access }
    const pending = waitForCrossTabRefresh(hooks, 'old')
    setTimeout(() => { access = 'new' }, 150)
    await expect(pending).resolves.toEqual({ kind: 'token', token: 'new' })
  })

  it('waitForCrossTabRefresh：令牌被清（null）→ 判 unavailable（保留令牌、不登出）', async () => {
    let access: string | null = 'old'
    const hooks = { getAccessToken: () => access }
    const pending = waitForCrossTabRefresh(hooks, 'old')
    setTimeout(() => { access = null }, 150)
    await expect(pending).resolves.toEqual({ kind: 'unavailable' })
  })

  it('waitForCrossTabRefresh：持有者租约已过期 → takeover（等待方补位自己刷）', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(1700000000000)
    // 另一标签占着租约但已超过 TTL（likely 已死，不再心跳）
    localStorage.setItem('feige_refresh_lease', JSON.stringify({ tab: 'tab-dead', startedAt: Date.now() - 10001 }))
    const hooks = { getAccessToken: () => 'old' }
    const pending = waitForCrossTabRefresh(hooks, 'old')
    await vi.advanceTimersByTimeAsync(200)
    await expect(pending).resolves.toEqual({ kind: 'takeover' })
  })
})
