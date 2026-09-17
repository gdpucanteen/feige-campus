/**
 * seven-day.vue 深度交互测试
 * 接线同步: 配对名单改走管理端接口 socialFeatureApi.adminSevenDayCouples
 * （GET /v1/admin/seven-day/couples），列字段对齐 SevenDayCouple 实体
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockSocialFeatureApi = {
  adminSevenDayCouples: vi.fn(),
}
vi.mock('@/api', () => ({ socialFeatureApi: mockSocialFeatureApi }))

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

describe('seven-day.vue 深度交互测试（管理端配对名单）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockSocialFeatureApi.adminSevenDayCouples.mockResolvedValue({
      list: [
        { id: 'c1', schoolId: 1, batchNum: '20260101', boyUserId: 'b1', boyNickname: '男1', girlUserId: 'g1', girlNickname: '女1', squarePair: 0, createTime: '2026-01-08' },
        { id: 'c2', schoolId: 1, batchNum: '20260101', boyUserId: 'b2', boyNickname: '', girlUserId: 'g2', girlNickname: '女2', squarePair: 1, createTime: '2026-01-08' },
      ],
      total: 2,
    })
  })

  async function mountSevenDay() {
    const mod = await import('./seven-day.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('应成功挂载并调用管理端 adminSevenDayCouples 加载配对名单', async () => {
    const w = await mountSevenDay()
    expect(mockSocialFeatureApi.adminSevenDayCouples).toHaveBeenCalledWith({ page: 1, pageSize: 20, batchNum: undefined })
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.total).toBe(2)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 失败应显示错误并清空列表', async () => {
    mockSocialFeatureApi.adminSevenDayCouples.mockRejectedValueOnce(new Error('fail'))
    const w = await mountSevenDay()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.tableData.length).toBe(0)
    expect(w.vm.total).toBe(0)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('handleFilter 应重置页码并携带批次过滤', async () => {
    const w = await mountSevenDay()
    vi.clearAllMocks()
    mockSocialFeatureApi.adminSevenDayCouples.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 4
    w.vm.batchNum = '20260101'
    await w.vm.handleFilter()
    await flushPromises()
    expect(w.vm.page).toBe(1)
    expect(mockSocialFeatureApi.adminSevenDayCouples).toHaveBeenCalledWith({ page: 1, pageSize: 20, batchNum: '20260101' })
    w.unmount()
  })
})
