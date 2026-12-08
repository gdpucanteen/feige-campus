/**
 * 皮肤策略解析：后端下发什么就信什么的前提是"白名单 + 缺省补齐"。
 * 这里锁死三件事：未知皮肤不落地、非法模式回落 USER_CHOICE、底栏跟随只认 true。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro, storage } = vi.hoisted(() => {
  const store = new Map<string, unknown>()
  return {
    storage: store,
    taro: {
      getStorageSync: vi.fn((key: string) => (store.has(key) ? store.get(key) : '')),
      setStorageSync: vi.fn(),
    },
  }
})
vi.mock('@tarojs/taro', () => ({ default: taro }))

import { DEFAULT_SKIN_POLICY, parseSkinPolicy, readStoredSkinPolicy } from './skin-policy'

beforeEach(() => {
  storage.clear()
  vi.clearAllMocks()
})

describe('parseSkinPolicy', () => {
  it('未知皮肤/非法模式回落缺省，不把脏值放给页面', () => {
    expect(parseSkinPolicy({ skin: 'neon', policy: 'WHATEVER', tabBarFollowSkin: 'yes' }))
      .toEqual(DEFAULT_SKIN_POLICY)
    expect(parseSkinPolicy(null)).toEqual(DEFAULT_SKIN_POLICY)
    expect(parseSkinPolicy('forced')).toEqual(DEFAULT_SKIN_POLICY)
  })

  it('合法策略原样透传（含强制 + 底栏跟随）', () => {
    expect(parseSkinPolicy({ skin: 'ocean', policy: 'FORCED', tabBarFollowSkin: true })).toEqual({
      skin: 'ocean',
      policy: 'FORCED',
      tabBarFollowSkin: true,
    })
  })
})

describe('readStoredSkinPolicy', () => {
  it('读底栏配置里上次下发的策略（兼容 Taro {data} 字符串包装）', () => {
    storage.set('feige_nav_config_v1', JSON.stringify({
      data: { items: [], skinPolicy: { skin: 'mint', policy: 'USER_CHOICE', tabBarFollowSkin: true } },
    }))
    expect(readStoredSkinPolicy()).toEqual({ skin: 'mint', policy: 'USER_CHOICE', tabBarFollowSkin: true })
  })

  it('没有配置 / 配置里没有策略时回落缺省', () => {
    expect(readStoredSkinPolicy()).toEqual(DEFAULT_SKIN_POLICY)
    storage.set('feige_nav_config_v1', { items: [] })
    expect(readStoredSkinPolicy()).toEqual(DEFAULT_SKIN_POLICY)
    storage.set('feige_nav_config_v1', 'not-json')
    expect(readStoredSkinPolicy()).toEqual(DEFAULT_SKIN_POLICY)
  })
})
