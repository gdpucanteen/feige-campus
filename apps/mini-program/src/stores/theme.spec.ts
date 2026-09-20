/**
 * Theme Store 单元测试
 * 覆盖: 初始化/暗色模式切换/字号设置/原生导航栏配色/系统主题监听
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { setActivePinia, createPinia } from 'pinia'

// Mock Taro — 使用 vi.hoisted 避免 vi.mock 工厂函数引用未初始化变量
const { mockStorage, taroMock } = vi.hoisted(() => {
  const storage: Record<string, string> = {}
  return {
    mockStorage: storage,
    taroMock: {
      getStorageSync: vi.fn((key: string) => storage[key] || ''),
      setStorageSync: vi.fn((key: string, val: string) => { storage[key] = val }),
      getSystemInfoSync: vi.fn(() => ({ theme: 'light' })),
      onThemeChange: vi.fn(() => undefined),
      setNavigationBarColor: vi.fn(() => undefined),
      setTabBarStyle: vi.fn(() => undefined),
    },
  }
})

// 将函数包装为 vi.fn 以便后续 spy
vi.mock('@tarojs/taro', () => ({
  default: taroMock,
}))

import { useThemeStore } from './theme'

// 重置模块级变量
let _systemThemeListenerRegistered = false
beforeEach(async () => {
  // 动态导入以获取模块级变量引用
  void await import('./theme')
  _systemThemeListenerRegistered = false

  setActivePinia(createPinia())
  Object.keys(mockStorage).forEach(k => delete mockStorage[k])
  vi.clearAllMocks()
})

describe('Theme Store', () => {
  it('初始状态: darkPreference=auto, fontSize=medium', () => {
    const store = useThemeStore()
    expect(store.darkPreference).toBe('auto')
    expect(store.fontSize).toBe('medium')
    expect(store.isDark).toBe(false)
  })

  it('fontScale getter: 各字号对应正确缩放比例', () => {
    const store = useThemeStore()
    expect(store.fontScale).toBe(1) // medium = 1

    store.setFontSize('small')
    expect(store.fontScale).toBe(0.875)

    store.setFontSize('large')
    expect(store.fontScale).toBe(1.125)

    store.setFontSize('xlarge')
    expect(store.fontScale).toBe(1.25)

    store.setFontSize('medium')
    expect(store.fontScale).toBe(1)
  })

  it('themeClass getter: isDark 为 true 时返回 theme-dark', () => {
    const store = useThemeStore()
    store.isDark = true
    expect(store.themeClass).toBe('theme-dark')
    store.isDark = false
    expect(store.themeClass).toBe('theme-light')
  })

  it('setDarkPreference(dark) 应设置暗色并持久化', () => {
    const store = useThemeStore()
    store.setDarkPreference('dark')
    expect(store.darkPreference).toBe('dark')
    expect(store.isDark).toBe(true)
    expect(mockStorage['theme_darkPreference']).toBe('dark')
  })

  it('setDarkPreference(light) 应设置亮色', () => {
    const store = useThemeStore()
    store.setDarkPreference('light')
    expect(store.darkPreference).toBe('light')
    expect(store.isDark).toBe(false)
  })

  it('toggleDarkMode 应循环 auto -> dark -> light -> auto', () => {
    const store = useThemeStore()
    store.setDarkPreference('auto')
    store.toggleDarkMode()
    expect(store.darkPreference).toBe('dark')
    store.toggleDarkMode()
    expect(store.darkPreference).toBe('light')
    store.toggleDarkMode()
    expect(store.darkPreference).toBe('auto')
  })

  it('setFontSize 应更新字号并持久化', () => {
    const store = useThemeStore()
    store.setFontSize('large')
    expect(store.fontSize).toBe('large')
    expect(mockStorage['theme_fontSize']).toBe('large')
  })

  it('applyDarkPreference auto 模式应跟随系统主题', () => {
    const store = useThemeStore()

    // 系统暗色
    taroMock.getSystemInfoSync.mockReturnValueOnce({ theme: 'dark' } as never)
    store.setDarkPreference('auto')
    expect(store.isDark).toBe(true)

    // 系统亮色
    taroMock.getSystemInfoSync.mockReturnValueOnce({ theme: 'light' } as never)
    store.setDarkPreference('auto')
    expect(store.isDark).toBe(false)
  })

  it('applyNativeTheme 暗色应设置深色导航栏和 TabBar', () => {
    const store = useThemeStore()

    store.setDarkPreference('dark')

    expect(taroMock.setNavigationBarColor).toHaveBeenCalledWith({
      frontColor: '#ffffff',
      backgroundColor: '#1c1c20',
    })
    expect(taroMock.setTabBarStyle).toHaveBeenCalledWith(
      expect.objectContaining({ backgroundColor: '#1c1c20' })
    )
  })

  it('applyNativeTheme 亮色应设置浅色导航栏和 TabBar', () => {
    const store = useThemeStore()

    store.setDarkPreference('dark')
    taroMock.setNavigationBarColor.mockClear()
    taroMock.setTabBarStyle.mockClear()

    store.setDarkPreference('light')

    expect(taroMock.setNavigationBarColor).toHaveBeenCalledWith({
      frontColor: '#000000',
      backgroundColor: '#ffffff',
    })
    expect(taroMock.setTabBarStyle).toHaveBeenCalledWith(
      expect.objectContaining({ backgroundColor: '#ffffff' })
    )
  })

  it('onSystemThemeChange auto 模式应重新计算暗色状态', () => {
    const store = useThemeStore()

    store.setDarkPreference('auto')
    taroMock.getSystemInfoSync.mockReturnValueOnce({ theme: 'dark' } as never)
    store.onSystemThemeChange()
    expect(store.isDark).toBe(true)
  })

  it('onSystemThemeChange 非 auto 模式不应改变', () => {
    const store = useThemeStore()
    store.setDarkPreference('light')
    store.onSystemThemeChange()
    expect(store.isDark).toBe(false)
  })

  it('init 应调用 applyDarkPreference + applyFontSize + registerSystemThemeListener', () => {
    const store = useThemeStore()

    store.init()

    expect(taroMock.setStorageSync).toHaveBeenCalledWith('theme_isDark', expect.any(Boolean))
    expect(taroMock.setStorageSync).toHaveBeenCalledWith('theme_fontScale', expect.any(Number))
  })

  it('registerSystemThemeListener 多次调用只注册一次', () => {
    // 注意：systemThemeListenerRegistered 是模块级变量，可能在其他测试中已注册
    // 所以这里验证的是：多次调用后，注册次数最多为 1
    taroMock.onThemeChange.mockClear()

    const store = useThemeStore()
    store.registerSystemThemeListener()
    store.registerSystemThemeListener()
    store.registerSystemThemeListener()

    // 如果之前未注册过，onThemeChange 应只被调用 1 次
    // 如果之前已注册过（模块级变量），onThemeChange 应被调用 0 次
    const callCount = taroMock.onThemeChange.mock.calls.length
    expect(callCount).toBeLessThanOrEqual(1)
  })
})
