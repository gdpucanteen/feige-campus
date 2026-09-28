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
vi.mock('./app.vue', () => ({ default: { name: 'App' } }))
vi.mock('@tarojs/taro', () => ({ default: mockTaro }))
vi.mock('./v2/services/api/client', () => ({ apiClient: mockApiClient }))

describe('app entry', () => {
  beforeEach(() => { vi.clearAllMocks(); vi.resetModules() })

  it('creates the app with app.vue as the root component', async () => {
    const app = await import('./app')
    expect(mockApp.component).toEqual({ name: 'App' })
    expect(app.default).toBe(mockApp)
  })

  it('does not install V1-only plugins', async () => {
    await import('./app')
    expect(mockApp.use).not.toHaveBeenCalled()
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
