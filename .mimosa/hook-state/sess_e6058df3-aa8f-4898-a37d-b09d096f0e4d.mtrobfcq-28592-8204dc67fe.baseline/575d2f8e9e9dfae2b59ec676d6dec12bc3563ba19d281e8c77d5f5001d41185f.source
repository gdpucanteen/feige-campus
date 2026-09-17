/**
 * lottery.vue 深度交互测试
 * 覆盖抽奖加载、开奖、查看奖项、取消、分页等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockLotteryApi = {
  adminList: vi.fn(),
  adminDraw: vi.fn(),
  adminCancel: vi.fn(),
  prizes: vi.fn(),
}
vi.mock('@/api', () => ({ lotteryApi: mockLotteryApi }))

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

describe('lottery.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockLotteryApi.adminList.mockResolvedValue({
      list: [
        { lotteryId: 'l1', title: '抽奖1', contentId: 'c1', currentParticipants: 10, totalWinnerCount: 3, state: 0 },
        { lotteryId: 'l2', title: '抽奖2', contentId: 'c2', currentParticipants: 5, totalWinnerCount: 0, state: 1 },
      ],
      total: 2,
    })
    mockLotteryApi.adminDraw.mockResolvedValue({})
    mockLotteryApi.adminCancel.mockResolvedValue({})
    mockLotteryApi.prizes.mockResolvedValue([
      { prizeName: '一等奖', winnerName: '用户A', winTime: '2026-01-01' },
      { prizeName: '二等奖', winnerName: '用户B', winTime: '2026-01-02' },
    ])
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountLottery() {
    const mod = await import('./lottery.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 数据加载 ============

  it('应成功挂载并加载抽奖列表', async () => {
    const w = await mountLottery()
    expect(mockLotteryApi.adminList).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.total).toBe(2)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 失败应显示错误并清空列表', async () => {
    mockLotteryApi.adminList.mockRejectedValueOnce(new Error('fail'))
    const w = await mountLottery()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.tableData.length).toBe(0)
    expect(w.vm.total).toBe(0)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 返回空数据时应正确处理', async () => {
    mockLotteryApi.adminList.mockResolvedValueOnce({})
    const w = await mountLottery()
    expect(w.vm.tableData.length).toBe(0)
    expect(w.vm.total).toBe(0)
    w.unmount()
  })

  // ============ 开奖 ============

  it('handleDraw 确认后应调用 adminDraw 并刷新', async () => {
    const w = await mountLottery()
    vi.clearAllMocks()
    mockLotteryApi.adminDraw.mockResolvedValue({})
    mockLotteryApi.adminList.mockResolvedValue({ list: [], total: 0 })
    await w.vm.handleDraw('l1')
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalledWith('确定要手动开奖吗？此操作不可撤销。', '开奖确认', { type: 'warning' })
    expect(mockLotteryApi.adminDraw).toHaveBeenCalledWith('l1')
    expect(mockElMessage.success).toHaveBeenCalledWith('开奖成功')
    expect(mockLotteryApi.adminList).toHaveBeenCalled()
    w.unmount()
  })

  it('handleDraw 用户取消不应调用 API', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountLottery()
    vi.clearAllMocks()
    await w.vm.handleDraw('l1')
    expect(mockLotteryApi.adminDraw).not.toHaveBeenCalled()
    expect(mockElMessage.success).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleDraw API 失败应显示错误', async () => {
    const w = await mountLottery()
    vi.clearAllMocks()
    mockLotteryApi.adminDraw.mockRejectedValueOnce(new Error('fail'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleDraw('l1')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('开奖失败')
    w.unmount()
  })

  // ============ 查看奖项 ============

  it('handleViewPrizes 应加载奖项并打开弹窗', async () => {
    const w = await mountLottery()
    vi.clearAllMocks()
    mockLotteryApi.prizes.mockResolvedValue([
      { prizeName: '一等奖', winnerName: '用户A', winTime: '2026-01-01' },
    ])
    await w.vm.handleViewPrizes('l1')
    await flushPromises()
    expect(mockLotteryApi.prizes).toHaveBeenCalledWith('l1')
    expect(w.vm.prizeList.length).toBe(1)
    expect(w.vm.prizeDialog).toBe(true)
    expect(w.vm.prizePage).toBe(1)
    w.unmount()
  })

  it('handleViewPrizes 失败应显示错误', async () => {
    const w = await mountLottery()
    vi.clearAllMocks()
    mockLotteryApi.prizes.mockRejectedValueOnce(new Error('fail'))
    await w.vm.handleViewPrizes('l1')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载奖项失败')
    w.unmount()
  })

  it('handleViewPrizes 返回 null 应设为空数组', async () => {
    const w = await mountLottery()
    vi.clearAllMocks()
    mockLotteryApi.prizes.mockResolvedValueOnce(null)
    await w.vm.handleViewPrizes('l1')
    await flushPromises()
    expect(w.vm.prizeList.length).toBe(0)
    w.unmount()
  })

  // ============ 取消 ============

  it('handleCancel 确认后应调用 adminCancel', async () => {
    const w = await mountLottery()
    vi.clearAllMocks()
    mockLotteryApi.adminCancel.mockResolvedValue({})
    mockLotteryApi.adminList.mockResolvedValue({ list: [], total: 0 })
    await w.vm.handleCancel('l1')
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalledWith('确定取消此抽奖活动吗？', '提示', { type: 'warning' })
    expect(mockLotteryApi.adminCancel).toHaveBeenCalledWith('l1')
    expect(mockElMessage.success).toHaveBeenCalledWith('已取消')
    w.unmount()
  })

  it('handleCancel 用户取消不应调用 API', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountLottery()
    vi.clearAllMocks()
    await w.vm.handleCancel('l1')
    expect(mockLotteryApi.adminCancel).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleCancel API 失败应显示错误', async () => {
    const w = await mountLottery()
    vi.clearAllMocks()
    mockLotteryApi.adminCancel.mockRejectedValueOnce(new Error('fail'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleCancel('l1')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  // ============ 分页 ============

  it('handleFilter 应重置到第一页', async () => {
    const w = await mountLottery()
    vi.clearAllMocks()
    mockLotteryApi.adminList.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 3
    await w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    expect(mockLotteryApi.adminList).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    w.unmount()
  })

  // ============ 状态标签 ============

  it('stateText 应返回正确的状态文案', async () => {
    const w = await mountLottery()
    expect(w.vm.stateText(0)).toBe('进行中')
    expect(w.vm.stateText(1)).toBe('已开奖')
    expect(w.vm.stateText(2)).toBe('已取消')
    expect(w.vm.stateText(99)).toBe('未知')
    w.unmount()
  })

  it('stateTagType 应返回正确的标签类型', async () => {
    const w = await mountLottery()
    expect(w.vm.stateTagType(0)).toBe('success')
    expect(w.vm.stateTagType(1)).toBe('warning')
    expect(w.vm.stateTagType(2)).toBe('danger')
    expect(w.vm.stateTagType(99)).toBe('info')
    w.unmount()
  })

  // ============ 奖项分页 ============

  it('pagedPrizeList 应正确分页', async () => {
    const w = await mountLottery()
    w.vm.prizeList = Array.from({ length: 25 }, (_, i) => ({ prizeName: `奖品${i}`, winnerName: `用户${i}`, winTime: '' }))
    w.vm.prizePage = 1
    expect(w.vm.pagedPrizeList.length).toBe(10)
    expect(w.vm.prizeTotal).toBe(25)
    w.vm.prizePage = 3
    expect(w.vm.pagedPrizeList.length).toBe(5)
    w.unmount()
  })
})
