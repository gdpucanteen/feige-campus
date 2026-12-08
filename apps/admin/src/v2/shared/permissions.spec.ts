/**
 * 权限点前端单例（V72）：fail-open、并发合并、登出清理、sessionStorage 持久化。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const authApi = vi.hoisted(() => ({ myPermissions: vi.fn() }))
vi.mock('../api/auth', () => authApi)

import { usePermissions, reloadPermissions, resetPermissions } from './permissions'

describe('权限点前端单例', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    sessionStorage.clear()
    resetPermissions()
  })

  it('未加载完成时 has 恒 true（fail-open）；undefined key 不过滤', async () => {
    const { has } = usePermissions()
    expect(has('anything')).toBe(true)
    expect(has(undefined)).toBe(true)
  })

  it('reloadPermissions 拉取成功后按集合判定 has，并持久化', async () => {
    authApi.myPermissions.mockResolvedValue({
      source: 'BUILTIN',
      keys: ['content:approve', 'order:view'],
      permissions: [{ key: 'content:approve', label: '内容审核' }],
    })
    await reloadPermissions(true)
    const { has, labels } = usePermissions()
    expect(has('content:approve')).toBe(true)
    expect(has('order:view')).toBe(true)
    expect(has('other')).toBe(false)
    expect(labels.value['content:approve']).toBe('内容审核')
    expect(JSON.parse(sessionStorage.getItem('v2_permission_keys')!)).toContain('content:approve')
  })

  it('并发调用合并为一次请求；已加载未 force 直接短路', async () => {
    authApi.myPermissions.mockResolvedValue({ source: 'CUSTOM', keys: [], permissions: [] })
    await Promise.all([reloadPermissions(true), reloadPermissions(true)])
    expect(authApi.myPermissions).toHaveBeenCalledTimes(1)
    await reloadPermissions()
    expect(authApi.myPermissions).toHaveBeenCalledTimes(1)
  })

  it('拉取失败保持未加载（fail-open），不 reject', async () => {
    authApi.myPermissions.mockRejectedValue(new Error('boom'))
    await expect(reloadPermissions(true)).resolves.toBeUndefined()
    const { has } = usePermissions()
    expect(has('any')).toBe(true)
  })

  it('resetPermissions 清空内存并移除存储，下一个账号不继承菜单', () => {
    sessionStorage.setItem('v2_permission_keys', '["x"]')
    resetPermissions()
    expect(sessionStorage.getItem('v2_permission_keys')).toBeNull()
    expect(usePermissions().has('x')).toBe(true)
  })

  it('同一页签刷新：模块初始化即恢复 sessionStorage 缓存，force=false 不打网络', async () => {
    // 模拟上一轮 SPA 已 persist；刷新后模块重新初始化，必须同步恢复而不是等网络
    sessionStorage.setItem('v2_permission_keys', JSON.stringify(['content:approve', 'order:view']))
    authApi.myPermissions.mockResolvedValue({ source: 'BUILTIN', keys: ['from-network'], permissions: [] })
    vi.resetModules()
    const restored = await import('./permissions')
    const { has, loaded } = restored.usePermissions()
    expect(loaded.value).toBe(true)
    expect(has('content:approve')).toBe(true)
    expect(has('order:view')).toBe(true)
    expect(has('other')).toBe(false)
    await restored.reloadPermissions()
    expect(authApi.myPermissions).not.toHaveBeenCalled()
  })

  it('缓存损坏或为空数组：视同没有，保持未加载（fail-open），reload 照常兜底', async () => {
    sessionStorage.setItem('v2_permission_keys', '{oops')
    vi.resetModules()
    const restored = await import('./permissions')
    const { has, loaded } = restored.usePermissions()
    expect(loaded.value).toBe(false)
    expect(has('x')).toBe(true)
  })
})
