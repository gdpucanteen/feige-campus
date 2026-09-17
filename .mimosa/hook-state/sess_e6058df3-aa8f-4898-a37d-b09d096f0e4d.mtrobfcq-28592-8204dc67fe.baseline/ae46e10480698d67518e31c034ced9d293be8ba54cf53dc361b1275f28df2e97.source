/**
 * main.ts 单元测试
 * 注意: 本测试需要在模块加载时验证副作用调用
 * clearMocks:true 会清除这些调用记录，因此在本文件中禁用
 */
// @vitest-environment jsdom
import { describe, it, expect, vi } from 'vitest'

// 禁用 clearMocks 以保留模块加载期间的 mock 调用记录
vi.setConfig({ clearMocks: false, restoreMocks: false, mockReset: false })

const { mockApp, mockCreateApp, mockSetSchoolIdProvider, mockInitLocale, mockSyncLocale, mockSentryInit } = vi.hoisted(() => ({
  mockApp: { use: vi.fn().mockReturnThis(), mount: vi.fn().mockReturnThis() },
  mockCreateApp: vi.fn(() => mockApp),
  mockSetSchoolIdProvider: vi.fn(),
  mockInitLocale: vi.fn().mockResolvedValue(undefined),
  mockSyncLocale: vi.fn(),
  mockSentryInit: vi.fn(),
}))

vi.mock('vue', () => ({ createApp: mockCreateApp }))
vi.mock('pinia', () => ({ createPinia: vi.fn(() => ({})) }))
vi.mock('@sentry/vue', () => ({ init: mockSentryInit, browserTracingIntegration: vi.fn(() => ({})) }))
vi.mock('element-plus/dist/index.css', () => ({}))
vi.mock('element-plus/theme-chalk/dark/css-vars.css', () => ({}))
vi.mock('@feige/i18n', () => ({
  default: { global: { locale: { value: 'zh-CN' } } },
  initLocaleModules: mockInitLocale,
  syncLocaleToBackend: mockSyncLocale,
}))
vi.mock('./App.vue', () => ({ default: { name: 'App' } }))
vi.mock('./router', () => ({ default: {} }))
vi.mock('@/api', () => ({ setSchoolIdProvider: mockSetSchoolIdProvider }))
vi.mock('./stores', () => ({ useAuthStore: vi.fn(() => ({ schoolId: 1 })) }))
vi.mock('./styles/index.css', () => ({}))

// 导入 main.ts 以触发模块执行
import './main'

describe('main.ts', () => {
  it('应调用 createApp 创建应用', () => {
    expect(mockCreateApp).toHaveBeenCalled()
  })

  it('应注册 schoolIdProvider', () => {
    expect(mockSetSchoolIdProvider).toHaveBeenCalled()
    const provider = mockSetSchoolIdProvider.mock.calls[0][0]
    expect(provider()).toBe(1)
  })

  it('应调用 initLocaleModules', () => {
    expect(mockInitLocale).toHaveBeenCalled()
  })

  it('应调用 syncLocaleToBackend', () => {
    expect(mockSyncLocale).toHaveBeenCalledWith('zh-CN')
  })

  it('应注册 Pinia', () => {
    expect(mockApp.use).toHaveBeenCalled()
  })
})
