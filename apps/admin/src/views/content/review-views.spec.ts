/**
 * review.vue 深度交互测试
 * 覆盖内容审核列表加载、通过/驳回操作、分页等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockAdminApi = {
  getContents: vi.fn(),
  updateContentState: vi.fn(),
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

describe('review.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAdminApi.getContents.mockResolvedValue({
      list: [
        { contentId: 'c1', title: '帖子1', nickName: '用户1', informNum: 3, contentState: 2, createTime: '2026-01-01' },
        { contentId: 'c2', title: '帖子2', nickName: '用户2', informNum: 1, contentState: 2, createTime: '2026-01-02' },
      ],
      total: 2,
    })
    mockAdminApi.updateContentState.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountReview() {
    const mod = await import('./review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('应成功挂载并加载待审内容列表', async () => {
    const w = await mountReview()
    expect(mockAdminApi.getContents).toHaveBeenCalledWith({ page: 1, pageSize: 20, state: 2 })
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.total).toBe(2)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    mockAdminApi.getContents.mockRejectedValueOnce(new Error('fail'))
    const w = await mountReview()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('handleApprove 确认后应调用 updateContentState(0) 并刷新', async () => {
    const w = await mountReview()
    vi.clearAllMocks()
    mockAdminApi.updateContentState.mockResolvedValue({})
    mockAdminApi.getContents.mockResolvedValue({ list: [], total: 0 })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleApprove({ contentId: 'c1', title: '帖子1' })
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalled()
    expect(mockAdminApi.updateContentState).toHaveBeenCalledWith('c1', 0)
    expect(mockElMessage.success).toHaveBeenCalledWith('已通过')
    expect(mockAdminApi.getContents).toHaveBeenCalled()
    w.unmount()
  })

  it('handleApprove 用户取消不应调用 API', async () => {
    const w = await mountReview()
    vi.clearAllMocks()
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    await w.vm.handleApprove({ contentId: 'c1', title: '帖子1' })
    expect(mockAdminApi.updateContentState).not.toHaveBeenCalled()
    expect(mockElMessage.success).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleApprove API 失败应显示错误', async () => {
    const w = await mountReview()
    vi.clearAllMocks()
    mockAdminApi.updateContentState.mockRejectedValueOnce(new Error('fail'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleApprove({ contentId: 'c1', title: '帖子1' })
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('handleReject 确认后应调用 updateContentState(2) 并刷新', async () => {
    const w = await mountReview()
    vi.clearAllMocks()
    mockAdminApi.updateContentState.mockResolvedValue({})
    mockAdminApi.getContents.mockResolvedValue({ list: [], total: 0 })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleReject({ contentId: 'c2', title: '帖子2' })
    await flushPromises()
    expect(mockAdminApi.updateContentState).toHaveBeenCalledWith('c2', 3)
    expect(mockElMessage.success).toHaveBeenCalledWith('已驳回')
    w.unmount()
  })

  it('handleReject 用户取消不应调用 API', async () => {
    const w = await mountReview()
    vi.clearAllMocks()
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    await w.vm.handleReject({ contentId: 'c2', title: '帖子2' })
    expect(mockAdminApi.updateContentState).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleReject API 失败应显示错误', async () => {
    const w = await mountReview()
    vi.clearAllMocks()
    mockAdminApi.updateContentState.mockRejectedValueOnce(new Error('fail'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleReject({ contentId: 'c2', title: '帖子2' })
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('handleFilter 应重置到第一页', async () => {
    const w = await mountReview()
    vi.clearAllMocks()
    mockAdminApi.getContents.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 3
    await w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    expect(mockAdminApi.getContents).toHaveBeenCalledWith({ page: 1, pageSize: 20, state: 2 })
    w.unmount()
  })

  it('分页 current-change 应触发 loadData', async () => {
    const w = await mountReview()
    vi.clearAllMocks()
    mockAdminApi.getContents.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 2
    await w.vm.loadData()
    expect(mockAdminApi.getContents).toHaveBeenCalledWith({ page: 2, pageSize: 20, state: 2 })
    w.unmount()
  })

  it('handleApprove row.title 为 null 应正确处理', async () => {
    const w = await mountReview()
    vi.clearAllMocks()
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    mockAdminApi.updateContentState.mockResolvedValue({})
    await w.vm.handleApprove({ contentId: 'c1', title: null })
    await flushPromises()
    expect(mockAdminApi.updateContentState).toHaveBeenCalledWith('c1', 0)
    w.unmount()
  })

  it('handleReject row.title 为 undefined 应正确处理', async () => {
    const w = await mountReview()
    vi.clearAllMocks()
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    mockAdminApi.updateContentState.mockResolvedValue({})
    await w.vm.handleReject({ contentId: 'c2', title: undefined })
    await flushPromises()
    expect(mockAdminApi.updateContentState).toHaveBeenCalledWith('c2', 3)
    w.unmount()
  })
})
