/**
 * reward.vue 深度交互测试
 * 覆盖悬赏加载、状态标签、审核操作、分页等
 * Bug #3 修复: 改用 rewardApi.adminList 替代 N+1 查询
 * BUG-8修复同步: 字段对齐 Reward 实体（id/rewardState）；
 * 管理员"完成"（finish 为发布者专属，恒 403）改为管理端审核 adminAudit
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ── Mock API ──
const mockRewardApi = {
  adminList: vi.fn(),
  getByContent: vi.fn(),
  finish: vi.fn(),
  adminAudit: vi.fn(),
  adminSettle: vi.fn(),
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
    // Bug #3 修复: adminList 返回 Reward 实体
    mockRewardApi.adminList.mockResolvedValue({
      list: [
        { id: 'r1', contentId: 'c1', userId: 'u1', answerId: '', rewardState: 0, createTime: '2026-01-01' },
        { id: 'r2', contentId: 'c2', userId: 'u2', answerId: 'a2', rewardState: 1, createTime: '2026-01-02' },
      ],
      total: 2,
    })
    mockRewardApi.adminAudit.mockResolvedValue({})
    mockRewardApi.adminSettle.mockResolvedValue({})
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
    expect(w.vm.tableData[0].id).toBe('r1')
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

  it('stateText 应返回正确状态文本（BUG-8修复: 0进行中/1已领取/2已完成/3已取消）', async () => {
    const w = await mountReward()
    expect(w.vm.stateText(0)).toContain('进行中')
    expect(w.vm.stateText(1)).toContain('已领取')
    expect(w.vm.stateText(2)).toContain('已完成')
    expect(w.vm.stateText(3)).toContain('已取消')
    expect(w.vm.stateText(99)).toContain('未知')
    w.unmount()
  })

  it('stateTagType 应返回正确的标签类型', async () => {
    const w = await mountReward()
    expect(w.vm.stateTagType(0)).toBe('success')
    expect(w.vm.stateTagType(1)).toBe('warning')
    expect(w.vm.stateTagType(2)).toBe('info')
    expect(w.vm.stateTagType(3)).toBe('danger')
    expect(w.vm.stateTagType(99)).toBe('info')
    w.unmount()
  })

  // ============ handleAudit（原 handleFinish，BUG-8修复：改走管理端审核接口） ============

  it('handleAudit 确认应调用 rewardApi.adminAudit approved=true', async () => {
    const w = await mountReward()
    await w.vm.handleAudit('r1')
    await flushPromises()
    expect(mockRewardApi.adminAudit).toHaveBeenCalledWith('r1', true)
    expect(mockElMessage.success).toHaveBeenCalled()
    w.unmount()
  })

  it('handleAudit 取消不应调用 API', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountReward()
    await w.vm.handleAudit('r1')
    expect(mockRewardApi.adminAudit).not.toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleAudit API 失败应显示错误', async () => {
    mockRewardApi.adminAudit.mockRejectedValueOnce(new Error('fail'))
    const w = await mountReward()
    await w.vm.handleAudit('r1')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalled()
    w.unmount()
  })

  // ============ handleSettle（接线: 管理端结赏 PUT /v1/admin/reward/{id}/settle） ============

  it('handleSettle 确认应调用 rewardApi.adminSettle 并刷新', async () => {
    const w = await mountReward()
    vi.clearAllMocks()
    mockRewardApi.adminSettle.mockResolvedValue({})
    mockRewardApi.adminList.mockResolvedValue({ list: [], total: 0 })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleSettle('r2')
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalledWith('确定为此悬赏结赏吗？', '提示', { type: 'warning' })
    expect(mockRewardApi.adminSettle).toHaveBeenCalledWith('r2')
    expect(mockElMessage.success).toHaveBeenCalledWith('已结赏')
    w.unmount()
  })

  it('handleSettle 取消不应调用 API', async () => {
    const w = await mountReward()
    vi.clearAllMocks()
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    await w.vm.handleSettle('r2')
    expect(mockRewardApi.adminSettle).not.toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleSettle API 失败应展示后端 message', async () => {
    const w = await mountReward()
    vi.clearAllMocks()
    mockRewardApi.adminSettle.mockRejectedValueOnce(new Error('仅已领取的悬赏可结赏'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleSettle('r2')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('仅已领取的悬赏可结赏')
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
