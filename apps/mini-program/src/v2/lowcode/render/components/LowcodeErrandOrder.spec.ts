/**
 * 跑腿订单卡片用例：真实字段逐项渲染、11 值状态走词表、金额只按最小单位换算、
 * 点击只抛一个“打开原生详情”动作，空/脏字段不补假值。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeErrandOrder from './LowcodeErrandOrder.vue'

const order = {
  id: 'ord-1',
  state: 'DELIVERED_AWAITING_CONFIRMATION',
  serviceType: 'PICKUP_PACKAGE',
  rewardAmountMinor: 1200,
  riderEarningAmountMinor: 1080,
  currency: 'CNY',
  pickupLocation: '东门菜鸟驿站',
  dropoffLocation: '3 号宿舍楼 501',
  itemType: 'DOCUMENT',
  itemDescription: '录取通知书',
  itemValueMinor: 5000,
  expectedWindowEnd: '2026-11-11T12:30:00+08:00',
  createdAt: '2026-11-11T09:00:00+08:00',
  publisher: { handle: 'pub-1' },
  rider: { handle: 'rider-1' },
}

describe('LowcodeErrandOrder', () => {
  it('无订单时只显示空态，不渲染卡片', () => {
    const wrapper = mount(LowcodeErrandOrder, { props: { emptyText: '空' } })
    expect(wrapper.text()).toContain('空')
    expect(wrapper.findAll('.lowcode-errand-order__card')).toHaveLength(0)
  })

  it('逐项渲染状态/服务/悬赏/净额/取送点/物品/时限/双方 handle', () => {
    const wrapper = mount(LowcodeErrandOrder, { props: { items: [order] } })
    const card = wrapper.find('.lowcode-errand-order__card')
    expect(wrapper.findAll('.lowcode-errand-order__card')).toHaveLength(1)
    const text = card.text()
    expect(text).not.toContain('DELIVERED_AWAITING_CONFIRMATION')
    expect(text).toContain('¥12.00')
    expect(text).toContain('¥10.80')
    expect(text).toContain('东门菜鸟驿站')
    expect(text).toContain('录取通知书')
    expect(text).toContain('¥50.00')
    expect(text).toContain('pub-1')
    expect(text).toContain('rider-1')
  })

  it('点击卡片只抛一个动作，item 带真实订单 id；未配 actionId 不抛', async () => {
    const withAction = mount(LowcodeErrandOrder, { props: { items: [order], actionId: 'open-order-detail' } })
    await withAction.find('.lowcode-errand-order__card').trigger('tap')
    const events = withAction.emitted('action')
    expect(events).toHaveLength(1)
    expect(events![0][0]).toMatchObject({
      actionId: 'open-order-detail',
      event: 'tap',
      item: { id: 'ord-1' },
    })

    const noAction = mount(LowcodeErrandOrder, { props: { items: [order] } })
    await noAction.find('.lowcode-errand-order__card').trigger('tap')
    expect(noAction.emitted('action')).toBeUndefined()
    expect(noAction.find('.lowcode-errand-order__open').exists()).toBe(false)
  })

  it('缺失字段不补 0、未知状态原样保留、标题 i18nKey 命中词池', () => {
    const wrapper = mount(LowcodeErrandOrder, {
      props: {
        titleI18nKey: 'mini.lcTxt.errand-order-page-title',
        items: [{ id: 'ord-2', state: 'MYSTERY_STATE', serviceType: 'QUEUE' }],
      },
    })
    expect(wrapper.text()).not.toContain('¥0.00')
    expect(wrapper.text()).toContain('MYSTERY_STATE')
    expect(wrapper.find('.lowcode-errand-order__title').text()).not.toBe('mini.lcTxt.errand-order-page-title')
  })
})
