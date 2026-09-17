/**
 * useThemeTokens composable 补充测试 — 缓存命中/过期/解析失败/非法 key/刷新
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const { getConfig, removeStorageSync } = vi.hoisted(() => ({
  getConfig: vi.fn(),
  removeStorageSync: vi.fn(),
}))

const storage = new Map<string, unknown>()

vi.mock('@tarojs/taro', () => ({
  default: {
    getStorageSync: vi.fn((k: string) => storage.get(k)),
    setStorageSync: vi.fn((k: string, v: unknown) => {
      storage.set(k, v)
    }),
    removeStorageSync: (...args: unknown[]) => {
      storage.delete(args[0] as string)
      removeStorageSync(...args)
    },
  },
}))

vi.mock('@/services/api', () => ({
  commonApi: { getConfig },
}))

vi.mock('@/stores/auth', () => ({
  useAuthStoreInjected: () => ({ schoolId: 3 }),
}))

import {
  applyThemeTokens,
  getCachedThemeTokens,
  refreshThemeTokens,
} from '@/composables/useThemeTokens'

describe('useThemeTokens', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    storage.clear()
    document.documentElement.removeAttribute('style')
  })

  it('缓存未过期时直接应用缓存', async () => {
    storage.set('theme_tokens_cache', {
      tokens: { accent: '#FF6B35' },
      timestamp: Date.now(),
    })
    await applyThemeTokens()
    expect(getConfig).not.toHaveBeenCalled()
    expect(document.documentElement.style.getPropertyValue('--accent')).toBe('#FF6B35')
  })

  it('缓存过期后重新拉取', async () => {
    storage.set('theme_tokens_cache', {
      tokens: { accent: '#111111' },
      timestamp: Date.now() - 6 * 60 * 1000,
    })
    getConfig.mockResolvedValue({ configValue: '{"accent":"#222222"}' })
    await applyThemeTokens()
    expect(getConfig).toHaveBeenCalledWith(3, 'theme.tokens')
    expect(document.documentElement.style.getPropertyValue('--accent')).toBe('#222222')
  })

  it('配置非法 JSON 时返回 null 不写变量', async () => {
    getConfig.mockResolvedValue({ configValue: '{bad json' })
    await applyThemeTokens()
    expect(document.documentElement.style.getPropertyValue('--accent')).toBe('')
  })

  it('无 configValue 时使用 tokens 字段', async () => {
    getConfig.mockResolvedValue({ tokens: { secondary: '#2EC4B6' } })
    await applyThemeTokens()
    expect(document.documentElement.style.getPropertyValue('--secondary')).toBe('#2EC4B6')
  })

  it('key 含非法字符时净化', async () => {
    getConfig.mockResolvedValue({ configValue: '{"bad key!":"#333333"}' })
    await applyThemeTokens()
    expect(document.documentElement.style.getPropertyValue('--badkey')).toBe('#333333')
  })

  it('拉取异常时静默', async () => {
    getConfig.mockRejectedValue(new Error('net'))
    await applyThemeTokens()
    expect(document.documentElement.style.getPropertyValue('--accent')).toBe('')
  })

  it('getCachedThemeTokens 过期返回 null', () => {
    storage.set('theme_tokens_cache', {
      tokens: { accent: '#1' },
      timestamp: Date.now() - 10 * 60 * 1000,
    })
    expect(getCachedThemeTokens()).toBeNull()
  })

  it('refreshThemeTokens 清缓存并重拉', async () => {
    storage.set('theme_tokens_cache', {
      tokens: { accent: '#1' },
      timestamp: Date.now(),
    })
    getConfig.mockResolvedValue({ configValue: '{"accent":"#FF6B35"}' })
    await refreshThemeTokens()
    expect(removeStorageSync).toHaveBeenCalledWith('theme_tokens_cache')
    expect(getConfig).toHaveBeenCalled()
    expect(document.documentElement.style.getPropertyValue('--accent')).toBe('#FF6B35')
  })
})
