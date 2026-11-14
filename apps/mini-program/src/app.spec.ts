import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, it, expect, vi, beforeEach } from 'vitest'

// F1 任务 1：五槽导航两端（H5 shared/nav-config.ts / weapp custom-tab-bar）必须同序同路径同 key。
// 两端默认表都写在各文件的过程里、不可直接 import（nav-config.ts 依赖 Taro，app.ts 的
// 常量在 TARO_ENV 分支内，custom-tab-bar 是原生组件），只能源扫描——这与本文件对
// app.scss 的兜底方式一致。
function navDefaultsOf(file: string, marker: string): Array<{ key: string; path: string }> {
  const src = readFileSync(resolve(process.cwd(), 'src', file), 'utf8')
  const block = src.match(new RegExp(`${marker}[^=]*=\\s*\\[([\\s\\S]*?)\\n\\s*\\]`))?.[1] ?? ''
  return [...block.matchAll(/key:\s*'([^']+)'[\s\S]*?path:\s*'([^']+)'/g)].map((m) => ({ key: m[1]!, path: m[2]! }))
}

const { mockApp, mockTaro, mockApiClient, realtimeMock, mockSilentLogin } = vi.hoisted(() => ({
  mockSilentLogin: {
    attemptSilentWechatLogin: vi.fn(() => Promise.resolve({ outcome: 'already' })),
  },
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
    // 登录优化批次：weapp 注册死会话原地恢复
    onDeadSessionRecovery: vi.fn(),
    // V120 API 失败上报钩子（installErrorReporter 订阅）
    onRequestError: vi.fn(),
    // R-15 第三刀：app 入口订阅 token 生命周期（登录/刷新/登出 → session store）
    onTokensLifecycle: vi.fn((_event: string) => () => undefined),
    // session store 的 syncFromStorage 只经这一个口子读令牌；下面真的触发 tokens 回调，
    // 少了这个导出会在模块解析后第一次调用时炸。
    currentAccessToken: vi.fn(() => ''),
  },
  // #59：app 入口现在持有通知实时通道；替身用来断言"登录即连 / 登出即停"。
  realtimeMock: {
    startRealtimeNotifications: vi.fn(),
    stopRealtimeNotifications: vi.fn(),
    onRealtimeNotification: vi.fn(() => vi.fn()),
  },
}))

vi.mock('vue', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue')>()
  return { ...actual, createApp: (component: unknown) => { mockApp.component = component; return mockApp } }
})
vi.mock('@tarojs/taro', () => ({ default: mockTaro }))
vi.mock('./v2/services/api/client', () => ({
  apiClient: mockApiClient,
  onTokensLifecycle: mockApiClient.onTokensLifecycle,
  currentAccessToken: mockApiClient.currentAccessToken,
}))
vi.mock('./v2/services/realtime-notify', () => realtimeMock)
// 登录优化批次：app 入口的启动预登录与 recovery 注册走 silent-login 服务，替身断言接线。
vi.mock('./v2/services/auth/silent-login', () => ({
  attemptSilentWechatLogin: mockSilentLogin.attemptSilentWechatLogin,
}))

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

    // #59：通知实时通道由应用层持有 —— 冷启动就试连（storage 里可能已有令牌），
    // 之后登录/刷新即连、登出/会话死亡即停。通道本身在未登录时不连也不排重连，
    // 所以这里"试连"不是"必定拨号"。
    expect(realtimeMock.startRealtimeNotifications).toHaveBeenCalled()
    const tokensHandler = mockApiClient.onTokensLifecycle.mock.calls[0]?.[0] as unknown as (event: string) => void
    realtimeMock.startRealtimeNotifications.mockClear()
    realtimeMock.stopRealtimeNotifications.mockClear()
    tokensHandler('saved')
    expect(realtimeMock.startRealtimeNotifications).toHaveBeenCalledTimes(1)
    expect(realtimeMock.stopRealtimeNotifications).not.toHaveBeenCalled()
    tokensHandler('cleared')
    expect(realtimeMock.stopRealtimeNotifications).toHaveBeenCalledTimes(1)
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
    // 底栏扣减只在窄屏媒体查询里做一次：页面 max-height 减去"渲染后的底栏真实高度"，
    // body 不再留第二份 padding（两份叠加会造出约 98px 的幽灵外层滚动，切页抖动）。
    const narrowBlock = scss.match(/@media screen and \(max-width: 899px\) \{[\s\S]*?\n\}/)?.[0] ?? ''
    expect(narrowBlock).toContain('--feige-nav-height')
    expect(narrowBlock).toContain('body { padding-bottom: 0')
    const shell = readFileSync(resolve(process.cwd(), 'src', 'app.ts'), 'utf8')
    // 变量必须是"渲染后的真实高度"（含 padding/边框/安全区），写死配置值会让内容被底栏压住
    expect(shell).toContain('--feige-nav-height')
    expect(shell).toContain('getBoundingClientRect')
    // rpx 换算基准钉在手机宽度：按整屏宽度算会把桌面底栏放大到 1.5~2 倍
    expect(shell).toContain('H5_NAV_DESIGN_MAX_WIDTH')
    // 视口变化（窗口缩放/旋转/浏览器缩放）后必须重算底栏尺寸，不能只在挂载时算一次
    expect(shell).toContain("addEventListener('resize'")
    // 100vh 必须保留在 @supports 之外，作为不支持 dvh 的浏览器兜底
    expect(scss).toMatch(/(?<!d)100vh/)
  })

  // F1 任务 1：底栏五槽 = 广场 / 消息 / 发布 / 通知 / 我的，两端顺序、路径、key 必须一致。
  // 漂移的代价是"看得见但摸不着"：weapp 第 2 槽曾写死「校园跑腿」，而 dm-list 才是 tabBar
  // 登记页 ⇒ 站在消息页时底栏没有任何一槽高亮，且 H5/weapp 两底栏槽位语义不同。
  // V107 起 H5 默认表收敛到 shared/nav-config.ts（DEFAULT_NAV_ITEMS），weapp 仍为
  // custom-tab-bar/index.js（原生组件独立副本，不参与编译）。
  it('五槽导航两端同序同路径（H5 shared/nav-config.ts 与 weapp custom-tab-bar）', () => {
    const h5 = navDefaultsOf('v2/shared/nav-config.ts', 'DEFAULT_NAV_ITEMS')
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

  it('登录优化批次：weapp 注册死会话原地恢复并启动预登录', async () => {
    process.env.TARO_ENV = 'weapp'
    try {
      await import('./app')
      expect(mockApiClient.onDeadSessionRecovery).toHaveBeenCalledTimes(1)
      expect(mockSilentLogin.attemptSilentWechatLogin).toHaveBeenCalledTimes(1)
    } finally {
      delete process.env.TARO_ENV
    }
  })
})
