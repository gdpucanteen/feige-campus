/**
 * users/index.vue 深度交互测试
 * 覆盖用户列表加载、封禁/解封、禁言/解除禁言等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockAdminApi = {
  getUsers: vi.fn(),
  updateUserState: vi.fn(),
}
vi.mock('@/api', () => ({ adminApi: mockAdminApi }))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn(), alert: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('@/stores', () => ({
  useAuthStore: () => ({ schoolId: 1, isLoggedIn: true, role: 'admin' }),
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
}))
vi.mock('@/utils/frontend-helpers', () => ({
  escapeHtml: (s: string) => s,
}))

describe('users/index.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAdminApi.getUsers.mockResolvedValue({
      list: [
        { userId: 'u1', nickName: '用户1', userType: 1, scores: 100, userState: 0, lastLoginTime: '2026-01-01', createTime: '2026-01-01' },
        { userId: 'u2', nickName: '用户2', userType: 3, scores: 50, userState: 1, lastLoginTime: '2026-01-02', createTime: '2026-01-02' },
        { userId: 'u3', nickName: '用户3', userType: 1, scores: 0, userState: 2, lastLoginTime: '', createTime: '2026-01-03' },
      ],
      total: 3,
    })
    mockAdminApi.updateUserState.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountUsers() {
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('fetchUsers 应调用 getUsers 并返回正确格式', async () => {
    const w = await mountUsers()
    const result = await w.vm.fetchUsers({ page: 1, pageSize: 20, keyword: 'test' })
    expect(mockAdminApi.getUsers).toHaveBeenCalledWith({ page: 1, pageSize: 20, keyword: 'test' })
    expect(result.list.length).toBe(3)
    expect(result.total).toBe(3)
    w.unmount()
  })

  it('handleStateChange 封禁操作应调用 updateUserState(2)', async () => {
    const w = await mountUsers()
    await w.vm.handleStateChange({ userId: 'u1', nickName: '用户1', userState: 0 })
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalled()
    expect(mockAdminApi.updateUserState).toHaveBeenCalledWith('u1', 2)
    expect(mockElMessage.success).toHaveBeenCalledWith('操作成功')
    w.unmount()
  })

  it('handleStateChange 解封操作应调用 updateUserState(0)', async () => {
    const w = await mountUsers()
    await w.vm.handleStateChange({ userId: 'u3', nickName: '用户3', userState: 2 })
    await flushPromises()
    expect(mockAdminApi.updateUserState).toHaveBeenCalledWith('u3', 0)
    w.unmount()
  })

  it('handleMute 禁言操作应调用 updateUserState(1)', async () => {
    const w = await mountUsers()
    await w.vm.handleMute({ userId: 'u1', nickName: '用户1', userState: 0 })
    await flushPromises()
    expect(mockAdminApi.updateUserState).toHaveBeenCalledWith('u1', 1)
    expect(mockElMessage.success).toHaveBeenCalledWith('操作成功')
    w.unmount()
  })

  it('handleMute 解除禁言应调用 updateUserState(0)', async () => {
    const w = await mountUsers()
    await w.vm.handleMute({ userId: 'u2', nickName: '用户2', userState: 1 })
    await flushPromises()
    expect(mockAdminApi.updateUserState).toHaveBeenCalledWith('u2', 0)
    w.unmount()
  })

  it('handleStateChange 用户取消不应调用 API', async () => {
    const w = await mountUsers()
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    // Bug #1 修复: handleStateChange 现在有 try-catch，取消时静默返回不抛异常
    await w.vm.handleStateChange({ userId: 'u1', nickName: '用户1', userState: 0 })
    expect(mockAdminApi.updateUserState).not.toHaveBeenCalled()
    w.unmount()
  })

  it('fetchUsers API 失败应抛出异常', async () => {
    const w = await mountUsers()
    mockAdminApi.getUsers.mockRejectedValueOnce(new Error('fail'))
    await expect(w.vm.fetchUsers({ page: 1, pageSize: 20 })).rejects.toThrow('fail')
    w.unmount()
  })
})
