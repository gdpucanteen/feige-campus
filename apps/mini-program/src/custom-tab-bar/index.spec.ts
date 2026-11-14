 
// 原生自定义底栏直测（V107）：index.js 是 Taro 原样拷贝的 CJS（无导出、不进 webpack），
// 通过捕获全局 Component 拿到组件定义后实例化测试。
// 覆盖：storage 解析（对象/历史裸数组/非法）、全局色 '' 主题跟随、渲染（选中态/尺寸/自定义图/未知图标占位）、
// 导航分流（switchTab/navigateTo/发布 ActionSheet）、dm 红点同步、主题切换重绘。
import { createRequire } from 'module'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const require = createRequire(import.meta.url)

let componentDef: Record<string, any> | null = null
const storage = new Map<string, unknown>()

const wxMock: Record<string, any> = {
  getStorageSync: (k: string) => (storage.has(k) ? storage.get(k) : ''),
  setStorageSync: (k: string, v: unknown) => void storage.set(k, v),
  switchTab: vi.fn(),
  navigateTo: vi.fn(),
  showActionSheet: vi.fn(),
  getAppBaseInfo: () => ({ theme: 'light' }),
  onThemeChanged: vi.fn(),
  offThemeChanged: vi.fn(),
}

;(globalThis as any).wx = wxMock
;(globalThis as any).Component = (def: Record<string, any>) => { componentDef = def }
void require('./index.js')

function makeInstance(): any {
  const inst: any = {
    data: JSON.parse(JSON.stringify(componentDef!.data)),
    setData(patch: Record<string, unknown>) { Object.assign(this.data, patch) },
  }
  for (const [key, fn] of Object.entries<any>(componentDef!.methods ?? {})) inst[key] = fn.bind(inst)
  return inst
}

function tap(inst: any, key: string, path: string) {
  inst.onTap({ currentTarget: { dataset: { key, path } } })
}

interface FixtureItem {
  key: string
  label: string
  icon: string
  path: string
  raised?: boolean
  badge?: '' | 'unread'
  color?: string
  selectedColor?: string
  iconSize?: number
}

interface FixtureConfig {
  items: FixtureItem[]
  backgroundColor: string
  color: string
  selectedColor: string
  height: number
}

