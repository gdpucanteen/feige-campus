/**
 * app.ts 应用入口测试（V2-only）
 * 覆盖: createApp 挂载根组件并导出应用实例
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const { mockApp } = vi.hoisted(() => ({
  mockApp: {
    use: vi.fn(),
    component: null as unknown,
  },
}))

vi.mock('vue', () => ({
  createApp: (component: unknown) => {
    mockApp.component = component
    return mockApp
  },
}))
vi.mock('./app.vue', () => ({ default: { name: 'App' } }))

describe('app.ts 应用入口（V2-only）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.resetModules()
  })

  it('应以 app.vue 为根组件创建应用并导出实例', async () => {
    const app = await import('./app')
    expect(mockApp.component).toEqual({ name: 'App' })
    expect(app.default).toBe(mockApp)
  })

  it('V1 入口依赖（pinia/i18n/敏感词库）不应再被引用', async () => {
    await import('./app')
    // 新入口只 import vue 与 app.vue：若上述模块被重新引入，
    // 它们不在 mock 表中会以真实模块加载，这里通过断言 use 未被调用
    // （V1 会 app.use(pinia)/app.use(i18n)）兜底守护入口面。
    expect(mockApp.use).not.toHaveBeenCalled()
  })
})
