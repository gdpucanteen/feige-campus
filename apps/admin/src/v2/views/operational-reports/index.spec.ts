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
  listPublicSecondhandCategories: vi.fn(),
}
vi.mock('../../api/admin', () => api)
vi.mock('../../api/secondhandCampuses', () => ({
  getSecondhandCampuses: vi.fn(async () => ({ version: 3,
    campuses: [{ id: 'campus-a', name: '旧校区', enabled: false }] })),
}))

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
    api.listPublicSecondhandCategories.mockResolvedValue({ items: [{ code: 'BOOKS', name: '图书' }] })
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

  it('allSettled 的拒绝必须上屏：overviewError/retentionError 渲染在表格上方，不再伪装成"暂无数据"', async () => {
    api.statsOverview.mockRejectedValueOnce(new Error('overview down'))
    api.statsRetention.mockRejectedValueOnce(new Error('retention down'))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      overview: unknown
      retention: unknown
      overviewError: string
      retentionError: string
      reloadAll: () => Promise<void>
    }
    expect(vm.overview).toBeNull()
    expect(vm.retention).toBeNull()
    expect(vm.overviewError).toContain('overview down')
    expect(vm.retentionError).toContain('retention down')
    const text = wrapper.text()
    expect(text).toContain('overview down')
    expect(text).toContain('retention down')

    // 下一次全成功：错误条必须清掉，不该留着上一轮的失败
    await vm.reloadAll()
    await flushPromises()
    expect(vm.overviewError).toBe('')
    expect(vm.retentionError).toBe('')
    expect(wrapper.text()).not.toContain('overview down')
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

  it('交易报表分别列出线下登记和赠送完成，并按原 UTC 日导出', async () => {
    const date = '2026-12-03'
    api.statsOverview.mockResolvedValueOnce({
      from: '2026-12-02T00:00:00Z',
      generatedAt: '2026-12-04T00:00:00Z',
      series: [{ date, secondhandOrderCount: 3, secondhandGmvAmountMinor: 10200,
        secondhandGiftOrderCompletedCount: 2, secondhandOfflineSoldListingCount: 4 }],
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { exportTradeCsv: () => void }
    const capture = vi.fn<(blob: Blob) => string>().mockReturnValue('blob:trade-test')
    vi.stubGlobal('URL', Object.assign(class extends URL {}, { createObjectURL: capture, revokeObjectURL: vi.fn() }))
    const download = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
    try {
      expect(wrapper.get('[data-test="offline-sold-total"]').text()).toContain('4')
      expect(wrapper.get('[data-test="gift-completed-total"]').text()).toContain('2')
      vm.exportTradeCsv()
      const blob = capture.mock.calls[0][0]
      const csv = await new Promise<string>((resolve, reject) => {
        const reader = new FileReader()
        reader.onload = () => resolve(String(reader.result))
        reader.onerror = reject
        reader.readAsText(blob)
      })
      expect(csv).toContain('secondhandGiftOrderCompletedCount,secondhandOfflineSoldListingCount')
      expect(csv).toContain(date + ',0,0,3,10200,2,4')
      expect(csv).toContain('2026-12-02,0,0,0,0,0,0')
      expect(csv).not.toContain('2026-12-04')
    } finally {
      download.mockRestore()
      vi.unstubAllGlobals()
      wrapper.unmount()
    }
  })

  it('旧服务端缺线下统计时显示暂无数据，已确认的零保留为 0', async () => {
    const from = '2026-12-03T00:00:00Z'
    const generatedAt = '2026-12-04T00:00:00Z'
    const point = { date: '2026-12-03', secondhandGiftOrderCompletedCount: 0 }
    api.statsOverview
      .mockResolvedValueOnce({ from, generatedAt, series: [point] })
      .mockResolvedValueOnce({ from, generatedAt, series: [{ ...point, secondhandOfflineSoldListingCount: 0 }] })
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.find('[data-test="offline-sold-total"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="gift-completed-total"]').text()).toBe('0')
    await (wrapper.vm as unknown as { reloadAll: () => Promise<void> }).reloadAll()
    expect(wrapper.get('[data-test="offline-sold-total"]').text()).toBe('0')
    wrapper.unmount()
  })

  it('七天售出率使用观察满七天的商品作分母，成熟样本为空时显示暂无样本', async () => {
    const secondhandEfficiency = {
      version: 1,
      asOf: '2026-12-04T00:00:00Z',
      matureListingCount: 10,
      immatureListingCount: 2,
      soldWithinSevenDaysCount: 3,
      completedListingCount: 4,
      medianCompletionSeconds: 129600,
      fullyRefundedOrderCount: 1,
    }
    api.statsOverview
      .mockResolvedValueOnce({ secondhandEfficiency })
      .mockResolvedValueOnce({ secondhandEfficiency: { ...secondhandEfficiency, matureListingCount: 0,
        soldWithinSevenDaysCount: 0, completedListingCount: 0, medianCompletionSeconds: undefined } })
    const wrapper = await mountPage()
    await flushPromises()
    expect(api.statsOverview.mock.calls[0][0]).toMatchObject({ includeSecondhandEfficiency: true })
    expect(wrapper.get('[data-test="secondhand-sell-through"]').text()).toContain('30%')
    expect(wrapper.get('[data-test="secondhand-median-completion"]').text()).toContain('36')
    await (wrapper.vm as unknown as { reloadAll: () => Promise<void> }).reloadAll()
    expect(wrapper.get('[data-test="secondhand-sell-through"]').text()).toContain('暂无样本')
    expect(wrapper.get('[data-test="secondhand-median-completion"]').text()).toContain('暂无样本')
    wrapper.unmount()
  })

  it('类目和发布时声明的交付方式只筛成交效率，清空后可恢复全部样本', async () => {
    const efficiency = {
      version: 2, asOf: '2026-12-04T00:00:00Z', matureListingCount: 10, immatureListingCount: 2,
      soldWithinSevenDaysCount: 3, completedListingCount: 4, medianCompletionSeconds: 129600,
      fullyRefundedOrderCount: 1,
    }
    api.statsOverview.mockResolvedValueOnce({ secondhandEfficiency: efficiency })
      .mockResolvedValueOnce({ secondhandEfficiency: { ...efficiency, category: 'BOOKS', tradeMode: 'F2F',
        matureListingCount: 2, soldWithinSevenDaysCount: 1 } })
      .mockResolvedValueOnce({ secondhandEfficiency: efficiency })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { draftCategory?: string; draftTradeMode?: 'F2F' }
    vm.draftCategory = 'BOOKS'
    vm.draftTradeMode = 'F2F'
    await wrapper.get('[data-test="apply-efficiency-filters"]').trigger('click')
    await flushPromises()
    expect(api.statsOverview).toHaveBeenLastCalledWith(expect.objectContaining({
      includeSecondhandEfficiency: true, secondhandCategory: 'BOOKS', secondhandTradeMode: 'F2F',
    }))
    expect(api.statsRetention).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-test="secondhand-sell-through"]').text()).toContain('50%')
    vm.draftCategory = undefined
    vm.draftTradeMode = undefined
    await wrapper.get('[data-test="apply-efficiency-filters"]').trigger('click')
    await flushPromises()
    const request = api.statsOverview.mock.calls.at(-1)?.[0]
    expect(request).not.toHaveProperty('secondhandCategory')
    expect(request).not.toHaveProperty('secondhandTradeMode')
    expect(wrapper.get('[data-test="secondhand-sell-through"]').text()).toContain('30%')
    wrapper.unmount()
  })

  it('校区筛选同时约束两个二手报表块，并允许统计已停用校区', async () => {
    const efficiency = {
      version: 2, asOf: '2026-12-04T00:00:00Z', matureListingCount: 10, immatureListingCount: 0,
      soldWithinSevenDaysCount: 3, completedListingCount: 4, fullyRefundedOrderCount: 1,
    }
    const completions = { asOf: efficiency.asOf, groups: [{ deliveryMode: 'IN_PERSON', paymentChannel: 'NO_PAYMENT',
      paidOrderCount: 0, giftOrderCount: 1, fullyRefundedOrderCount: 0 }] }
    api.statsOverview.mockResolvedValueOnce({ secondhandEfficiency: efficiency, secondhandCompletions: completions })
      .mockResolvedValueOnce({
        secondhandEfficiency: { ...efficiency, campusId: 'campus-a' },
        secondhandCompletions: { ...completions, campusId: 'campus-a' },
      })
      .mockResolvedValueOnce({ secondhandEfficiency: efficiency, secondhandCompletions: completions })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { draftCampusId?: string }
    vm.draftCampusId = 'campus-a'
    await wrapper.get('[data-test="apply-efficiency-filters"]').trigger('click')
    await flushPromises()
    expect(api.statsOverview).toHaveBeenLastCalledWith(expect.objectContaining({ campusId: 'campus-a',
      includeSecondhandEfficiency: true, includeSecondhandCompletions: true }))
    expect(wrapper.text().match(/当前校区：旧校区/g)).toHaveLength(2)

    const capture = vi.fn<(blob: Blob) => string>().mockReturnValue('blob:completions')
    vi.stubGlobal('URL', Object.assign(class extends URL {}, { createObjectURL: capture, revokeObjectURL: vi.fn() }))
    const download = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
    try {
      await wrapper.get('[data-test="export-completions-csv"]').trigger('click')
      const csv = await new Promise<string>((resolve, reject) => {
        const reader = new FileReader()
        reader.onload = () => resolve(String(reader.result))
        reader.onerror = reject
        reader.readAsText(capture.mock.calls[0][0])
      })
      expect(csv).toContain('testOrderCount,campusId')
      expect(csv).toContain('IN_PERSON,NO_PAYMENT,0,1,0,,campus-a')
    } finally {
      download.mockRestore()
      vi.unstubAllGlobals()
    }

    vm.draftCampusId = undefined
    await wrapper.get('[data-test="apply-efficiency-filters"]').trigger('click')
    await flushPromises()
    expect(api.statsOverview.mock.lastCall?.[0]).not.toHaveProperty('campusId')
    wrapper.unmount()
  })

  it('已完成订单按实际交付与到账渠道联合筛选，并单独列出赠送和未识别渠道', async () => {
    api.statsOverview.mockResolvedValueOnce({
      secondhandCompletions: {
        asOf: '2026-12-04T00:00:00Z',
        groups: [
          { deliveryMode: 'ERRAND', paymentChannel: 'WECHAT', paidOrderCount: 4, giftOrderCount: 0,
            fullyRefundedOrderCount: 1 },
          { deliveryMode: 'IN_PERSON', paymentChannel: 'UNKNOWN', paidOrderCount: 2, giftOrderCount: 0,
            fullyRefundedOrderCount: 0 },
          { deliveryMode: 'IN_PERSON', paymentChannel: 'NO_PAYMENT', paidOrderCount: 0, giftOrderCount: 3,
            fullyRefundedOrderCount: 0 },
        ],
      },
    })
    const wrapper = await mountPage()
    await flushPromises()
    expect(api.statsOverview.mock.calls[0][0]).toMatchObject({ includeSecondhandCompletions: true })
    const table = wrapper.get('[data-test="secondhand-completion-groups"]')
    expect(table.findAll('tbody tr')).toHaveLength(3)
    expect(table.text()).toContain('未识别')
    expect(table.text()).toContain('无需付款')
    await wrapper.get('[data-test="completion-delivery-mode"]').setValue('ERRAND')
    await wrapper.get('[data-test="completion-payment-channel"]').setValue('WECHAT')
    expect(table.findAll('tbody tr')).toHaveLength(1)
    expect(table.get('tbody tr').text()).toContain('微信')
    expect(api.statsOverview).toHaveBeenCalledTimes(1)
    await wrapper.get('[data-test="completion-payment-channel"]').setValue('UNKNOWN')
    expect(wrapper.find('[data-test="secondhand-completion-groups"] tbody tr').exists()).toBe(false)
    expect(wrapper.get('[data-test="secondhand-completion-empty"]').text()).toContain('暂无')
    wrapper.unmount()
  })

  it('已完成订单独立提供测试订单数，旧响应不显示虚构的测试数', async () => {
    const groups = [
      { deliveryMode: 'ERRAND', paymentChannel: 'WECHAT', paidOrderCount: 1, giftOrderCount: 0,
        fullyRefundedOrderCount: 0, testOrderCount: 2 },
    ]
    const asOf = '2026-12-04T00:00:00Z'
    api.statsOverview.mockResolvedValueOnce({ secondhandCompletions: { asOf, groups } })
      .mockResolvedValueOnce({ secondhandCompletions: { asOf, groups: groups.map(row => ({ ...row,
        testOrderCount: undefined })) } })
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.get('[data-test="test-order-count"]').text()).toBe('2')
    await (wrapper.vm as unknown as { reloadAll: () => Promise<void> }).reloadAll()
    expect(wrapper.find('[data-test="test-order-count"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('导出已完成订单的当前分组与截点，旧响应的测试订单数留空', async () => {
    const from = '2026-12-01T00:00:00Z'
    const asOf = '2026-12-04T00:00:00Z'
    api.statsOverview.mockResolvedValueOnce({
      from,
      secondhandCompletions: { asOf, groups: [
        { deliveryMode: 'ERRAND', paymentChannel: 'WECHAT', paidOrderCount: 1, giftOrderCount: 0,
          fullyRefundedOrderCount: 1, testOrderCount: 2 },
        { deliveryMode: 'IN_PERSON', paymentChannel: 'NO_PAYMENT', paidOrderCount: 0, giftOrderCount: 3,
          fullyRefundedOrderCount: 0 },
      ] },
    })
    const wrapper = await mountPage()
    await flushPromises()
    const capture = vi.fn<(blob: Blob) => string>().mockReturnValue('blob:completions')
    vi.stubGlobal('URL', Object.assign(class extends URL {}, { createObjectURL: capture, revokeObjectURL: vi.fn() }))
    const download = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
    const readCsv = (blob: Blob) => new Promise<string>((resolve, reject) => {
      const reader = new FileReader()
      reader.onload = () => resolve(String(reader.result))
      reader.onerror = reject
      reader.readAsText(blob)
    })
    try {
      const button = wrapper.get('[data-test="export-completions-csv"]')
      await button.trigger('click')
      const all = await readCsv(capture.mock.calls[0][0])
      expect(all).toContain('from,asOf,deliveryMode,paymentChannel,paidOrderCount,giftOrderCount,fullyRefundedOrderCount,testOrderCount')
      expect(all.split('\n')).toContain(`${from},${asOf},IN_PERSON,NO_PAYMENT,0,3,0,`)
      await wrapper.get('[data-test="completion-delivery-mode"]').setValue('ERRAND')
      await button.trigger('click')
      const filtered = await readCsv(capture.mock.calls[1][0])
      expect(filtered).toContain(`${from},${asOf},ERRAND,WECHAT,1,0,1,2`)
      expect(filtered).not.toContain('NO_PAYMENT')
      await wrapper.get('[data-test="completion-payment-channel"]').setValue('NO_PAYMENT')
      expect(button.attributes()).toHaveProperty('disabled')
      expect(api.statsOverview).toHaveBeenCalledTimes(1)
    } finally {
      download.mockRestore()
      vi.unstubAllGlobals()
      wrapper.unmount()
    }
  })
})
