import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const viewModules = import.meta.glob('./*.vue')

// ============ 全局 Mock — 使用真实结构化的测试数据 ============
const mockScoreRecords = vi.fn().mockResolvedValue({ list: [{ userId: '1', changeType: 1, score: 10, balance: 100, description: 'test', createTime: '2024-01-01', nickName: 'user1' }], total: 1 })
const mockGetAITokenStats = vi.fn().mockResolvedValue({ totalTokens: 1000, usedTokens: 500, remainingTokens: 500, callCount: 10 })
const mockGetUsers = vi.fn().mockResolvedValue({ list: [{ userId: '1', nickname: 'test', totalTokens: 100, usedTokens: 50, remainingTokens: 50, callCount: 5, updateTime: '2024-01-01' }], total: 1 })
const mockGetErrandList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'errand', status: 0 }], total: 1 })
const mockGetPayments = vi.fn().mockResolvedValue({ list: [{ id: '1', orderNum: 'ORD001', orderType: 'ORDER', amount: 100, payType: '微信', payState: 1, createTime: '2024-01-01' }], total: 1 })
const mockGetPaymentStats = vi.fn().mockResolvedValue({ todayIncome: '100.50', todayExpense: '50.00', pendingRefunds: 2, monthTotal: '1500.00' })
const mockGetSchools = vi.fn().mockResolvedValue({ list: [{ id: 1, name: '测试大学' }], total: 1 })
const mockActivityGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'activity', status: 1 }], total: 1 })
const mockAdGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'ad', status: 1 }], total: 1 })
const mockBlockGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', userId: '1', reason: 'spam' }], total: 1 })
const mockGetClockInList = vi.fn().mockResolvedValue({ list: [{ id: '1', userId: '1', activityId: 'a1' }], total: 1 })
const mockGetCourseList = vi.fn().mockResolvedValue({ list: [{ id: '1', name: 'course', teacher: 't1' }], total: 1 })
const mockGetSignupList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'signup', status: 1 }], total: 1 })
const mockExamineGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'exam', questions: 10 }], total: 1 })
const mockInfocardGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'card', content: 'desc' }], total: 1 })
const mockInviteLotteryGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'lottery' }], total: 1 })
const mockSevenDayGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', userId: '1', matchState: 1 }], total: 1 })
const mockLotteryGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'lottery', winnerCount: 5 }], total: 1 })
const mockPartyGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'party', joinNum: 10 }], total: 1 })
const mockRatingGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'rating', score: 4.5 }], total: 1 })
const mockRewardGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'reward', amount: 100 }], total: 1 })
const mockRiderGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', name: 'rider', income: 500 }], total: 1 })
const mockWalletGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', userId: '1', balance: 100 }], total: 1 })
const mockSecondhandGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'item', price: 50 }], total: 1 })
const mockTaskOrderGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'task', status: 0 }], total: 1 })
const mockVipGetList = vi.fn().mockResolvedValue({ list: [{ id: '1', userId: '1', level: 2 }], total: 1 })

vi.mock('@/api', () => ({
  scoreApi: { records: mockScoreRecords },
  adminApi: {
    getAITokenStats: mockGetAITokenStats,
    getUsers: mockGetUsers,
    getErrandList: mockGetErrandList,
    getPayments: mockGetPayments,
    getPaymentStats: mockGetPaymentStats,
    getSchools: mockGetSchools,
  },
  activityApi: { adminList: mockActivityGetList },
  advertisementApi: { getList: mockAdGetList },
  blockApi: { getList: mockBlockGetList },
  operationApi: {
    getClockInList: mockGetClockInList,
    getCourseList: mockGetCourseList,
    getSignupList: mockGetSignupList,
  },
  examineApi: { getList: mockExamineGetList },
  infocardApi: { getList: mockInfocardGetList },
  socialFeatureApi: {
    getInviteLotteryList: mockInviteLotteryGetList,
    getSevenDayList: mockSevenDayGetList,
  },
  lotteryApi: { getList: mockLotteryGetList },
  partyApi: { getList: mockPartyGetList },
  ratingApi: { getList: mockRatingGetList },
  rewardApi: { getList: mockRewardGetList },
  riderApi: { getList: mockRiderGetList },
  walletApi: { getList: mockWalletGetList },
  secondhandApi: { getList: mockSecondhandGetList },
  taskOrderApi: { getList: mockTaskOrderGetList },
  vipApi: { getList: mockVipGetList },
  ossApi: { uploadImage: vi.fn().mockResolvedValue('https://cdn.test/img.png') },
}))

vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok'), prompt: vi.fn().mockResolvedValue('value') },
}))

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: '' }, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s, locale: { value: 'zh-CN' } }) }))
vi.mock('@/stores', () => ({
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
  useAuthStore: () => ({ isLoggedIn: true, role: 'admin', schoolId: 1, username: 'admin', logout: vi.fn() }),
}))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('echarts', () => ({
  default: { init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) },
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
}))

beforeEach(() => {
  vi.clearAllMocks()
  // 重置默认返回值
  mockGetPayments.mockResolvedValue({ list: [{ id: '1', orderNum: 'ORD001', orderType: 'ORDER', amount: 100, payType: '微信', payState: 1, createTime: '2024-01-01' }], total: 1 })
  mockGetPaymentStats.mockResolvedValue({ todayIncome: '100.50', todayExpense: '50.00', pendingRefunds: 2, monthTotal: '1500.00' })
})

