import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, it, expect, vi, beforeEach } from 'vitest'

// F1 任务 1：五槽导航两端（H5 app.ts / weapp custom-tab-bar）必须同序同路径同 key。
// 两端默认表都写在各文件的过程里、不可直接 import（app.ts 的常量在 TARO_ENV 分支内，
// custom-tab-bar 是原生组件），只能源扫描——这与本文件对 app.scss 的兜底方式一致。
function navDefaultsOf(file: string, marker: string): Array<{ key: string; path: string }> {
  const src = readFileSync(resolve(process.cwd(), 'src', file), 'utf8')
  const block = src.match(new RegExp(`${marker}[^=]*=\\s*\\[([\\s\\S]*?)\\n\\s*\\]`))?.[1] ?? ''
  return [...block.matchAll(/key:\s*'([^']+)'[\s\S]*?path:\s*'([^']+)'/g)].map((m) => ({ key: m[1]!, path: m[2]! }))
}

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
    // R-15 第三刀：app 入口订阅 token 生命周期（登录/刷新/登出 → session store）
    onTokensLifecycle: vi.fn(() => () => undefined),
  },
}))

vi.mock('vue', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue')>()
  return { ...actual, createApp: (component: unknown) => { mockApp.component = component; return mockApp } }
})
vi.mock('@tarojs/taro', () => ({ default: mockTaro }))
vi.mock('./v2/services/api/client', () => ({ apiClient: mockApiClient, onTokensLifecycle: mockApiClient.onTokensLifecycle }))

describe('app entry', () => {
  beforeEach(() => { vi.clearAllMocks(); vi.resetModules() })

  it('creates the app with a Taro-compatible root options object', async () => {
    const app = await import('./app')
    expect(mockApp.component).toEqual({ onShow: expect.any(Function) })
    expect(app.default).toBe(mockApp)
  })

  it('R-15：只安装 Pinia 应用实例，不安装 V1-only 插件', async () => {
    await import('./app')
    expect(mockApp.use).toHaveBeenCalledTimes(1)
    const plugin = mockApp.use.mock.calls[0]?.[0] as { install?: unknown } | undefined
    expect(typeof plugin?.install).toBe('function')
    // Pinia 实例才带 install；V1 插件（如旧版 app.use(Vuex) 等）不得出现
    expect(plugin).toMatchObject({ install: expect.any(Function) })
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

  // P3-1：iOS Safari 地址栏伸缩会改变可视高度，`100vh` 是**最大**视口高度 ⇒ 底部被截。
  // 宿主（@tarojs/router）在运行期把 `.taro_page{max-height:100vh}` 插进 <style>，晚于本表
  // 产物，同特异性下会赢 ⇒ 覆盖必须 !important。这两条一旦被删，症状只在真机 iOS 出现，
  // 测试环境永远看不到——只能靠源扫描兜住。
  it('app.scss 用 dvh 覆盖宿主的 100vh（含 tabBar 页的扣减）', () => {
    const scss = readFileSync(resolve(process.cwd(), 'src', 'app.scss'), 'utf8')
    const supportsBlock = scss.match(/@supports \(height: 100dvh\) \{[\s\S]*?\n\}/)?.[0] ?? ''
    expect(supportsBlock).not.toBe('')
    expect(supportsBlock).toContain('min-height: 100dvh')
    expect(supportsBlock).toMatch(/max-height: 100dvh !important/)
    // tabBar 页要扣掉底栏高度与安全区，否则底栏把内容顶出可视区
    expect(supportsBlock).toContain('--taro-tabbar-height')
    expect(supportsBlock).toContain('safe-area-inset-bottom')
    // 100vh 必须保留在 @supports 之外，作为不支持 dvh 的浏览器兜底
    expect(scss).toMatch(/(?<!d)100vh/)
  })

  // F1 任务 1：底栏五槽 = 广场 / 消息 / 发布 / 通知 / 我的，两端顺序、路径、key 必须一致。
  // 漂移的代价是"看得见但摸不着"：weapp 第 2 槽曾写死「校园跑腿」，而 dm-list 才是 tabBar
  // 登记页 ⇒ 站在消息页时底栏没有任何一槽高亮，且 H5/weapp 两底栏槽位语义不同。
  it('五槽导航两端同序同路径（H5 app.ts 与 weapp custom-tab-bar）', () => {
    const h5 = navDefaultsOf('app.ts', 'DEFAULT_NAV')
    const weapp = navDefaultsOf('custom-tab-bar/index.js', 'DEFAULT_ITEMS')
    expect(h5.length).toBe(5)
    expect(weapp.length).toBe(5)
    expect(h5.map((i) => i.key)).toEqual(['home', 'dm', 'create', 'notifications', 'profile'])
    expect(weapp.map((i) => i.key)).toEqual(h5.map((i) => i.key))
    expect(weapp.map((i) => i.path)).toEqual(h5.map((i) => i.path))
    // 第 2 槽必须落到 tab 页 dm-list：它不是 tab 页的话 switchTab 会被微信拒
    expect(h5[1]?.path).toBe('/v2/pages/dm-list/index')
  })

  it('dm-list 登记在 tabBar.list（微信约束：tab 页必须在主包）', () => {
    const config = readFileSync(resolve(process.cwd(), 'src', 'app.config.ts'), 'utf8')
    const list = config.match(/list:\s*\[([\s\S]*?)\n\s*\],/)?.[1] ?? ''
    expect(list).toContain("pagePath: 'v2/pages/dm-list/index'")
  })
})
