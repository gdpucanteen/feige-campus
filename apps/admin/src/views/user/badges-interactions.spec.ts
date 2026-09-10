/**
 * Badges 视图交互测试
 * 覆盖 badges.vue 的方法: showDialog, handleSave, toggleState, handleDelete, handleAward, handleRevoke
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// 使用 vi.hoisted 确保 mock 对象在 vi.mock 工厂和测试中使用同一个引用
const { mockAdminApi, mockElMessage, mockElMessageBox } = vi.hoisted(() => {
  return {
    mockAdminApi: {
      getBadges: vi.fn(),
      createBadge: vi.fn(),
      updateBadge: vi.fn(),
      deleteBadge: vi.fn(),
      toggleBadgeState: vi.fn(),
      awardBadge: vi.fn(),
      revokeBadge: vi.fn(),
    },
    mockElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
    mockElMessageBox: { confirm: vi.fn(), alert: vi.fn() },
  }
})

vi.mock('@/api/modules', () => ({
  adminApi: mockAdminApi,
  ossApi: { uploadImage: vi.fn().mockResolvedValue('https://cdn.test/img.png') },
}))

vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: mockElMessageBox,
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ params: {}, query: {}, path: '/user/badges' }),
  useRouter: () => ({ push: vi.fn() }),
}))

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@/stores', () => ({
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn(), sidebarCollapsed: false, toggleSidebar: vi.fn(), fontSize: 14 }),
  useAuthStore: () => ({ isLoggedIn: true, role: 'admin', schoolId: 1, username: 'admin', logout: vi.fn() }),
}))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('echarts', () => ({ default: { init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) }, init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) }))

describe('Badges 视图交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    // 重新设置 mock 返回值
    mockAdminApi.getBadges.mockResolvedValue({ list: [{ id: 'b1', name: '勋章1', description: '描述', iconUrl: '', category: 'active', conditionType: 'post_count', conditionValue: 10, state: 0, sortOrder: 0 }], total: 1 })
    mockAdminApi.createBadge.mockResolvedValue({})
    mockAdminApi.updateBadge.mockResolvedValue({})
    mockAdminApi.deleteBadge.mockResolvedValue({})
    mockAdminApi.toggleBadgeState.mockResolvedValue({})
    mockAdminApi.awardBadge.mockResolvedValue({})
    mockAdminApi.revokeBadge.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    mockElMessageBox.alert.mockResolvedValue('ok')
  })

  async function mountBadges() {
    const mod = await import('./badges.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('showDialog 新建模式应初始化表单', async () => {
    const w = await mountBadges()
    w.vm.showDialog()
    expect(w.vm.editForm.name).toBe('')
    expect(w.vm.editForm.category).toBe('active')
    expect(w.vm.dialogVisible).toBe(true)
    w.unmount()
  })

  it('showDialog 编辑模式应填充表单', async () => {
    const w = await mountBadges()
    w.vm.showDialog({ id: 'b1', name: '测试勋章', description: 'desc', iconUrl: 'url', category: 'study', conditionType: 'score', conditionValue: 100, state: 1, sortOrder: 5 })
    expect(w.vm.editForm.id).toBe('b1')
    expect(w.vm.editForm.name).toBe('测试勋章')
    expect(w.vm.dialogVisible).toBe(true)
    w.unmount()
  })

  it('handleSave 缺少名称应警告', async () => {
    const w = await mountBadges()
    w.vm.showDialog()
    await w.vm.handleSave()
    await flushPromises()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请输入勋章名称')
    expect(mockAdminApi.createBadge).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleSave 新建应调用 createBadge', async () => {
    const w = await mountBadges()
    w.vm.showDialog()
    w.vm.editForm.name = '新勋章'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockAdminApi.createBadge).toHaveBeenCalledWith(expect.objectContaining({ name: '新勋章' }))
    w.unmount()
  })

  it('handleSave 编辑应调用 updateBadge', async () => {
    const w = await mountBadges()
    w.vm.showDialog({ id: 'b1', name: '勋章', description: '', iconUrl: '', category: 'active', conditionType: 'post_count', conditionValue: 0, state: 0, sortOrder: 0 })
    w.vm.editForm.name = '更新勋章'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockAdminApi.updateBadge).toHaveBeenCalledWith('b1', expect.any(Object))
    expect(mockElMessage.success).toHaveBeenCalledWith('保存成功')
    w.unmount()
  })

  it('handleSave 失败应显示错误', async () => {
    mockAdminApi.createBadge.mockRejectedValueOnce(new Error('fail'))
    const w = await mountBadges()
    w.vm.showDialog()
    w.vm.editForm.name = '新勋章'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('保存失败')
    w.unmount()
  })

  it('toggleState 应切换状态', async () => {
    const w = await mountBadges()
    await w.vm.toggleState({ id: 'b1', name: '勋章1', state: 0 })
    await flushPromises()
    expect(mockAdminApi.toggleBadgeState).toHaveBeenCalledWith('b1', 1)
    expect(mockElMessage.success).toHaveBeenCalledWith('状态已更新')
    w.unmount()
  })

  it('toggleState 失败应显示错误', async () => {
    mockAdminApi.toggleBadgeState.mockRejectedValueOnce(new Error('fail'))
    const w = await mountBadges()
    await w.vm.toggleState({ id: 'b1', name: '勋章1', state: 1 })
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('handleDelete 应调用 deleteBadge', async () => {
    const w = await mountBadges()
    await w.vm.handleDelete({ id: 'b1', name: '勋章1' })
    await flushPromises()
    expect(mockAdminApi.deleteBadge).toHaveBeenCalledWith('b1')
    expect(mockElMessage.success).toHaveBeenCalledWith('删除成功')
    w.unmount()
  })

  it('handleDelete 用户取消应不调用 deleteBadge', async () => {
    // BUG-15修复后取消与失败分支区分：Element Plus 取消时以字符串 'cancel' reject（与真实行为一致）
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountBadges()
    await w.vm.handleDelete({ id: 'b1', name: '勋章1' })
    await flushPromises()
    expect(mockAdminApi.deleteBadge).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleAward 缺少信息应警告', async () => {
    const w = await mountBadges()
    w.vm.awardForm.userId = ''
    w.vm.awardForm.badgeId = ''
    await w.vm.handleAward()
    await flushPromises()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请填写用户ID和选择勋章')
    expect(mockAdminApi.awardBadge).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleAward 成功应调用 awardBadge', async () => {
    const w = await mountBadges()
    w.vm.awardForm.userId = 'u001'
    w.vm.awardForm.badgeId = 'b001'
    await w.vm.handleAward()
    await flushPromises()
    expect(mockAdminApi.awardBadge).toHaveBeenCalledWith('u001', 'b001')
    expect(mockElMessage.success).toHaveBeenCalledWith('勋章颁发成功')
    w.unmount()
  })

  it('handleAward 失败应显示错误', async () => {
    mockAdminApi.awardBadge.mockRejectedValueOnce(new Error('fail'))
    const w = await mountBadges()
    w.vm.awardForm.userId = 'u001'
    w.vm.awardForm.badgeId = 'b001'
    await w.vm.handleAward()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('颁发失败')
    w.unmount()
  })

  it('handleRevoke 缺少信息应警告', async () => {
    const w = await mountBadges()
    w.vm.awardForm.userId = ''
    w.vm.awardForm.badgeId = ''
    await w.vm.handleRevoke()
    await flushPromises()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请填写用户ID和选择勋章')
    expect(mockAdminApi.revokeBadge).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleRevoke 成功应调用 revokeBadge', async () => {
    const w = await mountBadges()
    w.vm.awardForm.userId = 'u001'
    w.vm.awardForm.badgeId = 'b001'
    await w.vm.handleRevoke()
    await flushPromises()
    expect(mockAdminApi.revokeBadge).toHaveBeenCalledWith('u001', 'b001')
    expect(mockElMessage.success).toHaveBeenCalledWith('勋章已撤销')
    w.unmount()
  })

  it('handleRevoke 用户取消应不调用 revokeBadge', async () => {
    // BUG-15修复后取消与失败分支区分：Element Plus 取消时以字符串 'cancel' reject（与真实行为一致）
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountBadges()
    w.vm.awardForm.userId = 'u001'
    w.vm.awardForm.badgeId = 'b001'
    await w.vm.handleRevoke()
    await flushPromises()
    expect(mockAdminApi.revokeBadge).not.toHaveBeenCalled()
    w.unmount()
  })

  it('loadList 应加载徽章列表', async () => {
    const w = await mountBadges()
    expect(mockAdminApi.getBadges).toHaveBeenCalled()
    expect(w.vm.tableData).toHaveLength(1)
    w.unmount()
  })

  it('pagination 应正确初始化', async () => {
    const w = await mountBadges()
    expect(w.vm.pagination.page).toBe(1)
    expect(w.vm.pagination.pageSize).toBe(20)
    expect(w.vm.pagination.total).toBe(1)
    w.unmount()
  })

  it('filters 变更应触发 loadList', async () => {
    const w = await mountBadges()
    vi.clearAllMocks()
    mockAdminApi.getBadges.mockResolvedValue({ list: [], total: 0 })
    w.vm.filters.category = 'newcomer'
    w.vm.loadList()
    await flushPromises()
    expect(mockAdminApi.getBadges).toHaveBeenCalled()
    w.unmount()
  })

  it('loadList 失败应显示错误', async () => {
    const w = await mountBadges()
    // onMounted consumed the first mock; set reject for the next call
    mockAdminApi.getBadges.mockRejectedValueOnce(new Error('fail'))
    await w.vm.loadList()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载勋章列表失败')
    w.unmount()
  })

  // ==================== V6-R2-3: 全量勋章下拉改循环分页拉全 ====================
  // 后端全局 maxLimit=100 会把 pageSize>100 静默截为 100，原 pageSize=1000 一次拉全是失效语义

  it('loadAllBadges 应按 pageSize=100 循环分页拉全（hasMore 追加）', async () => {
    const w = await mountBadges()
    vi.clearAllMocks()
    const page1 = Array.from({ length: 100 }, (_, i) => ({
      id: `b${i + 1}`, name: `勋章${i + 1}`, description: null, iconUrl: null,
      category: 'active', conditionType: 'post_count', conditionValue: 0, state: 0, sortOrder: i,
    }))
    const page2 = [{ id: 'b-last', name: '勋章101', description: null, iconUrl: null, category: 'active', conditionType: 'post_count', conditionValue: 0, state: 0, sortOrder: 100 }]
    mockAdminApi.getBadges
      .mockResolvedValueOnce({ list: page1, total: 101, hasMore: true })
      .mockResolvedValueOnce({ list: page2, total: 101, hasMore: false })
    await w.vm.loadAllBadges()
    await flushPromises()
    expect(mockAdminApi.getBadges).toHaveBeenCalledTimes(2)
    expect(mockAdminApi.getBadges).toHaveBeenNthCalledWith(1, { page: 1, pageSize: 100, state: 0 })
    expect(mockAdminApi.getBadges).toHaveBeenNthCalledWith(2, { page: 2, pageSize: 100, state: 0 })
    expect(w.vm.allBadges).toHaveLength(101)
    expect(w.vm.allBadges[100].id).toBe('b-last')
    w.unmount()
  })

  it('loadAllBadges 无更多数据（无 hasMore/空页）应只请求一页', async () => {
    const w = await mountBadges()
    vi.clearAllMocks()
    mockAdminApi.getBadges.mockResolvedValue({ list: [], total: 0 })
    await w.vm.loadAllBadges()
    await flushPromises()
    expect(mockAdminApi.getBadges).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.getBadges).toHaveBeenCalledWith({ page: 1, pageSize: 100, state: 0 })
    expect(w.vm.allBadges).toHaveLength(0)
    w.unmount()
  })

  it('loadAllBadges 应有 10 页上限防接口异常失控', async () => {
    const w = await mountBadges()
    vi.clearAllMocks()
    // 服务端异常/脏数据导致 hasMore 恒 true — 必须止步于 10 页
    mockAdminApi.getBadges.mockResolvedValue({ list: [{ id: 'b1', name: '勋章1', description: null, iconUrl: null, category: 'active', conditionType: 'post_count', conditionValue: 0, state: 0, sortOrder: 0 }], total: 99999, hasMore: true })
    await w.vm.loadAllBadges()
    await flushPromises()
    expect(mockAdminApi.getBadges).toHaveBeenCalledTimes(10)
    w.unmount()
  })
})
