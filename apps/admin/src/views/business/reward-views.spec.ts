/**
 * reward.vue 深度交互测试
 * 覆盖悬赏加载、状态标签、完成操作、分页等
 * Bug #3 修复: 改用 rewardApi.adminList 替代 N+1 查询
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ── Mock API ──
const mockRewardApi = {
  adminList: vi.fn(),
  getByContent: vi.fn(),
  finish: vi.fn(),
}
vi.mock('@/api', () => ({
  rewardApi: mockRewardApi,
  ossApi: { uploadImage: vi.fn() },
}))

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

describe('reward.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    // Bug #3 修复: adminList 替代 contentApi.search + getByContent
    mockRewardApi.adminList.mockResolvedValue({
      list: [
        { rewardId: 'r1', contentId: 'c1', amount: 50, state: 0, publisherName: '用户1', answerName: '回答者1', createTime: '2026-01-01' },
        { rewardId: 'r2', contentId: 'c2', amount: 100, state: 1, publisherName: '用户2', answerName: '-', createTime: '2026-01-02' },
      ],
      total: 2,
    })
    mockRewardApi.finish.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountReward() {
    const mod = await import('./reward.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 数据加载 ============

  it('应成功挂载并加载悬赏列表', async () => {
    const w = await mountReward()
    expect(mockRewardApi.adminList).toHaveBeenCalled()
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.tableData[0].rewardId).toBe('r1')
    w.unmount()
  })

  it('loadData 失败应显示错误并清空列表', async () => {
    mockRewardApi.adminList.mockRejectedValueOnce(new Error('fail'))
    const w = await mountReward()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.tableData.length).toBe(0)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('adminList 返回空 list 应正确处理', async () => {
    mockRewardApi.adminList.mockResolvedValueOnce({ list: [], total: 0 })
    const w = await mountReward()
    await flushPromises()
    expect(w.vm.tableData.length).toBe(0)
    w.unmount()
  })

  // ============ stateText / stateTagType ============

  it('stateText 应返回正确状态文本', async () => {
    const w = await mountReward()
    expect(w.vm.stateText(0)).toContain('进行中')
    expect(w.vm.stateText(1)).toContain('已完成')
    expect(w.vm.stateText(2)).toContain('已取消')
    expect(w.vm.stateText(99)).toContain('未知')
    w.unmount()
  })

  it('stateTagType 应返回正确的标签类型', async () => {
    const w = await mountReward()
    expect(w.vm.stateTagType(0)).toBe('success')
    expect(w.vm.stateTagType(1)).toBe('info')
    expect(w.vm.stateTagType(2)).toBe('danger')
    expect(w.vm.stateTagType(99)).toBe('info')
    w.unmount()
  })

  // ============ handleFinish ============

  it('handleFinish 确认完成应调用 rewardApi.finish', async () => {
    const w = await mountReward()
    await w.vm.handleFinish('r1')
    await flushPromises()
    expect(mockRewardApi.finish).toHaveBeenCalledWith('r1')
    expect(mockElMessage.success).toHaveBeenCalled()
    w.unmount()
  })

  it('handleFinish 取消不应调用 API', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountReward()
    await w.vm.handleFinish('r1')
    expect(mockRewardApi.finish).not.toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleFinish API 失败应显示错误', async () => {
    mockRewardApi.finish.mockRejectedValueOnce(new Error('fail'))
    const w = await mountReward()
    await w.vm.handleFinish('r1')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  // ============ 分页 ============

  it('handleFilter 应重置到第一页', async () => {
    const w = await mountReward()
    w.vm.page = 5
    mockRewardApi.adminList.mockClear()
    w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    expect(mockRewardApi.adminList).toHaveBeenCalled()
    w.unmount()
  })
})
