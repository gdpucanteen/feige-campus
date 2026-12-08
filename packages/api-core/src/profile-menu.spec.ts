/**
 * “我的”页菜单跨端契约（2026-11-22）。
 *
 * 这层一旦漂移，后台编排器会保存出小程序认不出的入口或外链路径；
 * 因此把默认目录、JSON 解析闸门、分组归一与拖拽落点全部钉在纯函数里。
 */
import { describe, expect, it } from 'vitest'
import {
  PROFILE_MENU_CATALOG,
  PROFILE_MENU_GROUP_ORDER,
  catalogEntryFor,
  defaultProfileMenuItems,
  isAllowedProfileMenuPath,
  moveProfileMenuItem,
  orderedProfileMenuItems,
  parseProfileMenuItems,
  serializeProfileMenuItems,
} from './profile-menu'

function item(key: string, group = 'trade', label = '', path = '/v2/pages/settings/index') {
  return { key, group: group as 'trade' | 'errand' | 'content' | 'account', label, path }
}

describe('我的页菜单目录', () => {
  it('23 个入口、key 唯一、四组完整', () => {
    expect(PROFILE_MENU_CATALOG).toHaveLength(23)
    expect(new Set(PROFILE_MENU_CATALOG.map((entry) => entry.key)).size).toBe(23)
    for (const group of PROFILE_MENU_GROUP_ORDER) {
      expect(PROFILE_MENU_CATALOG.some((entry) => entry.group === group)).toBe(true)
    }
  })

  it('默认配置保留全部入口，label 为空走小程序 i18n', () => {
    const defaults = defaultProfileMenuItems()
    expect(defaults).toHaveLength(23)
    expect(defaults.every((entry) => entry.label === '')).toBe(true)
    expect(defaults.every((entry) => isAllowedProfileMenuPath(entry.path))).toBe(true)
    expect(catalogEntryFor('settings')?.labelZh).toBe('设置')
    expect(catalogEntryFor('missing')).toBeUndefined()
  })

  it('只放行站内 /v2/ 与 /pages/ 路径，拒绝外链、协议头与路径穿越', () => {
    expect(isAllowedProfileMenuPath('/v2/pages/settings/index')).toBe(true)
    expect(isAllowedProfileMenuPath('/pages/help/index')).toBe(true)
    expect(isAllowedProfileMenuPath(' https://evil.example/x ')).toBe(false)
    expect(isAllowedProfileMenuPath('/v2/../etc/passwd')).toBe(false)
    expect(isAllowedProfileMenuPath('/v2/a://b')).toBe(false)
    expect(isAllowedProfileMenuPath('/v2\\windows')).toBe(false)
    expect(isAllowedProfileMenuPath('javascript:alert(1)')).toBe(false)
    expect(isAllowedProfileMenuPath('')).toBe(false)
    expect(isAllowedProfileMenuPath(`/v2/${'a'.repeat(300)}`)).toBe(false)
  })
})

