/**
 * 积分兑换商城小程序页（V135）。
 *
 * 钉的事实：
 * ① 缺席≠0：契约用 stockRemaining 字段缺席表达"不限量"，页面必须说"不限库存"而不是"剩 0 件"；
 * ② 按钮态与服务端裁决同源：积分不足 / 已兑满 / 已兑完三种都不能发请求，而且 DOM 上真的 disabled；
 * ③ 幂等重放不重复记账：replayed=true 时不能把同一张凭证插两遍，也不许弹"兑换成功"；
 * ④ 补拉失败不许把"已成功的兑换"报成"兑换失败"；
 * ⑤ 连点只发一次（busy 先置位再 await）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, growthApi, pullDown } = vi.hoisted(() => ({
  taro: {
    showToast: vi.fn(),
    showModal: vi.fn(),
    stopPullDownRefresh: vi.fn(),
    navigateTo: vi.fn(),
  },
  growthApi: {
    getRewardCatalog: vi.fn(),
    getMyRewardRedemptions: vi.fn(),
    redeemReward: vi.fn(),
  },
  pullDown: { handlers: [] as Array<() => void> },
}))

vi.mock('@tarojs/taro', () => ({
  default: taro,
  usePullDownRefresh: vi.fn((handler: () => void) => { pullDown.handlers.push(handler) }),
}))
vi.mock('../../services/api/growth', () => growthApi)

function entry(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    code: 'MUG', name: '食堂马克杯', costPoints: 400, stockRemaining: 6, perAccountLimit: 3,
    usedByMe: 1, affordable: true, ...overrides,
  }
}

function ticket(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: '0198aa11-0000-7000-8000-000000000001', rewardCode: 'MUG', rewardName: '食堂马克杯',
    costPoints: 400, claimCode: 'ABCDEFGH', state: 'REDEEMED', createdAt: '2026-10-31T08:00:00Z',
    ...overrides,
  }
}

function catalog(rewards: Record<string, unknown>[], availablePoints = 1280) {
  return { availablePoints, rewards }
}

function mine(items: Record<string, unknown>[], nextCursor: string | null = null, hasMore = false) {
  return { items, nextCursor, hasMore }
}

type Vm = {
  phase: string
  catalog: Array<Record<string, unknown>>
  availablePoints: number
  redemptions: Array<Record<string, unknown>>
  busy: string
  hasMore: boolean
  loadingMore: boolean
  canRedeem: (item: Record<string, unknown>) => boolean
  stockText: (item: Record<string, unknown>) => string
  ctaLabel: (item: Record<string, unknown>) => string
  windowText: (item: Record<string, unknown>) => string
  stateLabel: (state: string) => string
  load: () => Promise<void>
  loadMore: () => Promise<void>
  redeem: (item: Record<string, unknown>) => Promise<void>
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

function vmOf(wrapper: VueWrapper<unknown>): Vm {
  return wrapper.vm as unknown as Vm
}

function apiError(httpStatus: number, message: string): V2ApiError {
  return new V2ApiError({
    code: 'CONFLICT', number: 1, httpStatus, message,
    traceId: 't', retryable: false, details: {}, envelope: true,
  })
}

beforeEach(() => {
  vi.clearAllMocks()
  pullDown.handlers.length = 0
  taro.showModal.mockResolvedValue({ confirm: true })
  growthApi.getRewardCatalog.mockResolvedValue(catalog([
    entry(),
    entry({ code: 'DRINK', name: '饮品券', stockRemaining: undefined, usedByMe: 0 }),
    entry({ code: 'RICE', name: '米饭加量', affordable: false }),
    entry({ code: 'SOLD', name: '限量周边', stockRemaining: 0 }),
    entry({ code: 'FULL', name: '已兑满周边', usedByMe: 3 }),
  ]))
  growthApi.getMyRewardRedemptions.mockResolvedValue(mine([ticket()]))
  growthApi.redeemReward.mockResolvedValue({
    redemption: ticket({ id: '0198aa11-0000-7000-8000-000000000009', claimCode: 'JKMNPQRS' }),
    remainingPoints: 880, replayed: false,
  })
})

describe('v2 积分兑换商城', () => {
  it('目录与余额渲染：名称/所需积分/剩余件数/每人限兑与我已兑', async () => {
    const wrapper = await mountPage()
    const text = wrapper.text()
    expect(wrapper.text()).toContain('1280')
    expect(text).toContain('食堂马克杯')
    expect(text).toContain('400 积分')
    expect(text).toContain('剩 6 件')
    expect(text).toContain('每人 3 次')
    expect(text).toContain('我已兑 1 次')
    wrapper.unmount()
  })

  it('空态走统一空态块：目录/我的兑换为空时渲染 feige-empty--compact，不再手写一行灰字', async () => {
    growthApi.getRewardCatalog.mockResolvedValue(catalog([]))
    growthApi.getMyRewardRedemptions.mockResolvedValue(mine([]))
    const wrapper = await mountPage()
    const blocks = wrapper.findAll('.feige-empty--compact')
    expect(blocks.length).toBe(2)
    expect(blocks.every(b => b.find('.feige-empty__title').exists())).toBe(true)
    expect(blocks.every(b => b.find('.feige-empty__icon').exists())).toBe(true)
    expect(wrapper.find('.v2-rewards__empty').exists()).toBe(false)
    wrapper.unmount()
  })

  it('不限量=字段缺席：显示"不限库存"，绝不显示"剩 0 件"', async () => {
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    const unlimited = vm.catalog.find((row) => row.code === 'DRINK')!
    expect(vm.stockText(unlimited)).toBe('不限库存')
    expect(wrapper.text()).toContain('不限库存')
    expect(wrapper.text()).not.toContain('饮品券 剩 0 件')
    wrapper.unmount()
  })

  it('三种不可兑各有说法，且按钮真的 disabled', async () => {
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.ctaLabel(vm.catalog.find((row) => row.code === 'RICE')!)).toBe('积分不足')
    expect(vm.ctaLabel(vm.catalog.find((row) => row.code === 'SOLD')!)).toBe('已兑完')
    expect(vm.ctaLabel(vm.catalog.find((row) => row.code === 'FULL')!)).toBe('已兑满')
    expect(vm.ctaLabel(vm.catalog[0])).toBe('兑换')

    const disabled = wrapper.findAll('button').filter((b) => b.attributes('disabled') !== undefined)
    // 5 行目录里 3 行不可兑（RICE 积分不足、SOLD 已兑完、FULL 已兑满）；
    // DRINK 是不限量行——缺席的 stockRemaining 不许把它判成"没货"。凭证区无"加载更多"按钮。
    expect(disabled).toHaveLength(3)
    wrapper.unmount()
  })

  it('不可兑行即使被直接调用也不发请求（守卫在用例入口，不只在看板上）', async () => {
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    for (const code of ['RICE', 'SOLD', 'FULL']) {
      await vm.redeem(vm.catalog.find((row) => row.code === code)!)
    }
    expect(growthApi.redeemReward).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('兑换成功：码进用例、弹窗把核销码留在屏幕、余额与目录都按服务端更新', async () => {
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    // 兑换之后服务端看到的这一行：库存 6→5、我已兑 1→2、余额 1280→880
    growthApi.getRewardCatalog.mockResolvedValue(catalog(
      [entry({ stockRemaining: 5, usedByMe: 2 })], 880))
    growthApi.getRewardCatalog.mockClear()

    await vm.redeem(vm.catalog[0])
    await flushPromises()

    expect(growthApi.redeemReward).toHaveBeenCalledWith('MUG')
    expect(taro.showModal).toHaveBeenCalledTimes(1)
    const modal = taro.showModal.mock.calls[0][0] as { title: string; content: string }
    expect(modal.content).toContain('JKMNPQRS')
    expect(modal.content).toContain('到店核销码')
    expect(modal.content).toContain('剩余 880 积分')
    // 余额与行数据都取重拉后的服务端值，而不是本地把 6 减成 5
    expect(vm.availablePoints).toBe(880)
    expect(vm.catalog[0].stockRemaining).toBe(5)
    expect(vm.catalog[0].usedByMe).toBe(2)
    expect(vm.redemptions[0].claimCode).toBe('JKMNPQRS')
    expect(vm.redemptions).toHaveLength(2)
    // 库存/我已兑次数/余额回服务端重读，不做本地推算
    expect(growthApi.getRewardCatalog).toHaveBeenCalledTimes(1)
    expect(vm.busy).toBe('')
    wrapper.unmount()
  })

  it('连点两次只发一次兑换', async () => {
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    const first = vm.redeem(vm.catalog[0])
    const second = vm.redeem(vm.catalog[0])
    await Promise.all([first, second])
    expect(growthApi.redeemReward).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('幂等重放：说"首次已返回"，不弹成功、不把同一张凭证插两遍，并以重拉为准', async () => {
    growthApi.redeemReward.mockResolvedValue({
      redemption: ticket(), remainingPoints: 880, replayed: true,
    })
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    const before = vm.redemptions.length

    await vm.redeem(vm.catalog[0])
    await flushPromises()

    expect(taro.showModal).not.toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '该兑换此前已完成，已按首次结果返回', icon: 'none' })
    expect(vm.redemptions).toHaveLength(before)
    expect(growthApi.getMyRewardRedemptions).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('兑换失败：透出服务端原话，凭证区不动、按钮恢复可点', async () => {
    growthApi.redeemReward.mockRejectedValue(apiError(409, '该奖励已兑完'))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    await vm.redeem(vm.catalog[0])
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '该奖励已兑完', icon: 'none' })
    expect(taro.showModal).not.toHaveBeenCalled()
    expect(vm.redemptions).toHaveLength(1)
    expect(vm.busy).toBe('')
    expect(vm.canRedeem(vm.catalog[0])).toBe(true)
    wrapper.unmount()
  })

  it('补拉目录失败不许把已成功的兑换报成失败', async () => {
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    growthApi.getRewardCatalog.mockRejectedValue(apiError(500, '网关抖动'))
    await vm.redeem(vm.catalog[0])
    await flushPromises()
    expect(taro.showModal).toHaveBeenCalledTimes(1)
    expect(taro.showToast).not.toHaveBeenCalled()
    expect(vm.busy).toBe('')
    wrapper.unmount()
  })

  it('凭证三态与核销时间：只在真的有核销时间时说"核销于"', async () => {
    growthApi.getMyRewardRedemptions.mockResolvedValue(mine([
      ticket(),
      ticket({ id: '0198aa11-0000-7000-8000-000000000002', state: 'FULFILLED',
        fulfilledAt: '2026-11-01T02:00:00Z' }),
      ticket({ id: '0198aa11-0000-7000-8000-000000000003', state: 'CANCELLED' }),
    ]))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.stateLabel('REDEEMED')).toBe('待核销')
    expect(vm.stateLabel('FULFILLED')).toBe('已核销')
    expect(vm.stateLabel('CANCELLED')).toBe('已撤销')
    const text = wrapper.text()
    expect(text).toContain('兑换于 2026-10-31')
    expect(text).toContain('核销于 2026-11-01')
    expect(text.match(/核销于/g)).toHaveLength(1)
    expect(text).toContain('ABCDEFGH')
    wrapper.unmount()
  })

  it('加载更多带上一次游标；没有下一页时显示终点而不是按钮', async () => {
    growthApi.getMyRewardRedemptions
      .mockResolvedValueOnce(mine([ticket()], '0198aa11-0000-7000-8000-0000000000ff', true))
      .mockResolvedValueOnce(mine([ticket({ id: '0198aa11-0000-7000-8000-0000000000fe' })]))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.hasMore).toBe(true)

    const more = wrapper.findAll('.feige-more').find((b) => b.text().includes('加载更多'))
    expect(more).toBeTruthy()
    await more!.trigger('tap')
    await flushPromises()

    expect(growthApi.getMyRewardRedemptions).toHaveBeenLastCalledWith({
      cursor: '0198aa11-0000-7000-8000-0000000000ff', limit: 20,
    })
    expect(vm.redemptions).toHaveLength(2)
    expect(vm.hasMore).toBe(false)
    expect(wrapper.text()).toContain('没有更多了')
    wrapper.unmount()
  })

  it('时间窗有就说：开兑/截止都带日期，缺席不渲染这一行', async () => {
    growthApi.getRewardCatalog.mockResolvedValue(catalog([
      entry({ code: 'SOON', startsAt: '2026-12-01T00:00:00Z' }),
      entry({ code: 'ENDS', expiresAt: '2026-11-20T00:00:00Z' }),
      entry({ code: 'PLAIN' }),
    ]))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.windowText(vm.catalog[0])).toBe('2026-12-01 开兑')
    expect(vm.windowText(vm.catalog[1])).toBe('2026-11-20 截止')
    expect(vm.windowText(vm.catalog[2])).toBe('')
    expect(wrapper.text()).not.toContain('undefined')
    wrapper.unmount()
  })

  it('真的点按钮：目录行的 @tap 绑到该行的兑换（不是只测谓词）', async () => {
    const wrapper = await mountPage()
    const buttons = wrapper.findAll('.v2-rewards__btn')
    expect(buttons).toHaveLength(5)
    // 第一行可兑、第二行（不限量）也可兑；第三行积分不足是 disabled——jsdom 不会给 disabled 按钮派发点击
    await buttons[0].trigger('tap')
    await flushPromises()
    expect(growthApi.redeemReward).toHaveBeenCalledWith('MUG')

    growthApi.redeemReward.mockClear()
    await buttons[2].trigger('tap')
    await flushPromises()
    expect(growthApi.redeemReward).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('加载更多失败：保留已加载行、提示原话，按钮收回可点态', async () => {
    growthApi.getMyRewardRedemptions
      .mockResolvedValueOnce(mine([ticket()], '0198aa11-0000-7000-8000-0000000000aa', true))
      .mockRejectedValueOnce(apiError(500, '网关抖动'))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    const more = wrapper.findAll('.feige-more').find((b) => b.text().includes('加载更多'))
    expect(more).toBeTruthy()

    await more!.trigger('tap')
    await flushPromises()

    expect(taro.showToast).toHaveBeenCalledWith({ title: '网关抖动', icon: 'none' })
    expect(vm.redemptions).toHaveLength(1)
    expect(vm.loadingMore).toBe(false)
    wrapper.unmount()
  })

  it('首屏失败 → 页级错误态；下拉刷新重新拉并收尾转圈', async () => {
    growthApi.getRewardCatalog.mockRejectedValue(apiError(500, 'boom'))
    const wrapper = await mountPage()
    expect(vmOf(wrapper).phase).toBe('error')

    growthApi.getRewardCatalog.mockResolvedValue(catalog([entry()]))
    expect(pullDown.handlers).toHaveLength(1)
    pullDown.handlers[0]()
    await flushPromises()
    expect(vmOf(wrapper).phase).toBe('success')
    expect(taro.stopPullDownRefresh).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })
})
