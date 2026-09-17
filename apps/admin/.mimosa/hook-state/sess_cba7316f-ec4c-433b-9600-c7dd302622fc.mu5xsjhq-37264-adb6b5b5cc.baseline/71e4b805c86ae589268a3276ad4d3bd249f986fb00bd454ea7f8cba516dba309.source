/**
 * score.vue 深度交互测试
 * 接线同步: 积分流水改走管理端接口 scoreApi.adminRecords（GET /v1/admin/score/records），
 * 支持 userId/actionType 过滤，列字段对齐 ScoreRecord 实体
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockScoreApi = {
  adminRecords: vi.fn(),
}
vi.mock('@/api', () => ({ scoreApi: mockScoreApi }))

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

describe('score.vue 深度交互测试（管理端积分流水）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockScoreApi.adminRecords.mockResolvedValue({
      list: [
        { id: 1, userId: 'u1', actionType: 1, relatedId: 'c1', changeNum: 10, newScore: 110, createTime: '2026-01-01' },
        { id: 2, userId: 'u2', actionType: 6, relatedId: '', changeNum: -5, newScore: 95, createTime: '2026-01-02' },
      ],
      total: 2,
    })
  })

  async function mountScore() {
    const mod = await import('./score.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('应成功挂载并调用管理端 adminRecords 加载列表', async () => {
    const w = await mountScore()
    expect(mockScoreApi.adminRecords).toHaveBeenCalledWith({ page: 1, pageSize: 20, userId: undefined, actionType: undefined })
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.total).toBe(2)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 失败应显示错误并清空列表', async () => {
    mockScoreApi.adminRecords.mockRejectedValueOnce(new Error('fail'))
    const w = await mountScore()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.tableData.length).toBe(0)
    expect(w.vm.total).toBe(0)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('handleFilter 应重置页码并携带 userId 过滤', async () => {
    const w = await mountScore()
    vi.clearAllMocks()
    mockScoreApi.adminRecords.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 5
    w.vm.filterUserId = 'u1'
    await w.vm.handleFilter()
    await flushPromises()
    expect(w.vm.page).toBe(1)
    expect(mockScoreApi.adminRecords).toHaveBeenCalledWith({ page: 1, pageSize: 20, userId: 'u1', actionType: undefined })
    w.unmount()
  })

  it('handleFilter 应携带 actionType 过滤（el-select 清空归一化为 undefined）', async () => {
    const w = await mountScore()
    vi.clearAllMocks()
    mockScoreApi.adminRecords.mockResolvedValue({ list: [], total: 0 })
    w.vm.filterActionType = 6
    await w.vm.handleFilter()
    await flushPromises()
    expect(mockScoreApi.adminRecords).toHaveBeenCalledWith({ page: 1, pageSize: 20, userId: undefined, actionType: 6 })
    w.vm.filterActionType = ''
    await w.vm.handleFilter()
    await flushPromises()
    expect(mockScoreApi.adminRecords).toHaveBeenLastCalledWith({ page: 1, pageSize: 20, userId: undefined, actionType: undefined })
    w.unmount()
  })

  it('actionTypeText 应返回正确的事件类型文案', async () => {
    const w = await mountScore()
    expect(w.vm.actionTypeText(1)).toBe('发帖')
    expect(w.vm.actionTypeText(6)).toBe('签到')
    expect(w.vm.actionTypeText(8)).toBe('支付返积分')
    expect(w.vm.actionTypeText(99)).toBe('其他')
    w.unmount()
  })
})
