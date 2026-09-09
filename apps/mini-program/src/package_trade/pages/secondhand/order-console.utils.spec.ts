import { describe, expect, it } from 'vitest'
import {
  AUTO_CONFIRM_DAYS,
  BUYER_STATE_TEXT,
  BUYER_STATE_TONE,
  MAX_REFUND_EVIDENCE,
  REFUND_AUTO_DAYS,
  SELLER_SOLD_STATE_TEXT,
  SHIPPED_FLAGS_KEY,
  buyerOrderActions,
  canAddEvidence,
  deriveBuyerState,
  deriveSellerSoldState,
  elapsedDays,
  itemStateBadge,
  loadShippedFlags,
  markShipped,
  orderTimeline,
  parseLowerPrice,
  remainingDays,
  sellerItemActions,
} from './order-console.utils'

describe('deriveBuyerState（买家订单状态机）', () => {
  it('待支付：orderState=1 且无担保状态', () => {
    expect(deriveBuyerState({ id: '1', orderState: 1, escrowState: null })).toBe('unpaid')
    expect(deriveBuyerState({ id: '1', orderState: 1 })).toBe('unpaid')
  })

  it('orderState=2 按 escrowState 0-4 分档', () => {
    expect(deriveBuyerState({ id: '1', orderState: 2, escrowState: 0 })).toBe('receiving')
    expect(deriveBuyerState({ id: '1', orderState: 2, escrowState: 1 })).toBe('done')
    expect(deriveBuyerState({ id: '1', orderState: 2, escrowState: 2 })).toBe('refunded')
    expect(deriveBuyerState({ id: '1', orderState: 2, escrowState: 3 })).toBe('refund_pending')
    expect(deriveBuyerState({ id: '1', orderState: 2, escrowState: 4 })).toBe('arbitrating')
  })

  it('非法组合回退 unknown（含支付回调中途态 orderState=1 + escrowState=0）', () => {
    expect(deriveBuyerState({ id: '1', orderState: 0, escrowState: 0 })).toBe('unknown')
    expect(deriveBuyerState({ id: '1', orderState: 1, escrowState: 0 })).toBe('unknown')
    expect(deriveBuyerState({ id: '1', orderState: 2, escrowState: 9 })).toBe('unknown')
  })
})

describe('deriveSellerSoldState（卖家已售出担保状态）', () => {
  it('escrowState 0-4 分档', () => {
    expect(deriveSellerSoldState(0)).toBe('shipping')
    expect(deriveSellerSoldState(1)).toBe('completed')
    expect(deriveSellerSoldState(2)).toBe('refunded')
    expect(deriveSellerSoldState(3)).toBe('refund_pending')
    expect(deriveSellerSoldState(4)).toBe('arbitrating')
    expect(deriveSellerSoldState(null)).toBe('unknown')
  })

  it('文案表完整覆盖', () => {
    expect(SELLER_SOLD_STATE_TEXT.shipping).toBe('担保中')
    expect(SELLER_SOLD_STATE_TEXT.refund_pending).toBe('退款待处理')
    expect(BUYER_STATE_TEXT.arbitrating).toBe('仲裁中')
    expect(BUYER_STATE_TONE.refund_pending).toBe('warning')
  })
})

describe('elapsedDays / remainingDays（担保期天数计算）', () => {
  const start = '2026-09-02 12:00:00'
  const now = new Date('2026-09-09T12:00:00').getTime() // 恰好 7 天

  it('elapsedDays 按整天向下取整，起始当天记 1', () => {
    expect(elapsedDays(start, now)).toBe(7)
    expect(elapsedDays(start, now - 3600 * 1000)).toBe(6)
    expect(elapsedDays('2026-09-09 11:00:00', now)).toBe(1)
  })

  it('remainingDays 向上取整且保底 1', () => {
    expect(remainingDays(start, AUTO_CONFIRM_DAYS, now)).toBe(1) // 已满 7 天，保底 1
    expect(remainingDays('2026-09-08 12:00:00', AUTO_CONFIRM_DAYS, now)).toBe(6)
    expect(remainingDays('2026-09-09 00:00:00', AUTO_CONFIRM_DAYS, now)).toBe(7)
  })

  it('非法/未来时间返回 null', () => {
    expect(elapsedDays(undefined, now)).toBeNull()
    expect(elapsedDays('not-a-time', now)).toBeNull()
    expect(elapsedDays('2026-09-10 12:00:00', now)).toBeNull()
    expect(remainingDays(null, REFUND_AUTO_DAYS, now)).toBeNull()
  })
})

