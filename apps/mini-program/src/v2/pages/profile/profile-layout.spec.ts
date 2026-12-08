/**
 * 个人中心功能入口版式（2026-11-22）。
 *
 * 覆盖：服务端 0~6 档映射、未知值/拉取失败回退默认宫格、查询串预览值白名单。
 * 版式只影响入口排布，拉不到配置不能把用户永久打回 23 行单列。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  DEFAULT_PROFILE_MENU_LAYOUT,
  loadProfileMenuConfig,
  loadProfileMenuLayout,
  parseProfileMenuLayout,
  profileMenuLayout,
  profileMenuItemConfigs,
  resetProfileMenuLayout,
} from './profile-layout'

const { getForumSettingsClient } = vi.hoisted(() => ({ getForumSettingsClient: vi.fn() }))
vi.mock('../../services/api/content', () => ({ getForumSettingsClient }))

beforeEach(() => {
  resetProfileMenuLayout()
  vi.clearAllMocks()
})

describe('个人中心功能入口版式设置', () => {
  it('未加载时同步读取为默认分组宫格', () => {
    expect(profileMenuLayout()).toBe(DEFAULT_PROFILE_MENU_LAYOUT)
    expect(DEFAULT_PROFILE_MENU_LAYOUT).toBe('grid')
  })

  it.each([
    [0, 'list'],
    [1, 'grid'],
    [2, 'bento'],
    [3, 'dock'],
    [4, 'tiles'],
    [5, 'mosaic'],
    [6, 'glass'],
  ])('服务端档位 %i → %s', async (mode, expected) => {
    getForumSettingsClient.mockResolvedValue({ values: { 'profile.menuLayout': mode } })
    expect(await loadProfileMenuLayout()).toBe(expected)
    expect(profileMenuLayout()).toBe(expected)
    await loadProfileMenuLayout()
    expect(getForumSettingsClient).toHaveBeenCalledTimes(1)
  })

  it('未知档位回退默认分组宫格', async () => {
    getForumSettingsClient.mockResolvedValue({ values: { 'profile.menuLayout': 9 } })
    expect(await loadProfileMenuLayout()).toBe('grid')
  })

  it('拉取失败只对本次降级，不写缓存，下一次会重试', async () => {
    getForumSettingsClient.mockRejectedValueOnce(new Error('network down'))
    expect(await loadProfileMenuLayout()).toBe('grid')
    expect(profileMenuLayout()).toBe('grid')
    getForumSettingsClient.mockResolvedValueOnce({ values: { 'profile.menuLayout': 2 } })
    expect(await loadProfileMenuLayout()).toBe('bento')
    expect(getForumSettingsClient).toHaveBeenCalledTimes(2)
  })

  it('查询串只接受合法版式，非法值交回服务端设置', () => {
    expect(parseProfileMenuLayout('bento')).toBe('bento')
    expect(parseProfileMenuLayout(' grid ')).toBe('grid')
    expect(parseProfileMenuLayout('tiles')).toBe('tiles')
    expect(parseProfileMenuLayout('mosaic')).toBe('mosaic')
    expect(parseProfileMenuLayout('glass')).toBe('glass')
    expect(parseProfileMenuLayout('cards')).toBeNull()
    expect(parseProfileMenuLayout(undefined)).toBeNull()
  })

  it('一次加载同时拿到版式与入口编排；坏 JSON 只让入口回落默认，不影响版式', async () => {
    getForumSettingsClient.mockResolvedValueOnce({
      values: {
        'profile.menuLayout': 5,
        'profile.menuItems': JSON.stringify([
          { key: 'settings', group: 'account', label: '账号设置', path: '/v2/pages/help/index' },
        ]),
      },
    })
    const config = await loadProfileMenuConfig()
    expect(config.layout).toBe('mosaic')
    expect(config.items).toEqual([
      { key: 'settings', group: 'account', label: '账号设置', path: '/v2/pages/help/index' },
    ])
    expect(profileMenuItemConfigs()).toEqual(config.items)

    resetProfileMenuLayout()
    getForumSettingsClient.mockResolvedValueOnce({
      values: { 'profile.menuLayout': 1, 'profile.menuItems': '{oops' },
    })
    const broken = await loadProfileMenuConfig()
    expect(broken.layout).toBe('grid')
    expect(broken.items).toBeNull()
  })
})
