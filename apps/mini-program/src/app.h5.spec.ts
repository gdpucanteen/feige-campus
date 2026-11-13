/**
 * app.ts H5 外壳用例（TARO_ENV=h5 分支）：返回栏/侧栏/底栏装配与可见性判定、
 * 站内路由栈返回语义、底栏跳转（含发布槽二选一）、未读红点节流、主题感知图标、
 * 导航配置解析（localStorage 版本化）与 DOMContentLoaded 延迟挂载。
 *
 * 说明：外壳函数不导出，只能经 DOM 事件 / shell 事件回调驱动；shell-events 与
 * pull-refresh 已被各自的 spec 覆盖，这里 mock 掉以取得确定性的驱动入口。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

/** showActionSheet 的调用入参形状：测试里要手动驱动 success/fail 回调。 */
type ActionSheetOptions = {
  itemList?: string[]
  success: (result: { tapIndex: number }) => void
  fail: () => void
}

/**
 * #59 之后 app.ts 自己持有通知实时通道：这里必须把通道换成可控替身，
 * 否则真实现会去读被 mock 掉的 client（里面没有 currentAccessToken）。
 * handlers 必须每轮复位——resetModules 之后旧模块的闭包还挂在这个数组上，
 * 不清就是"给已经不存在的 DOM 刷红点"，还会把请求数算进本轮。
 */
const { taro, apiClient, shell, pullRefresh, contentApi, identityApi, realtime } = vi.hoisted(() => {
  const bag = {
  taro: {
    reLaunch: vi.fn(() => Promise.resolve()),
    onError: vi.fn(),
    onUnhandledRejection: vi.fn(),
    onPageNotFound: vi.fn(),
    showActionSheet: vi.fn((_options?: { itemList?: string[] }) => Promise.resolve()),
    switchTab: vi.fn(() => Promise.resolve()),
    redirectTo: vi.fn(() => Promise.resolve()),
  },
  apiClient: { onUnauthorized: vi.fn(), onTokensLifecycle: vi.fn(() => () => undefined) },
  shell: { handler: null as null | ((reason: string) => void) },
  pullRefresh: vi.fn(),
  contentApi: { listNotifications: vi.fn() },
  identityApi: { me: vi.fn() },
  }
  const realtime = {
    handlers: [] as Array<(n: { notificationId: string }) => void>,
    startRealtimeNotifications: vi.fn(),
    stopRealtimeNotifications: vi.fn(),
    onRealtimeNotification: vi.fn((handler: (n: { notificationId: string }) => void) => {
      realtime.handlers.push(handler)
      return () => {
        const index = realtime.handlers.indexOf(handler)
        if (index >= 0) realtime.handlers.splice(index, 1)
      }
    }),
    /** 模拟一帧到达（所有当前订阅者都收到）。 */
    emit(notification: { notificationId: string }): void {
      for (const handler of [...realtime.handlers]) handler(notification)
    },
    reset(): void {
      realtime.handlers.length = 0
    },
  }
  return { ...bag, realtime }
})

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('./v2/services/api/client', () => ({ apiClient, onTokensLifecycle: apiClient.onTokensLifecycle }))
vi.mock('./v2/shared/shell-events', () => ({
  subscribeShellChanges: (handler: (reason: string) => void) => { shell.handler = handler },
}))
vi.mock('./v2/shared/pull-refresh-gesture', () => ({ installH5PullRefresh: pullRefresh }))
vi.mock('./v2/services/api/content', () => contentApi)
vi.mock('./v2/services/realtime-notify', () => realtime)
vi.mock('./v2/services/api/identity', () => identityApi)

// 环境兼容：本机 Node 26 的全局 localStorage 与 jsdom window 组合下可能缺失
// （CI 标称 Node 22 有 jsdom 原生实现）。外壳用例需要真实可用的 storage 语义，
// 缺失时补一个内存实现，避免整份用例在 beforeEach 就红在测试台架上。
if (!window.localStorage) {
  const memory = new Map<string, string>()
  Object.defineProperty(window, 'localStorage', {
    configurable: true,
    value: {
      get length() { return memory.size },
      clear: () => { memory.clear() },
      getItem: (key: string) => memory.get(key) ?? null,
      key: (index: number) => [...memory.keys()][index] ?? null,
      removeItem: (key: string) => { memory.delete(key) },
      setItem: (key: string, value: string) => { memory.set(key, String(value)) },
    } as Storage,
  })
}

