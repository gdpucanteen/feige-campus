/**
 * activity.vue 深度交互测试
 * 覆盖活动加载、详情、参与者、取消、状态标签等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ── Mock API ──
const mockActivityApi = {
  adminList: vi.fn(),
  detail: vi.fn(),
  getParticipants: vi.fn(),
  cancel: vi.fn(),
}
vi.mock('@/api', () => ({
  activityApi: mockActivityApi,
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

describe('activity.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockActivityApi.adminList.mockResolvedValue({
      list: [
        { activityId: 'a1', activityName: '活动1', ownerName: '主办方A', kind: 0, joinNum: 10, maxNum: 50, startTime: '2026-01-01', endTime: '2026-01-07', state: 0, location: '操场' },
        { activityId: 'a2', activityName: '活动2', ownerName: '主办方B', kind: 1, joinNum: 5, maxNum: 20, startTime: '2026-01-03', endTime: '2026-01-05', state: 1, location: '' },
      ],
      total: 2,
    })
    mockActivityApi.detail.mockImplementation((id: string) => {
      if (id === 'a1') return Promise.resolve({ activityId: 'a1', activityName: '活动1详情', ownerName: '主办方A', kind: 0, startTime: '2026-01-01', endTime: '2026-01-07', location: '操场', maxNum: 50, joinNum: 10, state: 0, activityDesc: '描述' })
      return Promise.resolve({})
    })
    mockActivityApi.getParticipants.mockResolvedValue({
      list: [
        { name: '张三', phone: '13800000001', signupTime: '2026-01-01', checkInState: 1 },
        { name: '李四', phone: '13800000002', signupTime: '2026-01-02', checkInState: 0 },
      ],
    })
    mockActivityApi.cancel.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountActivity() {
    const mod = await import('./activity.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 数据加载 ============

  it('应成功挂载并加载活动列表', async () => {
    const w = await mountActivity()
    expect(mockActivityApi.adminList).toHaveBeenCalledWith(expect.objectContaining({ page: 1, pageSize: 20 }))
    expect(w.vm.tableData.length).toBe(2)
    w.unmount()
  })

  it('loadData 失败应显示错误并清空列表', async () => {
    mockActivityApi.adminList.mockRejectedValueOnce(new Error('fail'))
    const w = await mountActivity()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.tableData.length).toBe(0)
    w.unmount()
  })

  it('loadData 返回数组格式应正确处理', async () => {
    mockActivityApi.adminList.mockResolvedValueOnce([
      { activityId: 'a3', activityName: '数组格式', state: 0 },
    ])
    const w = await mountActivity()
    expect(w.vm.tableData.length).toBe(1)
    expect(w.vm.tableData[0].activityName).toBe('数组格式')
    w.unmount()
  })

  // ============ stateText / stateTagType ============

  it('stateText 应返回正确状态文本', async () => {
    const w = await mountActivity()
    expect(w.vm.stateText(0)).toContain('进行中')
    expect(w.vm.stateText(1)).toContain('已结束')
    expect(w.vm.stateText(2)).toContain('已取消')
    expect(w.vm.stateText(99)).toContain('未知')
    w.unmount()
  })

  it('stateTagType 应返回正确的标签类型', async () => {
    const w = await mountActivity()
    expect(w.vm.stateTagType(0)).toBe('success')
    expect(w.vm.stateTagType(1)).toBe('info')
    expect(w.vm.stateTagType(2)).toBe('danger')
    expect(w.vm.stateTagType(99)).toBe('info')
    w.unmount()
  })

  // ============ kindText / kindTagType ============

  it('kindText 应返回正确类型文本', async () => {
    const w = await mountActivity()
    expect(w.vm.kindText(0)).toContain('报名活动')
    expect(w.vm.kindText(1)).toContain('打卡活动')
    expect(w.vm.kindText(99)).toContain('公告')
    expect(w.vm.kindText(50)).toContain('其他')
    w.unmount()
  })

  it('kindTagType 应返回正确的标签类型', async () => {
    const w = await mountActivity()
    expect(w.vm.kindTagType(0)).toBe('success')
    expect(w.vm.kindTagType(1)).toBe('warning')
    expect(w.vm.kindTagType(50)).toBe('info')
    w.unmount()
  })

  // ============ viewDetail ============

  it('viewDetail 成功应打开详情对话框', async () => {
    const w = await mountActivity()
    await w.vm.viewDetail({ activityId: 'a1', activityName: '活动1' })
    await flushPromises()
    expect(mockActivityApi.detail).toHaveBeenCalledWith('a1')
    expect(w.vm.detailData.activityName).toBe('活动1详情')
    expect(w.vm.detailDialog).toBe(true)
    w.unmount()
  })

  it('viewDetail API 失败应使用行数据打开对话框', async () => {
    mockActivityApi.detail.mockRejectedValueOnce(new Error('fail'))
    const w = await mountActivity()
    const row = { activityId: 'a1', activityName: '活动1' }
    await w.vm.viewDetail(row)
    await flushPromises()
    expect(w.vm.detailDialog).toBe(true)
    expect(w.vm.detailData.activityName).toBe('活动1')
    w.unmount()
  })

  // ============ viewParticipants ============

  it('viewParticipants 成功应打开参与者对话框', async () => {
    const w = await mountActivity()
    await w.vm.viewParticipants({ activityId: 'a1' })
    await flushPromises()
    expect(mockActivityApi.getParticipants).toHaveBeenCalledWith('a1', { page: 1, pageSize: 100 })
    expect(w.vm.participantList.length).toBe(2)
    expect(w.vm.participantDialog).toBe(true)
    w.unmount()
  })

  it('viewParticipants API 失败应显示提示并打开对话框', async () => {
    mockActivityApi.getParticipants.mockRejectedValueOnce(new Error('fail'))
    const w = await mountActivity()
    await w.vm.viewParticipants({ activityId: 'a1' })
    await flushPromises()
    expect(mockElMessage.info).toHaveBeenCalledWith('暂无报名数据')
    expect(w.vm.participantList.length).toBe(0)
    expect(w.vm.participantDialog).toBe(true)
    w.unmount()
  })

  it('参与者分页应正确切片', async () => {
    const w = await mountActivity()
    // 生成 15 个参与者
    const participants = Array.from({ length: 15 }, (_, i) => ({ name: `用户${i}`, phone: `138000000${i}`, signupTime: '2026-01-01', checkInState: i % 2 }))
    mockActivityApi.getParticipants.mockResolvedValueOnce({ list: participants })
    await w.vm.viewParticipants({ activityId: 'a1' })
    await flushPromises()
    expect(w.vm.participantTotal).toBe(15)
    expect(w.vm.pagedParticipantList.length).toBe(10) // 第一页 10 条
    w.vm.participantPage = 2
    expect(w.vm.pagedParticipantList.length).toBe(5) // 第二页 5 条
    w.unmount()
  })

  it('onParticipantSizeChange 应重置到第一页', async () => {
    const w = await mountActivity()
    w.vm.participantPage = 3
    w.vm.onParticipantSizeChange()
    expect(w.vm.participantPage).toBe(1)
    w.unmount()
  })

  // ============ handleCancel ============

  it('handleCancel 确认应调用 activityApi.cancel', async () => {
    const w = await mountActivity()
    await w.vm.handleCancel('a1')
    await flushPromises()
    expect(mockActivityApi.cancel).toHaveBeenCalledWith('a1')
    expect(mockElMessage.success).toHaveBeenCalled()
    // 乐观更新：行状态应改为 2
    const row = w.vm.tableData.find((r: any) => r.activityId === 'a1')
    expect(row.state).toBe(2)
    w.unmount()
  })

  it('handleCancel 取消不应调用 API', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountActivity()
    await w.vm.handleCancel('a1')
    expect(mockActivityApi.cancel).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleCancel API 失败应显示错误', async () => {
    mockActivityApi.cancel.mockRejectedValueOnce(new Error('fail'))
    const w = await mountActivity()
    await w.vm.handleCancel('a1')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  // ============ 筛选 ============

  it('handleFilter 应重置到第一页', async () => {
    const w = await mountActivity()
    w.vm.page = 5
    w.vm.filterState = 0
    mockActivityApi.adminList.mockClear()
    w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    expect(mockActivityApi.adminList).toHaveBeenCalledWith(expect.objectContaining({ state: 0 }))
    w.unmount()
  })

  it('filterState 为 -1 时不应传 state 参数', async () => {
    const w = await mountActivity()
    mockActivityApi.adminList.mockClear()
    w.vm.filterState = -1
    w.vm.handleFilter()
    expect(mockActivityApi.adminList).toHaveBeenCalledWith(expect.objectContaining({ state: undefined }))
    w.unmount()
  })
})
