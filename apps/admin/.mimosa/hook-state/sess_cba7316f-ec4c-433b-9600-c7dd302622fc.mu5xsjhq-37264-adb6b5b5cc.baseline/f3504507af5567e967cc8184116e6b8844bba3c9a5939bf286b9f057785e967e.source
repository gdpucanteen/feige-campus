import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ============ Mock API ============
const mockGetUsers = vi.fn().mockResolvedValue({ list: [{ id: '1', nickname: 'user', phone: '13800138000', status: 1, userType: 3, createTime: '2024-01-01' }], total: 1 })
const mockGetVerifications = vi.fn().mockResolvedValue({ list: [{ id: '1', userId: '1', status: 0, state: 0, realName: '张三', schoolId: 1 }], total: 1 })
const mockApproveVerification = vi.fn().mockResolvedValue({})
const mockRejectVerification = vi.fn().mockResolvedValue({})
const mockGetAllSchools = vi.fn().mockResolvedValue([{ id: 1, name: '测试大学', schoolName: '测试大学' }])
const mockGetBadges = vi.fn().mockResolvedValue({ list: [{ id: '1', name: '勋章', icon: '🏆' }], total: 1 })

vi.mock('@/api', () => ({
  adminApi: {
    getUsers: mockGetUsers,
    getVerifications: mockGetVerifications,
    approveVerification: mockApproveVerification,
    rejectVerification: mockRejectVerification,
    getAllSchools: mockGetAllSchools,
    getBadges: mockGetBadges,
  },
  ossApi: { uploadImage: vi.fn().mockResolvedValue('https://cdn.test/img.png') },
}))
vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  ElMessageBox: {
    confirm: vi.fn().mockResolvedValue('confirm'),
    alert: vi.fn().mockResolvedValue('ok'),
    prompt: vi.fn().mockResolvedValue({ value: '材料不齐' }),
  },
}))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@/stores', () => ({
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
  useAuthStore: () => ({ isLoggedIn: true, role: 'admin', schoolId: 1 }),
}))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('echarts', () => ({
  default: { init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) },
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
}))

beforeEach(() => {
  vi.clearAllMocks()
  mockGetUsers.mockResolvedValue({ list: [{ id: '1', nickname: 'user', phone: '13800138000', status: 1, userType: 3, createTime: '2024-01-01' }], total: 1 })
  mockGetVerifications.mockResolvedValue({ list: [{ id: '1', userId: '1', status: 0, state: 0, realName: '张三', schoolId: 1 }], total: 1 })
  mockGetAllSchools.mockResolvedValue([{ id: 1, name: '测试大学', schoolName: '测试大学' }])
  mockGetBadges.mockResolvedValue({ list: [{ id: '1', name: '勋章', icon: '🏆' }], total: 1 })
})

// ============ index.vue 测试 ============
describe('Users > index.vue 测试', () => {
  it('应成功挂载不抛错', async () => {
    const mod = await import('./index.vue')
    expect(() => mount(mod.default, createGlobalConfig())).not.toThrow()
    await flushPromises()
  })
})

// ============ roles.vue 测试 ============
describe('Users > roles.vue 测试', () => {
  it('应成功挂载并加载角色统计', async () => {
    const mod = await import('./roles.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockGetUsers).toHaveBeenCalled()
    w.unmount()
  })

  it('roleDefinitions 应包含 4 个系统角色', async () => {
    const mod = await import('./roles.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { roles: { id: string; name: string }[] }
    expect(vm.roles.length).toBe(4)
    expect(vm.roles[0].name).toBe('超级管理员')
    expect(vm.roles[3].name).toBe('普通用户')
    w.unmount()
  })

  it('openDialog 新增应重置表单', async () => {
    const mod = await import('./roles.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      openDialog: (row?: Record<string, unknown>) => void
      editingId: string
      form: { name: string; desc: string; permissions: string[] }
      showDialog: boolean
    }
    vm.openDialog()
    await w.vm.$nextTick()
    expect(vm.editingId).toBe('')
    expect(vm.form.name).toBe('')
    expect(vm.showDialog).toBe(true)
    w.unmount()
  })

  it('openDialog 编辑应填充表单数据', async () => {
    const mod = await import('./roles.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      openDialog: (row?: Record<string, unknown>) => void
      editingId: string
      form: { name: string; desc: string; permissions: string[] }
      showDialog: boolean
    }
    vm.openDialog({ id: '2', name: '内容管理员', desc: '管理帖子', permissions: ['content:manage'] })
    await w.vm.$nextTick()
    expect(vm.editingId).toBe('2')
    expect(vm.form.name).toBe('内容管理员')
    expect(vm.showDialog).toBe(true)
    w.unmount()
  })

  it('handleSave 新增角色应显示提示（系统内置映射）', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./roles.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      handleSave: () => void
      editingId: string
      form: { name: string }
      showDialog: boolean
    }
    vm.editingId = ''
    vm.form.name = '新角色'
    vm.handleSave()
    expect(ElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('暂不支持自定义角色'))
    expect(vm.showDialog).toBe(false)
    w.unmount()
  })

  it('handleSave 编辑角色应显示提示（系统内置映射）', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./roles.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      handleSave: () => void
      editingId: string
      form: { name: string }
      showDialog: boolean
    }
    vm.editingId = '1'
    vm.form.name = '修改角色'
    vm.handleSave()
    expect(ElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('暂不支持前端修改'))
    expect(vm.showDialog).toBe(false)
    w.unmount()
  })

  it('handleSave 空角色名应警告', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./roles.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleSave: () => void; form: { name: string } }
    vm.form.name = ''
    vm.handleSave()
    expect(ElMessage.warning).toHaveBeenCalledWith('请输入角色名称')
    w.unmount()
  })

  it('handleDelete 应提示系统内置角色不支持删除', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./roles.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleDelete: (row: Record<string, unknown>) => Promise<void> }
    await vm.handleDelete({ id: '1', name: '超级管理员' })
    expect(ElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('系统内置角色，不支持删除'))
    w.unmount()
  })

  it('loadRoleStats 失败应显示错误', async () => {
    const { ElMessage } = await import('element-plus')
    mockGetUsers.mockRejectedValueOnce(new Error('network'))
    const mod = await import('./roles.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalledWith('加载角色统计失败')
    w.unmount()
  })
})