const NAV_CONFIG_KEY = 'feige_nav_config_v1'

async function importApp(): Promise<void> {
  await import('./app')
}

/** 触发一次外壳刷新（等价于路由/主题/标题事件）。 */
function fireShell(reason: 'route' | 'theme' | 'title'): void {
  shell.handler?.(reason)
}

function setHash(hash: string): void {
  window.location.hash = hash
}

beforeEach(() => {
  vi.resetModules()
  vi.clearAllMocks()
  shell.handler = null
  realtime.reset()
  process.env.TARO_ENV = 'h5'
  document.body.innerHTML = ''
  document.body.className = ''
  document.documentElement.removeAttribute('data-theme')
  document.title = ''
  window.localStorage.clear()
  window.history.replaceState(null, '', '/')
  Object.defineProperty(window, 'matchMedia', {
    configurable: true,
    writable: true,
    value: vi.fn(() => ({ matches: false })),
  })
  contentApi.listNotifications.mockResolvedValue({ items: [], hasMore: false, nextCursor: null, unreadCount: 0 })
  identityApi.me.mockResolvedValue({ userId: 'u-1', nickname: '张三' })
})

afterEach(() => {
  delete process.env.TARO_ENV
})

describe('app.ts H5 外壳 · 装配', () => {
  it('返回栏：id/返回键 aria-label/箭头图标类；侧栏与底栏按默认五槽装配', async () => {
    await importApp()
    const bar = document.getElementById('h5-page-chrome')
    expect(bar).not.toBeNull()
    const back = document.getElementById('h5-page-chrome-back')
    expect(back?.getAttribute('aria-label')).toBe('返回')
    // 箭头改为图标元素（与页内 FeigeTopbar 同一枚 chevron），不再用 '‹' 字形
    expect(back?.querySelector('.h5-chrome-back-icon')).not.toBeNull()
    expect(back?.textContent).toBe('')
    expect(document.getElementById('h5-page-chrome-title')).not.toBeNull()

    const rail = document.getElementById('h5-rail')
    expect(rail).not.toBeNull()
    expect(document.getElementById('h5-rail-logo')?.textContent).toBe('肥哥')
    expect(document.querySelectorAll('.h5-rail-icon')).toHaveLength(5)
    expect(document.querySelectorAll('#h5-rail .h5-rail-icon').length).toBe(5)

    const items = document.querySelectorAll('#h5-bottomnav .h5-bottomnav-item')
    expect(items).toHaveLength(5)
    expect([...items].map((el) => (el as HTMLElement).dataset.nav)).toEqual(['home', 'dm', 'create', 'notifications', 'profile'])
    // 发布槽凸起 + 通知槽未读红点
    expect(items[2]!.classList.contains('h5-bottomnav-item--create')).toBe(true)
    expect((items[3] as HTMLElement).dataset.badge).toBe('unread')
    expect(items[3]!.querySelector('.h5-nav-dot')).not.toBeNull()
    // 标签文案（发布槽 label 为空）
    expect(items[0]!.querySelector('.h5-bottomnav-label')?.textContent).toBe('首页')
    expect(items[2]!.querySelector('.h5-bottomnav-label')?.textContent).toBe('')
    // 图标标题回退：发布槽 label 为空 → '发布'
    const createIcon = document.querySelector('.h5-rail-icon[data-nav="create"]') as HTMLElement
    expect(createIcon.title).toBe('发布')
    // 手势外壳装配
    expect(pullRefresh).toHaveBeenCalledTimes(1)
  })

  it('桌面左导航图标的尺寸归 CSS 管：内联只写 background-size，不写宽高', async () => {
    await importApp()
    const icons = [...document.querySelectorAll<HTMLElement>('#h5-rail .h5-rail-icon')]
    expect(icons.length).toBe(5)
    for (const el of icons) {
      // 回归点（2026-11-08 实测）：paintIcon 曾同时写内联 width/height(=29px)，
      // 内联样式盖掉 app.scss 里 56PX 的圆形热区，桌面导航只剩 29px 可点。
      // 现在桌面图标只设 background-size，热区完全由 CSS 决定。
      expect(el.style.width).toBe('')
      expect(el.style.height).toBe('')
      expect(el.style.backgroundSize).toMatch(/px/)
    }
    // 底栏图标仍是"元素尺寸=图标尺寸"（它的热区是外层 h5-bottomnav-item）
    const navIcon = document.querySelector<HTMLElement>('#h5-bottomnav .h5-bottomnav-icon')
    expect(navIcon?.style.width).toMatch(/px/)
    expect(navIcon?.style.height).toMatch(/px/)
  })

  it('未配置导航背景：内联留空，交 CSS 令牌（深浅主题自适应）', async () => {
    await importApp()
    const navBar = document.getElementById('h5-bottomnav') as HTMLElement | null
    expect(navBar).not.toBeNull()
    // shared 层 DEFAULT backgroundColor=''（与 color/selectedColor 的"未设→跟随主题"同语义）：
    // 内联不写死白底，深浅主题由 app.scss 的 var(--feige-bg) 令牌接管；管理端下发后恒为 #RRGGBB。
    expect(navBar!.style.background).toBe('')
  })

  it('上边框样式：默认 black 深色分隔线；配置 none 无边框；white 浅色分隔线', async () => {
    await importApp()
    const bar = () => document.getElementById('h5-bottomnav') as HTMLElement | null
    expect(bar()?.style.borderTop).toBe('1px solid rgba(0, 0, 0, 0.08)')

    // none：对象形态配置 borderStyle='none' → 无边框
    vi.resetModules()
    document.body.innerHTML = ''
    window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify({
      items: [
        { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
        { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index' },
        { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index' },
      ],
      borderStyle: 'none',
      height: 120,
    }))
    await importApp()
    // none 用 0 宽显式覆盖（避免样式表默认边框透出）
    expect(bar()?.style.borderTop).toBe('0px solid transparent')

    // white：浅色分隔线
    vi.resetModules()
    document.body.innerHTML = ''
    window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify({
      items: [
        { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
        { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index' },
        { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index' },
      ],
      borderStyle: 'white',
      height: 120,
    }))
    await importApp()
    expect(bar()?.style.borderTop).toBe('1px solid rgba(255, 255, 255, 0.2)')
  })

  it('mountNav：订阅外壳事件；me() 昵称首字写入侧栏头像', async () => {
    await importApp()
    expect(typeof shell.handler).toBe('function')
    // me() 在动态 import 之后的微任务里发起：等待其落地再断言
    await vi.waitFor(() => expect(identityApi.me).toHaveBeenCalledTimes(1))
    await vi.waitFor(() => {
      expect(document.getElementById('h5-rail-avatar')?.textContent).toBe('张')
    })
  })

  it('mountNav：me() 失败保持占位字"我"（未登录不报错）', async () => {
    identityApi.me.mockRejectedValueOnce(new Error('unauthorized'))
    await importApp()
    await vi.waitFor(() => expect(identityApi.me).toHaveBeenCalled())
    expect(document.getElementById('h5-rail-avatar')?.textContent).toBe('我')
  })
})

describe('app.ts H5 外壳 · 返回栏可见性（syncChrome）', () => {
  it('非 tab 页：显示返回栏、写标题、挂 h5-chrome-on', async () => {
    document.title = '用户主页'
    setHash('#/v2/pages/user-profile/index?userId=u-2')
    await importApp()
    fireShell('route')
    const bar = document.getElementById('h5-page-chrome') as HTMLElement
    expect(bar.style.display).toBe('flex')
    expect(document.body.classList.contains('h5-chrome-on')).toBe(true)
    expect(document.getElementById('h5-page-chrome-title')?.textContent).toBe('用户主页')
    expect((document.getElementById('h5-page-chrome-back') as HTMLElement).style.visibility).toBe('visible')
  })

  it('底栏目的地（NAV 命中）：隐藏返回栏', async () => {
    setHash('#/v2/pages/feed/index')
    await importApp()
    fireShell('route')
    expect((document.getElementById('h5-page-chrome') as HTMLElement).style.display).toBe('none')
    expect(document.body.classList.contains('h5-chrome-on')).toBe(false)
  })

  it('自定义导航未含该 tab 页时：仍按 TAB_PAGES 判定为 chromeless', async () => {
    // 运营配置只留两槽，feed 不在其中 → NAV.some 为假，落到 TAB_PAGES 判定
    window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify([
      { key: 'create', icon: 'create', path: '/v2/pages/publish/index', raised: true },
      { key: 'profile', icon: 'profile', path: '/v2/pages/profile/index' },
    ]))
    setHash('#/v2/pages/feed/index')
    await importApp()
    fireShell('route')
    expect((document.getElementById('h5-page-chrome') as HTMLElement).style.display).toBe('none')
  })

  it('低代码别名落地页（/home）：隐藏返回栏（分享入口不该原地打转）', async () => {
    setHash('#/home')
    await importApp()
    fireShell('route')
    expect((document.getElementById('h5-page-chrome') as HTMLElement).style.display).toBe('none')
  })

  it('根路径 "/" 与编辑器画布：隐藏返回栏；画布额外挂 h5-embed-preview', async () => {
    setHash('#/')
    await importApp()
    fireShell('route')
    expect((document.getElementById('h5-page-chrome') as HTMLElement).style.display).toBe('none')

    setHash('#/editor-preview-v3?pageKey=home')
    fireShell('route')
    const bar = document.getElementById('h5-page-chrome') as HTMLElement
    expect(bar.style.display).toBe('none')
    expect(document.body.classList.contains('h5-embed-preview')).toBe(true)

    // 离开画布：类被摘除
    setHash('#/v2/pages/user-profile/index')
    fireShell('route')
    expect(document.body.classList.contains('h5-embed-preview')).toBe(false)
    expect(bar.style.display).toBe('flex')
  })
})

describe('app.ts H5 外壳 · 返回键语义', () => {
  it('站内有过跳转（栈深>1）：history.back()', async () => {
    const backSpy = vi.spyOn(window.history, 'back').mockImplementation(() => undefined)
    setHash('#/v2/pages/feed/index')
    await importApp()
    setHash('#/v2/pages/user-profile/index')
    fireShell('route')
    setHash('#/v2/pages/settings/index')
    fireShell('route')
    ;(document.getElementById('h5-page-chrome-back') as HTMLElement).click()
    expect(backSpy).toHaveBeenCalledTimes(1)
    backSpy.mockRestore()
  })

  it('首屏直达（栈内无来路）：返回键回首页 #/home', async () => {
    const backSpy = vi.spyOn(window.history, 'back').mockImplementation(() => undefined)
    setHash('#/v2/pages/user-profile/index')
    await importApp()
    ;(document.getElementById('h5-page-chrome-back') as HTMLElement).click()
    expect(backSpy).not.toHaveBeenCalled()
    expect(window.location.hash).toBe('#/home')
    backSpy.mockRestore()
  })
})

describe('app.ts H5 外壳 · 底栏跳转（navTo）', () => {
  it('已在目的地：不重复跳转（避免双页叠加）', async () => {
    setHash('#/v2/pages/feed/index')
    await importApp()
    const hashBefore = window.location.hash
    document.querySelector<HTMLElement>('#h5-bottomnav .h5-bottomnav-item[data-nav="home"]')!.click()
    expect(window.location.hash).toBe(hashBefore)
  })

  it('普通槽位：H5 走 location.replace 原地换页', async () => {
    setHash('#/v2/pages/feed/index')
    await importApp()
    document.querySelector<HTMLElement>('#h5-bottomnav .h5-bottomnav-item[data-nav="notifications"]')!.click()
    expect(window.location.hash).toBe('#/v2/pages-trade/notifications/index')
  })

  it('侧栏图标同样可跳转', async () => {
    setHash('#/v2/pages/feed/index')
    await importApp()
    document.querySelector<HTMLElement>('.h5-rail-icon[data-nav="dm"]')!.click()
    expect(window.location.hash).toBe('#/v2/pages/dm-list/index')
  })

  it('发布槽：先弹二选一（H5 自绘弹层）；选"发布组局"带 kind=PARTY，选"发帖"不带，取消不打断', async () => {
    setHash('#/v2/pages/feed/index')
    await importApp()
    const create = document.querySelector<HTMLElement>('#h5-bottomnav .h5-bottomnav-item[data-nav="create"]')!
    // Taro 的 H5 actionSheet 实测渲染为 0 高容器（不可见/不可点），故 H5 走应用自绘弹层：
    // 断言不再依赖 taro.showActionSheet，而是 #h5-publish-sheet 的实际 DOM 契约。
    expect(taro.showActionSheet).not.toHaveBeenCalled()
    create.click()
    const sheet = document.querySelector<HTMLElement>('#h5-publish-sheet')!
    expect(sheet).toBeTruthy()
    const items = [...sheet.querySelectorAll<HTMLElement>('.h5-publish-sheet__item')]
    expect(items.map(el => el.textContent)).toEqual(['发帖', '发布组局'])
    expect(sheet.querySelector('.h5-publish-sheet__cancel')!.textContent).toBe('取消')

    items[1]!.click()
    expect(window.location.hash).toBe('#/v2/pages/publish/index?kind=PARTY')
    expect(document.querySelector('#h5-publish-sheet')).toBeNull()
    expect(document.documentElement.style.getPropertyValue('overflow')).toBe('')
    await importApp()

    // 已在目的地时 navTo 会短路：先回广场再点，才会再次弹选择
    setHash('#/v2/pages/feed/index')
    document.querySelector<HTMLElement>('#h5-bottomnav .h5-bottomnav-item[data-nav="create"]')!.click()
    document.querySelector<HTMLElement>('#h5-publish-sheet .h5-publish-sheet__item')!.click()
    // 显式「发帖」带 kind=POST：草稿里若残留 PARTY，不能让本次意图又变回组局
    expect(window.location.hash).toBe('#/v2/pages/publish/index?kind=POST')

    // 取消：不打断，且弹层收起
    setHash('#/v2/pages/feed/index')
    const hashBefore = window.location.hash
    document.querySelector<HTMLElement>('#h5-bottomnav .h5-bottomnav-item[data-nav="create"]')!.click()
    document.querySelector<HTMLElement>('#h5-publish-sheet .h5-publish-sheet__cancel')!.click()
    expect(window.location.hash).toBe(hashBefore)
    expect(document.querySelector('#h5-publish-sheet')).toBeNull()
  })

  it('weapp 语义分支：tab 页槽位走 switchTab，非 tab 槽位走 redirectTo', async () => {
    setHash('#/v2/pages/feed/index')
    await importApp()
    // 外层已在 h5 分支完成装配；内层分支按调用时的 TARO_ENV 重新判定
    process.env.TARO_ENV = 'weapp'
    document.querySelector<HTMLElement>('#h5-bottomnav .h5-bottomnav-item[data-nav="dm"]')!.click()
    expect(taro.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/dm-list/index' })
    expect(taro.redirectTo).not.toHaveBeenCalled()

    document.querySelector<HTMLElement>('#h5-bottomnav .h5-bottomnav-item[data-nav="notifications"]')!.click()
    expect(taro.redirectTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/notifications/index' })

    // 发布槽在 weapp 语义下：非 tab 页 → redirectTo
    const create = document.querySelector<HTMLElement>('#h5-bottomnav .h5-bottomnav-item[data-nav="create"]')!
    create.click()
    const options = taro.showActionSheet.mock.calls[0]![0] as unknown as ActionSheetOptions
    options.success({ tapIndex: 0 })
    expect(taro.redirectTo).toHaveBeenLastCalledWith({ url: '/v2/pages/publish/index' })
  })
})

describe('app.ts H5 外壳 · 高亮与主题（syncNav/applyNavTheme）', () => {
  it('当前路径命中槽位：侧栏与底栏同步高亮', async () => {
    setHash('#/v2/pages/dm-list/index')
    await importApp()
    fireShell('route')
    expect(document.querySelector('.h5-rail-icon[data-nav="dm"]')!.classList.contains('h5-rail-icon--on')).toBe(true)
    expect(document.querySelector('#h5-bottomnav .h5-bottomnav-item[data-nav="dm"]')!.classList.contains('is-active')).toBe(true)
    expect(document.querySelector('.h5-rail-icon[data-nav="home"]')!.classList.contains('h5-rail-icon--on')).toBe(false)
  })

  it('未命中任何槽位：无高亮（当前 key 为空串）', async () => {
    setHash('#/v2/pages/user-profile/index')
    await importApp()
    fireShell('route')
    expect(document.querySelectorAll('.h5-rail-icon--on')).toHaveLength(0)
    expect(document.querySelectorAll('#h5-bottomnav .is-active')).toHaveLength(0)
  })

  it('主题：显式 data-theme 优先，缺省跟随系统；图标经 data URI 写入', async () => {
    setHash('#/v2/pages/feed/index')
    await importApp()
    // initTheme() 在导入时已写死一个显式 data-theme；摘掉它才进入「跟随系统」通道
    document.documentElement.removeAttribute('data-theme')
    // 缺省 + 系统浅色
    fireShell('theme')
    const icon = document.querySelector<HTMLElement>('.h5-rail-icon[data-nav="home"]')!
    expect(icon.style.backgroundImage).toContain('data:image/svg+xml;base64,')
    const lightBg = icon.style.backgroundImage

    // 系统深色：配色切换
    ;(window.matchMedia as unknown as ReturnType<typeof vi.fn>).mockReturnValue({ matches: true })
    fireShell('theme')
    expect(icon.style.backgroundImage).not.toBe(lightBg)

    // 显式浅色压过系统深色
    document.documentElement.dataset.theme = 'light'
    fireShell('theme')
    expect(icon.style.backgroundImage).toBe(lightBg)

    // 显式深色
    document.documentElement.dataset.theme = 'dark'
    fireShell('theme')
    expect(icon.style.backgroundImage).not.toBe(lightBg)

    // 底栏图标同样被重绘
    const bottomIcon = document.querySelector<HTMLElement>('#h5-bottomnav .h5-bottomnav-item[data-nav="home"] .h5-bottomnav-icon')!
    expect(bottomIcon.style.backgroundImage).toContain('data:image/svg+xml;base64,')
  })

  it('游离/未知节点：图标名查不到时按空路径回退，不抛错', async () => {
    setHash('#/v2/pages/feed/index')
    await importApp()
    // 模拟历史遗留节点：dataset.nav 不在当前 NAV 内；底栏条目无 icon 子节点
    const orphanRail = document.createElement('div')
    orphanRail.className = 'h5-rail-icon'
    orphanRail.dataset.nav = 'legacy-slot'
    document.body.append(orphanRail)
    const orphanBottom = document.createElement('div')
    orphanBottom.className = 'h5-bottomnav-item'
    orphanBottom.dataset.nav = 'legacy-slot'
    document.body.append(orphanBottom)

    expect(() => fireShell('theme')).not.toThrow()
    expect(orphanRail.style.backgroundImage).toContain('data:image/svg+xml;base64,')
    // 无 icon 子节点：不写背景
    expect(orphanBottom.style.backgroundImage).toBe('')
  })
})

describe('app.ts H5 外壳 · 未读红点（refreshNotifBadge）', () => {
  it('有未读：红点显示；无未读：隐藏', async () => {
    contentApi.listNotifications.mockResolvedValue({ items: [], hasMore: false, nextCursor: null, unreadCount: 3 })
    setHash('#/v2/pages/feed/index')
    await importApp()
    await vi.waitFor(() => {
      expect((document.querySelector('.h5-nav-dot') as HTMLElement).style.display).toBe('block')
    })

    contentApi.listNotifications.mockResolvedValue({ items: [], hasMore: false, nextCursor: null, unreadCount: 0 })
    // 路由事件触发的红点刷新有 60s 节流：推进时钟越过窗口才会重新拉取
    const realNow = Date.now()
    const nowSpy = vi.spyOn(Date, 'now').mockReturnValue(realNow + 61_000)
    fireShell('route')
    await vi.waitFor(() => {
      expect((document.querySelector('.h5-nav-dot') as HTMLElement).style.display).toBe('none')
    })
    nowSpy.mockRestore()
  })

  it('unreadCount 非法（非数字）：按无未读处理', async () => {
    contentApi.listNotifications.mockResolvedValue({ items: [], hasMore: false, nextCursor: null, unreadCount: 'many' })
    setHash('#/v2/pages/feed/index')
    await importApp()
    await vi.waitFor(() => {
      expect((document.querySelector('.h5-nav-dot') as HTMLElement).style.display).toBe('none')
    })
  })

  it('拉取失败：静默（未登录/离线不显示红点、不抛错）', async () => {
    contentApi.listNotifications.mockRejectedValue(new Error('offline'))
    setHash('#/v2/pages/feed/index')
    await importApp()
    await vi.waitFor(() => expect(contentApi.listNotifications).toHaveBeenCalled())
    expect((document.querySelector('.h5-nav-dot') as HTMLElement).style.display).not.toBe('block')
  })

  it('60 秒节流：路由事件在窗口内不重复请求，超窗后重新请求', async () => {
    setHash('#/v2/pages/feed/index')
    await importApp()
    // vitest 5 起 H5 外壳 boot 的两条 force 刷新（mountNav + nav 配置 sink 重建）都会走到，
    // 启动拉取次数不再恒为 1——这里以 UI 落定为界取基线，节流断言全部相对基线计数。
    await vi.waitFor(() => {
      expect((document.querySelector('.h5-nav-dot') as HTMLElement).style.display).toBe('none')
    })
    const bootCalls = contentApi.listNotifications.mock.calls.length
    // 窗口内：不请求
    fireShell('route')
    await Promise.resolve()
    expect(contentApi.listNotifications).toHaveBeenCalledTimes(bootCalls)

    // 超过 60s：重新请求
    const realNow = Date.now()
    const nowSpy = vi.spyOn(Date, 'now').mockReturnValue(realNow + 61_000)
    fireShell('route')
    await vi.waitFor(() => expect(contentApi.listNotifications).toHaveBeenCalledTimes(bootCalls + 1))
    nowSpy.mockRestore()
  })

  it('title/theme 事件不触发红点刷新', async () => {
    setHash('#/v2/pages/feed/index')
    await importApp()
    await vi.waitFor(() => {
      expect((document.querySelector('.h5-nav-dot') as HTMLElement).style.display).toBe('none')
    })
    const bootCalls = contentApi.listNotifications.mock.calls.length
    fireShell('title')
    fireShell('theme')
    await Promise.resolve()
    expect(contentApi.listNotifications).toHaveBeenCalledTimes(bootCalls)
  })

  it('#59：实时帧到达即重画红点，绕过 60 秒节流', async () => {
    contentApi.listNotifications.mockResolvedValue({ items: [], hasMore: false, nextCursor: null, unreadCount: 0 })
    setHash('#/v2/pages/feed/index')
    await importApp()
    await vi.waitFor(() => {
      expect((document.querySelector('.h5-nav-dot') as HTMLElement).style.display).toBe('none')
    })
    const bootCalls = contentApi.listNotifications.mock.calls.length
    // 先确认订阅者真的挂上了：否则下面的超时是「没人收帧」而不是「红点没刷」。
    expect(realtime.handlers.length).toBeGreaterThan(0)
    expect((document.querySelector('.h5-nav-dot') as HTMLElement).style.display).toBe('none')

    // 时钟不推进：窗口内的第二发请求只能由 force=true 的帧触发。
    contentApi.listNotifications.mockResolvedValue({ items: [], hasMore: false, nextCursor: null, unreadCount: 5 })
    realtime.emit({ notificationId: 'n-1' })
    await vi.waitFor(() => expect(contentApi.listNotifications).toHaveBeenCalledTimes(bootCalls + 1))
    expect((document.querySelector('.h5-nav-dot') as HTMLElement).style.display).toBe('block')
  })

  it('#59 对照：帧到达但服务端说没有未读，红点仍不亮', async () => {
    contentApi.listNotifications.mockResolvedValue({ items: [], hasMore: false, nextCursor: null, unreadCount: 0 })
    setHash('#/v2/pages/feed/index')
    await importApp()
    await vi.waitFor(() => {
      expect((document.querySelector('.h5-nav-dot') as HTMLElement).style.display).toBe('none')
    })
    const bootCalls = contentApi.listNotifications.mock.calls.length
    realtime.emit({ notificationId: 'n-1' })
    // 刷新的判据是 unreadCount，不是"收到帧"这件事本身——否则已读后的任何一帧都会点亮。
    await vi.waitFor(() => expect(contentApi.listNotifications).toHaveBeenCalledTimes(bootCalls + 1))
    expect((document.querySelector('.h5-nav-dot') as HTMLElement).style.display).not.toBe('block')
  })
})

describe('app.ts H5 外壳 · 侧栏入口', () => {
  it('logo → 广场首页；头像 → 我的', async () => {
    setHash('#/v2/pages/user-profile/index')
    await importApp()
    document.getElementById('h5-rail-logo')!.click()
    expect(window.location.hash).toBe('#/v2/pages/feed/index')
    document.getElementById('h5-rail-avatar')!.click()
    expect(window.location.hash).toBe('#/v2/pages/profile/index')
  })
})

describe('app.ts H5 外壳 · 导航配置解析', () => {
  it('无本地配置：默认五槽', async () => {
    await importApp()
    expect(document.querySelectorAll('#h5-bottomnav .h5-bottomnav-item')).toHaveLength(5)
  })

  it('合法配置（3 槽）：按配置装配', async () => {
    window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify([
      { key: 'home', label: '广场', icon: 'home', path: '/v2/pages/feed/index' },
      { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index' },
      { key: 'errand', label: '跑腿', icon: 'errand', path: '/v2/pages/errand/index' },
    ]))
    await importApp()
    const items = document.querySelectorAll('#h5-bottomnav .h5-bottomnav-item')
    expect(items).toHaveLength(3)
    expect([...items].map((el) => (el as HTMLElement).dataset.nav)).toEqual(['home', 'dm', 'errand'])
    expect(items[2]!.querySelector('.h5-bottomnav-label')?.textContent).toBe('跑腿')
  })

  it('非法 JSON / 非数组 / 全非法条目：一律回落默认五槽', async () => {    window.localStorage.setItem(NAV_CONFIG_KEY, '{not json')
    await importApp()
    expect(document.querySelectorAll('#h5-bottomnav .h5-bottomnav-item')).toHaveLength(5)

    vi.resetModules()
    document.body.innerHTML = ''
    window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify({ items: [] }))
    await importApp()
    expect(document.querySelectorAll('#h5-bottomnav .h5-bottomnav-item')).toHaveLength(5)

    vi.resetModules()
    document.body.innerHTML = ''
    window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify([
      null,
      { key: 'x', icon: 'unknown-icon', path: '/a' }, // 图标不在内置表
      { key: 'y', icon: 'home', path: 'relative-path' }, // 非绝对路径
      'string-entry',
    ]))
    await importApp()
    expect(document.querySelectorAll('#h5-bottomnav .h5-bottomnav-item')).toHaveLength(5)
  })

  it('超过五槽：截断为前五', async () => {
    const many = ['home', 'dm', 'create', 'notifications', 'profile', 'errand'].map((key) => ({
      key, label: key, icon: key, path: `/v2/pages/${key}/index`,
    }))
    window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify(many))
    await importApp()
    expect(document.querySelectorAll('#h5-bottomnav .h5-bottomnav-item')).toHaveLength(5)
  })

  it('缺省 label/raised/badge 归一：label 缺失为空串、badge 非 unread 不落红点', async () => {
    window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify([
      { key: 'home', icon: 'home', path: '/v2/pages/feed/index', raised: 'yes', badge: 'other' },
    ]))
    await importApp()
    const item = document.querySelector<HTMLElement>('#h5-bottomnav .h5-bottomnav-item')!
    expect(item.querySelector('.h5-bottomnav-label')?.textContent).toBe('')
    expect(item.classList.contains('h5-bottomnav-item--create')).toBe(false)
    expect(item.dataset.badge).toBeUndefined()
    expect(item.querySelector('.h5-nav-dot')).toBeNull()
  })
})

describe('app.ts H5 外壳 · DOMContentLoaded 延迟挂载', () => {
  it('document.body 尚未就绪时：挂到 DOMContentLoaded，事件到达后完成装配', async () => {
    const bodySpy = vi.spyOn(document, 'body', 'get').mockReturnValue(null as unknown as HTMLElement)
    await importApp()
    // 未立即装配
    expect(document.getElementById('h5-page-chrome')).toBeNull()
    expect(pullRefresh).not.toHaveBeenCalled()

    bodySpy.mockRestore()
    document.dispatchEvent(new Event('DOMContentLoaded'))
    expect(document.getElementById('h5-page-chrome')).not.toBeNull()
    expect(document.getElementById('h5-rail')).not.toBeNull()
    expect(pullRefresh).toHaveBeenCalledTimes(1)
  })
})
