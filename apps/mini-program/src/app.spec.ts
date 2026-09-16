/**
 * app.ts 应用入口测试
 * 覆盖: createApp, pinia 注入, i18n 安装, auth 依赖注入, 模块初始化
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock 所有依赖
const { mockPinia, mockI18n, mockInitLocaleModules, mockSyncLocaleToBackend,
  mockGetCurrentLocale, mockUseAuthStoreInjected, mockInitSensitiveWords,
  mockApp } = vi.hoisted(() => ({
  mockPinia: { install: vi.fn() },
  mockI18n: { install: vi.fn() },
  mockInitLocaleModules: vi.fn().mockResolvedValue(undefined),
  mockSyncLocaleToBackend: vi.fn(),
  mockGetCurrentLocale: vi.fn(() => 'zh-CN'),
  mockUseAuthStoreInjected: vi.fn(),
  mockInitSensitiveWords: vi.fn().mockResolvedValue(undefined),
  mockApp: {
    use: vi.fn(),
  },
}))

vi.mock('vue', () => ({
  createApp: () => mockApp,
}))
vi.mock('pinia', () => ({
  createPinia: () => mockPinia,
}))
vi.mock('@feige/i18n', () => ({
  default: mockI18n,
  initLocaleModules: mockInitLocaleModules,
  syncLocaleToBackend: mockSyncLocaleToBackend,
  getCurrentLocale: mockGetCurrentLocale,
}))
vi.mock('./app.vue', () => ({ default: {} }))
vi.mock('./stores/auth', () => ({
  useAuthStoreInjected: mockUseAuthStoreInjected,
}))
vi.mock('@/composables/useContentModeration', () => ({
  initSensitiveWords: mockInitSensitiveWords,
}))

describe('app.ts 应用入口', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    // 重新导入以触发模块执行
    vi.resetModules()

    // 重新设置 mocks
    vi.doMock('vue', () => ({
      createApp: () => mockApp,
    }))
    vi.doMock('pinia', () => ({
      createPinia: () => mockPinia,
    }))
    vi.doMock('@feige/i18n', () => ({
      default: mockI18n,
      initLocaleModules: mockInitLocaleModules,
      syncLocaleToBackend: mockSyncLocaleToBackend,
      getCurrentLocale: mockGetCurrentLocale,
    }))
    vi.doMock('./app.vue', () => ({ default: {} }))
    vi.doMock('./stores/auth', () => ({
      useAuthStoreInjected: mockUseAuthStoreInjected,
    }))
    vi.doMock('@/composables/useContentModeration', () => ({
      initSensitiveWords: mockInitSensitiveWords,
    }))
  })

  it('应创建应用并安装 pinia 和 i18n', async () => {
    await import('./app')
    expect(mockApp.use).toHaveBeenCalledWith(mockPinia)
    expect(mockApp.use).toHaveBeenCalledWith(mockI18n)
  })

  it('应调用 useAuthStoreInjected 注入认证状态', async () => {
    await import('./app')
    expect(mockUseAuthStoreInjected).toHaveBeenCalled()
  })

  it('应调用 initLocaleModules 动载国际化模块', async () => {
    await import('./app')
    // initLocaleModules 包在 restoreServerLocale 异步链内，需 flush 微任务
    await flushPromises()
    expect(mockInitLocaleModules).toHaveBeenCalled()
  })

  it('应调用 syncLocaleToBackend 同步语言偏好', async () => {
    await import('./app')
    await flushPromises()
    expect(mockSyncLocaleToBackend).toHaveBeenCalledWith('zh-CN')
  })

  it('应调用 initSensitiveWords 初始化敏感词库', async () => {
    await import('./app')
    expect(mockInitSensitiveWords).toHaveBeenCalled()
  })

  it('initLocaleModules 失败应打印 warn', async () => {
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => undefined)
    mockInitLocaleModules.mockRejectedValueOnce(new Error('i18n error'))
    await import('./app')
    await flushPromises()
    expect(warnSpy).toHaveBeenCalled()
    warnSpy.mockRestore()
  })

  it('initSensitiveWords 失败应打印 warn', async () => {
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => undefined)
    mockInitSensitiveWords.mockRejectedValueOnce(new Error('moderation error'))
    await import('./app')
    await flushPromises()
    expect(warnSpy).toHaveBeenCalled()
    warnSpy.mockRestore()
  })
})

// 手动 flush 微任务
function flushPromises(): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, 0))
}