// ============ verification-review.vue 测试 ============
describe('Users > verification-review.vue 测试', () => {
  it('应成功挂载并加载数据', async () => {
    const mod = await import('./verification-review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockGetVerifications).toHaveBeenCalled()
    expect(mockGetAllSchools).toHaveBeenCalled()
    w.unmount()
  })

  it('stateText 应返回正确的状态文本', async () => {
    const mod = await import('./verification-review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { stateText: (s: unknown) => string }
    expect(vm.stateText(0)).toBe('待审核')
    expect(vm.stateText(1)).toBe('已通过')
    expect(vm.stateText(2)).toBe('已拒绝')
    expect(vm.stateText(99)).toBe('未知')
    w.unmount()
  })

  it('stateTagType 应返回正确的 tag 类型', async () => {
    const mod = await import('./verification-review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { stateTagType: (s: unknown) => string }
    expect(vm.stateTagType(0)).toBe('warning')
    expect(vm.stateTagType(1)).toBe('success')
    expect(vm.stateTagType(2)).toBe('danger')
    expect(vm.stateTagType(99)).toBe('info')
    w.unmount()
  })

  it('isPending 应兼容字符串状态，避免待审核操作按钮被隐藏', async () => {
    const mod = await import('./verification-review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { isPending: (state: unknown) => boolean }
    expect(vm.isPending(0)).toBe(true)
    expect(vm.isPending('0')).toBe(true)
    expect(vm.isPending(1)).toBe(false)
    expect(vm.isPending(null)).toBe(false)
    expect(vm.isPending(undefined)).toBe(false)
    expect(vm.isPending('')).toBe(false)
    w.unmount()
  })

  it('getSchoolName 应从 Map 中查找学校名称', async () => {
    const mod = await import('./verification-review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { getSchoolName: (schoolId: unknown) => string }
    expect(vm.getSchoolName(1)).toBe('测试大学')
    expect(vm.getSchoolName(999)).toBe('-')
    w.unmount()
  })

  it('handleApprove 无 ID 应警告', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./verification-review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleApprove: (row: Record<string, unknown>) => void }
    vm.handleApprove({ id: '' })
    expect(ElMessage.warning).toHaveBeenCalledWith('无法获取记录ID')
    w.unmount()
  })

  it('handleApprove 有 ID 应调用 confirm', async () => {
    const { ElMessageBox } = await import('element-plus')
    const mod = await import('./verification-review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleApprove: (row: Record<string, unknown>) => void }
    vm.handleApprove({ id: '1' })
    await flushPromises()
    expect(ElMessageBox.confirm).toHaveBeenCalled()
    w.unmount()
  })

  it('handleReject 有 ID 应调用 prompt', async () => {
    const { ElMessageBox } = await import('element-plus')
    const mod = await import('./verification-review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleReject: (row: Record<string, unknown>) => void }
    vm.handleReject({ id: '1' })
    await flushPromises()
    expect(ElMessageBox.prompt).toHaveBeenCalled()
    w.unmount()
  })

  it('handleReject 无 ID 应警告', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./verification-review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleReject: (row: Record<string, unknown>) => void }
    vm.handleReject({ id: '' })
    expect(ElMessage.warning).toHaveBeenCalledWith('无法获取记录ID')
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    const { ElMessage } = await import('element-plus')
    mockGetVerifications.mockRejectedValueOnce(new Error('network'))
    const mod = await import('./verification-review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalledWith('加载失败')
    w.unmount()
  })

  it('handleFilter 应重置页码', async () => {
    const mod = await import('./verification-review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    mockGetVerifications.mockClear()
    const vm = w.vm as unknown as { handleFilter: () => void; page: number }
    vm.page = 5
    vm.handleFilter()
    await flushPromises()
    expect(vm.page).toBe(1)
    expect(mockGetVerifications).toHaveBeenCalled()
    w.unmount()
  })
})

// ============ user/badges.vue 测试 ============
describe('User > badges.vue 测试', () => {
  it('应成功挂载并渲染 DOM', async () => {
    const mod = await import('../user/badges.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.element.childNodes.length).toBeGreaterThan(0)
    w.unmount()
  })
})
