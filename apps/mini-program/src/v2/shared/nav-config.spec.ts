/**
 * 底部导航配置（V107）共享层单测。
 *
 * 覆盖点：
 *  - parseNavConfig：对象形态（items+样式）/历史裸数组形态/非法回退默认/至多 5 项/字段白名单；
 *  - loadNavConfig/saveNavConfig：Taro 包装格式 {"data":...} 解包与写回；
 *  - resolveMediaIcons：media:<uuid> 批量换签；失败条目按同 key 回退内置图标；非 media 引用原样；
 *  - refreshNavConfig：拉取成功写 storage 并返回生效配置；拉取/换签失败静默回落本地值（不抛）。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises } from '@vue/test-utils'

const { taro, apiNav, apiContent } = vi.hoisted(() => ({
  taro: {
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
  },
  apiNav: { getNavConfig: vi.fn() },
  apiContent: { getMediaDownloadUrls: vi.fn() },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../services/api/nav', () => apiNav)
vi.mock('../services/api/content', () => apiContent)

type NavModule = typeof import('./nav-config')

async function freshModule(): Promise<NavModule> {
  vi.resetModules()
  return import('./nav-config')
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getStorageSync.mockReturnValue('')
})

afterEach(() => {
  vi.unstubAllEnvs()
})

describe('parseNavConfig：契约解析', () => {
  it('对象形态：items+全局样式透传，缺省样式回落默认', async () => {
    const m = await freshModule()
    const cfg = m.parseNavConfig({
      items: [
        { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
        { key: 'errand', label: '跑腿', icon: 'media:11111111-2222-3333-4444-555555555555', selectedIcon: 'media:aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee', iconSize: 56, color: '#333333', selectedColor: '#ff6b00', path: '/v2/pages/errand/index', activeStyle: 'glow', activeBgColor: '#FF00AA', activeBgOpacity: 44, activeBorderOpacity: 66, underlineWidth: 3, glowOpacity: 55, glowRadius: 7, idleOpacity: 64, idleStyle: 'underline', idleBgOpacity: 33, idleBgColor: '#00AA55', idleBorderColor: '#22AA88', idleBorderWidth: 4, idleBorderOpacity: 58, selectedIconSize: 72, badgeColor: '#FF8800', badgeSize: 22 },
      ],
      backgroundColor: '#fafafa',
      color: '#777777',
      selectedColor: '#111111',
      height: 140,
      version: 7,
    })
    expect(cfg.items).toHaveLength(2)
    expect(cfg.items[1]?.iconSize).toBe(56)
    expect(cfg.items[1]?.selectedIcon).toBe('media:aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee')
    expect(cfg.items[1]?.activeStyle).toBe('glow')
    expect(cfg.items[1]?.activeBgColor).toBe('#FF00AA')
    expect(cfg.items[1]?.activeBgOpacity).toBe(44)
    expect(cfg.items[1]?.activeBorderOpacity).toBe(66)
    expect(cfg.items[1]?.underlineWidth).toBe(3)
    expect(cfg.items[1]?.glowOpacity).toBe(55)
    expect(cfg.items[1]?.glowRadius).toBe(7)
    expect(cfg.items[1]?.idleOpacity).toBe(64)
    expect(cfg.items[1]?.idleStyle).toBe('underline')
    expect(cfg.items[1]?.idleBgOpacity).toBe(33)
    expect(cfg.items[1]?.idleBgColor).toBe('#00AA55')
    expect(cfg.items[1]?.idleBorderColor).toBe('#22AA88')
    expect(cfg.items[1]?.idleBorderWidth).toBe(4)
    expect(cfg.items[1]?.idleBorderOpacity).toBe(58)
    expect(cfg.items[1]?.selectedIconSize).toBe(72)
    expect(cfg.items[1]?.badgeColor).toBe('#FF8800')
    expect(cfg.items[1]?.badgeSize).toBe(22)
    expect(cfg.backgroundColor).toBe('#fafafa')
    expect(cfg.selectedColor).toBe('#111111')
    expect(cfg.height).toBe(140)
    expect(cfg.version).toBe(7)
  })

  it('历史裸数组形态兼容：只给 items 时样式回落默认', async () => {
    const m = await freshModule()
    const cfg = m.parseNavConfig([
      { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
    ])
    expect(cfg.items).toHaveLength(1)
    // 背景与全局色同语义：未配置留空跟随系统主题（H5 令牌/原生主题兜底），不再硬编码白底
    expect(cfg.backgroundColor).toBe('')
    expect(cfg.height).toBe(120)
  })

  it('非法/越界逐项拒绝：坏 icon、坏 path 剔除；超过 5 项截断；全非法回落默认', async () => {
    const m = await freshModule()
    const cfg = m.parseNavConfig({
      items: [
        { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
        { key: 'bad1', label: 'x', icon: 'javascript:alert(1)', path: '/v2/pages/x/index' },
        { key: 'bad2', label: 'y', icon: 'home', path: 'v2/pages/y/index' },
        { key: 'c1', label: '1', icon: 'dm', path: '/v2/pages/dm-list/index' },
        { key: 'c2', label: '2', icon: 'create', path: '/v2/pages/publish/index' },
        { key: 'c3', label: '3', icon: 'notifications', path: '/v2/pages-trade/notifications/index' },
        { key: 'c4', label: '4', icon: 'profile', path: '/v2/pages/profile/index' },
      ],
    })
    expect(cfg.items).toHaveLength(5)
    expect(cfg.items.map((i) => i.key)).toEqual(['home', 'c1', 'c2', 'c3', 'c4'])
  })

  it('逐项选中态：非法形状/透明度丢弃，合法值透传', async () => {
    const m = await freshModule()
    const cfg = m.parseNavConfig({
      items: [
        { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index', activeStyle: 'bounce', activeBgColor: 'red', activeBgOpacity: 120, activeBorderOpacity: -1, underlineWidth: 9, glowOpacity: 120, glowRadius: 20, idleOpacity: 0, idleStyle: 'dot', idleBgOpacity: 120, idleBgColor: 'red', idleBorderColor: 'red', idleBorderWidth: 9, idleBorderOpacity: 120, selectedIconSize: 10, badgeColor: 'red', badgeSize: 30 },
        { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index', activeStyle: 'pill', activeBgColor: '#00AAFF', activeBgOpacity: 45, activeBorderOpacity: 70, underlineWidth: 5, glowOpacity: 60, glowRadius: 8, idleOpacity: 55, idleStyle: 'pill', idleBgOpacity: 28 },
      ],
    })
    expect(cfg.items[0]?.activeStyle).toBeUndefined()
    expect(cfg.items[0]?.activeBgColor).toBeUndefined()
    expect(cfg.items[0]?.activeBgOpacity).toBeUndefined()
    expect(cfg.items[0]?.activeBorderOpacity).toBeUndefined()
    expect(cfg.items[0]?.underlineWidth).toBeUndefined()
    expect(cfg.items[0]?.glowOpacity).toBeUndefined()
    expect(cfg.items[0]?.glowRadius).toBeUndefined()
    expect(cfg.items[0]?.idleOpacity).toBeUndefined()
    expect(cfg.items[0]?.idleStyle).toBeUndefined()
    expect(cfg.items[0]?.idleBgOpacity).toBeUndefined()
    expect(cfg.items[0]?.idleBgColor).toBeUndefined()
    expect(cfg.items[0]?.idleBorderColor).toBeUndefined()
    expect(cfg.items[0]?.idleBorderWidth).toBeUndefined()
    expect(cfg.items[0]?.idleBorderOpacity).toBeUndefined()
    expect(cfg.items[0]?.selectedIconSize).toBeUndefined()
    expect(cfg.items[0]?.badgeColor).toBeUndefined()
    expect(cfg.items[0]?.badgeSize).toBeUndefined()
    expect(cfg.items[1]?.activeStyle).toBe('pill')
    expect(cfg.items[1]?.activeBgColor).toBe('#00AAFF')
    expect(cfg.items[1]?.activeBgOpacity).toBe(45)
    expect(cfg.items[1]?.activeBorderOpacity).toBe(70)
    expect(cfg.items[1]?.underlineWidth).toBe(5)
    expect(cfg.items[1]?.glowOpacity).toBe(60)
    expect(cfg.items[1]?.glowRadius).toBe(8)
    expect(cfg.items[1]?.idleOpacity).toBe(55)
    expect(cfg.items[1]?.idleStyle).toBe('pill')
    expect(cfg.items[1]?.idleBgOpacity).toBe(28)
  })

  it('非法输入（null/字符串/空数组）回落默认五槽', async () => {
    const m = await freshModule()
    for (const raw of [null, 'x', 42, [], {}]) {
      const cfg = m.parseNavConfig(raw)
      expect(cfg.items).toHaveLength(5)
      expect(cfg.items[0]?.key).toBe('home')
    }
  })

  // ---------- 2026-11-09 上边框可配：粗细/线型/颜色 ----------
  it('上边框字段：合法值透传，越界/非法回落缺省', async () => {
    const m = await freshModule()
    const ok = m.parseNavConfig({
      items: [{ key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' }],
      borderStyle: 'black',
      borderWidth: 0,
      borderColor: '#FF00AA',
      borderLineStyle: 'dashed',
    })
    expect(ok.borderWidth).toBe(0)
    expect(ok.borderColor).toBe('#FF00AA')
    expect(ok.borderLineStyle).toBe('dashed')

    const bad = m.parseNavConfig({
      items: [{ key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' }],
      borderWidth: 99,
      borderColor: 'red',
      borderLineStyle: 'wavy',
    })
    expect(bad.borderWidth).toBe(16)
    expect(bad.borderColor).toBeUndefined()
    expect(bad.borderLineStyle).toBe('solid')
  })

  it('navBorderCss：none/0 无边框；预设色与自定义色同口径', async () => {
    const m = await freshModule()
    expect(m.navBorderCss({ borderStyle: 'none', borderWidth: 2, borderLineStyle: 'solid' })).toBe('0px solid transparent')
    expect(m.navBorderCss({ borderStyle: 'black', borderWidth: 0, borderLineStyle: 'solid' })).toBe('0px solid transparent')
    expect(m.navBorderCss({ borderStyle: 'black', borderWidth: 1, borderLineStyle: 'solid' })).toBe('1px solid rgba(0, 0, 0, 0.08)')
    expect(m.navBorderCss({ borderStyle: 'white', borderWidth: 4, borderLineStyle: 'dotted' })).toBe('2px dotted rgba(255, 255, 255, 0.2)')
    expect(m.navBorderCss({ borderStyle: 'black', borderWidth: 2, borderColor: '#123456', borderLineStyle: 'dashed' })).toBe('1px dashed #123456')
  })
})

describe('storage：load/save 与 Taro 包装格式', () => {
  it('loadNavConfig：解包 {"data":...}；缺省返回默认', async () => {
    const m = await freshModule()
    taro.getStorageSync.mockReturnValue(JSON.stringify({ data: { items: [{ key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' }], backgroundColor: '#ffffff', color: '#999999', selectedColor: '#141414', height: 100 } }))
    const cfg = m.loadNavConfig()
    expect(cfg.items).toHaveLength(1)
    expect(cfg.height).toBe(100)
    taro.getStorageSync.mockReturnValue('')
    expect((await freshModule()).loadNavConfig().items).toHaveLength(5)
  })

  it('saveNavConfig：原样写 storage（Taro 负责包装）', async () => {
    const m = await freshModule()
    const cfg = m.DEFAULT_NAV_CONFIG
    m.saveNavConfig(cfg)
    expect(taro.setStorageSync).toHaveBeenCalledWith('feige_nav_config_v1', cfg)
  })
})

describe('resolveMediaIcons：换签与回退', () => {
  it('media:<uuid> 批量换成 URL；失败条目按同 key 回退内置图标；非 media 引用原样', async () => {
    const m = await freshModule()
    apiContent.getMediaDownloadUrls.mockResolvedValue({
      urls: {
        '11111111-2222-3333-4444-555555555555': { url: 'https://cdn.example.com/a.png', expiresAt: '2026-10-24T09:00:00Z' },
      },
      rejected: { 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee': { code: 'MEDIA_NOT_FOUND' } },
    })
    const cfg = m.parseNavConfig({
      items: [
        { key: 'home', label: '首页', icon: 'media:11111111-2222-3333-4444-555555555555', path: '/v2/pages/feed/index' },
        { key: 'errand', label: '跑腿', icon: 'media:aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee', path: '/v2/pages/errand/index' },
        { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index' },
      ],
    })
    const resolved = await m.resolveMediaIcons(cfg)
    expect(resolved.items[0]?.icon).toBe('https://cdn.example.com/a.png')
    // 换签失败 → 同 key 回退内置默认（errand 无内置同 key 映射时为空兜底 → 保底用内置 home）
    expect(resolved.items[1]?.icon).toBe('')
    expect(resolved.items[2]?.icon).toBe('profile')
    expect(apiContent.getMediaDownloadUrls).toHaveBeenCalledWith([
      '11111111-2222-3333-4444-555555555555',
      'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee',
    ])
  })

  it('整体换签失败（离线）时逐项回退，不抛错', async () => {
    const m = await freshModule()
    apiContent.getMediaDownloadUrls.mockRejectedValue(new Error('offline'))
    const cfg = m.parseNavConfig({
      items: [{ key: 'home', label: '首页', icon: 'media:11111111-2222-3333-4444-555555555555', path: '/v2/pages/feed/index' }],
    })
    const resolved = await m.resolveMediaIcons(cfg)
    expect(resolved.items[0]?.icon).toBe('home')
  })
})

describe('refreshNavConfig：启动拉取链路', () => {
  it('拉取成功 → 换签 → 写 storage → 返回生效配置', async () => {
    const m = await freshModule()
    apiNav.getNavConfig.mockResolvedValue({
      items: [{ key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' }],
      backgroundColor: '#ffffff',
      color: '#999999',
      selectedColor: '#141414',
      height: 120,
      version: 3,
      updatedAt: '2026-10-24T08:00:00Z',
    })
    const cfg = await m.refreshNavConfig()
    expect(cfg.version).toBe(3)
    expect(taro.setStorageSync).toHaveBeenCalledWith('feige_nav_config_v1', expect.objectContaining({ version: 3 }))
  })

  it('拉取失败（401/离线）静默回落本地值，不抛错', async () => {
    const m = await freshModule()
    apiNav.getNavConfig.mockRejectedValue(new Error('401'))
    taro.getStorageSync.mockReturnValue(JSON.stringify({ data: { items: [{ key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' }] } }))
    const cfg = await m.refreshNavConfig()
    expect(cfg.items).toHaveLength(1)
    await flushPromises()
  })
})
