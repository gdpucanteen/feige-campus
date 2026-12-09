/**
 * 我的举报结果页（M2）：状态/理由/裁决理由渲染、状态筛选、目标跳转只给真实页面。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    navigateTo: vi.fn(() => Promise.resolve({})),
    showToast: vi.fn(),
  },
  contentApi: {
    listMyReports: vi.fn(),
    createReportFeedbackTicket: vi.fn(),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/content', () => contentApi)

function report(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'rp-1',
    targetType: 'CONTENT',
    targetId: 'ct-1',
    reason: 'SPAM',
    detail: '广告引流',
    status: 'RESOLVED',
    createdAt: '2026-10-30T08:00:00Z',
    ...overrides,
  }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

type ReportsVm = {
  items: Array<Record<string, unknown>>
  filtered: Array<Record<string, unknown>>
  statusFilter: string
  state: string
  errorText: string
  switchStatus: (value: string) => void
  load: () => Promise<void>
  targetPathOf: (item: Record<string, unknown>) => string
  openTarget: (item: Record<string, unknown>) => void
  statusLabel: (status: string) => string
  reasonLabel: (reason: string) => string
}

describe('我的举报结果页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    contentApi.listMyReports.mockResolvedValue({
      items: [
        report({ id: 'rp-1', status: 'RESOLVED', decisionReason: '核实构成违规', decidedAt: '2026-10-31T08:00:00Z' }),
        report({ id: 'rp-2', targetType: 'COMMENT', targetId: 'cm-2', reason: 'HARASSMENT', status: 'RECEIVED' }),
        report({ id: 'rp-3', targetType: 'USER', targetId: 'u-3', reason: 'FRAUD', status: 'DISMISSED', decisionReason: '未发现欺诈' }),
      ],
      nextCursor: null,
      hasMore: false,
    })
  })

  it('渲染状态、理由与裁决理由；未裁决不编造结果', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVm
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('已成立')
    expect(wrapper.text()).toContain('已受理')
    expect(wrapper.text()).toContain('已驳回')
    expect(wrapper.text()).toContain('核实构成违规')
    expect(wrapper.text()).toContain('未发现欺诈')
    expect(vm.statusLabel('IN_REVIEW')).toBe('处理中')
    expect(vm.reasonLabel('PRIVACY_LEAK')).toBe('泄露隐私')
    wrapper.unmount()
  })

  it('状态筛选只收窄本页列表，不发新请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVm
    vm.switchStatus('RESOLVED')
    await flushPromises()
    expect(vm.filtered.map((item) => item.id)).toEqual(['rp-1'])
    expect(contentApi.listMyReports).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('目标跳转：内容/用户有真实页面，评论不给假入口', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVm
    expect(vm.targetPathOf(report({ targetType: 'CONTENT', targetId: 'ct-1' })))
      .toBe('/v2/pages/content-detail/index?id=ct-1')
    expect(vm.targetPathOf(report({ targetType: 'USER', targetId: 'u-3' })))
      .toBe('/v2/pages/user-profile/index?userId=u-3')
    expect(vm.targetPathOf(report({ targetType: 'COMMENT', targetId: 'cm-2' }))).toBe('')

    vm.openTarget(report({ targetType: 'CONTENT', targetId: 'ct-1' }))
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=ct-1' })
    vm.openTarget(report({ targetType: 'COMMENT', targetId: 'cm-2' }))
    expect(taro.navigateTo).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('加载失败：如实显示错误并可重试', async () => {
    contentApi.listMyReports.mockRejectedValueOnce(new Error('network down'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVm
    expect(vm.state).toBe('error')
    expect(vm.errorText).not.toBe('')

    contentApi.listMyReports.mockResolvedValueOnce({ items: [report()], nextCursor: null, hasMore: false })
    await vm.load()
    await flushPromises()
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })
})

/**
 * 覆盖率补齐（2026-11-12）：枚举全映射、空态、加载更多（追加去重/失败提示）、
 * 目标跳转的第三条腿（商品）与"跳不过去要说一声"。
 */
type ReportsVmFull = ReportsVm & {
  statusClass: (status: string) => string
  targetLabel: (type: string) => string
  hasMore: boolean
  loadingMore: boolean
  moreError: string
  loadMore: () => Promise<void>
}