describe('orderTimeline（P0-7 担保流程透明化）', () => {
  const now = new Date('2026-09-09T12:00:00').getTime()

  it('待付款：30 分钟支付提示，进度条在起点', () => {
    const tl = orderTimeline({ id: '1', orderState: 1 }, now)
    expect(tl.tone).toBe('danger')
    expect(tl.text).toContain('30 分钟')
    expect(tl.stepIndex).toBe(0)
  })

  it('担保中：显示剩余自动确认天数', () => {
    const tl = orderTimeline({ id: '1', orderState: 2, escrowState: 0, finishTime: '2026-09-06 12:00:00' }, now)
    expect(tl.tone).toBe('warning')
    expect(tl.text).toContain('剩 4 天')
    expect(tl.stepIndex).toBe(1)
  })

  it('担保中：无 finishTime 时兜底文案', () => {
    const tl = orderTimeline({ id: '1', orderState: 2, escrowState: 0 }, now)
    expect(tl.text).toContain('托管')
    expect(tl.stepIndex).toBe(1)
  })

  it('退款申请中：3 天自动退款倒计时', () => {
    const tl = orderTimeline({ id: '1', orderState: 2, escrowState: 3, appealTime: '2026-09-08 12:00:00' }, now)
    expect(tl.tone).toBe('warning')
    expect(tl.text).toContain('剩 2 天')
    expect(tl.stepIndex).toBeNull()
  })

  it('仲裁中/已退款/已完成文案与色调', () => {
    expect(orderTimeline({ id: '1', orderState: 2, escrowState: 4 }, now).tone).toBe('accent')
    expect(orderTimeline({ id: '1', orderState: 2, escrowState: 4 }, now).text).toContain('仲裁')
    expect(orderTimeline({ id: '1', orderState: 2, escrowState: 2 }, now).tone).toBe('muted')
    expect(orderTimeline({ id: '1', orderState: 2, escrowState: 1 }, now).tone).toBe('success')
    expect(orderTimeline({ id: '1', orderState: 2, escrowState: 1 }, now).stepIndex).toBe(3)
  })

  it('unknown 状态返回空文案', () => {
    const tl = orderTimeline({ id: '1' }, now)
    expect(tl.text).toBe('')
    expect(tl.stepIndex).toBeNull()
  })
})

describe('sellerItemActions（P0-4 卖家履约操作台）', () => {
  it('在售商品：擦亮/降价/下架', () => {
    expect(sellerItemActions({ id: '1', orderState: 0 }, false)).toEqual(['bump', 'lowerPrice', 'offShelf'])
  })

  it('担保中（买家已付款）：仅标记发货', () => {
    expect(sellerItemActions({ id: '1', orderState: 2, escrowState: 0 }, false)).toEqual(['ship'])
  })

  it('退款申请中：同意/拒绝退款', () => {
    expect(sellerItemActions({ id: '1', orderState: 2, escrowState: 3 }, false)).toEqual(['approveRefund', 'rejectRefund'])
  })

  it('仲裁中：只读（等待平台定责）', () => {
    expect(sellerItemActions({ id: '1', orderState: 2, escrowState: 4 }, false)).toEqual([])
  })

  it('已成交：未评价出评价买家，已评价仅剩转卖', () => {
    expect(sellerItemActions({ id: '1', orderState: 2, escrowState: 1 }, false)).toEqual(['reviewBuyer', 'resell'])
    expect(sellerItemActions({ id: '1', orderState: 2, escrowState: 1 }, true)).toEqual(['resell'])
  })

  it('已退款：仅转卖；已下架商品无操作', () => {
    expect(sellerItemActions({ id: '1', orderState: 2, escrowState: 2 }, false)).toEqual(['resell'])
    expect(sellerItemActions({ id: '1', orderState: 3 }, false)).toEqual([])
  })
})

