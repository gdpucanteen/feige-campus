/**
 * 账号受限态（禁言 / 拉黑）客户端骨架单测。
 *
 * 覆盖点：
 *  - formatMuteRemaining 的"剩余时间"口径（永久 / 过期 / 非法 / 天时 / 时分 / 分四种粒度）；
 *  - applyRestrictionFromServer 注入与恢复（null 回落 NONE）；
 *  - assertWriteAllowed 三种受限态的弹窗文案与放行/拒绝返回；
 *  - alertAccountRestrictionOnEnter 的"每会话只弹一次"语义（靠 resetModules 拿全新模块实例）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { formatMuteRemaining, restrictionFromProfile } from './account-restriction'

const { taro } = vi.hoisted(() => ({
  taro: {
    showModal: vi.fn(() => Promise.resolve({ confirm: true })),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

type AccountRestrictionModule = typeof import('./account-restriction')

/** 模块级可变状态（restriction ref / bannedAlertShownThisSession）需全新实例隔离。 */
async function freshModule(): Promise<AccountRestrictionModule> {
  vi.resetModules()
  return import('./account-restriction')
}

/** 相对当前时刻的 RFC3339 到期时间（进程时区钉在 UTC，期望值不受机器时区影响）。 */
function expiresAfter(ms: number): string {
  return new Date(Date.now() + ms).toISOString()
}

const DAY = 86_400_000
const HOUR = 3_600_000
const MINUTE = 60_000

beforeEach(() => {
  vi.clearAllMocks()
})

describe('formatMuteRemaining（剩余时间口径）', () => {
  it('空值 / 空串直接返回 null', () => {
    expect(formatMuteRemaining(null)).toBeNull()
    expect(formatMuteRemaining(undefined)).toBeNull()
    expect(formatMuteRemaining('')).toBeNull()
  })

  it('非法日期串返回 null（不抛）', () => {
    expect(formatMuteRemaining('not-a-date')).toBeNull()
  })

  it('已过期返回 null（调用方改文案为"永久"或不再提示）', () => {
    expect(formatMuteRemaining(expiresAfter(-2 * DAY))).toBeNull()
  })

  it('跨天：X天X小时（余数不足一小时被抹掉）', () => {
    expect(formatMuteRemaining(expiresAfter(2 * DAY + 3 * HOUR + 29 * MINUTE))).toBe('2天3小时')
  })

  it('当天：X小时X分钟', () => {
    expect(formatMuteRemaining(expiresAfter(3 * HOUR + 30 * MINUTE))).toBe('3小时30分钟')
  })

  it('整小时边界：分钟归零也按小时口径渲染', () => {
    expect(formatMuteRemaining(expiresAfter(HOUR))).toBe('1小时0分钟')
  })

  it('不足一小时：X分钟', () => {
    expect(formatMuteRemaining(expiresAfter(25 * MINUTE))).toBe('25分钟')
  })

  it('不足一分钟：兜底 1 分钟（不出现 0 分钟）', () => {
    expect(formatMuteRemaining(expiresAfter(30_000))).toBe('1分钟')
  })
})

describe('applyRestrictionFromServer / getAccountRestriction', () => {
  it('全新模块默认 NONE', async () => {
    const m = await freshModule()
    expect(m.getAccountRestriction()).toEqual({ kind: 'NONE', muteExpiresAt: null })
  })

  it('注入 MUTED（带到期时间）：快照与响应式 ref 同步更新', async () => {
    const m = await freshModule()
    m.applyRestrictionFromServer({ kind: 'MUTED', muteExpiresAt: expiresAfter(2 * DAY) })
    expect(m.getAccountRestriction().kind).toBe('MUTED')
    expect(m.accountRestriction.value.muteExpiresAt).toContain('T')
  })

  it('注入 BANNED（封号无到期时间）', async () => {
    const m = await freshModule()
    m.applyRestrictionFromServer({ kind: 'BANNED', muteExpiresAt: null })
    expect(m.getAccountRestriction().kind).toBe('BANNED')
  })

  it('传 null / undefined 恢复 NONE', async () => {
    const m = await freshModule()
    m.applyRestrictionFromServer({ kind: 'BANNED', muteExpiresAt: null })
    m.applyRestrictionFromServer(null)
    expect(m.getAccountRestriction()).toEqual({ kind: 'NONE', muteExpiresAt: null })
    m.applyRestrictionFromServer(undefined as unknown as null)
    expect(m.getAccountRestriction().kind).toBe('NONE')
  })

  it('applyRestrictionFromProfile：/me 的 mutedUntil 在未来 → MUTED；缺席/过期 → NONE', async () => {
    const m = await freshModule()
    const future = new Date(Date.now() + 3_600_000).toISOString()
    m.applyRestrictionFromProfile({ mutedUntil: future })
    expect(m.getAccountRestriction()).toEqual({ kind: 'MUTED', muteExpiresAt: future })
    m.applyRestrictionFromProfile({ mutedUntil: new Date(Date.now() - 60_000).toISOString() })
    expect(m.getAccountRestriction().kind).toBe('NONE')
    m.applyRestrictionFromProfile({})
    expect(m.getAccountRestriction().kind).toBe('NONE')
  })
})

