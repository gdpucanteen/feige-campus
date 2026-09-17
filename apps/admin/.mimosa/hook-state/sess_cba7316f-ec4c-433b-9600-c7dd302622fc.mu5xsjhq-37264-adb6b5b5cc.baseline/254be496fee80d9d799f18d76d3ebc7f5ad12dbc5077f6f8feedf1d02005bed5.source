import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockAdminApi = {
  getDashboardStats: vi.fn(),
  getDashboardTrend: vi.fn(),
  getPlateDistribution: vi.fn(),
  getContents: vi.fn(),
}
const mockMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }

vi.mock('@/api', () => ({ adminApi: mockAdminApi }))
vi.mock('element-plus', () => ({ ElMessage: mockMessage }))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }))
vi.mock('vue-echarts', () => ({ default: { template: '<div class="v-chart" />' } }))
vi.mock('echarts/core', () => ({ use: vi.fn() }))
vi.mock('echarts/renderers', () => ({ CanvasRenderer: {} }))
vi.mock('echarts/charts', () => ({ LineChart: {}, PieChart: {} }))
vi.mock('echarts/components', () => ({ GridComponent: {}, TooltipComponent: {}, LegendComponent: {} }))

const stats = { dau: 12, todayPosts: 4, todayComments: 7, todayRevenue: '18.50' }
const trend = { dates: ['2026-09-01'], posts: [2], comments: [3], newUsers: [1] }
const distribution = [{ plateId: 'p1', plateName: 'General', count: 9 }]

describe('dashboard page', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAdminApi.getDashboardStats.mockResolvedValue(stats)
    mockAdminApi.getDashboardTrend.mockResolvedValue(trend)
    mockAdminApi.getPlateDistribution.mockResolvedValue(distribution)
    mockAdminApi.getContents.mockResolvedValue({ list: [{ title: 'Post', contentState: 0 }] })
    vi.stubGlobal('URL', { ...URL, createObjectURL: vi.fn(() => 'blob:test'), revokeObjectURL: vi.fn() })
  })

  afterEach(() => vi.unstubAllGlobals())

  async function mountDashboard() {
    const mod = await import('./index.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return wrapper
  }

  it('loads all dashboard datasets and latest posts', async () => {
    const wrapper = await mountDashboard()
    expect(mockAdminApi.getDashboardStats).toHaveBeenCalledWith()
    expect(mockAdminApi.getDashboardTrend).toHaveBeenCalledWith(7)
    expect(mockAdminApi.getPlateDistribution).toHaveBeenCalledWith()
    expect(mockAdminApi.getContents).toHaveBeenCalledWith({ page: 1, pageSize: 5 })
    expect(wrapper.vm.statsData).toEqual(stats)
    expect(wrapper.vm.latestContents).toHaveLength(1)
    expect(wrapper.vm.dashboardLoading).toBe(false)
    wrapper.unmount()
  })

  it('shows the error result when every dashboard request fails', async () => {
    mockAdminApi.getDashboardStats.mockRejectedValue(new Error('stats'))
    mockAdminApi.getDashboardTrend.mockRejectedValue(new Error('trend'))
    mockAdminApi.getPlateDistribution.mockRejectedValue(new Error('dist'))
    const wrapper = await mountDashboard()
    expect(wrapper.vm.dashboardError).toBe('admin.dashboard.networkError')
    expect(mockAdminApi.getContents).not.toHaveBeenCalled()
    expect(wrapper.vm.dashboardLoading).toBe(false)
    wrapper.unmount()
  })

  it('keeps partial results and tolerates latest-post failure', async () => {
    mockAdminApi.getDashboardTrend.mockRejectedValue(new Error('trend'))
    mockAdminApi.getContents.mockRejectedValue(new Error('contents'))
    const wrapper = await mountDashboard()
    expect(wrapper.vm.dashboardError).toBe(null)
    expect(wrapper.vm.statsData).toEqual(stats)
    expect(wrapper.vm.trendData).toEqual({ dates: [], posts: [], comments: [], newUsers: [] })
    expect(wrapper.vm.dashboardLoading).toBe(false)
    wrapper.unmount()
  })

  it('handles date filtering with empty, valid, and failed responses', async () => {
    const wrapper = await mountDashboard()
    await wrapper.vm.handleDateChange(null)
    expect(mockAdminApi.getDashboardStats).toHaveBeenCalledTimes(1)

    mockAdminApi.getDashboardStats.mockResolvedValueOnce({})
    await wrapper.vm.handleDateChange(['2026-09-01', '2026-09-05'])
    expect(mockMessage.warning).toHaveBeenCalled()

    mockAdminApi.getDashboardStats.mockResolvedValueOnce({ dau: 99 })
    await wrapper.vm.handleDateChange(['2026-09-01', '2026-09-05'])
    expect(wrapper.vm.statsData).toEqual({ dau: 99 })

    mockAdminApi.getDashboardStats.mockRejectedValueOnce(new Error('date'))
    await wrapper.vm.handleDateChange(['2026-09-01', '2026-09-05'])
    expect(mockMessage.error).toHaveBeenCalledWith('admin.dashboard.loadByDateFailed')
    wrapper.unmount()
  })

  it('exports a CSV and revokes its object URL after the delay', async () => {
    vi.useFakeTimers()
    const click = vi.fn()
    const wrapper = await mountDashboard()
    const originalCreateElement = document.createElement.bind(document)
    const createElementSpy = vi.spyOn(document, 'createElement').mockImplementation((tagName: string, options?: ElementCreationOptions) => {
      if (tagName.toLowerCase() === 'a') return { href: '', download: '', click } as unknown as HTMLAnchorElement
      return originalCreateElement(tagName, options)
    })
    wrapper.vm.handleExport()
    expect(click).toHaveBeenCalled()
    expect(mockMessage.success).toHaveBeenCalledWith('admin.dashboard.exportSuccess')
    vi.advanceTimersByTime(10000)
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:test')
    createElementSpy.mockRestore()
    vi.useRealTimers()
    wrapper.unmount()
  })

  it('maps content states and provides chart fallback data', async () => {
    mockAdminApi.getDashboardTrend.mockResolvedValue({ dates: [], posts: [], comments: [], newUsers: [] })
    mockAdminApi.getPlateDistribution.mockResolvedValue([])
    const wrapper = await mountDashboard()
    expect(wrapper.vm.stateTagType(0)).toBe('success')
    expect(wrapper.vm.stateTagType(99)).toBe('info')
    expect(wrapper.vm.stateText(0)).toBe('admin.dashboard.stateNormal')
    expect(wrapper.vm.stateText(99)).toBe('admin.dashboard.stateUnknown')
    expect(wrapper.vm.trendOption.series[0].data).toEqual([0, 0, 0, 0, 0, 0, 0])
    expect(wrapper.vm.pieOption.series[0].data).toEqual([{ value: 0, name: 'admin.dashboard.noData' }])
    wrapper.unmount()
  })
})