describe('菜单 JSON 解析闸门', () => {
  it('空串 / 坏 JSON / 空数组都回落默认（返回 null）', () => {
    expect(parseProfileMenuItems('')).toBeNull()
    expect(parseProfileMenuItems(undefined)).toBeNull()
    expect(parseProfileMenuItems('{oops')).toBeNull()
    expect(parseProfileMenuItems('[]')).toBeNull()
  })

  it('合法配置按原顺序返回并裁剪文案空白', () => {
    const parsed = parseProfileMenuItems(JSON.stringify([
      item('settings', 'account', '  设置中心  ', '/v2/pages/settings/index'),
      item('notifications', 'content', '', '/pages/help/index'),
      { key: 'feedback', group: 'account', path: '/v2/pages/feedback/index' },
    ]))
    expect(parsed).toEqual([
      {
        key: 'settings',
        group: 'account',
        label: '设置中心',
        path: '/v2/pages/settings/index',
      },
      {
        key: 'notifications',
        group: 'content',
        label: '',
        path: '/pages/help/index',
      },
      {
        key: 'feedback',
        group: 'account',
        label: '',
        path: '/v2/pages/feedback/index',
      },
    ])
  })

  it.each([
    ['未知 key', JSON.stringify([item('unknown')]) ],
    ['key 非文本', JSON.stringify([{ ...item('settings'), key: 3 }]) ],
    ['path 非文本', JSON.stringify([{ ...item('settings'), path: 3 }]) ],
    ['重复 key', JSON.stringify([item('settings'), item('settings')]) ],
    ['非法分组', JSON.stringify([{ ...item('settings'), group: 'ads' }]) ],
    ['文案超长', JSON.stringify([item('settings', 'account', '长'.repeat(25))]) ],
    ['非文本文案', JSON.stringify([{ ...item('settings'), label: 3 }]) ],
    ['目标页外链', JSON.stringify([item('settings', 'account', '', 'https://evil.example/x')]) ],
    ['条目不是对象', JSON.stringify(['settings']) ],
    ['超过 60 项', JSON.stringify(Array.from({ length: 61 }, (_, index) => item(index === 0 ? 'settings' : `x-${index}`))) ],
  ])('拒绝%s', (_name, raw) => {
    expect(parseProfileMenuItems(raw)).toBeNull()
  })

  it('兼容服务端直接下发数组（而非 JSON 串）时按坏配置处理', () => {
    expect(parseProfileMenuItems([item('settings')])).toBeNull()
  })
})

describe('顺序归一与拖拽落点', () => {
  const base = [
    { key: 'settings', group: 'account', label: '', path: '/v2/pages/settings/index' },
    { key: 'notifications', group: 'content', label: '', path: '/v2/pages-trade/notifications/index' },
    { key: 'help', group: 'account', label: '', path: '/v2/pages/help/index' },
  ] as const

  it('按四组顺序归一，组内保持现状；空数组序列化为空串', () => {
    const ordered = orderedProfileMenuItems(base)
    expect(ordered.map((entry) => entry.key)).toEqual(['notifications', 'settings', 'help'])
    expect(serializeProfileMenuItems(base)).toBe(JSON.stringify(ordered))
    expect(serializeProfileMenuItems([])).toBe('')
  })

  it('同组上移/下移按目标索引插入', () => {
    const movedDown = moveProfileMenuItem(base, 'settings', 'account', 1)
    expect(movedDown.map((entry) => entry.key)).toEqual(['notifications', 'help', 'settings'])
    const movedUp = moveProfileMenuItem(base, 'help', 'account', 0)
    expect(movedUp.map((entry) => entry.key)).toEqual(['help', 'settings', 'notifications'])
  })

  it('跨组移动会改写 group，并落到目标组锚点前', () => {
    const moved = moveProfileMenuItem(base, 'notifications', 'account', 0)
    expect(moved.find((entry) => entry.key === 'notifications')?.group).toBe('account')
    expect(moved.map((entry) => entry.key)).toEqual(['notifications', 'settings', 'help'])
  })

  it('目标组为空时落到组尾；非法索引夹到 0；未知 key 原样返回副本', () => {
    const moved = moveProfileMenuItem(base, 'notifications', 'errand', 99)
    const ordered = orderedProfileMenuItems(moved)
    expect(ordered.map((entry) => entry.key)).toEqual(['notifications', 'settings', 'help'])
    const first = moveProfileMenuItem(base, 'help', 'account', -5)
    expect(first.filter((entry) => entry.group === 'account').map((entry) => entry.key)).toEqual(['help', 'settings'])
    const missing = moveProfileMenuItem(base, 'missing', 'trade', 0)
    expect(missing).not.toBe(base)
    expect(missing.map((entry) => entry.key)).toEqual(base.map((entry) => entry.key))
  })
})
