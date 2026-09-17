/**
 * reports.vue 深度交互测试
 * 覆盖举报列表加载、处理举报、筛选、分页等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockInformApi = {
  page: vi.fn(),
  handle: vi.fn(),
}
vi.mock('@/api', () => ({ informApi: mockInformApi }))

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

describe('reports.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockInformApi.page.mockResolvedValue({
      list: [
        { informId: 'r1', contentId: 'c1', userId: 'u1', informType: 0, informReason: '广告', state: 0, createTime: '2026-01-01' },
        { informId: 'r2', contentId: 'c2', userId: 'u2', informType: 1, informReason: '色情', state: 1, createTime: '2026-01-02' },
        { informId: 'r3', contentId: 'c3', userId: 'u3', informType: 3, informReason: '攻击', state: 2, createTime: '2026-01-03' },
      ],
      total: 3,
    })
    mockInformApi.handle.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountReports() {
    const mod = await import('./reports.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 数据加载 ============

  it('应成功挂载并加载举报列表', async () => {
    const w = await mountReports()
    expect(mockInformApi.page).toHaveBeenCalledWith({ page: 1, pageSize: 20, state: undefined })
    expect(w.vm.tableData.length).toBe(3)
    expect(w.vm.total).toBe(3)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    mockInformApi.page.mockRejectedValueOnce(new Error('fail'))
    const w = await mountReports()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  // ============ 处理举报 ============

  it('handleProcess 通过(1) 确认后应调用 informApi.handle', async () => {
    const w = await mountReports()
    vi.clearAllMocks()
    mockInformApi.handle.mockResolvedValue({})
    mockInformApi.page.mockResolvedValue({ list: [], total: 0 })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    w.vm.handleProcess({ informId: 'r1', contentId: 'c1' }, 1)
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalled()
    expect(mockInformApi.handle).toHaveBeenCalledWith('r1', 1)
    expect(mockElMessage.success).toHaveBeenCalledWith('处理成功')
    w.unmount()
  })

  it('handleProcess 驳回(2) 确认后应调用 informApi.handle', async () => {
    const w = await mountReports()
    vi.clearAllMocks()
    mockInformApi.handle.mockResolvedValue({})
    mockInformApi.page.mockResolvedValue({ list: [], total: 0 })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    w.vm.handleProcess({ informId: 'r2', contentId: 'c2' }, 2)
    await flushPromises()
    expect(mockInformApi.handle).toHaveBeenCalledWith('r2', 2)
    w.unmount()
  })

  it('handleProcess 用户取消不应调用 API', async () => {
    const w = await mountReports()
    vi.clearAllMocks()
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    w.vm.handleProcess({ informId: 'r1' }, 1)
    await flushPromises()
    expect(mockInformApi.handle).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleProcess API 失败应显示错误', async () => {
    const w = await mountReports()
    vi.clearAllMocks()
    mockInformApi.handle.mockRejectedValueOnce(new Error('fail'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    w.vm.handleProcess({ informId: 'r1' }, 1)
    await flushPromises()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('处理失败')
    w.unmount()
  })

  // ============ 筛选与分页 ============

  it('handleFilter 应重置页码并带 state 筛选', async () => {
    const w = await mountReports()
    vi.clearAllMocks()
    mockInformApi.page.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 3
    w.vm.filters.state = 1
    await w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    expect(mockInformApi.page).toHaveBeenCalledWith({ page: 1, pageSize: 20, state: 1 })
    w.unmount()
  })

  it('分页 current-change 应触发 loadData', async () => {
    const w = await mountReports()
    vi.clearAllMocks()
    mockInformApi.page.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 2
    await w.vm.loadData()
    expect(mockInformApi.page).toHaveBeenCalledWith({ page: 2, pageSize: 20, state: undefined })
    w.unmount()
  })

  // ============ 工具函数 ============

  it('stateTagType 应返回正确的标签类型', async () => {
    const w = await mountReports()
    expect(w.vm.stateTagType(0)).toBe('warning')
    expect(w.vm.stateTagType(1)).toBe('success')
    expect(w.vm.stateTagType(2)).toBe('danger')
    expect(w.vm.stateTagType(99)).toBe('info')
    w.unmount()
  })

  it('stateText 应返回正确的状态文案', async () => {
    const w = await mountReports()
    expect(w.vm.stateText(0)).toBe('待处理')
    expect(w.vm.stateText(1)).toBe('已处理')
    expect(w.vm.stateText(2)).toBe('已驳回')
    expect(w.vm.stateText(99)).toBe('未知')
    w.unmount()
  })

  it('informTypeText 应返回正确的类型文案', async () => {
    const w = await mountReports()
    expect(w.vm.informTypeText(0)).toBe('垃圾广告')
    expect(w.vm.informTypeText(1)).toBe('色情低俗')
    expect(w.vm.informTypeText(2)).toBe('违法违规')
    expect(w.vm.informTypeText(3)).toBe('人身攻击')
    expect(w.vm.informTypeText(4)).toBe('其他')
    expect(w.vm.informTypeText(99)).toBe('其他')
    w.unmount()
  })
})