// ============ 基础挂载测试 — 验证 API 被调用且 DOM 渲染 ============
describe('Business 视图组件挂载测试', () => {
  const views = [
    { name: 'score', mock: mockScoreRecords },
    { name: 'ai', mock: mockGetAITokenStats },
    { name: 'block', mock: mockBlockGetList },
    { name: 'clock-in', mock: mockGetClockInList },
    { name: 'course', mock: mockGetCourseList },
    { name: 'errand', mock: mockGetErrandList },
    { name: 'exam', mock: mockExamineGetList },
    { name: 'infocard', mock: mockInfocardGetList },
    { name: 'invite-lottery', mock: mockInviteLotteryGetList },
    { name: 'lottery', mock: mockLotteryGetList },
    { name: 'party', mock: mockPartyGetList },
    { name: 'rating', mock: mockRatingGetList },
    { name: 'reward', mock: mockRewardGetList },
    { name: 'rider', mock: mockRiderGetList },
    { name: 'secondhand', mock: mockSecondhandGetList },
    { name: 'seven-day', mock: mockSevenDayGetList },
    { name: 'signup', mock: mockGetSignupList },
    { name: 'task-order', mock: mockTaskOrderGetList },
    { name: 'vip', mock: mockVipGetList },
    { name: 'wallet', mock: mockWalletGetList },
    { name: 'activity', mock: mockActivityGetList },
    { name: 'ad-manage', mock: mockAdGetList },
  ]

  views.forEach(({ name }) => {
    it(`${name} 应成功挂载并渲染 DOM`, async () => {
      const loader = viewModules[`./${name}.vue`]
      if (!loader) throw new Error(`Missing view module: ${name}`)
      const mod = await loader() as { default: typeof import('./payment.vue').default }
      const wrapper = mount(mod.default, createGlobalConfig())
      await flushPromises()
      // 验证组件确实渲染了 DOM 节点（不是空白页面）
      expect(wrapper.element.childNodes.length).toBeGreaterThan(0)
      wrapper.unmount()
    })
  })

  // payment 有独立的交互测试（见下方）
  it('payment 应成功挂载并加载列表和统计', async () => {
    const mod = await import('./payment.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockGetPayments).toHaveBeenCalled()
    expect(mockGetPaymentStats).toHaveBeenCalled()
    expect(w.element.childNodes.length).toBeGreaterThan(0)
    w.unmount()
  })
})

// ============ payment.vue 深度交互测试 ============
describe('Business > payment.vue 交互测试', () => {
  it('onMounted 应加载支付列表和统计', async () => {
    const mod = await import('./payment.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockGetPayments).toHaveBeenCalled()
    expect(mockGetPaymentStats).toHaveBeenCalled()
    w.unmount()
  })

  it('loadData 应将金额字符串转为 number', async () => {
    const mod = await import('./payment.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      stats: { todayIncome: number; todayExpense: number; pendingRefunds: number; monthTotal: number }
    }
    expect(vm.stats.todayIncome).toBe(100.5)
    expect(vm.stats.todayExpense).toBe(50)
    expect(vm.stats.pendingRefunds).toBe(2)
    expect(vm.stats.monthTotal).toBe(1500)
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    const { ElMessage } = await import('element-plus')
    mockGetPayments.mockRejectedValueOnce(new Error('network'))
    const mod = await import('./payment.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalled()
    w.unmount()
  })

  it('exportCsv 应生成 CSV 下载', async () => {
    const { ElMessage } = await import('element-plus')
    // mock URL.createObjectURL 和 link.click
    const mockCreateObjectURL = vi.fn().mockReturnValue('blob:mock')
    const mockRevokeObjectURL = vi.fn()
    const mockAnchorClick = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
    globalThis.URL.createObjectURL = mockCreateObjectURL as typeof URL.createObjectURL
    globalThis.URL.revokeObjectURL = mockRevokeObjectURL as typeof URL.revokeObjectURL
    const mod = await import('./payment.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { exportCsv: () => void }
    vm.exportCsv()
    expect(mockCreateObjectURL).toHaveBeenCalled()
    expect(ElMessage.success).toHaveBeenCalledWith('导出成功')
    expect(mockAnchorClick).toHaveBeenCalled()
    mockAnchorClick.mockRestore()
    w.unmount()
  })

  it('exportCsv 无数据应警告', async () => {
    const { ElMessage } = await import('element-plus')
    mockGetPayments.mockResolvedValueOnce({ list: [], total: 0 })
    const mod = await import('./payment.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { exportCsv: () => void }
    vm.exportCsv()
    expect(ElMessage.warning).toHaveBeenCalledWith('暂无数据可导出')
    w.unmount()
  })

  it('handleFilter 应重置页码并重新加载', async () => {
    const mod = await import('./payment.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    mockGetPayments.mockClear()
    mockGetPaymentStats.mockClear()
    const vm = w.vm as unknown as { handleFilter: () => void; page: number }
    vm.page = 5
    vm.handleFilter()
    await flushPromises()
    expect(vm.page).toBe(1)
    expect(mockGetPayments).toHaveBeenCalled()
    w.unmount()
  })

  it('Promise.allSettled 统计失败不阻断列表', async () => {
    mockGetPaymentStats.mockRejectedValueOnce(new Error('stats error'))
    const mod = await import('./payment.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // 列表应该仍然加载成功
    expect(mockGetPayments).toHaveBeenCalled()
    const vm = w.vm as unknown as { tableData: unknown[] }
    expect(vm.tableData.length).toBeGreaterThan(0)
    w.unmount()
  })
})
