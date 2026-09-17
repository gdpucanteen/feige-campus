/**
 * Data 视图组件深度测试
 * 覆盖 analysis.vue 和 monitor.vue 的数据加载、交互、错误处理
 * 不依赖 monitor-views.spec.ts（那是更细粒度的单元测试）
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ── Mock API ──
const mockGetDashboardStats = vi.fn()
const mockGetDashboardTrend = vi.fn()
const mockGetSystemMonitor = vi.fn()
const mockGetAITokenStats = vi.fn()

vi.mock('@/api', () => ({
  adminApi: {
    getDashboardStats: mockGetDashboardStats,
    getDashboardTrend: mockGetDashboardTrend,
    getSystemMonitor: mockGetSystemMonitor,
    getAITokenStats: mockGetAITokenStats,
  },
  configApi: { get: vi.fn().mockResolvedValue({}), save: vi.fn().mockResolvedValue({}) },
  ossApi: { uploadImage: vi.fn().mockResolvedValue('https://cdn.test/img.png') },
}))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') },
}))
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: '' }, query: {} }),
  useRouter: () => ({ push: vi.fn() }),
  RouterView: { template: '<div class="router-view" />' },
}))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s, locale: { value: 'zh-CN' } }) }))
vi.mock('@/stores', () => ({
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn(), sidebarCollapsed: false, toggleSidebar: vi.fn(), fontSize: 14 }),
  useAuthStore: () => ({ isLoggedIn: true, role: 'admin', schoolId: 1, username: 'admin', logout: vi.fn(), avatar: '' }),
}))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('echarts', () => ({
  default: { init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) },
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
}))
vi.mock('echarts/core', () => ({ use: vi.fn(), default: { use: vi.fn() } }))
vi.mock('echarts/renderers', () => ({ CanvasRenderer: {} }))
vi.mock('echarts/charts', () => ({ LineChart: {}, PieChart: {}, BarChart: {} }))
vi.mock('echarts/components', () => ({ GridComponent: {}, TooltipComponent: {}, LegendComponent: {} }))
vi.mock('vue-echarts', () => ({ default: defineComponent({ name: 'VChart', template: '<div class="v-chart" />' }) }))
vi.mock('@feige/ui', () => ({ ErrorBoundary: { template: '<div class="error-boundary"><slot /></div>' } }))
vi.mock('@feige/i18n', () => ({ default: { global: { locale: { value: 'zh-CN' } } }, initLocaleModules: vi.fn().mockResolvedValue(undefined), syncLocaleToBackend: vi.fn() }))
vi.mock('element-plus/es/locale/lang/zh-cn', () => ({ default: { name: 'zh-cn' } }))
vi.mock('element-plus/es/locale/lang/zh-tw', () => ({ default: { name: 'zh-tw' } }))
vi.mock('element-plus/es/locale/lang/en', () => ({ default: { name: 'en' } }))
vi.mock('element-plus/es/locale/lang/ja', () => ({ default: { name: 'ja' } }))

describe('data/analysis.vue 深度测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockGetDashboardStats.mockResolvedValue({ totalUsers: 100, totalContents: 500, totalComments: 1000, todayNewUsers: 10 })
    mockGetDashboardTrend.mockResolvedValue({
      dates: ['2026-01-01', '2026-01-02'],
      posts: [5, 8],
      comments: [10, 15],
      newUsers: [2, 3],
    })
  })

  async function mountAnalysis() {
    const mod = await import('./analysis.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('onMounted 应加载统计数据和趋势数据', async () => {
    const w = await mountAnalysis()
    expect(mockGetDashboardStats).toHaveBeenCalled()
    expect(mockGetDashboardTrend).toHaveBeenCalledWith(7)
    expect(w.vm.stats.totalUsers).toBe(100)
    expect(w.vm.stats.totalContents).toBe(500)
    expect(w.vm.stats.totalComments).toBe(1000)
    expect(w.vm.stats.todayNewUsers).toBe(10)
    w.unmount()
  })

  it('趋势数据应正确加载到 trend 对象', async () => {
    const w = await mountAnalysis()
    expect(w.vm.trend.dates).toEqual(['2026-01-01', '2026-01-02'])
    expect(w.vm.trend.posts).toEqual([5, 8])
    expect(w.vm.trend.newUsers).toEqual([2, 3])
    w.unmount()
  })

  it('切换天数应重新加载趋势数据', async () => {
    const w = await mountAnalysis()
    mockGetDashboardTrend.mockClear()
    w.vm.days = 30
    w.vm.loadData()
    await flushPromises()
    expect(mockGetDashboardTrend).toHaveBeenCalledWith(30)
    w.unmount()
  })

  it('loadData 失败应显示错误消息', async () => {
    mockGetDashboardStats.mockRejectedValueOnce(new Error('network'))
    const w = await mountAnalysis()
    expect(mockElMessage.error).toHaveBeenCalledWith('数据加载失败')
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('computed 图表配置应正确生成', async () => {
    const w = await mountAnalysis()
    expect(w.vm.userOption.series[0].data).toEqual([2, 3])
    expect(w.vm.contentOption.series[0].data).toEqual([5, 8])
    expect(w.vm.commentOption.series[0].data).toEqual([10, 15])
    expect(w.vm.compareOption.series).toHaveLength(3)
    w.unmount()
  })
})

describe('data/monitor.vue 基本挂载测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockGetSystemMonitor.mockResolvedValue({
      cpuUsage: 30,
      memUsage: 50,
      diskUsage: 70,
      onlineUsers: 42,
    })
    mockGetAITokenStats.mockResolvedValue({
      totalUsers: 100,
      todayConsumed: 500,
      todayRecharged: 1000,
      totalTokens: 50000,
    })
  })

  it('应成功挂载并加载监控数据', async () => {
    const mod = await import('./monitor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockGetSystemMonitor).toHaveBeenCalled()
    expect(mockGetAITokenStats).toHaveBeenCalled()
    expect(w.vm.monitor.cpuUsage).toBe(30)
    expect(w.vm.monitor.onlineUsers).toBe(42)
    expect(w.vm.aiStats.totalTokens).toBe(50000)
    w.unmount()
  })
})