const CONFIG: FixtureConfig = {
  items: [
    { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
    { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index' },
    { key: 'create', label: '', icon: 'create', path: '/v2/pages/publish/index', raised: true },
    { key: 'notifications', label: '通知', icon: 'notifications', path: '/v2/pages-trade/notifications/index', badge: 'unread' },
    { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index' },
  ],
  backgroundColor: '#ffffff',
  color: '#ff0000',
  selectedColor: '#00ff00',
  height: 140,
}

describe('custom-tab-bar（V107 原生底栏）', () => {
  beforeEach(() => {
    storage.clear()
    vi.clearAllMocks()
  })

  it('解析：对象配置进 data（槽位/全局色/高度），badge 与 raised 保留', () => {
    storage.set('feige_nav_config_v1', CONFIG)
    const inst = makeInstance()
    inst.initConfig()
    expect(inst.data.items).toHaveLength(5)
    expect(inst.data.items[3].badge).toBe('unread')
    expect(inst.data.items[2].raised).toBe(true)
    expect(inst.data.barBackground).toBe('#ffffff')
    expect(inst.data.barBg).toBe('#ffffff') // 配置色原样渲染
    expect(inst.data.color).toBe('#ff0000')
    expect(inst.data.selectedColor).toBe('#00ff00')
    expect(inst.data.barHeight).toBe(140)
  })

  it('上边框样式：white 浅色分隔线 / none 无边框 / 非法值回落 black 深色', () => {
    storage.set('feige_nav_config_v1', { ...CONFIG, borderStyle: 'white' })
    const inst = makeInstance()
    inst.initConfig()
    expect(inst.data.borderTop).toBe('1px solid rgba(255, 255, 255, 0.2)')

    storage.set('feige_nav_config_v1', { ...CONFIG, borderStyle: 'none' })
    inst.initConfig()
    expect(inst.data.borderTop).toBe('none')

    storage.set('feige_nav_config_v1', { ...CONFIG, borderStyle: 'red' })
    inst.initConfig()
    expect(inst.data.borderTop).toBe('1px solid rgba(0, 0, 0, 0.08)')
  })

  it('上边框粗细/线型/颜色：自定义值生效，0 与 none 等价', () => {
    storage.set('feige_nav_config_v1', { ...CONFIG, borderWidth: 4, borderLineStyle: 'dashed', borderColor: '#ABCDEF' })
    const inst = makeInstance()
    inst.initConfig()
    expect(inst.data.borderTop).toBe('2px dashed #ABCDEF')

    storage.set('feige_nav_config_v1', { ...CONFIG, borderWidth: 0, borderLineStyle: 'dotted', borderColor: '#ABCDEF' })
    inst.initConfig()
    expect(inst.data.borderTop).toBe('none')
  })

  it('解析：字符串包装格式（H5 Taro storage 的 {"data":…} JSON）同样可读', () => {
    storage.set('feige_nav_config_v1', JSON.stringify({ data: CONFIG }))
    const inst = makeInstance()
    inst.initConfig()
    expect(inst.data.items).toHaveLength(5)
    expect(inst.data.color).toBe('#ff0000')
  })

  it('解析：历史裸数组形态兼容，全局色留空（跟随主题）', () => {
    storage.set('feige_nav_config_v1', CONFIG.items)
    const inst = makeInstance()
    inst.initConfig()
    expect(inst.data.items).toHaveLength(5)
    expect(inst.data.color).toBe('')
    expect(inst.data.selectedColor).toBe('')
    expect(inst.data.barBackground).toBe('') // 配置原始值留空
    expect(inst.data.barBg).toBe('#ffffff') // 渲染值按浅色主题兜底
    expect(inst.data.barHeight).toBe(120)
  })

  it('解析：非法 storage 回落 DEFAULT（5 槽、色留空、badge unread）', () => {
    storage.set('feige_nav_config_v1', { items: [{ key: 'x', icon: 'not-an-icon', path: 'bad' }], color: 'white' })
    const inst = makeInstance()
    inst.initConfig()
    expect(inst.data.items).toHaveLength(5)
    expect(inst.data.items[3].badge).toBe('unread')
    expect(inst.data.color).toBe('')
    expect(inst.data.barBackground).toBe('')
    expect(inst.data.barBg).toBe('#ffffff')
  })

  it('渲染：选中槽用 selectedColor、未选中用 color；尺寸随 iconSize', () => {
    const cfg = JSON.parse(JSON.stringify(CONFIG)) as FixtureConfig
    cfg.items[0].color = '#112233'
    cfg.items[0].selectedColor = '#445566'
    cfg.items[0].iconSize = 64
    storage.set('feige_nav_config_v1', cfg)
    const inst = makeInstance()
    inst.initConfig()
    inst.setData({ active: 'home' })
    inst.renderIcons()
    const home = inst.data.items[0]
    // SVG data URI 内颜色被 URL 编码（#445566 → %23445566）
    expect(home.iconStyle).toContain('%23445566') // 选中态
    expect(home.iconStyle).toContain('width:64rpx')
    const dm = inst.data.items[1]
    expect(dm.labelStyle).toContain('#ff0000') // 未选中用全局 color
    expect(dm.customIcon).toBe(false)
  })

  it('渲染：全局色留空时浅色主题落到 #767676/#101010，深色主题落到 #878787/#f5f5f7', () => {
    storage.set('feige_nav_config_v1', CONFIG.items)
    const inst = makeInstance()
    inst.initConfig()
    inst.setData({ active: 'home' })
    inst.renderIcons()
    expect(inst.data.items[0].iconStyle).toContain('%23101010') // 选中兜底浅色 fg
    expect(inst.data.items[1].iconStyle).toContain('%23767676') // 未选中兜底浅色 mut（4.58:1）
    expect(inst.data.barBackground).toBe('') // 配置原始值仍留空
    expect(inst.data.barBg).toBe('#ffffff') // 未配置背景 → 浅色主题兜底

    inst.applyTheme('dark')
    expect(inst.data.theme).toBe('dark')
    expect(inst.data.items[0].iconStyle).toContain('%23f5f5f7')
    expect(inst.data.items[1].iconStyle).toContain('%23878787') // 未选中兜底深色 mut（5.26:1）
    expect(inst.data.barBackground).toBe('')
    expect(inst.data.barBg).toBe('#141414') // 深色主题兜底（与 H5 令牌同视觉口径）
  })

  it('渲染：http(s) 自定义图标按原图渲染（customIcon=true）；未知图标回退主题色占位，不产出 url("")', () => {
    const cfg = JSON.parse(JSON.stringify(CONFIG)) as FixtureConfig
    cfg.items[0].icon = 'https://cdn.example.com/icon.png'
    storage.set('feige_nav_config_v1', cfg)
    const inst = makeInstance()
    inst.initConfig()
    inst.renderIcons()
    const custom = inst.data.items[0]
    expect(custom.customIcon).toBe(true)
    expect(custom.iconStyle).toContain('url("https://cdn.example.com/icon.png")')

    inst.setData({ items: [{ key: 'x', icon: 'weird', path: '/x' }] })
    inst.renderIcons()
    const fallback = inst.data.items[0]
    expect(fallback.iconStyle).not.toContain('url("weird")')
    expect(fallback.iconStyle).toContain('data:image/svg+xml')
  })

  it('导航：tab 页 switchTab；非 tab 页 navigateTo；发布槽弹 ActionSheet 后带 kind=PARTY 跳转', () => {
    const inst = makeInstance()
    tap(inst, 'home', '/v2/pages/feed/index')
    expect(wxMock.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/feed/index' })

    tap(inst, 'profile', '/v2/pages/profile/index')
    expect(wxMock.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/profile/index' })

    tap(inst, 'dm', '/v2/pages/dm-list/index')
    expect(wxMock.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/dm-list/index' })

    tap(inst, 'notifications', '/v2/pages-trade/notifications/index')
    expect(wxMock.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/notifications/index' })

    tap(inst, 'create', '/v2/pages/publish/index')
    expect(wxMock.showActionSheet).toHaveBeenCalled()
    const opts = wxMock.showActionSheet.mock.calls[0][0] as { success: (r: { tapIndex: number }) => void }
    opts.success({ tapIndex: 1 })
    expect(wxMock.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/publish/index?kind=PARTY' })
  })

  it('红点：dm badge storage 有未读亮、无未读灭；show 时同步', () => {
    storage.set('feige_dm_badge_v1', { totalUnread: 3, pendingRequests: 0 })
    const inst = makeInstance()
    inst.syncDmDot()
    expect(inst.data.dmDot).toBe(true)

    storage.set('feige_dm_badge_v1', { totalUnread: 0, pendingRequests: 1 })
    componentDef!.pageLifetimes.show.call(inst)
    expect(inst.data.dmDot).toBe(true)

    storage.set('feige_dm_badge_v1', { totalUnread: 0, pendingRequests: 0 })
    inst.syncDmDot()
    expect(inst.data.dmDot).toBe(false)
  })

  it('生命周期：attached 初始化配置并订阅主题，detached 退订', () => {
    storage.set('feige_nav_config_v1', CONFIG)
    const inst = makeInstance()
    componentDef!.lifetimes.attached.call(inst)
    expect(inst.data.items).toHaveLength(5)
    expect(wxMock.onThemeChanged).toHaveBeenCalled()
    componentDef!.lifetimes.detached.call(inst)
    expect(wxMock.offThemeChanged).toHaveBeenCalled()
  })
})
