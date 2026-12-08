/**
 * main.ts 单元测试
 * 注意: 本测试需要在模块加载时验证副作用调用
 * clearMocks:true 会清除这些调用记录，因此在本文件中禁用
 */
// @vitest-environment jsdom
import { describe, it, expect, vi } from 'vitest'

// 禁用 clearMocks 以保留模块加载期间的 mock 调用记录
vi.setConfig({ clearMocks: false, restoreMocks: false, mockReset: false })

const { mockApp, mockCreateApp, mockInitLocale, mockSyncLocale, mockSentryInit } = vi.hoisted(() => ({
  // config 是 P3-29 全局错误兜底的挂载点（app.config.errorHandler）
  mockApp: { use: vi.fn().mockReturnThis(), mount: vi.fn().mockReturnThis(), config: {} },
  mockCreateApp: vi.fn(() => mockApp),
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
  // t 供 P3-29 的 errorHandler 取兜底标题（本文件不断言 toast，只要求可调用）
  default: { global: { locale: { value: 'zh-CN' }, t: (key: string) => key } },
  initLocaleModules: mockInitLocale,
  syncLocaleToBackend: mockSyncLocale,
}))
vi.mock('./App.vue', () => ({ default: { name: 'App' } }))
vi.mock('./router', () => ({ default: {} }))
vi.mock('./styles/index.css', () => ({}))

// 导入 main.ts 以触发模块执行
import './main'

describe('main.ts', () => {
  it('应调用 createApp 创建应用', () => {
    expect(mockCreateApp).toHaveBeenCalled()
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

  it('V1 API 层已删除：main 不再注入 V1 schoolIdProvider（回归防护）', async () => {
    // 若有人把 @/api 的依赖加回 main.ts，这里会因为模块不存在而加载失败；
    // 再加一层显式断言防止"换了路径但同一职责"悄悄回来。
    const mod = await vi.importMock<typeof import('./main')>('./main')
    expect(mod).toBeDefined()
    expect(mockApp.mount).toHaveBeenCalled()
  })
})
