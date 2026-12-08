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
    subscribeRealtimeChat: vi.fn(() => vi.fn()),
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
  it('app.scss 用 dvh 覆盖宿主的 100vh，tab 页用尾部占位把内容顶出玻璃底栏', () => {
    const scss = readFileSync(resolve(process.cwd(), 'src', 'app.scss'), 'utf8')
    const supportsBlock = scss.match(/@supports \(height: 100dvh\) \{[\s\S]*?\n\}/)?.[0] ?? ''
    expect(supportsBlock).not.toBe('')
    expect(supportsBlock).toContain('min-height: 100dvh')
    expect(supportsBlock).toMatch(/max-height: 100dvh !important/)
    // 页面铺满视口（内容从玻璃后面滚过），不能再按底栏高度把页面挖空——挖空后玻璃下面
    // 只有 body 底色，backdrop-filter 糊的是空墙。末条内容用 ::after 的真实栏高占位顶出。
    const pageBlock = scss.match(/body \.taro_page \{[\s\S]*?\n\}/)?.[0] ?? ''
    expect(pageBlock).toMatch(/max-height: 100vh !important/)
    expect(pageBlock).toMatch(/max-height: 100dvh !important/)
    expect(pageBlock).not.toContain('calc(100dvh - var(--feige-nav-height))')
    const tail = scss.match(/body\.h5-tab-on \.taro_page::after \{[\s\S]*?\n\}/)?.[0] ?? ''
    expect(tail).toContain('--feige-nav-height')
    const shell = readFileSync(resolve(process.cwd(), 'src', 'app.ts'), 'utf8')
    // 变量必须是"渲染后的真实高度"（含 padding/边框/安全区），写死配置值会让内容被底栏压住
    expect(shell).toContain('--feige-nav-height')
    // 选中态换大图标/粗描边会改变真实栏高，syncNav 后必须重算避让值，不能只量未选中态。
    expect(shell).toMatch(/applyNavTheme\(\)\r?\n {4}\/\/ 选中态换图标尺寸\/描边粗细会改变真实栏高/)
    expect(shell).toContain('applyNavReserve()')
    expect(shell).toContain('getBoundingClientRect')
    // rpx 换算基准钉在手机宽度：按整屏宽度算会把桌面底栏放大到 1.5~2 倍
    expect(shell).toContain('H5_NAV_DESIGN_MAX_WIDTH')
    // 视口变化（窗口缩放/旋转/浏览器缩放）后必须重算底栏尺寸，不能只在挂载时算一次
    expect(shell).toContain("addEventListener('resize'")
    // 100vh 必须保留在 @supports 之外，作为不支持 dvh 的浏览器兜底
    expect(scss).toMatch(/(?<!d)100vh/)
    // 液态玻璃折射：滤镜只挂在 CSS.supports 通过的浏览器上，CSS 里必须有独立的 class 分支，
    // 否则 Safari/iOS 会把整条 backdrop-filter 判非法、连模糊都掉光
    expect(shell).toContain('h5-liquid-refraction')
    expect(shell).toContain('CSS.supports')
    expect(shell).toContain('feImage')
    expect(shell).toContain('feDisplacementMap')
    expect(shell).toContain('toDataURL')
    expect(scss).toContain('#h5-bottomnav.is-liquid-refract')
    // 关掉液态不能只清 background：base 的 blur/高光伪元素/投影/悬浮边距仍在，视觉上还是玻璃。
    // DOM 必须落 is-solid，CSS 必须整套清掉 backdrop-filter 与双层伪元素，并改成贴底通栏。
    expect(shell).toContain("classList.toggle('is-solid', !glassEnabled)")
    const solidBlock = scss.match(/#h5-bottomnav\.is-solid \{[\s\S]*?\n\}/)?.[0] ?? ''
    expect(solidBlock).not.toBe('')
    expect(solidBlock).toContain('backdrop-filter: none')
    expect(solidBlock).toContain('border-radius: 0')
    expect(scss).toMatch(/#h5-bottomnav\.is-solid::before,\s*\n#h5-bottomnav\.is-solid::after \{ display: none; \}/)
    expect(scss).toContain('#h5-bottomnav.is-solid .h5-bottomnav-item.is-active')
    // 关掉液态后，布局/字号/红点/发布键这些共用参数仍要写入 DOM；
    // 发布键不能借白底玻璃色（原生白底下会隐形），必须取本槽选中色。
    expect(shell).toContain('applyGlassVars(false)')
    expect(shell).toContain('--nav-create-fill')
    expect(scss).toContain('#h5-bottomnav.is-solid .h5-bottomnav-item--create')
    // 高度是下限：8px 描边/放大图标时内容会比配置高度高，不能把选中胶囊底边裁出屏幕。
    expect(shell).toContain("bottom.style.height = 'auto'")
    expect(shell).toContain('bottom.style.minHeight')
    // 逐项选中态形状与未选中透明度：必须在 DOM 上按槽位落 data-active-style，
    // CSS 的 pill/glow/underline/none 四个分支和 idle 透明度都要在，不能只画全局一种。
    expect(shell).toContain('bItem.dataset.activeStyle = activeStyle')
    expect(shell).toContain('--nav-item-idle-opacity')
    expect(shell).toContain('item.activeBgColor || onColor')
    expect(shell).toContain('item.activeBgOpacity')
    expect(shell).toContain('item.activeBorderOpacity')
    expect(shell).toContain('item.glowOpacity')
    expect(shell).toContain('item.glowRadius')
    expect(shell).toContain('item.idleStyle')
    expect(shell).toContain('item.idleBgOpacity')
    expect(shell).toContain('--nav-item-underline-width')
    expect(scss).toContain('text-decoration-thickness: var(--nav-item-underline-width')
    expect(scss).toContain('[data-active-style="underline"]')
    expect(scss).toContain('[data-active-style="pill"]')
    expect(scss).toContain('[data-active-style="glow"]')
    expect(scss).toContain('[data-active-style="none"]')
    expect(scss).toContain('--nav-item-idle-opacity')
    // Chromium 里把 `url(...) blur(...)` 写在同一个 backdrop-filter 会丢掉 blur：
    // 父层只做 blur+saturate，SVG 折射另起 .h5-bottomnav-refract 子层，两者不得混写。
    const navBlock = scss.match(/#h5-bottomnav \{[\s\S]*?\n\}/)?.[0] ?? ''
    expect(navBlock).toContain('backdrop-filter: blur(')
    expect(navBlock).not.toContain('url(#h5-liquid-refraction)')
    const refractBlock = scss.match(/^\.h5-bottomnav-refract \{[\s\S]*?\n\}/m)?.[0] ?? ''
    expect(refractBlock).toContain('url(#h5-liquid-refraction)')
    expect(refractBlock).not.toContain('blur(')
    // 换页闪帧回归（2026-11-22 话题广场）：旧页还在屏上时不得提前摘底栏；
    // 新页在 taro_page_show 之前必须不可见，避免它在视口右缘的 1px 发丝边闪一下。
    expect(shell).toContain('scheduleRouteChrome')
    expect(shell).toContain('routePageReady')
    expect(scss).toContain('.taro_page.taro_navigation_page:not(.taro_page_show)')
    expect(scss).toMatch(/visibility:\s*hidden\s*!important/)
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
    // 逐项选中态在微信原生底栏也必须消费：不然 H5 配了 pill/glow，真机全变一种样子。
    const weappSrc = readFileSync(resolve(process.cwd(), 'src', 'custom-tab-bar', 'index.js'), 'utf8')
    expect(weappSrc).toContain('activeStyle')
    expect(weappSrc).toContain('idleOpacity')
    expect(weappSrc).toContain('item.activeBgOpacity')
    expect(weappSrc).toContain('item.activeBorderOpacity')
    expect(weappSrc).toContain('activeBorderColor')
    expect(weappSrc).toContain('activeBorderWidth')
    expect(weappSrc).toContain('item.underlineWidth')
    expect(weappSrc).toContain('item.glowOpacity')
    expect(weappSrc).toContain('item.glowRadius')
    expect(weappSrc).toContain('item.idleStyle')
    expect(weappSrc).toContain('item.idleBgOpacity')
    expect(weappSrc).toContain('item.idleBgColor')
    expect(weappSrc).toContain('item.badgeColor')
    expect(weappSrc).toContain('item.badgeSize')
    expect(weappSrc).toContain('item.selectedIconSize')
    expect(weappSrc).toContain('drop-shadow')
    expect(weappSrc).toContain('text-decoration:underline')
    // 逐项文字开关/字号/固定宽度与共用布局参数也必须消费；只读 id 不读这些，
    // 后台“每个地方都能改”在微信真机上会有一半滑杆没反应。
    expect(weappSrc).toContain('it.labelVisible')
    expect(weappSrc).toContain('it.labelFontSize')
    expect(weappSrc).toContain('it.slotWidth')
    expect(weappSrc).toContain('parseLayout(source.glass)')
    expect(weappSrc).toContain('lay.createWidth')
    expect(weappSrc).toContain('lay.activeIconScale')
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
