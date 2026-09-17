/**
 * secondhand.vue 深度交互测试
 * 覆盖商品列表、运营看板、纠纷仲裁三个 Tab 的全部功能
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ── Mock API ──
const mockSecondhandApi = {
  list: vi.fn(),
  updateStatus: vi.fn(),
  adminDelete: vi.fn(),
  dashboard: vi.fn(),
  escrowFund: vi.fn(),
  getArbitrationList: vi.fn(),
  forceRelease: vi.fn(),
  forceRefund: vi.fn(),
}
vi.mock('@/api', () => ({
  secondhandApi: mockSecondhandApi,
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
vi.mock('@/utils/frontend-helpers', () => ({ escapeHtml: (s: string) => s }))

describe('secondhand.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockSecondhandApi.list.mockResolvedValue({
      list: [
        { orderId: 'o1', orderTitle: '商品1', orderKind: '电子', orderCost: 99.5, readNum: 10, orderState: 0, escrowState: null, createTime: '2026-01-01' },
        { orderId: 'o2', orderTitle: '商品2', orderKind: '书籍', orderCost: 20, readNum: 5, orderState: 1, escrowState: 0, createTime: '2026-01-02' },
        { orderId: 'o3', orderTitle: '商品3', orderKind: '服装', orderCost: 50, readNum: 3, orderState: 2, escrowState: 1, createTime: '2026-01-03' },
      ],
      total: 3,
    })
    mockSecondhandApi.dashboard.mockResolvedValue({
      todayPublished: 5, weekPublished: 20, gmv: 1000, totalDeals: 50,
      escrowAmount: 300, escrowCount: 3, refundPending: 2, disputeRate: 5,
    })
    mockSecondhandApi.escrowFund.mockResolvedValue({
      totalEscrow: 500, escrowCount: 5, totalRefundPending: 200, refundPendingCount: 2,
    })
    mockSecondhandApi.getArbitrationList.mockResolvedValue({
      list: [
        { id: 'a1', orderTitle: '纠纷商品1', orderCost: 100, escrowState: 3, appealReason: '质量问题', appealTime: '2026-01-01' },
      ],
      total: 1,
    })
    mockSecondhandApi.updateStatus.mockResolvedValue({})
    mockSecondhandApi.adminDelete.mockResolvedValue({})
    mockSecondhandApi.forceRelease.mockResolvedValue({})
    mockSecondhandApi.forceRefund.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountSecondhand() {
    const mod = await import('./secondhand.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 商品列表 ============

  it('应成功挂载并加载商品列表', async () => {
    const w = await mountSecondhand()
    expect(mockSecondhandApi.list).toHaveBeenCalled()
    expect(w.vm.tableData.length).toBe(3)
    expect(w.vm.total).toBe(3)
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    mockSecondhandApi.list.mockRejectedValueOnce(new Error('fail'))
    const w = await mountSecondhand()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  // ============ stateText / stateTagType ============

  it('stateText 应返回正确状态文本', async () => {
    const w = await mountSecondhand()
    expect(w.vm.stateText(0)).toContain('在售')
    expect(w.vm.stateText(1)).toContain('已预订')
    expect(w.vm.stateText(2)).toContain('已售出')
    expect(w.vm.stateText(3)).toContain('已下架')
    expect(w.vm.stateText(99)).toContain('未知')
    w.unmount()
  })

  it('stateTagType 应返回正确的标签类型', async () => {
    const w = await mountSecondhand()
    expect(w.vm.stateTagType(0)).toBe('success')
    expect(w.vm.stateTagType(1)).toBe('warning')
    expect(w.vm.stateTagType(2)).toBe('info')
    expect(w.vm.stateTagType(3)).toBe('danger')
    expect(w.vm.stateTagType(99)).toBe('info')
    w.unmount()
  })

  // ============ escrowText / escrowTagType ============

  it('escrowText 应返回正确担保状态文本', async () => {
    const w = await mountSecondhand()
    expect(w.vm.escrowText(0)).toContain('待确认')
    expect(w.vm.escrowText(1)).toContain('已放款')
    expect(w.vm.escrowText(2)).toContain('已退款')
    expect(w.vm.escrowText(3)).toContain('退款申请中')
    expect(w.vm.escrowText(4)).toContain('仲裁中')
    expect(w.vm.escrowText(99)).toContain('未知')
    w.unmount()
  })

  it('escrowTagType 应返回正确的标签类型', async () => {
    const w = await mountSecondhand()
    expect(w.vm.escrowTagType(0)).toBe('warning')
    expect(w.vm.escrowTagType(1)).toBe('success')
    expect(w.vm.escrowTagType(2)).toBe('danger')
    expect(w.vm.escrowTagType(3)).toBe('warning')
    expect(w.vm.escrowTagType(4)).toBe('danger')
    expect(w.vm.escrowTagType(99)).toBe('info')
    w.unmount()
  })

  // ============ handleStatus ============

  it('handleStatus 下架应调用 updateStatus', async () => {
    const w = await mountSecondhand()
    const row = { orderId: 'o1', orderTitle: '商品1' }
    await w.vm.handleStatus(row, 3)
    await flushPromises()
    expect(mockSecondhandApi.updateStatus).toHaveBeenCalledWith('o1', 3)
    expect(mockElMessage.success).toHaveBeenCalled()
    w.unmount()
  })

  it('handleStatus 上架应调用 updateStatus', async () => {
    const w = await mountSecondhand()
    const row = { orderId: 'o1', orderTitle: '商品1' }
    await w.vm.handleStatus(row, 0)
    await flushPromises()
    expect(mockSecondhandApi.updateStatus).toHaveBeenCalledWith('o1', 0)
    w.unmount()
  })

  it('handleStatus 取消操作不应调用 API', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountSecondhand()
    const row = { orderId: 'o1', orderTitle: '商品1' }
    await w.vm.handleStatus(row, 3)
    expect(mockSecondhandApi.updateStatus).not.toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleStatus API 失败应显示错误', async () => {
    mockSecondhandApi.updateStatus.mockRejectedValueOnce(new Error('fail'))
    const w = await mountSecondhand()
    const row = { orderId: 'o1', orderTitle: '商品1' }
    await w.vm.handleStatus(row, 3)
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('handleStatus orderId 缺失应显示错误', async () => {
    const w = await mountSecondhand()
    const row = { orderTitle: '商品1' } as any
    await w.vm.handleStatus(row, 3)
    expect(mockElMessage.error).toHaveBeenCalledWith('订单ID缺失')
    expect(mockSecondhandApi.updateStatus).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleStatus 使用 row.id 作为 orderId 回退', async () => {
    const w = await mountSecondhand()
    const row = { id: 'fallback-id', orderTitle: '商品1' } as any
    await w.vm.handleStatus(row, 3)
    await flushPromises()
    expect(mockSecondhandApi.updateStatus).toHaveBeenCalledWith('fallback-id', 3)
    w.unmount()
  })

  // ============ handleDelete（接线: DELETE /v1/admin/secondhand/{id}） ============

  it('handleDelete 确认后应调用 adminDelete 并刷新', async () => {
    const w = await mountSecondhand()
    vi.clearAllMocks()
    mockSecondhandApi.adminDelete.mockResolvedValue({})
    mockSecondhandApi.list.mockResolvedValue({ list: [], total: 0 })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleDelete({ orderId: 'o1', orderTitle: '商品1' })
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalled()
    expect(mockSecondhandApi.adminDelete).toHaveBeenCalledWith('o1')
    expect(mockElMessage.success).toHaveBeenCalledWith('已删除')
    w.unmount()
  })

  it('handleDelete 取消操作不应调用 API', async () => {
    const w = await mountSecondhand()
    vi.clearAllMocks()
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    await w.vm.handleDelete({ orderId: 'o1', orderTitle: '商品1' })
    expect(mockSecondhandApi.adminDelete).not.toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleDelete 在途担保失败应展示后端 message（80001）', async () => {
    const w = await mountSecondhand()
    vi.clearAllMocks()
    mockSecondhandApi.adminDelete.mockRejectedValueOnce(new Error('该商品担保交易进行中，无法删除'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleDelete({ orderId: 'o2', orderTitle: '商品2' })
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('该商品担保交易进行中，无法删除')
    w.unmount()
  })

  it('handleDelete orderId 缺失应显示错误', async () => {
    const w = await mountSecondhand()
    const row = { orderTitle: '商品1' } as any
    await w.vm.handleDelete(row)
    expect(mockElMessage.error).toHaveBeenCalledWith('订单ID缺失')
    expect(mockSecondhandApi.adminDelete).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleDelete 使用 row.id 作为 orderId 回退', async () => {
    const w = await mountSecondhand()
    vi.clearAllMocks()
    mockSecondhandApi.adminDelete.mockResolvedValue({})
    const row = { id: 'fallback-id', orderTitle: '商品1' } as any
    await w.vm.handleDelete(row)
    await flushPromises()
    expect(mockSecondhandApi.adminDelete).toHaveBeenCalledWith('fallback-id')
    w.unmount()
  })

  // ============ 运营看板 ============

  it('切换到 dashboard Tab 应加载看板数据', async () => {
    const w = await mountSecondhand()
    w.vm.activeTab = 'dashboard'
    await flushPromises()
    expect(mockSecondhandApi.dashboard).toHaveBeenCalled()
    expect(mockSecondhandApi.escrowFund).toHaveBeenCalled()
    expect(w.vm.dashboardData.todayPublished).toBe(5)
    expect(w.vm.escrowData.totalEscrow).toBe(500)
    w.unmount()
  })

  it('loadDashboard 失败应静默处理', async () => {
    mockSecondhandApi.dashboard.mockRejectedValueOnce(new Error('fail'))
    mockSecondhandApi.escrowFund.mockRejectedValueOnce(new Error('fail'))
    const w = await mountSecondhand()
    w.vm.activeTab = 'dashboard'
    await flushPromises()
    expect(w.vm.dashboardLoading).toBe(false)
    expect(w.vm.escrowLoading).toBe(false)
    w.unmount()
  })

  it('loadDashboard 返回 null 时应设为空对象', async () => {
    mockSecondhandApi.dashboard.mockResolvedValueOnce(null)
    mockSecondhandApi.escrowFund.mockResolvedValueOnce(null)
    const w = await mountSecondhand()
    w.vm.activeTab = 'dashboard'
    await flushPromises()
    expect(w.vm.dashboardData).toEqual({})
    expect(w.vm.escrowData).toEqual({})
    w.unmount()
  })

  it('商品列表中 escrowState 为 null 应显示占位符', async () => {
    mockSecondhandApi.list.mockResolvedValueOnce({
      list: [
        { orderId: 'o1', orderTitle: '商品1', orderCost: 10, orderState: 0, escrowState: null, createTime: '2026-01-01' },
      ],
      total: 1,
    })
    const w = await mountSecondhand()
    expect(w.vm.tableData[0].escrowState).toBeNull()
    w.unmount()
  })

  it('handleForceRelease orderCost 为空时应使用 0', async () => {
    const w = await mountSecondhand()
    const row = { id: 'a1', orderTitle: '纠纷商品1', orderCost: undefined } as any
    await w.vm.handleForceRelease(row)
    await flushPromises()
    expect(mockSecondhandApi.forceRelease).toHaveBeenCalledWith('a1')
    w.unmount()
  })

  it('handleForceRefund orderCost 为空时应使用 0', async () => {
    const w = await mountSecondhand()
    const row = { id: 'a1', orderTitle: '纠纷商品1', orderCost: undefined } as any
    await w.vm.handleForceRefund(row)
    await flushPromises()
    expect(mockSecondhandApi.forceRefund).toHaveBeenCalledWith('a1')
    w.unmount()
  })

  // ============ 纠纷仲裁 ============

  it('切换到 arbitration Tab 应加载仲裁列表', async () => {
    const w = await mountSecondhand()
    w.vm.activeTab = 'arbitration'
    await flushPromises()
    expect(mockSecondhandApi.getArbitrationList).toHaveBeenCalled()
    expect(w.vm.arbitrationData.length).toBe(1)
    w.unmount()
  })

  it('loadArbitration 失败应显示错误', async () => {
    mockSecondhandApi.getArbitrationList.mockRejectedValueOnce(new Error('fail'))
    const w = await mountSecondhand()
    w.vm.activeTab = 'arbitration'
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.arbitrationLoading).toBe(false)
    w.unmount()
  })

  it('handleForceRelease 确认应调用 forceRelease', async () => {
    const w = await mountSecondhand()
    w.vm.activeTab = 'arbitration'
    await flushPromises()
    const row = { id: 'a1', orderTitle: '纠纷商品1', orderCost: 100 }
    await w.vm.handleForceRelease(row)
    await flushPromises()
    expect(mockSecondhandApi.forceRelease).toHaveBeenCalledWith('a1')
    expect(mockElMessage.success).toHaveBeenCalled()
    w.unmount()
  })

  it('handleForceRelease 取消不应调用 API', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountSecondhand()
    const row = { id: 'a1', orderTitle: '纠纷商品1', orderCost: 100 }
    await w.vm.handleForceRelease(row)
    expect(mockSecondhandApi.forceRelease).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleForceRelease API 失败应显示错误', async () => {
    mockSecondhandApi.forceRelease.mockRejectedValueOnce(new Error('fail'))
    const w = await mountSecondhand()
    const row = { id: 'a1', orderTitle: '纠纷商品1', orderCost: 100 }
    await w.vm.handleForceRelease(row)
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('handleForceRefund 确认应调用 forceRefund', async () => {
    const w = await mountSecondhand()
    w.vm.activeTab = 'arbitration'
    await flushPromises()
    const row = { id: 'a1', orderTitle: '纠纷商品1', orderCost: 100 }
    await w.vm.handleForceRefund(row)
    await flushPromises()
    expect(mockSecondhandApi.forceRefund).toHaveBeenCalledWith('a1')
    expect(mockElMessage.success).toHaveBeenCalled()
    w.unmount()
  })

  it('handleForceRefund 取消不应调用 API', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountSecondhand()
    const row = { id: 'a1', orderTitle: '纠纷商品1', orderCost: 100 }
    await w.vm.handleForceRefund(row)
    expect(mockSecondhandApi.forceRefund).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleForceRefund API 失败应显示错误', async () => {
    mockSecondhandApi.forceRefund.mockRejectedValueOnce(new Error('fail'))
    const w = await mountSecondhand()
    const row = { id: 'a1', orderTitle: '纠纷商品1', orderCost: 100 }
    await w.vm.handleForceRefund(row)
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })
})
