 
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
  // 原生 nextTick：同步执行，保证「ActionSheet 收起后再跳」的时序在用例里可断言
  nextTick: (cb: () => void) => cb(),
  showToast: vi.fn(),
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
  badgeColor?: string
  badgeSize?: number
  color?: string
  selectedColor?: string
  iconSize?: number
  labelVisible?: boolean
  labelFontSize?: number
  slotWidth?: number
  activeStyle?: 'inherit' | 'underline' | 'pill' | 'glow' | 'none'
  activeBgColor?: string
  activeBgOpacity?: number
  activeBorderOpacity?: number
  activeBorderColor?: string
  activeBorderWidth?: number
  underlineWidth?: number
  glowOpacity?: number
  glowRadius?: number
  idleStyle?: 'none' | 'pill' | 'underline'
  idleBgOpacity?: number
  idleBgColor?: string
  idleBorderColor?: string
  idleBorderWidth?: number
  idleBorderOpacity?: number
  selectedIconSize?: number
}

interface FixtureConfig {
  items: FixtureItem[]
  backgroundColor: string
  color: string
  selectedColor: string
  height: number
  glass?: Record<string, unknown>
}

const CONFIG: FixtureConfig = {
  items: [
    { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
    { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index' },
    { key: 'create', label: '', icon: 'create', path: '/v2/pages/publish/index', raised: true },
    { key: 'notifications', label: '通知', icon: 'notifications', path: '/v2/pages-trade/notifications/index', badge: 'unread', badgeColor: '#FF8800', badgeSize: 22 },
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

  it('皮肤跟随：tabBarFollowSkin 打开时底栏吃皮肤色板，关闭后回配置色', () => {
    const chrome = {
      skin: 'ocean',
      light: { bg: '#F3F8FF', fg: '#0A1B2E', muted: '#4A5B70', primary: '#0B4F9E', border: '#E3ECF7' },
      dark: { bg: '#06111E', fg: '#EAF2FF', muted: '#9FB2C8', primary: '#8FC7FF', border: '#22344A' },
    }
    storage.set('feige-ui-skin-chrome', chrome)
    storage.set('feige_nav_config_v1', {
      ...CONFIG,
      skinPolicy: { skin: 'ocean', policy: 'FORCED', tabBarFollowSkin: true },
    })
    const inst = makeInstance()
    inst.initConfig()
    expect(inst.data.barBg).toBe('#F3F8FF')
    expect(inst.data.color).toBe('#4A5B70')
    expect(inst.data.selectedColor).toBe('#0B4F9E')
    expect(inst.data.borderTop).toBe('1px solid #E3ECF7')

    // 后台关掉跟随：立刻回到底栏自己的配置色/分隔线，不再被皮肤色盖住
    storage.set('feige_nav_config_v1', {
      ...CONFIG,
      skinPolicy: { skin: 'ocean', policy: 'FORCED', tabBarFollowSkin: false },
    })
    inst.initConfig()
    expect(inst.data.barBg).toBe('#ffffff')
    expect(inst.data.color).toBe('#ff0000')
    expect(inst.data.selectedColor).toBe('#00ff00')
    expect(inst.data.borderTop).toBe('1px solid rgba(0, 0, 0, 0.08)')
  })

  it('解析：对象配置进 data（槽位/全局色/高度），badge 与 raised 保留', () => {
    storage.set('feige_nav_config_v1', CONFIG)
    const inst = makeInstance()
    inst.initConfig()
    expect(inst.data.items).toHaveLength(5)
    expect(inst.data.items[3].badge).toBe('unread')
    expect(inst.data.items[3].badgeColor).toBe('#FF8800')
    expect(inst.data.items[3].badgeSize).toBe(22)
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

  it('渲染：选中槽用 selectedColor、未选中用 color；尺寸随 iconSize，选中尺寸可单独覆盖', () => {
    const cfg = JSON.parse(JSON.stringify(CONFIG)) as FixtureConfig
    cfg.items[0].color = '#112233'
    cfg.items[0].selectedColor = '#445566'
    cfg.items[0].iconSize = 64
    cfg.items[0].selectedIconSize = 84
    storage.set('feige_nav_config_v1', cfg)
    const inst = makeInstance()
    inst.initConfig()
    inst.setData({ active: 'home' })
    inst.renderIcons()
    const home = inst.data.items[0]
    // SVG data URI 内颜色被 URL 编码（#445566 → %23445566）
    expect(home.iconStyle).toContain('%23445566') // 选中态
    expect(home.iconStyle).toContain('width:84rpx')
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
    // 深色兜底 = 页面底色令牌 --feige-bg #101010（原 #141414 亮一档，底部留色带）
    expect(inst.data.barBg).toBe('#101010')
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

  it('布局与逐项覆盖：glass 共用参数、labelVisible/字号/槽宽、胶囊圆角/放大、发布键尺寸与红点都落到内联样式', () => {
    const cfg = JSON.parse(JSON.stringify(CONFIG)) as FixtureConfig
    cfg.items[0]!.activeStyle = 'pill'
    cfg.items[0]!.activeBgColor = '#112233'
    cfg.items[0]!.activeBgOpacity = 55
    cfg.items[0]!.activeBorderOpacity = 68
    cfg.items[0]!.activeBorderColor = '#00FF00'
    cfg.items[0]!.activeBorderWidth = 4
    cfg.items[1]!.labelVisible = false
    cfg.items[1]!.labelFontSize = 32
    cfg.items[1]!.slotWidth = 150
    cfg.glass = {
      labelVisible: true, labelFontSize: 30, labelWeight: 600,
      iconLabelGap: 8, itemGap: 20, itemPaddingY: 12,
      createWidth: 120, createRadius: 40, createFillOpacity: 20,
      activeBorderOpacity: 44, activeRadius: 44, activeIconScale: 120,
      badgeSize: 24, badgeColor: '#112233',
    }
    storage.set('feige_nav_config_v1', cfg)
    const inst = makeInstance()
    inst.initConfig()
    inst.setData({ active: 'home' })
    inst.renderIcons()

    expect(inst.data.barStyle).toContain('gap:20rpx')
    expect(inst.data.barStyle).toContain('padding:12rpx 16rpx')
    const home = inst.data.items[0]
    expect(home.itemStyle).toContain('border-radius:44rpx')
    expect(home.itemStyle).toContain('0.55')
    expect(home.itemStyle).toContain('0.68')
    expect(home.itemStyle).toContain('border:8rpx solid rgba(0, 255, 0, 0.68)')
    expect(home.activeBorderWidth).toBe(4)
    expect(home.activeBorderColor).toBe('#00FF00')
    expect(home.iconStyle).toContain('scale(1.2)')
    expect(home.labelStyle).toContain('font-size:30rpx')
    const dm = inst.data.items[1]
    expect(dm.showLabel).toBe(false)
    expect(dm.labelStyle).toContain('display:none')
    expect(dm.labelStyle).toContain('font-size:32rpx')
    expect(dm.itemStyle).toContain('width:150rpx')
    const create = inst.data.items[2]
    expect(create.itemStyle).toContain('width:120rpx')
    expect(create.itemStyle).toContain('border-radius:40rpx')
    expect(create.itemStyle).toContain('rgba(0, 255, 0, 0.2)')
    expect(create.badgeStyle).toContain('width:24rpx')
    expect(create.badgeStyle).toContain('#112233')
    expect(inst.data.items[3].badgeStyle).toContain('width:22rpx')
    expect(inst.data.items[3].badgeStyle).toContain('#FF8800')
  })

  it('逐项下划线粗细：px 配置按 2rpx/px 落到选中标签，0 不画线', () => {
    const cfg = JSON.parse(JSON.stringify(CONFIG)) as FixtureConfig
    cfg.items[3]!.activeStyle = 'underline'
    cfg.items[3]!.underlineWidth = 3
    storage.set('feige_nav_config_v1', cfg)
    const inst = makeInstance()
    inst.initConfig()
    inst.setData({ active: 'notifications' })
    inst.renderIcons()
    expect(inst.data.items[3].labelStyle).toContain('text-decoration-thickness:6rpx')

    cfg.items[3]!.underlineWidth = 0
    storage.set('feige_nav_config_v1', cfg)
    inst.initConfig()
    inst.setData({ active: 'notifications' })
    inst.renderIcons()
    expect(inst.data.items[3].labelStyle).not.toContain('text-decoration:underline')
  })

  it('逐项光晕强度：浓度与半径按 px→2rpx 落到图标和标签', () => {
    const cfg = JSON.parse(JSON.stringify(CONFIG)) as FixtureConfig
    cfg.items[3]!.activeStyle = 'glow'
    cfg.items[3]!.glowOpacity = 70
    cfg.items[3]!.glowRadius = 6
    storage.set('feige_nav_config_v1', cfg)
    const inst = makeInstance()
    inst.initConfig()
    inst.setData({ active: 'notifications' })
    inst.renderIcons()
    expect(inst.data.items[3].iconStyle).toContain('drop-shadow(0 0 12rpx')
    expect(inst.data.items[3].iconStyle).toContain('0.7')
    expect(inst.data.items[3].labelStyle).toContain('text-shadow:0 0 12rpx')
    expect(inst.data.items[3].labelStyle).toContain('0.7')
  })

  it('逐项未选中形状：pill 用本槽未选中色画底板，underline 落在文字', () => {
    const cfg = JSON.parse(JSON.stringify(CONFIG)) as FixtureConfig
    cfg.items[0]!.idleStyle = 'pill'
    cfg.items[0]!.idleBgOpacity = 26
    cfg.items[0]!.idleBgColor = '#FF00AA'
    storage.set('feige_nav_config_v1', cfg)
    const inst = makeInstance()
    inst.initConfig()
    inst.setData({ active: 'dm' })
    inst.renderIcons()
    expect(inst.data.items[0].itemStyle).toContain('background:rgba(')
    expect(inst.data.items[0].itemStyle).toContain('rgba(255, 0, 170, 0.26)')
    expect(inst.data.items[0].itemStyle).toContain('0.26')
    expect(inst.data.items[0].itemStyle).toContain('border-radius:')

    cfg.items[0]!.idleStyle = 'underline'
    storage.set('feige_nav_config_v1', cfg)
    const inst2 = makeInstance()
    inst2.initConfig()
    inst2.setData({ active: 'dm' })
    inst2.renderIcons()
    expect(inst2.data.items[0].labelStyle).toContain('text-decoration:underline')
    expect(inst2.data.items[0].labelStyle).toContain('text-decoration-color:rgba(255, 0, 170,')
  })

  it('未选中 pill 描边：缺省不画边框，显式粗细/颜色/透明度按 2rpx 落内联样式', () => {
    const cfg = JSON.parse(JSON.stringify(CONFIG)) as FixtureConfig
    cfg.items[0]!.idleStyle = 'pill'
    cfg.items[0]!.idleBgOpacity = 26
    cfg.items[0]!.idleBgColor = '#FF00AA'
    storage.set('feige_nav_config_v1', cfg)
    const inst = makeInstance()
    inst.initConfig()
    inst.setData({ active: 'dm' })
    inst.renderIcons()
    // 缺省 0：明确写 border:0，避免微信默认 1px 黑边把 pill 描成硬框。
    expect(inst.data.items[0].itemStyle).toContain('border:0')

    cfg.items[0]!.idleBorderWidth = 3
    cfg.items[0]!.idleBorderColor = '#00FF00'
    cfg.items[0]!.idleBorderOpacity = 68
    storage.set('feige_nav_config_v1', cfg)
    const inst2 = makeInstance()
    inst2.initConfig()
    inst2.setData({ active: 'dm' })
    inst2.renderIcons()
    // 3px × 2 = 6rpx；颜色走本槽描边色，与底板色可不同。
    expect(inst2.data.items[0].itemStyle).toContain('border:6rpx solid rgba(0, 255, 0, 0.68)')
    expect(inst2.data.items[0].itemStyle).toContain('box-sizing:border-box')
  })

  it('导航：tab 页 switchTab；非 tab 页 navigateTo；发布槽弹 ActionSheet 后带 kind=PARTY 跳转', () => {
    const inst = makeInstance()
    tap(inst, 'home', '/v2/pages/feed/index')
    expect(wxMock.switchTab).toHaveBeenCalledWith(expect.objectContaining({ url: '/v2/pages/feed/index' }))

    tap(inst, 'profile', '/v2/pages/profile/index')
    expect(wxMock.switchTab).toHaveBeenCalledWith(expect.objectContaining({ url: '/v2/pages/profile/index' }))

    tap(inst, 'dm', '/v2/pages/dm-list/index')
    expect(wxMock.switchTab).toHaveBeenCalledWith(expect.objectContaining({ url: '/v2/pages/dm-list/index' }))

    tap(inst, 'notifications', '/v2/pages-trade/notifications/index')
    expect(wxMock.navigateTo).toHaveBeenCalledWith(expect.objectContaining({ url: '/v2/pages-trade/notifications/index' }))

    tap(inst, 'create', '/v2/pages/publish/index')
    expect(wxMock.showActionSheet).toHaveBeenCalled()
    const opts = wxMock.showActionSheet.mock.calls[0][0] as { success: (r: { tapIndex: number }) => void }
    opts.success({ tapIndex: 1 })
    // 发布槽跳转被推到下一个 tick（等原生 ActionSheet 收起后再 navigateTo）
    expect(wxMock.navigateTo).toHaveBeenCalledWith(expect.objectContaining({ url: '/v2/pages/publish/index?kind=PARTY' }))
  })

  it('红点：dm badge storage 有未读亮、无未读灭；show 时同步', () => {
    storage.set('feige_dm_badge_v1', { unreadConversations: 1, totalUnread: 3, pendingRequests: 0 })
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