describe('我的举报结果页 · 分支补齐', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('状态/理由/目标三套枚举逐值都有中文，不留空串', async () => {
    contentApi.listMyReports.mockResolvedValue({ items: [report()], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVmFull
    const statuses = ['RECEIVED', 'IN_REVIEW', 'RESOLVED', 'DISMISSED']
    for (const s of statuses) {
      expect(vm.statusLabel(s)).not.toBe('')
      expect(vm.statusClass(s)).toMatch(/^v2-reports__status--/)
    }
    const reasons = ['SPAM', 'HARASSMENT', 'FRAUD', 'PRIVACY_LEAK', 'ILLEGAL', 'OTHER']
    for (const r of reasons) expect(vm.reasonLabel(r)).not.toBe('')
    const targets = ['CONTENT', 'COMMENT', 'LISTING', 'COURSE', 'USER', 'DIRECT_MESSAGE']
    for (const tt of targets) expect(vm.targetLabel(tt)).not.toBe('')
    // 状态样式四档互不相同（避免退化成同一个底色）
    expect(new Set(statuses.map((s) => vm.statusClass(s))).size).toBe(4)
    wrapper.unmount()
  })

  it('目标跳转：商品走二手详情；课程没有页面就不摆假入口', async () => {
    contentApi.listMyReports.mockResolvedValue({ items: [report()], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVmFull
    expect(vm.targetPathOf(report({ targetType: 'LISTING', targetId: 'li-9' })))
      .toBe('/v2/pages-trade/secondhand-order/index?listingId=li-9')
    expect(vm.targetPathOf(report({ targetType: 'COURSE', targetId: 'co-9' }))).toBe('')
    vm.openTarget(report({ targetType: 'LISTING', targetId: 'li-9' }))
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/secondhand-order/index?listingId=li-9' })
    wrapper.unmount()
  })

  it('跳转失败：提示打不开，而不是静默什么都没发生', async () => {
    contentApi.listMyReports.mockResolvedValue({ items: [report()], nextCursor: null, hasMore: false })
    taro.navigateTo.mockRejectedValueOnce(new Error('route missing'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVmFull
    vm.openTarget(report({ targetType: 'USER', targetId: 'u-9' }))
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ icon: 'none' }))
    wrapper.unmount()
  })

  it('空态：一条举报都没有时给引导，不渲染列表', async () => {
    contentApi.listMyReports.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVmFull
    expect(vm.state).toBe('empty')
    expect(wrapper.text()).toContain('还没有举报记录')
    wrapper.unmount()
  })

  it('加载更多：按游标追加并去掉重复 id；到底后不再请求', async () => {
    contentApi.listMyReports
      .mockResolvedValueOnce({ items: [report({ id: 'rp-a' })], nextCursor: 'c1', hasMore: true })
      .mockResolvedValueOnce({
        items: [report({ id: 'rp-a' }), report({ id: 'rp-b', status: 'RECEIVED' })],
        nextCursor: null,
        hasMore: false,
      })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVmFull
    expect(vm.hasMore).toBe(true)
    await vm.loadMore()
    await flushPromises()
    expect(vm.items.map((item) => item.id)).toEqual(['rp-a', 'rp-b'])
    expect(contentApi.listMyReports).toHaveBeenLastCalledWith({ cursor: 'c1', limit: 20 })

    const calls = contentApi.listMyReports.mock.calls.length
    await vm.loadMore()
    expect(contentApi.listMyReports).toHaveBeenCalledTimes(calls)
    wrapper.unmount()
  })

  it('加载更多失败：底部持久错误行可点击重试，已有列表不被清空', async () => {
    contentApi.listMyReports
      .mockResolvedValueOnce({ items: [report({ id: 'rp-c' })], nextCursor: 'c1', hasMore: true })
      .mockRejectedValueOnce(new Error('flaky'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVmFull
    await vm.loadMore()
    await flushPromises()
    expect(vm.moreError).toBeTruthy()
    expect(vm.items.map((item) => item.id)).toEqual(['rp-c'])
    expect(vm.loadingMore).toBe(false)
    expect(wrapper.text()).toContain(vm.moreError)
    wrapper.unmount()
  })

  it('针对私信举报可创建客服工单并回显工单编号', async () => {
    contentApi.listMyReports.mockResolvedValue({ items: [report({ targetType: 'DIRECT_MESSAGE' })], nextCursor: null, hasMore: false })
    contentApi.createReportFeedbackTicket.mockResolvedValue({ feedbackId: 'fb-1', reportId: 'rp-1', state: 'OPEN', createdAt: '2026-12-09T00:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVmFull & { requestSupport: (item: Record<string, unknown>) => Promise<void>; supportTickets: Record<string, string> }
    await vm.requestSupport(vm.items[0])
    await flushPromises()
    expect(contentApi.createReportFeedbackTicket).toHaveBeenCalledWith('rp-1')
    expect(vm.supportTickets['rp-1']).toBe('fb-1')
    expect(wrapper.text()).toContain('fb-1')
    wrapper.unmount()
  })

  it('重复请求只允许一次飞行中的提交', async () => {
    contentApi.listMyReports.mockResolvedValue({ items: [report({ targetType: 'DIRECT_MESSAGE' })], nextCursor: null, hasMore: false })
    let resolveTicket: ((value: { feedbackId: string; reportId: string; state: string; createdAt: string }) => void) | undefined
    contentApi.createReportFeedbackTicket.mockReturnValue(new Promise((resolve) => { resolveTicket = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ReportsVmFull & { requestSupport: (item: Record<string, unknown>) => Promise<void>; supportingReportId: string }
    const first = vm.requestSupport(vm.items[0])
    await vm.requestSupport(vm.items[0])
    expect(contentApi.createReportFeedbackTicket).toHaveBeenCalledTimes(1)
    expect(vm.supportingReportId).toBe('rp-1')
    resolveTicket?.({ feedbackId: 'fb-1', reportId: 'rp-1', state: 'OPEN', createdAt: '2026-12-09T00:00:00Z' })
    await first
    wrapper.unmount()
  })
})
