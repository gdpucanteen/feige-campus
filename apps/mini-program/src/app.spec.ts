import { describe, it, expect, vi, beforeEach } from 'vitest'

const { mockApp, mockTaro, mockApiClient } = vi.hoisted(() => ({
  mockApp: {
    use: vi.fn(),
    component: null as unknown,
    config: {} as { errorHandler?: unknown },
  },
  mockTaro: {
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    reLaunch: vi.fn(() => Promise.resolve()),
    onError: vi.fn(),
    onUnhandledRejection: vi.fn(),
    onPageNotFound: vi.fn(),
  },
  mockApiClient: {
    onUnauthorized: vi.fn(),
    onClientUpgrade: vi.fn(),
    onWriteFrozen: vi.fn(),
  },
}))

vi.mock('vue', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue')>()
  return { ...actual, createApp: (component: unknown) => { mockApp.component = component; return mockApp } }
})
vi.mock('@tarojs/taro', () => ({ default: mockTaro }))
vi.mock('./v2/services/api/client', () => ({ apiClient: mockApiClient }))

describe('app entry', () => {
  beforeEach(() => { vi.clearAllMocks(); vi.resetModules() })

  it('creates the app with a Taro-compatible root options object', async () => {
    const app = await import('./app')
    expect(mockApp.component).toEqual({ onShow: expect.any(Function) })
    expect(app.default).toBe(mockApp)
  })

  it('does not install V1-only plugins', async () => {
    await import('./app')
    // 2026-10-18 i18n 接入（P3 §5.3.1）：唯一允许挂载的插件是 vue-i18n 实例
    // （V2 四语言基础设施）；V1 的 Pinia/VueRouter/ElementPlus 等一律不挂。
    expect(mockApp.use).toHaveBeenCalledTimes(1)
    const plugin = mockApp.use.mock.calls[0]?.[0] as { install?: unknown; global?: unknown }
    expect(typeof plugin?.install, 'Vue 插件契约（install 函数）').toBe('function')
    expect(plugin?.global, 'vue-i18n 实例的 global 组合器').toBeDefined()
  })

  it('全局接线：401 统一送回登录页；错误捕获与 404 兜底全部注册', async () => {
    await import('./app')
    expect(mockApiClient.onUnauthorized).toHaveBeenCalledTimes(1)
    expect(mockTaro.onError).toHaveBeenCalledTimes(1)
    expect(mockTaro.onUnhandledRejection).toHaveBeenCalledTimes(1)
    expect(mockTaro.onPageNotFound).toHaveBeenCalledTimes(1)
    expect(typeof mockApp.config.errorHandler).toBe('function')

    // 会话死亡 → reLaunch 登录页（任意页面 401 不再死胡同）
    const unauthorizedHandler = mockApiClient.onUnauthorized.mock.calls[0]?.[0] as () => void
    unauthorizedHandler()
    expect(mockTaro.reLaunch).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
  })
})
