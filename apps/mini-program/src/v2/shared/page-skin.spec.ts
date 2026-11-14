/**
 * 原生页皮肤运行时（V159）单测。
 *
 * 覆盖点：
 *  - pageKeyForRoute：主包 / 分包 / 低代码宿主（query.pageKey）/ 未命中；
 *  - skinCssVar + skinDeclarations：camel→kebab、rpx→px 折算、空值；
 *  - refreshPageSkins：成功写目录（按当前路由命中）、失败静默不抛、60s 内不重复请求。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const { taro, api } = vi.hoisted(() => ({
  taro: { getCurrentInstance: vi.fn() },
  api: { getPageSkins: vi.fn() },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../services/api/page-skin', () => api)

type SkinModule = typeof import('./page-skin')

async function freshModule(): Promise<SkinModule> {
  vi.resetModules()
  return import('./page-skin')
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { path: '/v2/pages/feed/index', params: {} } })
})

afterEach(() => {
  vi.unstubAllEnvs()
})

describe('pageKeyForRoute', () => {
  it('主包与分包都取页面目录名', async () => {
    const { pageKeyForRoute } = await freshModule()
    expect(pageKeyForRoute('/v2/pages/feed/index')).toBe('feed')
    expect(pageKeyForRoute('/v2/pages-trade/wallet/index')).toBe('wallet')
    expect(pageKeyForRoute('/v2/pages-trade/address-book/index.html')).toBe('address-book')
    expect(pageKeyForRoute('/v2/pages/lowcode/index', { pageKey: 'forum-home' })).toBe('forum-home')
    expect(pageKeyForRoute('/v2/pages/lowcode/index')).toBe('home')
    expect(pageKeyForRoute('/unknown')).toBeUndefined()
  })
})

describe('skinDeclarations', () => {
  it('颜色原样、长度按单位折算', async () => {
    const { skinDeclarations, skinCssVar } = await freshModule()
    expect(skinCssVar('surfaceMuted')).toBe('--feige-surface-muted')
    expect(skinDeclarations({ bg: '#101010', radiusMd: '20' }, 'rpx'))
      .toBe('--feige-bg: #101010; --feige-radius-md: 20rpx')
    expect(skinDeclarations({ radiusMd: '20', btnBorderWidth: '2' }, 'px'))
      .toBe('--feige-radius-md: 10px; --feige-btn-border-width: 1px')
    // 按钮变体的粗细也是长度令牌：H5 必须折半，不能把 3 当成 3px 写进去
    expect(skinDeclarations({ btnGhostBorderWidth: '3', btnDangerBg: '#2a1a1c' }, 'px'))
      .toBe('--feige-btn-ghost-border-width: 1.5px; --feige-btn-danger-bg: #2a1a1c')
    expect(skinDeclarations(undefined, 'rpx')).toBe('')
  })
})

describe('refreshPageSkins', () => {
  it('成功写入目录，并按当前路由命中最新的皮肤', async () => {
    const mod = await freshModule()
    api.getPageSkins.mockResolvedValue({
      version: 3,
      updatedAt: '2026-11-09T00:00:00Z',
      skins: { feed: { bg: '#101010', text: '#ffffff' } },
    })
    await mod.refreshPageSkins()
    expect(mod.currentPageSkin()).toEqual({ bg: '#101010', text: '#ffffff' })
  })

  it('失败静默保留缺省，不抛错', async () => {
    const mod = await freshModule()
    api.getPageSkins.mockRejectedValue(new Error('401'))
    await expect(mod.refreshPageSkins()).resolves.toBeUndefined()
    expect(mod.currentPageSkin()).toEqual({})
  })

  it('TTL 内不重复请求', async () => {
    const mod = await freshModule()
    api.getPageSkins.mockResolvedValue({ version: 1, updatedAt: '', skins: {} })
    await mod.refreshPageSkins()
    await mod.refreshPageSkins()
    expect(api.getPageSkins).toHaveBeenCalledTimes(1)
  })

  it('__setPageSkinsForTest 可注入目录并命中非 feed 路由', async () => {
    const mod = await freshModule()
    taro.getCurrentInstance.mockReturnValue({ router: { path: '/v2/pages-trade/wallet/index', params: {} } })
    mod.__setPageSkinsForTest({ wallet: { cardBg: '#1c1c1c' } })
    expect(mod.currentPageSkin()).toEqual({ cardBg: '#1c1c1c' })
  })
})