describe('buyerOrderActions（买家订单操作组）', () => {
  it('各状态操作组', () => {
    expect(buyerOrderActions('unpaid', false)).toEqual(['pay'])
    expect(buyerOrderActions('receiving', false)).toEqual(['confirm', 'refund'])
    expect(buyerOrderActions('refund_pending', false)).toEqual(['arbitrate'])
    expect(buyerOrderActions('done', false)).toEqual(['review'])
    expect(buyerOrderActions('done', true)).toEqual([])
    expect(buyerOrderActions('refunded', false)).toEqual([])
    expect(buyerOrderActions('arbitrating', false)).toEqual([])
  })
})

describe('发货本地标记（后端暂无运单字段）', () => {
  const makeStorage = (initial: unknown = '') => {
    const store = new Map<string, unknown>(initial !== '' ? [[SHIPPED_FLAGS_KEY, initial]] : [])
    return {
      getStorageSync: (key: string) => store.get(key),
      setStorageSync: (key: string, value: unknown) => { store.set(key, value) },
      dump: () => store.get(SHIPPED_FLAGS_KEY),
    }
  }

  it('空/脏存储回退空集', () => {
    expect(loadShippedFlags(makeStorage())).toEqual([])
    expect(loadShippedFlags(makeStorage('not-an-array'))).toEqual([])
    expect(loadShippedFlags(makeStorage(['a', 1, null]))).toEqual(['a'])
  })

  it('markShipped 幂等追加', () => {
    const storage = makeStorage()
    markShipped('order-1', storage)
    markShipped('order-1', storage)
    markShipped('order-2', storage)
    expect(loadShippedFlags(storage)).toEqual(['order-1', 'order-2'])
  })
})

describe('parseLowerPrice（降价输入校验）', () => {
  it('合法降价返回两位小数', () => {
    expect(parseLowerPrice('12.5', 100)).toBe('12.50')
    expect(parseLowerPrice(' 99.999 ', '100')).toBeNull() // 超两位小数
    expect(parseLowerPrice('99.99', '100')).toBe('99.99')
  })

  it('非法输入/不低于现价返回 null', () => {
    expect(parseLowerPrice('', 100)).toBeNull()
    expect(parseLowerPrice('abc', 100)).toBeNull()
    expect(parseLowerPrice('-1', 100)).toBeNull()
    expect(parseLowerPrice('0', 100)).toBeNull()
    expect(parseLowerPrice('100', 100)).toBeNull()   // 等于现价
    expect(parseLowerPrice('101', 100)).toBeNull()   // 高于现价
    expect(parseLowerPrice('50', undefined)).toBeNull() // 现价未知
  })
})

describe('退款凭证（P0-8 evidenceUrls）', () => {
  it('上限 6 张', () => {
    expect(MAX_REFUND_EVIDENCE).toBe(6)
    expect(canAddEvidence(0)).toBe(true)
    expect(canAddEvidence(5)).toBe(true)
    expect(canAddEvidence(6)).toBe(false)
  })
})

describe('itemStateBadge（收藏/历史商品角标）', () => {
  it('商品状态角标', () => {
    expect(itemStateBadge(0)).toEqual({ text: '在售', tone: 'success' })
    expect(itemStateBadge(1)).toEqual({ text: '已预订', tone: 'warning' })
    expect(itemStateBadge(2)).toEqual({ text: '已售出', tone: 'muted' })
    expect(itemStateBadge(3)).toEqual({ text: '已下架', tone: 'muted' })
    expect(itemStateBadge(undefined)).toEqual({ text: '未知', tone: 'muted' })
  })
})
