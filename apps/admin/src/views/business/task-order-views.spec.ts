/**
 * task-order.vue 深度交互测试
 * 覆盖任务订单加载、完成/取消操作、分页等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockTaskOrderApi = {
  list: vi.fn(),
  finish: vi.fn(),
  cancel: vi.fn(),
}
vi.mock('@/api', () => ({ taskOrderApi: mockTaskOrderApi }))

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

describe('task-order.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockTaskOrderApi.list.mockResolvedValue({
      list: [
        { orderId: 'o1', title: '任务1', publisherName: '用户A', accepterName: '用户B', amount: 50, state: 0, createTime: '2026-01-01' },
        { orderId: 'o2', title: '任务2', publisherName: '用户C', accepterName: '用户D', amount: 100, state: 1, createTime: '2026-01-02' },
      ],
      total: 2,
    })
    mockTaskOrderApi.finish.mockResolvedValue({})
    mockTaskOrderApi.cancel.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountTaskOrder() {
    const mod = await import('./task-order.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('应成功挂载并加载订单列表', async () => {
    const w = await mountTaskOrder()
    expect(mockTaskOrderApi.list).toHaveBeenCalledWith({ page: 1, pageSize: 20, keyword: undefined })
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.total).toBe(2)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    mockTaskOrderApi.list.mockRejectedValueOnce(new Error('fail'))
    const w = await mountTaskOrder()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('handleFinish 确认后应调用 finish 并刷新', async () => {
    const w = await mountTaskOrder()
    vi.clearAllMocks()
    mockTaskOrderApi.finish.mockResolvedValue({})
    mockTaskOrderApi.list.mockResolvedValue({ list: [], total: 0 })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleFinish('o2')
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalledWith('确定完成此订单吗？', '提示', { type: 'warning' })
    expect(mockTaskOrderApi.finish).toHaveBeenCalledWith('o2')
    expect(mockElMessage.success).toHaveBeenCalledWith('已完成')
    w.unmount()
  })

  it('handleFinish API 失败应显示错误', async () => {
    const w = await mountTaskOrder()
    vi.clearAllMocks()
    mockTaskOrderApi.finish.mockRejectedValueOnce(new Error('fail'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleFinish('o2')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('handleCancel 确认后应调用 cancel 并刷新', async () => {
    const w = await mountTaskOrder()
    vi.clearAllMocks()
    mockTaskOrderApi.cancel.mockResolvedValue({})
    mockTaskOrderApi.list.mockResolvedValue({ list: [], total: 0 })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleCancel('o1')
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalledWith('确定取消此订单吗？', '提示', { type: 'warning' })
    expect(mockTaskOrderApi.cancel).toHaveBeenCalledWith('o1')
    expect(mockElMessage.success).toHaveBeenCalledWith('已取消')
    w.unmount()
  })

  it('handleCancel API 失败应显示错误', async () => {
    const w = await mountTaskOrder()
    vi.clearAllMocks()
    mockTaskOrderApi.cancel.mockRejectedValueOnce(new Error('fail'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleCancel('o1')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('loadData 应携带关键词', async () => {
    const w = await mountTaskOrder()
    vi.clearAllMocks()
    mockTaskOrderApi.list.mockResolvedValue({ list: [], total: 0 })
    w.vm.keyword = '测试'
    await w.vm.loadData()
    expect(mockTaskOrderApi.list).toHaveBeenCalledWith({ page: 1, pageSize: 20, keyword: '测试' })
    w.unmount()
  })

  it('stateText 应返回正确的状态文案（BUG-6修复: 对齐 TaskOrderState 0/1/3/10）', async () => {
    const w = await mountTaskOrder()
    expect(w.vm.stateText(0)).toBe('待接单')
    expect(w.vm.stateText(1)).toBe('进行中')
    expect(w.vm.stateText(3)).toBe('已完成')
    expect(w.vm.stateText(10)).toBe('已取消')
    expect(w.vm.stateText(99)).toBe('未知')
    w.unmount()
  })

  it('stateTagType 应返回正确的标签类型', async () => {
    const w = await mountTaskOrder()
    expect(w.vm.stateTagType(0)).toBe('info')
    expect(w.vm.stateTagType(1)).toBe('success')
    expect(w.vm.stateTagType(3)).toBe('warning')
    expect(w.vm.stateTagType(10)).toBe('danger')
    expect(w.vm.stateTagType(99)).toBe('info')
    w.unmount()
  })
})
