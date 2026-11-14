/**
 * 二手订单卡片用例：真实字段逐项渲染、9 值状态与交付/仲裁走词表、金额只按最小单位换算、
 * 点击只抛一个“打开原生订单详情”动作，空/脏字段不补假值。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeSecondhandOrder from './LowcodeSecondhandOrder.vue'

const order = {
  id: 'sh-1',
  orderNo: 'SH20261111001',
  listingId: 'listing-1',
  listingTitle: '九成新山地车',
  state: 'SHIPPED',
  amountMinor: 12800,
  refundAmountMinor: 0,
  currency: 'CNY',
  escrowReleased: true,
  arbitrationState: 'OPEN',
  deliveryMode: 'EXPRESS',
  trackingNo: 'SF1234567890',
  remark: '请放宿舍楼下快递柜',
  shipNote: '已加防震气泡膜',
  pickupAddress: '东门菜鸟驿站',
  createdAt: '2026-11-11T09:00:00+08:00',
  paidAt: '2026-11-11T09:05:00+08:00',
  shippedAt: '2026-11-11T10:00:00+08:00',
  completedAt: '2026-11-11T11:00:00+08:00',
  buyer: { handle: 'buyer-1' },
  seller: { handle: 'seller-1' },
  errand: { orderNo: 'ER20261111001' },
}

describe('LowcodeSecondhandOrder', () => {
  it('无订单时只显示空态，不渲染卡片', () => {
    const wrapper = mount(LowcodeSecondhandOrder, { props: { emptyText: '空' } })
    expect(wrapper.text()).toContain('空')
    expect(wrapper.findAll('.lowcode-secondhand-order__card')).toHaveLength(0)
  })

  it('到账期（V179）：未来显示「至某时」，已过点显示「待解冻」，字段缺席不显示', () => {
    const future = mount(LowcodeSecondhandOrder, {
      props: { items: [{ ...order, payoutHoldUntil: '2099-01-01T00:00:00+08:00' }] },
    })
    expect(future.text()).toContain('货款到账期至')
    const past = mount(LowcodeSecondhandOrder, {
      props: { items: [{ ...order, payoutHoldUntil: '2020-01-01T00:00:00+08:00' }] },
    })
    expect(past.text()).toContain('已到账期')
    const absent = mount(LowcodeSecondhandOrder, { props: { items: [order] } })
    expect(absent.text()).not.toContain('到账期')
  })

  it('举证截止（V183）：服务端给了就播报该时刻，缺席即不显示、坏时间不显示 Invalid Date', () => {
    const shown = mount(LowcodeSecondhandOrder, {
      props: {
        items: [{ ...order, evidenceDeadline: '2026-11-13T10:00:00+08:00' }],
      },
    })
    expect(shown.text()).toContain('举证截止')
    expect(shown.text()).toContain('11-13')

    const absent = mount(LowcodeSecondhandOrder, { props: { items: [order] } })
    expect(absent.text()).not.toContain('举证截止')

    const broken = mount(LowcodeSecondhandOrder, {
      props: { items: [{ ...order, evidenceDeadline: 'not-a-date' }] },
    })
    expect(broken.text()).not.toContain('举证截止')
    expect(broken.text()).not.toContain('Invalid Date')
  })

  it('付款/发货截止（V184）：给了就播报该时刻，缺席/坏时间不显示，也不自己算剩余时间', () => {
    const shown = mount(LowcodeSecondhandOrder, {
      props: {
        items: [{ ...order, state: 'AWAITING_PAYMENT', paymentDeadlineAt: '2026-11-13T10:00:00+08:00' }],
      },
    })
    expect(shown.text()).toContain('前付款')
    expect(shown.text()).toContain('11-13')

    const ship = mount(LowcodeSecondhandOrder, {
      props: { items: [{ ...order, shipmentDeadlineAt: '2026-11-13T10:00:00+08:00' }] },
    })
    expect(ship.text()).toContain('前发货')

    // 后台设成"不自动关单"时服务端不下发：卡片不能自己兜一个默认倒计时
    const absent = mount(LowcodeSecondhandOrder, { props: { items: [order] } })
    expect(absent.text()).not.toContain('前付款')
    expect(absent.text()).not.toContain('前发货')

    const broken = mount(LowcodeSecondhandOrder, {
      props: { items: [{ ...order, paymentDeadlineAt: 'not-a-date', shipmentDeadlineAt: 'not-a-date' }] },
    })
    expect(broken.text()).not.toContain('前付款')
    expect(broken.text()).not.toContain('Invalid Date')
  })

  it('兜底放款截止（V183）：给了就播报该时刻，缺席/坏时间不显示，关掉资金区也跟着不显示', () => {
    const shown = mount(LowcodeSecondhandOrder, {
      props: { items: [{ ...order, state: 'CONFIRMED', escrowReleased: false, autoReleaseDeadlineAt: '2099-01-01T10:00:00+08:00' }] },
    })
    expect(shown.text()).toContain('自动放款')

    const absent = mount(LowcodeSecondhandOrder, { props: { items: [{ ...order, state: 'CONFIRMED', escrowReleased: false }] } })
    expect(absent.text()).not.toContain('自动放款')

    const broken = mount(LowcodeSecondhandOrder, {
      props: { items: [{ ...order, autoReleaseDeadlineAt: 'not-a-date' }] },
    })
    expect(broken.text()).not.toContain('自动放款')
    expect(broken.text()).not.toContain('Invalid Date')

    const hidden = mount(LowcodeSecondhandOrder, {
      props: {
        showEscrow: false,
        items: [{ ...order, autoReleaseDeadlineAt: '2099-01-01T10:00:00+08:00' }],
      },
    })
    expect(hidden.text()).not.toContain('自动放款')
  })

  it('逐项渲染状态/标题/订单号/双方/金额/交付/运单/自取/留言/跑腿/仲裁/放款/时间', () => {
    const wrapper = mount(LowcodeSecondhandOrder, { props: { items: [order] } })
    const card = wrapper.find('.lowcode-secondhand-order__card')
    expect(wrapper.findAll('.lowcode-secondhand-order__card')).toHaveLength(1)
    const text = card.text()
    expect(text).not.toContain('SHIPPED')
    expect(text).toContain('九成新山地车')
    expect(text).toContain('#SH20261111001')
    expect(text).toContain('buyer-1')
    expect(text).toContain('seller-1')
    expect(text).toContain('¥128.00')
    expect(text).toContain('快递')
    expect(text).toContain('SF1234567890')
    expect(text).toContain('东门菜鸟驿站')
    expect(text).toContain('请放宿舍楼下快递柜')
    expect(text).toContain('ER20261111001')
    expect(text).toContain('仲裁中')
    expect(text).toContain('担保已放款')
  })

  it('点击卡片只抛一个动作，item 带真实订单 id；未配 actionId 不抛', async () => {
    const withAction = mount(LowcodeSecondhandOrder, { props: { items: [order], actionId: 'open-order-native' } })
    await withAction.find('.lowcode-secondhand-order__card').trigger('tap')
    const events = withAction.emitted('action')
    expect(events).toHaveLength(1)
    expect(events![0][0]).toMatchObject({
      actionId: 'open-order-native',
      event: 'tap',
      item: { id: 'sh-1' },
    })

    const noAction = mount(LowcodeSecondhandOrder, { props: { items: [order] } })
    await noAction.find('.lowcode-secondhand-order__card').trigger('tap')
    expect(noAction.emitted('action')).toBeUndefined()
    expect(noAction.find('.lowcode-secondhand-order__open').exists()).toBe(false)
  })

  it('缺失字段不补 0、未知状态原样保留、坏时间不显示 Invalid Date、标题命中词池', () => {
    const wrapper = mount(LowcodeSecondhandOrder, {
      props: {
        titleI18nKey: 'mini.lcTxt.secondhand-order-page-title',
        items: [{ id: 'sh-2', state: 'MYSTERY_STATE', createdAt: 'not-a-date' }],
      },
    })
    expect(wrapper.text()).not.toContain('¥0.00')
    expect(wrapper.text()).toContain('MYSTERY_STATE')
    expect(wrapper.text()).toContain('not-a-date')
    expect(wrapper.text()).not.toContain('Invalid Date')
    expect(wrapper.find('.lowcode-secondhand-order__title').text()).not.toBe('mini.lcTxt.secondhand-order-page-title')
  })
})
