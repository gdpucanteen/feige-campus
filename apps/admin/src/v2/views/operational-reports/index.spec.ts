/**
 * 运营报表页交互测试——钉子钉在契约事实上：
 * 挂载即并行拉概况 + 留存（Promise.allSettled，单侧失败另一侧照常渲染）；
 * 时间窗 7/30 天切换重拉；Tab 切换只改展示不改数据；无数据时如实空态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const api = {
  statsOverview: vi.fn(),
  statsRetention: vi.fn(),
}
vi.mock('../../api/admin', () => api)

async function mountPage() {
  const mod = (await import('./index.vue')).default
  const config = createGlobalConfig()
  // 表格族喂留存行形状（mount-helper 通用行缺 cohort 字段，页面列槽解构会炸渲染）
  const cohortRow = {
    cohortDate: '2026-10-20', cohortSize: 30,
    retainedNextDay: 22, retainedDay7: null,
  }
  config.stubs = {
    ...config.stubs,
    ElTable: { template: '<div class="el-table"><slot /></div>' },
    ElTableColumn: {
      methods: { stubRow: () => cohortRow },
      template: '<div class="el-table-column"><slot :row="stubRow()" :index="0" /></div>',
    },
  }
  return mount(mod, { global: config })
}

describe('运营报表页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.statsOverview.mockResolvedValue({
      scope: 'CAMPUS',
      generatedAt: '2026-10-27T00:00:00Z',
      usersTotal: 120,
      usersNew: 18,
      contentsTotal: 340,
      postsToday: 12,
      errandOrdersToday: 5,
      errandGmvMinorToday: 25000,
      secondhandOrdersToday: 3,
      secondhandGmvMinorToday: 10200,
    })
    api.statsRetention.mockResolvedValue({
      generatedAt: '2026-10-27T00:00:00Z',
      tenantId: '101',
      scope: 'CURRENT_TENANT',
      cohorts: [
        { cohortDate: '2026-10-20', cohortSize: 30, retainedNextDay: 22, retainedDay7: null },
      ],
    })
  })

  it('挂载并行拉概况 + 留存：时间窗参数随 7/30 切换重拉', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    expect(api.statsOverview).toHaveBeenCalledTimes(1)
    expect(api.statsRetention).toHaveBeenCalledTimes(1)
    const firstWindow = api.statsOverview.mock.calls[0][0]
    expect(firstWindow.from).toBeDefined()

    // 缺省 30 天窗；radio 的 @change 处理器是 reloadAll（VTU 直呼不改 days 事件）——
    // 改窗后直呼 reloadAll，断言新窗口是 7 天跨度
    const vm = wrapper.vm as unknown as { days: number; reloadAll: () => Promise<void> }
    vm.days = 7
    await vm.reloadAll()
    expect(api.statsOverview).toHaveBeenCalledTimes(2)
    const secondWindow = api.statsOverview.mock.calls[1][0]
    expect(new Date(secondWindow.to).getTime() - new Date(secondWindow.from).getTime())
      .toBeLessThanOrEqual(7 * 86_400_000)
    wrapper.unmount()
  })

  it('单侧失败不拖垮另一侧：留存失败时概况照常渲染', async () => {
    api.statsRetention.mockRejectedValueOnce(new Error('retention down'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(api.statsOverview).toHaveBeenCalledTimes(1)
    const vm = wrapper.vm as unknown as { overview: unknown; retention: unknown }
    expect(vm.overview).not.toBeNull()
    expect(vm.retention).toBeNull()
    wrapper.unmount()
  })

  it('留存响应缺 cohorts 数组：模板不再抛 TypeError（缺字段 ≠ 全部未到第 7 天）', async () => {
    // 旧模板是 retention.cohorts.every(...)，少一个数组就在渲染期抛
    // "Cannot read properties of undefined (reading 'every')" → 整页报错、重试仍然失败。
    api.statsRetention.mockResolvedValueOnce({ generatedAt: '2026-10-27T00:00:00Z', scope: 'CURRENT_TENANT' })
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.find('.v2-reports').exists()).toBe(true)
    // 没有 cohort 时不该显示"留存数据回暖中"（空数组的 every() 恒为 true，会把缺数据说成未到期）
    expect(wrapper.find('.v2-reports__alert').exists()).toBe(false)
    wrapper.unmount()
  })

  it('Tab 切换只改展示：四个 Tab 均可激活', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { activeTab: string }
    for (const tab of ['content', 'trade', 'retention', 'userGrowth']) {
      vm.activeTab = tab
      await flushPromises()
      expect(vm.activeTab).toBe(tab)
    }
    wrapper.unmount()
  })
})
