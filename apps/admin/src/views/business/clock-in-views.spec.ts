/**
 * clock-in.vue 深度交互测试
 * 覆盖打卡活动加载（clockInApi.getList）、结束活动（clockInApi.update state=2）、状态映射等
 * BUG-4修复同步: 数据源从 operationApi.signupList({kind:98}) 改为 clockInApi.getList()
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockClockInApi = {
  getList: vi.fn(),
  update: vi.fn(),
}
vi.mock('@/api', () => ({ clockInApi: mockClockInApi }))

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

describe('clock-in.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    // 后端 /v1/clock-in/activity/list 返回 List<ClockInActivity>（仅 state=1 进行中）
    mockClockInApi.getList.mockResolvedValue([
      { id: 'a1', activityName: '打卡1', schoolId: 1, totalDays: 21, rewardAmount: 10, state: 1, createTime: '2026-01-01' },
      { id: 'a2', activityName: '打卡2', schoolId: 1, totalDays: 7, rewardAmount: 5, state: 1, createTime: '2026-01-02' },
    ])
    mockClockInApi.update.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountClockIn() {
    const mod = await import('./clock-in.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('应成功挂载并加载打卡列表', async () => {
    const w = await mountClockIn()
    expect(mockClockInApi.getList).toHaveBeenCalled()
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 失败应显示错误并清空列表', async () => {
    mockClockInApi.getList.mockRejectedValueOnce(new Error('fail'))
    const w = await mountClockIn()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.tableData.length).toBe(0)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 返回 PageResult 形状应正确处理（容错）', async () => {
    mockClockInApi.getList.mockResolvedValueOnce({
      list: [{ id: 'a1', activityName: '打卡1', state: 1 }],
      total: 1,
    })
    const w = await mountClockIn()
    expect(w.vm.tableData.length).toBe(1)
    w.unmount()
  })

  it('handleEnd 确认后应调用 clockInApi.update 置 state=2 并刷新', async () => {
    const w = await mountClockIn()
    vi.clearAllMocks()
    mockClockInApi.update.mockResolvedValue({})
    mockClockInApi.getList.mockResolvedValue([])
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleEnd('a1')
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalledWith('确定结束此打卡活动吗？', '提示', { type: 'warning' })
    // BUG-4修复: “结束”= 更新 state=2（已结束），不再是删除活动
    expect(mockClockInApi.update).toHaveBeenCalledWith('a1', { state: 2 })
    expect(mockElMessage.success).toHaveBeenCalledWith('操作成功')
    w.unmount()
  })

  it('handleEnd 用户取消不应调用 API', async () => {
    const w = await mountClockIn()
    vi.clearAllMocks()
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    await w.vm.handleEnd('a1')
    expect(mockClockInApi.update).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleEnd API 失败应显示错误', async () => {
    const w = await mountClockIn()
    vi.clearAllMocks()
    mockClockInApi.update.mockRejectedValueOnce(new Error('fail'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleEnd('a1')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalled()
    w.unmount()
  })

  it('stateText 应返回正确的状态文案（0未开始/1进行中/2已结束）', async () => {
    const w = await mountClockIn()
    expect(w.vm.stateText(0)).toBe('未开始')
    expect(w.vm.stateText(1)).toBe('进行中')
    expect(w.vm.stateText(2)).toBe('已结束')
    expect(w.vm.stateText(99)).toBe('未知')
    w.unmount()
  })

  it('stateTagType 应返回正确的标签类型', async () => {
    const w = await mountClockIn()
    expect(w.vm.stateTagType(0)).toBe('info')
    expect(w.vm.stateTagType(1)).toBe('success')
    expect(w.vm.stateTagType(2)).toBe('info')
    expect(w.vm.stateTagType(99)).toBe('info')
    w.unmount()
  })
})
