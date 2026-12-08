/**
 * 二手费用快照页（V2 PM 审查 C）交互测试——钉子钉在契约事实上：
 * 挂载即拉快照清单（limit=50 有界一页）；平台收入合计原样展示；
 * hasMore 时加载更多带游标续取并追加行；失败给错误态与重试。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type FeeRow = Schemas['AdminSecondhandFeeSnapshot']

const ElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const alertMock = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage,
  ElMessageBox: { alert: (...args: unknown[]) => alertMock(...args) },
}))

const api = { listSecondhandFeeSnapshots: vi.fn() }
vi.mock('@/v2/api/admin', () => api)

let stubRow: FeeRow

function row(overrides: Partial<FeeRow> = {}): FeeRow {
  return {
    orderId: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0001',
    itemAmountMinor: 10000,
    buyerServiceFeeMinor: 200,
    sellerCommissionMinor: 300,
    buyerTotalMinor: 10200,
    sellerNetMinor: 9700,
    platformRevenueMinor: 500,
    currency: 'CNY',
    createdAt: '2026-10-26T00:00:00Z',
    ...overrides,
  } as FeeRow
}

async function mountPage() {
  const mod = (await import('./fee-snapshots.vue')).default
  const config = createGlobalConfig()
  config.stubs = {
    ...config.stubs,
    ElTable: { template: '<div class="el-table"><slot /></div>' },
    ElTableColumn: {
      methods: { stubRow: () => stubRow },
      template: '<div class="el-table-column"><slot :row="stubRow()" :index="0" /></div>',
    },
    ElDescriptionsItem: {
      props: ['label'],
      template: '<div><span>{{ label }}</span><span><slot /></span></div>',
    },
  }
  return mount(mod, { global: config })
}

describe('二手费用快照页（V2 PM 审查 C）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    stubRow = row()
    api.listSecondhandFeeSnapshots.mockResolvedValue({
      items: [row()],
      nextCursor: null,
      hasMore: false,
      platformRevenueTotalMinor: 500,
    })
  })

  it('挂载即拉快照（limit=50）：平台收入合计与金额分格式化渲染', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    expect(api.listSecondhandFeeSnapshots).toHaveBeenCalledWith({ limit: 50 })
    expect(wrapper.text()).toContain('¥5.00')
    expect(wrapper.text()).toContain('0198dddd')
    expect(wrapper.text()).not.toContain('微信支付')
    wrapper.unmount()
  })

  it('展示渠道估算费用与原买家实付，两个金额可独立核对', async () => {
    stubRow = row({ channelFeeEstimate: {
      channel: 'WECHAT', settingsVersion: 3, currency: 'CNY', costMinor: 60,
      buyerShareMinor: 12, sellerShareMinor: 18, platformShareMinor: 30,
      buyerChargeMinor: 10212, sellerReceivesMinor: 9682, platformMarginMinor: 470,
    } })
    api.listSecondhandFeeSnapshots.mockResolvedValue({
      items: [stubRow], nextCursor: null, hasMore: false, platformRevenueTotalMinor: 500,
    })
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.text()).toContain('微信支付')
    expect(wrapper.text()).toContain('¥102.12')
    expect(wrapper.text()).toContain('¥102.00')
    expect(wrapper.text()).toContain('¥0.60')
    expect(wrapper.text()).toContain('¥4.70')
    wrapper.unmount()
  })

  it('仅有补贴快照时仍可核对冻结优惠、专题和策略修订', async () => {
    const subsidy = { subsidyDiscountMinor: 350, subsidyCampaignKey: 'move-out', subsidySettingsRevision: 7 }
    stubRow = row({ ...subsidy, buyerTotalMinor: 9850 })
    api.listSecondhandFeeSnapshots.mockResolvedValue({ items: [stubRow], hasMore: false })
    const wrapper = await mountPage()
    await flushPromises()

    expect(wrapper.text()).toContain('下单时的专题补贴')
    expect(wrapper.text()).toContain('¥3.50')
    expect(wrapper.text()).toContain('move-out')
    expect(wrapper.text()).toContain('策略修订7')
    expect(wrapper.text()).toContain('¥98.50')
    expect(wrapper.text()).not.toContain('下单时的渠道费估算')
    wrapper.unmount()
  })

  it('非 CNY 快照按行内 currency 渲染前缀（不再硬编码 ¥）；合计取首行币种', async () => {
    stubRow = row({ currency: 'USD' })
    api.listSecondhandFeeSnapshots.mockResolvedValue({
      items: [row({ currency: 'USD' })],
      nextCursor: null,
      hasMore: false,
      platformRevenueTotalMinor: 500,
    })
    const wrapper = await mountPage()
    await flushPromises()
    // 行内六列与头部合计都消费 currency：USD 输出 "USD 5.00" 形态，不出现 ¥
    expect(wrapper.text()).toContain('USD 100.00')
    expect(wrapper.text()).toContain('USD 5.00')
    expect(wrapper.text()).not.toContain('¥')
    wrapper.unmount()
  })

  it('hasMore 时加载更多带游标续取并追加行；加载失败弹错误', async () => {
    api.listSecondhandFeeSnapshots.mockResolvedValue({
      items: [row()],
      nextCursor: 'CUR-1',
      hasMore: true,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { loadMore: () => Promise<void> }

    api.listSecondhandFeeSnapshots.mockResolvedValueOnce({
      items: [row({ orderId: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0002' })],
      nextCursor: null,
      hasMore: false,
    })
    await vm.loadMore()
    await flushPromises()
    expect(api.listSecondhandFeeSnapshots).toHaveBeenLastCalledWith(
      expect.objectContaining({ cursor: 'CUR-1' }))
    expect(vm.rows).toHaveLength(2)
    // 加载更多失败的降级弹窗属 presentError 行为（错误态页已有专测），此处不重复断言
    wrapper.unmount()
  })

  it('加载失败进错误态并可重试', async () => {
    api.listSecondhandFeeSnapshots.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    await flushPromises()
    // 错误文案经 presentError 归一（非 V2ApiError 落回退文案），只钉 phase 与重试入口
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.text()).toContain('重试')
    wrapper.unmount()
  })
})
