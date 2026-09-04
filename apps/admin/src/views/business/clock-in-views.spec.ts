/**
 * clock-in.vue 深度交互测试
 * 覆盖打卡活动加载、结束活动、分页等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockOperationApi = {
  signupList: vi.fn(),
  signupDelete: vi.fn(),
}
vi.mock('@/api', () => ({ operationApi: mockOperationApi }))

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
    mockOperationApi.signupList.mockResolvedValue({
      list: [
        { activityId: 'a1', activityName: '打卡1', schoolId: 1, joinNum: 10, state: 0, startTime: '2026-01-01', endTime: '2026-01-31' },
        { activityId: 'a2', activityName: '打卡2', schoolId: 1, joinNum: 5, state: 1, startTime: '2026-01-01', endTime: '2026-01-15' },
      ],
      total: 2,
    })
    mockOperationApi.signupDelete.mockResolvedValue({})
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
    expect(mockOperationApi.signupList).toHaveBeenCalledWith({ kind: 98, pageNum: 1, pageSize: 20 })
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.total).toBe(2)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 失败应显示错误并清空列表', async () => {
    mockOperationApi.signupList.mockRejectedValueOnce(new Error('fail'))
    const w = await mountClockIn()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.tableData.length).toBe(0)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 返回数组而非对象应正确处理', async () => {
    mockOperationApi.signupList.mockResolvedValueOnce([
      { activityId: 'a1', activityName: '打卡1', state: 0 },
    ])
    const w = await mountClockIn()
    expect(w.vm.tableData.length).toBe(1)
    expect(w.vm.total).toBe(1)
    w.unmount()
  })

  it('handleEnd 确认后应调用 signupDelete 并刷新', async () => {
    const w = await mountClockIn()
    vi.clearAllMocks()
    mockOperationApi.signupDelete.mockResolvedValue({})
    mockOperationApi.signupList.mockResolvedValue({ list: [], total: 0 })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleEnd('a1')
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalledWith('确定结束此打卡活动吗？', '提示', { type: 'warning' })
    expect(mockOperationApi.signupDelete).toHaveBeenCalledWith('a1')
    expect(mockElMessage.success).toHaveBeenCalledWith('操作成功')
    w.unmount()
  })

  it('handleEnd 用户取消不应调用 API', async () => {
    const w = await mountClockIn()
    vi.clearAllMocks()
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    await w.vm.handleEnd('a1')
    expect(mockOperationApi.signupDelete).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleEnd API 失败应显示错误', async () => {
    const w = await mountClockIn()
    vi.clearAllMocks()
    mockOperationApi.signupDelete.mockRejectedValueOnce(new Error('fail'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleEnd('a1')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('handleFilter 应重置到第一页', async () => {
    const w = await mountClockIn()
    vi.clearAllMocks()
    mockOperationApi.signupList.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 3
    await w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    expect(mockOperationApi.signupList).toHaveBeenCalledWith({ kind: 98, pageNum: 1, pageSize: 20 })
    w.unmount()
  })

  it('stateText 应返回正确的状态文案', async () => {
    const w = await mountClockIn()
    expect(w.vm.stateText(0)).toBe('进行中')
    expect(w.vm.stateText(1)).toBe('已结束')
    expect(w.vm.stateText(2)).toBe('已取消')
    expect(w.vm.stateText(99)).toBe('未知')
    w.unmount()
  })

  it('stateTagType 应返回正确的标签类型', async () => {
    const w = await mountClockIn()
    expect(w.vm.stateTagType(0)).toBe('success')
    expect(w.vm.stateTagType(1)).toBe('info')
    expect(w.vm.stateTagType(2)).toBe('danger')
    expect(w.vm.stateTagType(99)).toBe('info')
    w.unmount()
  })
})
