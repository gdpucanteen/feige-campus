/**
 * 角色与权限中心页测试（V72）：
 *  - 角色列表如实呈现内置（只读）与自定义（可编辑）两类（断言走暴露状态——挂载助手
 *    的 ElTable stub 只渲染一行夹具，DOM 里数不了行）；
 *  - 编辑器按目录勾选权限集，保存走 create/update，空名/空权限集本地拦住；
 *  - 删除有确认，确认后调用 DELETE 并刷新。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const mockAdminApi = {
  listAdminRoles: vi.fn(),
  getPermissionCatalog: vi.fn(),
  createAdminRole: vi.fn(),
  updateAdminRole: vi.fn(),
  deleteAdminRole: vi.fn(),
  listRoleMembers: vi.fn(),
  assignAccountRole: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn() }
const mockElMessageBox = { confirm: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))


function roleRow(overrides: Partial<Record<string, unknown>> = {}): Record<string, unknown> {
  return {
    roleId: '01970000-0000-7000-8000-00000000ro01',
    tenantId: '101',
    name: '客服专员',
    description: '只处理反馈工单',
    permissionKeys: ['feedback.manage', 'users.read'],
    builtIn: false,
    memberCount: 2,
    status: 'ACTIVE',
    createdAt: '2026-10-09T00:00:00Z',
    ...overrides,
  }
}

const CATALOG = {
  groups: [
    {
      key: 'service', label: '客服与反馈',
      items: [{ key: 'feedback.manage', label: '反馈工单' }],
    },
    {
      key: 'users', label: '用户与认证',
      items: [
        { key: 'users.read', label: '用户管理（查看/档案）' },
        { key: 'roles.manage', label: '角色管理（创建/修改/删除）' },
      ],
    },
  ],
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockElMessageBox.confirm.mockResolvedValue(true)
  mockAdminApi.listAdminRoles.mockResolvedValue({
    items: [
      roleRow({ roleId: '01970000-0000-7000-8000-00000000bu01', name: '平台管理员（内置）', builtIn: true, permissionKeys: ['overview.read'], memberCount: 0, createdAt: null, description: null }),
      roleRow(),
    ],
    nextCursor: null,
    hasMore: false,
  })
  mockAdminApi.getPermissionCatalog.mockResolvedValue(CATALOG)
})

describe('角色与权限页（V72 细粒度 RBAC）', () => {
  it('列表同时呈现内置（只读）与自定义角色，标记与成员数如实', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    const roles = wrapper.vm.roles as Array<{ name: string; builtIn: boolean; memberCount: number }>
    expect(roles).toHaveLength(2)
    expect(roles[0].builtIn).toBe(true)
    expect(roles[0].name).toBe('平台管理员（内置）')
    expect(roles[1].builtIn).toBe(false)
    expect(roles[1].memberCount).toBe(2)
    // 目录与角色一起加载
    expect((wrapper.vm.catalog as unknown[]).length).toBe(2)
    wrapper.unmount()
  })

  it('加载失败进 error 态且不静默', async () => {
    mockAdminApi.listAdminRoles.mockRejectedValueOnce(new Error('500'))
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('error')
    expect((wrapper.vm.errorText as string).length).toBeGreaterThan(0)
    wrapper.unmount()
  })

  it('新建角色：空名/空权限集本地拦住；齐全则 POST 并刷新列表', async () => {
    const wrapper = await mountPage()
    mockAdminApi.createAdminRole.mockResolvedValue(roleRow())
    wrapper.vm.openCreate()
    expect(wrapper.vm.editingRoleId).toBeNull()
    // 空名拦住
    await wrapper.vm.saveRole()
    expect(mockAdminApi.createAdminRole).not.toHaveBeenCalled()
    // 填名但没勾权限：拦住
    wrapper.vm.editorName = '运营助理'
    await wrapper.vm.saveRole()
    expect(mockAdminApi.createAdminRole).not.toHaveBeenCalled()
    // 勾上权限：保存成功并刷新
    wrapper.vm.editorPicked = ['feedback.manage']
    await wrapper.vm.saveRole()
    await flushPromises()
    expect(mockAdminApi.createAdminRole).toHaveBeenCalledWith({
      name: '运营助理',
      description: '',
      permissionKeys: ['feedback.manage'],
    })
    expect(mockAdminApi.listAdminRoles).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('编辑角色：回填当前权限集，保存走 update', async () => {
    const wrapper = await mountPage()
    const target = (wrapper.vm.roles as Array<Record<string, unknown>>)[1]
    wrapper.vm.openEdit(target)
    expect(wrapper.vm.editingRoleId).toBe('01970000-0000-7000-8000-00000000ro01')
    expect(wrapper.vm.editorPicked).toEqual(['feedback.manage', 'users.read'])
    mockAdminApi.updateAdminRole.mockResolvedValue(roleRow({ name: '客服专员（改）' }))
    wrapper.vm.editorName = '客服专员（改）'
    await wrapper.vm.saveRole()
    await flushPromises()
    expect(mockAdminApi.updateAdminRole).toHaveBeenCalledWith(
      '01970000-0000-7000-8000-00000000ro01',
      { name: '客服专员（改）', description: '只处理反馈工单', permissionKeys: ['feedback.manage', 'users.read'] },
    )
    wrapper.unmount()
  })

  it('整组勾选：toggleGroup(true) 选中组内全部键，toggleGroup(false) 全部取消', async () => {
    const wrapper = await mountPage()
    const usersGroup = CATALOG.groups[1]
    expect(wrapper.vm.groupFullyPicked(usersGroup)).toBe(false)
    wrapper.vm.toggleGroup(usersGroup, true)
    expect([...(wrapper.vm.editorPicked as string[])].sort()).toEqual(['roles.manage', 'users.read'])
    expect(wrapper.vm.groupFullyPicked(usersGroup)).toBe(true)
    wrapper.vm.toggleGroup(usersGroup, false)
    expect(wrapper.vm.editorPicked).toEqual([])
    wrapper.unmount()
  })

  it('删除角色有确认；确认后调用 DELETE 并刷新', async () => {
    const wrapper = await mountPage()
    mockAdminApi.deleteAdminRole.mockResolvedValue(undefined)
    await wrapper.vm.removeRole((wrapper.vm.roles as Array<Record<string, unknown>>)[1])
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalled()
    expect(mockAdminApi.deleteAdminRole).toHaveBeenCalledWith('01970000-0000-7000-8000-00000000ro01')
    expect(mockElMessage.success).toHaveBeenCalledWith('角色已删除')
    wrapper.unmount()
  })

  it('成员对话框：拉取在册成员，解除指派走 assignAccountRole(null) 并刷新', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listRoleMembers.mockResolvedValue({
      items: [{ accountId: '0197aaa-member-01', nickname: '张三', tenantId: '101', assignedAt: '2026-10-09T01:00:00Z' }],
      nextCursor: null,
      hasMore: false,
    })
    wrapper.vm.openMembers((wrapper.vm.roles as Array<Record<string, unknown>>)[1])
    await flushPromises()
    expect(wrapper.vm.members).toHaveLength(1)
    mockElMessageBox.confirm.mockResolvedValueOnce(true)
    mockAdminApi.assignAccountRole.mockResolvedValue({ accountId: '0197aaa-member-01', roleId: null })
    await wrapper.vm.removeMember(wrapper.vm.members[0])
    await flushPromises()
    expect(mockAdminApi.assignAccountRole).toHaveBeenCalledWith('0197aaa-member-01', { roleId: null })
    expect(mockElMessage.success).toHaveBeenCalledWith('角色指派已生效')
    // 解除后成员与角色列表都刷新
    expect(mockAdminApi.listRoleMembers).toHaveBeenCalledTimes(2)
    expect(mockAdminApi.listAdminRoles).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('用户取消确认则不删除（真实 ElMessageBox 取消走 reject 分支）', async () => {
    const wrapper = await mountPage()
    mockElMessageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
    await wrapper.vm.removeRole((wrapper.vm.roles as Array<Record<string, unknown>>)[1])
    expect(mockAdminApi.deleteAdminRole).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('停用/启用：只改状态，名称与权限集原样回传（整体替换下的最小改动）', async () => {
    const wrapper = await mountPage()
    const target = (wrapper.vm.roles as Array<Record<string, unknown>>)[1]
    mockAdminApi.updateAdminRole.mockResolvedValue(roleRow({ status: 'DISABLED' }))
    await wrapper.vm.toggleStatus(target)
    await flushPromises()
    expect(mockAdminApi.updateAdminRole).toHaveBeenCalledWith('01970000-0000-7000-8000-00000000ro01', {
      name: '客服专员',
      description: '只处理反馈工单',
      status: 'DISABLED',
      permissionKeys: ['feedback.manage', 'users.read'],
    })
    expect(mockElMessage.success).toHaveBeenCalledWith('角色已停用，其成员临时回退内置权限')
    wrapper.unmount()
  })

  it('权限明细抽屉：打开后 detailKeys 覆盖该角色的全部键（内置角色同样可查）', async () => {
    const wrapper = await mountPage()
    const builtIn = (wrapper.vm.roles as Array<Record<string, unknown>>)[0]
    wrapper.vm.openDetail(builtIn)
    expect((wrapper.vm.detailKeys as ReadonlySet<string>).has('overview.read')).toBe(true)
    expect(wrapper.vm.detailVisible).toBe(true)
    wrapper.unmount()
  })

  it('成员对话框：拉取在册成员，hasMore 时可翻页', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listRoleMembers.mockResolvedValueOnce({
      items: [{ accountId: '0197aaa-member-01', nickname: '张三', tenantId: '101', assignedAt: '2026-10-09T01:00:00Z' }],
      nextCursor: '0197aaa-member-01',
      hasMore: true,
    })
    wrapper.vm.openMembers((wrapper.vm.roles as Array<Record<string, unknown>>)[1])
    await flushPromises()
    expect(mockAdminApi.listRoleMembers).toHaveBeenCalledWith(
      '01970000-0000-7000-8000-00000000ro01', { limit: 20 })
    expect(wrapper.vm.members).toHaveLength(1)
    expect(wrapper.vm.membersHasMore).toBe(true)
    // 翻页带游标
    mockAdminApi.listRoleMembers.mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
    await wrapper.vm.loadMembers(true)
    expect(mockAdminApi.listRoleMembers).toHaveBeenLastCalledWith(
      '01970000-0000-7000-8000-00000000ro01', { cursor: '0197aaa-member-01', limit: 20 })
    wrapper.unmount()
  })

  it('写动作有在飞锁：API 未返回前 mutating 为真且重复触发 early-return，结束后复位', async () => {
    const wrapper = await mountPage()
    let resolveDelete: (() => void) | undefined
    mockAdminApi.deleteAdminRole.mockImplementationOnce(
      () => new Promise<void>(resolve => { resolveDelete = resolve }))
    const target = (wrapper.vm.roles as Array<Record<string, unknown>>)[1]
    const first = wrapper.vm.removeRole(target)
    await flushPromises()
    // 在飞：锁为真，重复点击（按钮禁用 + 函数早退）不会发出第二次 DELETE
    expect(wrapper.vm.mutating).toBe(true)
    const second = wrapper.vm.removeRole(target)
    await flushPromises()
    expect(mockAdminApi.deleteAdminRole).toHaveBeenCalledTimes(1)
    resolveDelete?.()
    await Promise.all([first, second])
    await flushPromises()
    expect(wrapper.vm.mutating).toBe(false)
    expect(mockAdminApi.deleteAdminRole).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('停用/启用同样走在飞锁：请求挂起时置位 mutating，复位后不再拦截重复触发', async () => {
    const wrapper = await mountPage()
    let resolveUpdate: (() => void) | undefined
    mockAdminApi.updateAdminRole.mockImplementationOnce(
      () => new Promise<void>(resolve => { resolveUpdate = resolve }))
    const target = (wrapper.vm.roles as Array<Record<string, unknown>>)[1]
    void wrapper.vm.toggleStatus(target)
    await flushPromises()
    expect(wrapper.vm.mutating).toBe(true)
    // 挂起期间重复触发 early-return（updateAdminRole 只被调用一次）
    void wrapper.vm.toggleStatus(target)
    expect(mockAdminApi.updateAdminRole).toHaveBeenCalledTimes(1)
    resolveUpdate?.()
    await flushPromises()
    expect(wrapper.vm.mutating).toBe(false)
    // 锁复位后可再次触发
    mockAdminApi.updateAdminRole.mockResolvedValueOnce(target)
    await wrapper.vm.toggleStatus(target)
    expect(mockAdminApi.updateAdminRole).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })
})
