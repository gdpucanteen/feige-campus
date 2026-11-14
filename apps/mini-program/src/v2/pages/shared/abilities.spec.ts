/**
 * 管理能力模块单测（2026-11-07 权限换轨）。
 * 覆盖：权限键驱动 can()、adminModeEnabled 语义、60s 缓存与强制刷新、
 * 拉取失败退化为"无能力"、本地缓存命中不重复请求、退出登录清空。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro, store, failWrites, identityApi } = vi.hoisted(() => ({
  store: new Map<string, unknown>(),
  failWrites: { value: false },
  taro: {
    getStorageSync: vi.fn((key: string) => store.get(key) ?? ''),
    setStorageSync: vi.fn((key: string, value: unknown) => {
      if (failWrites.value) throw new Error('storage quota exceeded')
      store.set(key, value)
    }),
    removeStorageSync: vi.fn((key: string) => { store.delete(key) }),
  },
  identityApi: { myPermissions: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/identity', () => identityApi)

import {
  ABILITIES_STORAGE_KEY,
  adminModeEnabled,
  can,
  canActOnUsers,
  canModerateContent,
  canOperateOrders,
  canReviewListings,
  refreshAbilities,
  resetAbilities,
  abilityKeys,
  __resetAbilitiesCacheForTest,
} from './abilities'

function permissionsOf(keys: string[]) {
  return { keys, permissions: keys.map((key) => ({ key, label: key })), source: 'BUILTIN' }
}

describe('管理能力（权限驱动）', () => {
  beforeEach(() => {
    store.clear()
    failWrites.value = false
    taro.getStorageSync.mockClear()
    taro.setStorageSync.mockClear()
    identityApi.myPermissions.mockReset()
    resetAbilities()
    __resetAbilitiesCacheForTest()
  })

  it('无任何权限键时：没有管理能力，所有能力查询为 false', async () => {
    identityApi.myPermissions.mockResolvedValue(permissionsOf([]))
    await refreshAbilities(true)
    expect(adminModeEnabled.value).toBe(false)
    expect(can('forum.contents')).toBe(false)
    expect(canOperateOrders()).toBe(false)
  })

  it('按权限键放行，不认角色：同一份能力集合驱动全部判定', async () => {
    identityApi.myPermissions.mockResolvedValue(permissionsOf(['forum.contents', 'users.act']))
    await refreshAbilities(true)
    expect(adminModeEnabled.value).toBe(true)
    expect(canModerateContent()).toBe(true)
    expect(canActOnUsers()).toBe(true)
    expect(canOperateOrders()).toBe(false)
    expect(canReviewListings()).toBe(false)
  })

  it('未知权限键也保留在集合中（服务端目录扩展时客户端无需改版）', async () => {
    identityApi.myPermissions.mockResolvedValue(permissionsOf(['forum.contents', 'brand.new.key']))
    await refreshAbilities(true)
    expect(can('brand.new.key')).toBe(true)
  })

  it('60s 内命中缓存：不重复打接口', async () => {
    identityApi.myPermissions.mockResolvedValue(permissionsOf(['trade.orders']))
    await refreshAbilities(true)
    identityApi.myPermissions.mockClear()
    await refreshAbilities()
    expect(identityApi.myPermissions).not.toHaveBeenCalled()
    expect(canOperateOrders()).toBe(true)
  })

  it('强制刷新绕过缓存，并把新集合落盘', async () => {
    identityApi.myPermissions.mockResolvedValue(permissionsOf(['trade.orders']))
    await refreshAbilities(true)
    identityApi.myPermissions.mockResolvedValue(permissionsOf(['forum.contents']))
    await refreshAbilities(true)
    expect(canOperateOrders()).toBe(false)
    expect(canModerateContent()).toBe(true)
    const stored = store.get(ABILITIES_STORAGE_KEY) as { keys: string[] }
    expect(stored.keys).toEqual(['forum.contents'])
  })

  it('接口失败 → 退化为无能力，且不保留旧权限（被撤权后不能看见管理入口）', async () => {
    identityApi.myPermissions.mockResolvedValue(permissionsOf(['forum.contents']))
    await refreshAbilities(true)
    identityApi.myPermissions.mockRejectedValue(new Error('403'))
    await refreshAbilities(true)
    expect(adminModeEnabled.value).toBe(false)
    expect(abilityKeys.value.size).toBe(0)
  })

  it('冷启动读本地缓存：首次判定直接用缓存，不阻塞等接口', async () => {
    store.set(ABILITIES_STORAGE_KEY, { keys: ['trade.orders'], at: Date.now() })
    await refreshAbilities()
    expect(canOperateOrders()).toBe(true)
    expect(identityApi.myPermissions).not.toHaveBeenCalled()
  })

  it('过期缓存不采用，改为请求服务端', async () => {
    store.set(ABILITIES_STORAGE_KEY, { keys: ['trade.orders'], at: Date.now() - 120_000 })
    identityApi.myPermissions.mockResolvedValue(permissionsOf([]))
    await refreshAbilities()
    expect(canOperateOrders()).toBe(false)
    expect(identityApi.myPermissions).toHaveBeenCalled()
  })

  it('存储不可用不阻断能力生效（本次会话仍可用）', async () => {
    failWrites.value = true
    identityApi.myPermissions.mockResolvedValue(permissionsOf(['users.act']))
    await refreshAbilities(true)
    expect(canActOnUsers()).toBe(true)
  })

  it('resetAbilities 清空内存与存储（换号不继承上一个身份的管理 UI）', async () => {
    identityApi.myPermissions.mockResolvedValue(permissionsOf(['users.act']))
    await refreshAbilities(true)
    resetAbilities()
    expect(adminModeEnabled.value).toBe(false)
    expect(store.has(ABILITIES_STORAGE_KEY)).toBe(false)
  })
})
