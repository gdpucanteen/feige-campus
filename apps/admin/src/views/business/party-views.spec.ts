/**
 * party.vue 深度交互测试
 * 覆盖组局加载、关闭组局、搜索筛选、分页等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockPartyApi = {
  list: vi.fn(),
  adminClose: vi.fn(),
}
vi.mock('@/api', () => ({ partyApi: mockPartyApi }))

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

describe('party.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockPartyApi.list.mockResolvedValue({
      list: [
        { id: 'p1', title: '组局1', ownerName: '发起人1', joinCount: 5, maxCount: 10, startTime: '2026-01-01', location: '操场', state: 0 },
        { id: 'p2', title: '组局2', ownerName: '发起人2', joinCount: 3, maxCount: 5, startTime: '2026-01-02', location: '教室', state: 1 },
      ],
      total: 2,
    })
    mockPartyApi.adminClose.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountParty() {
    const mod = await import('./party.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('应成功挂载并加载组局列表', async () => {
    const w = await mountParty()
    expect(mockPartyApi.list).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.total).toBe(2)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    mockPartyApi.list.mockRejectedValueOnce(new Error('fail'))
    const w = await mountParty()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('handleCancel 确认后应调用管理端 adminClose 并刷新（接线: PUT /v1/admin/party/{id}/close）', async () => {
    const w = await mountParty()
    vi.clearAllMocks()
    mockPartyApi.adminClose.mockResolvedValue({})
    mockPartyApi.list.mockResolvedValue({ list: [], total: 0 })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleCancel('p1')
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalledWith('确定关闭此组局吗？', '提示', { type: 'warning' })
    expect(mockPartyApi.adminClose).toHaveBeenCalledWith('p1')
    expect(mockElMessage.success).toHaveBeenCalledWith('已关闭')
    w.unmount()
  })

  it('handleCancel API 失败应显示后端 message', async () => {
    const w = await mountParty()
    vi.clearAllMocks()
    mockPartyApi.adminClose.mockRejectedValueOnce(new Error('组局不存在'))
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleCancel('p1')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('组局不存在')
    w.unmount()
  })

  it('handleFilter 应重置页码', async () => {
    const w = await mountParty()
    vi.clearAllMocks()
    mockPartyApi.list.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 3
    await w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    expect(mockPartyApi.list).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    w.unmount()
  })

  // ============ 前端过滤 ============

  it('filteredData 应按关键词过滤', async () => {
    const w = await mountParty()
    w.vm.keyword = '组局1'
    await w.vm.$nextTick()
    expect(w.vm.filteredData.length).toBe(1)
    expect(w.vm.filteredData[0].title).toBe('组局1')
    w.unmount()
  })

  it('filteredData 应按状态过滤', async () => {
    const w = await mountParty()
    w.vm.filterState = 1
    await w.vm.$nextTick()
    expect(w.vm.filteredData.length).toBe(1)
    expect(w.vm.filteredData[0].state).toBe(1)
    w.unmount()
  })

  it('filteredData filterState=-1 应返回全部', async () => {
    const w = await mountParty()
    expect(w.vm.filteredData.length).toBe(2)
    w.unmount()
  })

  it('stateText 应返回正确的状态文案（BUG-7修复: 0已取消/1进行中/2已结束）', async () => {
    const w = await mountParty()
    expect(w.vm.stateText(0)).toBe('已取消')
    expect(w.vm.stateText(1)).toBe('进行中')
    expect(w.vm.stateText(2)).toBe('已结束')
    expect(w.vm.stateText(99)).toBe('未知')
    w.unmount()
  })

  it('stateTagType 应返回正确的标签类型', async () => {
    const w = await mountParty()
    expect(w.vm.stateTagType(0)).toBe('danger')
    expect(w.vm.stateTagType(1)).toBe('success')
    expect(w.vm.stateTagType(2)).toBe('info')
    expect(w.vm.stateTagType(99)).toBe('info')
    w.unmount()
  })
})