describe('assertWriteAllowed（写操作守卫）', () => {
  it('NONE 放行且不弹窗', async () => {
    const m = await freshModule()
    await expect(m.assertWriteAllowed()).resolves.toBe(true)
    expect(taro.showModal).not.toHaveBeenCalled()
  })

  it('BANNED：弹"账号已被限制使用"并拒绝', async () => {
    const m = await freshModule()
    m.applyRestrictionFromServer({ kind: 'BANNED', muteExpiresAt: null })
    await expect(m.assertWriteAllowed()).resolves.toBe(false)
    expect(taro.showModal).toHaveBeenCalledWith({
      title: '提示',
      content: '账号已被限制使用',
      showCancel: false,
    })
  })

  it('MUTED：弹"您已被禁言，剩余时间：X天X小时"并拒绝', async () => {
    const m = await freshModule()
    m.applyRestrictionFromServer({ kind: 'MUTED', muteExpiresAt: expiresAfter(2 * DAY + 3 * HOUR) })
    await expect(m.assertWriteAllowed()).resolves.toBe(false)
    expect(taro.showModal).toHaveBeenCalledWith({
      title: '提示',
      content: '您已被禁言，剩余时间：2天3小时',
      showCancel: false,
    })
  })

  it('MUTED 且无到期时间（永久禁言）：剩余时间回落"永久"', async () => {
    const m = await freshModule()
    m.applyRestrictionFromServer({ kind: 'MUTED', muteExpiresAt: null })
    await expect(m.assertWriteAllowed()).resolves.toBe(false)
    expect(taro.showModal).toHaveBeenCalledWith({
      title: '提示',
      content: '您已被禁言，剩余时间：永久',
      showCancel: false,
    })
  })
})

describe('alertAccountRestrictionOnEnter（进页面守卫）', () => {
  it('非 BANNED 不弹窗', async () => {
    const m = await freshModule()
    m.applyRestrictionFromServer({ kind: 'MUTED', muteExpiresAt: expiresAfter(DAY) })
    m.alertAccountRestrictionOnEnter()
    expect(taro.showModal).not.toHaveBeenCalled()
  })

  it('/auth/me 的 mutedUntil 在未来 → MUTED；过期/缺席 → NONE', () => {
    expect(restrictionFromProfile({})).toEqual({ kind: 'NONE', muteExpiresAt: null })
    expect(restrictionFromProfile({ mutedUntil: null })).toEqual({ kind: 'NONE', muteExpiresAt: null })
    expect(restrictionFromProfile({ mutedUntil: new Date(Date.now() - 60_000).toISOString() }))
      .toEqual({ kind: 'NONE', muteExpiresAt: null })
    const future = new Date(Date.now() + 3_600_000).toISOString()
    expect(restrictionFromProfile({ mutedUntil: future }))
      .toEqual({ kind: 'MUTED', muteExpiresAt: future })
  })

  it('BANNED 首次进入弹一次；同会话再次进入不叠窗', async () => {
    const m = await freshModule()
    m.applyRestrictionFromServer({ kind: 'BANNED', muteExpiresAt: null })
    m.alertAccountRestrictionOnEnter()
    m.alertAccountRestrictionOnEnter()
    m.alertAccountRestrictionOnEnter()
    expect(taro.showModal).toHaveBeenCalledTimes(1)
    expect(taro.showModal).toHaveBeenCalledWith({
      title: '提示',
      content: '账号已被限制使用',
      showCancel: false,
    })
  })
})
