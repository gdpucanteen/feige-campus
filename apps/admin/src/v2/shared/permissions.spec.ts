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
})
