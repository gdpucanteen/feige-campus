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
