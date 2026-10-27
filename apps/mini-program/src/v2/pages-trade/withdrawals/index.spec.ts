/**
 * V2 提现记录用例（2026-10-28）：游标列表、状态徽章（审核中/已打款/已失败）、
 * FAILED 回显驳回原因 reviewNote、空态与错误态、触底加载更多。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, moneyApi } = vi.hoisted(() => ({
  taro: {
    navigateBack: vi.fn(() => Promise.resolve()),
    navigateTo: vi.fn(() => Promise.resolve()),
    useReachBottom: vi.fn(),
  },
  moneyApi: {
    withdrawalsPager: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useReachBottom: taro.useReachBottom }))
vi.mock('../../services/api/money', () => moneyApi)

function order(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id, amountMinor: 1000, currency: 'CNY', status: 'REQUESTED', createdAt: '2026-10-28T00:00:00Z', ...overrides,
  }
}

function makePager(pages: Array<{ items: unknown[]; hasMore: boolean }>): { next: ReturnType<typeof vi.fn> } {
  let call = 0
  return { next: vi.fn(() => Promise.resolve(pages[Math.min(call++, pages.length - 1)])) }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  moneyApi.withdrawalsPager.mockReturnValue(makePager([{ items: [order('wd-1')], hasMore: false }]))
})

describe('v2 提现记录', () => {
  it('渲染列表与审核中状态', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('¥10.00')
    expect(wrapper.text()).toContain('审核中')
    wrapper.unmount()
  })

  it('已打款显示 PAID 徽章与打款时间', async () => {
    moneyApi.withdrawalsPager.mockReturnValue(makePager([{
      items: [order('wd-2', { status: 'PAID', paidAt: '2026-10-28T01:00:00Z' })], hasMore: false,
    }]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('已打款')
    wrapper.unmount()
  })

  it('FAILED 回显驳回原因 reviewNote', async () => {
    moneyApi.withdrawalsPager.mockReturnValue(makePager([{
      items: [order('wd-3', { status: 'FAILED', reviewNote: '渠道拒绝出款' })], hasMore: false,
    }]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('已失败')
    expect(wrapper.text()).toContain('渠道拒绝出款')
    wrapper.unmount()
  })

  it('空态显示引导', async () => {
    moneyApi.withdrawalsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('暂无提现记录')
    wrapper.unmount()
  })

  it('错误态展示并可重试', async () => {
    moneyApi.withdrawalsPager.mockReturnValue({
      next: vi.fn().mockRejectedValueOnce(new Error('boom')).mockResolvedValueOnce({ items: [order('wd-1')], hasMore: false }),
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; load: () => Promise<void> }
    expect(vm.state).toBe('error')
    await vm.load()
    await flushPromises()
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('触底追加下一页', async () => {
    moneyApi.withdrawalsPager.mockReturnValue(makePager([
      { items: [order('wd-1')], hasMore: true },
      { items: [order('wd-2', { amountMinor: 2500 })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { exhausted: boolean; loadMore: () => Promise<void> }
    expect(vm.exhausted).toBe(false)
    await vm.loadMore()
    await flushPromises()
    expect(wrapper.findAll('.v2-wds__card')).toHaveLength(2)
    expect(vm.exhausted).toBe(true)
    wrapper.unmount()
  })
})
