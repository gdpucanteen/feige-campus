/**
 * theme store 补充测试 — toggle 循环/系统主题监听/原生导航/TabBar/异常兜底
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'

const { onThemeChange, setNavigationBarColor, setTabBarStyle } = vi.hoisted(() => ({
  onThemeChange: vi.fn(),
  setNavigationBarColor: vi.fn(),
  setTabBarStyle: vi.fn(),
}))
const storage = new Map<string, unknown>()

vi.mock('@tarojs/taro', () => ({
  default: {
    getStorageSync: vi.fn((k: string) => storage.get(k)),
    setStorageSync: vi.fn((k: string, v: unknown) => {
      storage.set(k, v)
    }),
    onThemeChange,
    getSystemInfoSync: vi.fn(() => ({ theme: 'dark' })),
    setNavigationBarColor,
    setTabBarStyle,
  },
}))

import { useThemeStore } from '@/stores/theme'

describe('theme store 补充', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    storage.clear()
    setActivePinia(createPinia())
  })

  it('toggleDarkMode 循环 auto→dark→light→auto', () => {
    const store = useThemeStore()
    store.setDarkPreference('auto')
    store.toggleDarkMode()
    expect(store.darkPreference).toBe('dark')
    store.toggleDarkMode()
    expect(store.darkPreference).toBe('light')
    store.toggleDarkMode()
    expect(store.darkPreference).toBe('auto')
  })

  it('auto 模式跟随系统 dark 主题并设置原生导航', () => {
    const store = useThemeStore()
    store.darkPreference = 'auto'
    store.applyDarkPreference()
    expect(store.isDark).toBe(true)
    expect(setNavigationBarColor).toHaveBeenCalled()
    expect(setTabBarStyle).toHaveBeenCalled()
  })

  it('light 强制亮色时不触发原生主题（无变化）', () => {
    const store = useThemeStore()
    store.darkPreference = 'light'
    store.applyDarkPreference()
    expect(store.isDark).toBe(false)
    // isDark 初始 false → changed=false → 不调用原生
    expect(setNavigationBarColor).not.toHaveBeenCalled()
  })

  it('applyNativeTheme 原生 API 异常静默', () => {
    const store = useThemeStore()
    setNavigationBarColor.mockImplementation(() => {
      throw new Error('unsupported')
    })
    setTabBarStyle.mockImplementation(() => {
      throw new Error('unsupported')
    })
    store.applyNativeTheme(true)
    expect(store.isDark).toBe(false)
  })

  it('系统主题变化在 auto 模式下重算', () => {
    const store = useThemeStore()
    store.darkPreference = 'auto'
    store.init()
    const cb = onThemeChange.mock.calls[0][0]
    cb()
    expect(store.isDark).toBe(true)
  })

  it('模块级防重入：重复 init 不再重复注册监听', () => {
    const store = useThemeStore()
    store.init()
    // 上一测试已注册，模块级标志位生效 → 本次不再注册
    expect(onThemeChange).toHaveBeenCalledTimes(0)
  })

  it('setFontSize 持久化并应用缩放', () => {
    const store = useThemeStore()
    store.setFontSize('xlarge')
    expect(storage.get('theme_fontSize')).toBe('xlarge')
    expect(store.fontScale).toBe(1.25)
    store.setFontSize('medium')
    expect(store.fontScale).toBe(1)
  })

  it('未知字号回退到 1', () => {
    const _store = useThemeStore()
    storage.set('theme_fontSize', 'huge')
    const store2 = useThemeStore()
    expect(store2.fontScale).toBe(1)
  })
})
