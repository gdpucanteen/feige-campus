/**
 * 个人中心功能入口目录（2026-11-22）。
 *
 * 入口是页面唯一的 23 项目录：宫格只换排布，不能顺手丢入口、重复 key，或把链接写成空串。
 */
import { describe, expect, it } from 'vitest'
import { buildProfileMenuView, PROFILE_MENU_ENTRIES, PROFILE_MENU_GROUPS } from './profile-menu'

describe('个人中心功能入口目录', () => {
  it('分组覆盖且只覆盖 23 个入口，key 唯一', () => {
    expect(PROFILE_MENU_ENTRIES).toHaveLength(23)
    expect(PROFILE_MENU_GROUPS.flatMap((group) => group.entries)).toHaveLength(23)
    expect(new Set(PROFILE_MENU_ENTRIES.map((entry) => entry.key)).size).toBe(23)
  })

  it('每个入口都有站内绝对路径与 i18n 文案键，不出现空链接', () => {
    for (const entry of PROFILE_MENU_ENTRIES) {
      expect(entry.url.startsWith('/v2/')).toBe(true)
      expect(entry.labelKey.startsWith('mini.')).toBe(true)
      expect(entry.icon.startsWith('feige-i-')).toBe(true)
    }
  })

  it('后台编排结果套用顺序 / 分组 / 自定义文案 / 目标页', () => {
    const view = buildProfileMenuView([
      { key: 'settings', group: 'account', label: '账号设置', path: '/v2/pages/help/index' },
      { key: 'notifications', group: 'content', label: '', path: '/v2/pages-trade/notifications/index' },
    ])
    expect(view.groups.map((group) => group.key)).toEqual(['content', 'account'])
    expect(view.groups[0]!.entries[0]).toMatchObject({ key: 'notifications', label: undefined })
    expect(view.groups[1]!.entries[0]).toMatchObject({ key: 'settings', label: '账号设置', url: '/v2/pages/help/index' })
    expect(view.entries.map((entry) => entry.key)).toEqual(['notifications', 'settings'])
  })

  it('未配置 / 空数组 / 全部未知 key 时回落完整内置菜单', () => {
    expect(buildProfileMenuView(null).entries).toHaveLength(23)
    expect(buildProfileMenuView([]).entries).toHaveLength(23)
    expect(buildProfileMenuView([{ key: 'unknown', group: 'trade', label: '', path: '/v2/x' }]).entries).toHaveLength(23)
  })
})
