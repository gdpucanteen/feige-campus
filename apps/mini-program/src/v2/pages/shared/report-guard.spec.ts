/**
 * 举报防滥用前端限频用例：本地冷却窗打戳/读数/出窗；存储缺失或脏值时不抛错。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const storage = new Map<string, unknown>()

vi.mock('@tarojs/taro', () => ({
  default: {
    getStorageSync: vi.fn((key: string) => (storage.has(key) ? storage.get(key) : '')),
    setStorageSync: vi.fn((key: string, value: unknown) => { storage.set(key, value) }),
  },
}))

import {
  isReportInCooldown,
  markReportSubmitted,
  reportCooldownRemainingMs,
  REPORT_COOLDOWN_MS,
  REPORT_GUARD_STORAGE_KEY,
} from './report-guard'

beforeEach(() => {
  storage.clear()
})

describe('report-guard 本地冷却窗', () => {
  it('未打戳时不在冷却窗', () => {
    expect(isReportInCooldown(1_000_000)).toBe(false)
    expect(reportCooldownRemainingMs(1_000_000)).toBe(0)
  })

  it('打戳后 60 秒内处于冷却窗，剩余毫秒随时间递减', () => {
    const now = 1_000_000
    markReportSubmitted(now)
    expect(isReportInCooldown(now + 1_000)).toBe(true)
    expect(reportCooldownRemainingMs(now + 1_000)).toBe(REPORT_COOLDOWN_MS - 1_000)
  })

  it('超过冷却窗后自动出窗', () => {
    const now = 1_000_000
    markReportSubmitted(now)
    expect(isReportInCooldown(now + REPORT_COOLDOWN_MS)).toBe(false)
    expect(reportCooldownRemainingMs(now + REPORT_COOLDOWN_MS)).toBe(0)
  })

  it('脏值（非数字/负数）按无戳处理，不抛错', () => {
    storage.set(REPORT_GUARD_STORAGE_KEY, 'not-a-number')
    expect(isReportInCooldown(Date.now())).toBe(false)
    storage.set(REPORT_GUARD_STORAGE_KEY, -5)
    expect(isReportInCooldown(Date.now())).toBe(false)
  })

  it('重复打戳刷新冷却窗起点', () => {
    const first = 1_000_000
    markReportSubmitted(first)
    markReportSubmitted(first + 30_000)
    // 第二次打戳后 1 秒：距第二次打戳仅 1s，仍在窗内
    expect(isReportInCooldown(first + 31_000)).toBe(true)
  })
})
