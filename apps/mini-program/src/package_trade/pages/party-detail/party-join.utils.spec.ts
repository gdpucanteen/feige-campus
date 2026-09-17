import { describe, expect, it } from 'vitest'
import {
  PAY_POLL_INTERVAL_MS,
  PAY_POLL_MAX_TIMES,
  PAY_STATE_PAID,
  buildPartyShareTitle,
  buildPaymentDescription,
  formatYuan,
  isOnlineChargePayType,
  isOnlinePaidParty,
  isOrderAlreadyPaidError,
  isPaidState,
  isRefundState,
  parsePerPersonFee,
} from './party-join.utils'

describe('parsePerPersonFee（每人费用解析）', () => {
  it('price>0 返回数值', () => {
    expect(parsePerPersonFee(20)).toBe(20)
    expect(parsePerPersonFee('12.5')).toBe(12.5)
    expect(parsePerPersonFee(0.01)).toBe(0.01)
  })

  it('空/非法/负数/0 返回 0（免费组局）', () => {
    expect(parsePerPersonFee(null)).toBe(0)
    expect(parsePerPersonFee(undefined)).toBe(0)
    expect(parsePerPersonFee(0)).toBe(0)
    expect(parsePerPersonFee(-1)).toBe(0)
    expect(parsePerPersonFee('abc')).toBe(0)
    expect(parsePerPersonFee('')).toBe(0)
    expect(parsePerPersonFee(Number.NaN)).toBe(0)
  })
})

describe('formatYuan（金额展示）', () => {
  it('输出两位小数', () => {
    expect(formatYuan(20)).toBe('20.00')
    expect(formatYuan('12.5')).toBe('12.50')
    expect(formatYuan(null)).toBe('0.00')
    expect(formatYuan('abc')).toBe('0.00')
  })
})

describe('支付状态判定（对齐 PAY_STATE 常量）', () => {
  it('仅 PAID=1 视为已支付', () => {
    expect(PAY_STATE_PAID).toBe(1)
    expect(isPaidState(1)).toBe(true)
    expect(isPaidState(0)).toBe(false)
    expect(isPaidState(undefined)).toBe(false)
  })

  it('退款中(3)/已退款(4) 终止轮询', () => {
    expect(isRefundState(3)).toBe(true)
    expect(isRefundState(4)).toBe(true)
    expect(isRefundState(1)).toBe(false)
    expect(isRefundState(0)).toBe(false)
  })

  it('轮询节奏常量', () => {
    expect(PAY_POLL_INTERVAL_MS).toBe(1500)
    expect(PAY_POLL_MAX_TIMES).toBe(6)
  })
})

describe('buildPaymentDescription（支付描述）', () => {
  it('有标题用标题，空标题回退兜底文案', () => {
    expect(buildPaymentDescription('周末爬山', '组局')).toBe('周末爬山')
    expect(buildPaymentDescription('  ', '组局')).toBe('组局')
    expect(buildPaymentDescription(undefined, '组局')).toBe('组局')
  })

  it('超长标题截断到 40 字', () => {
    const long = '好'.repeat(50)
    expect(buildPaymentDescription(long, '组局')).toBe('好'.repeat(40))
  })
})

describe('buildPartyShareTitle（v8-r3 C 表 P0 分享卡片标题）', () => {
  it('标题 + 时间摘要（"MM-DD HH:mm"）', () => {
    expect(buildPartyShareTitle({ title: '周末爬山', time: '2026-01-01T12:00:00' })).toBe('【组局】周末爬山 01-01 12:00')
    expect(buildPartyShareTitle({ title: '周末爬山', time: '2026-01-01 12:00:00' })).toBe('【组局】周末爬山 01-01 12:00')
  })

  it('空标题回退兜底文案（带时间摘要）', () => {
    expect(buildPartyShareTitle({ title: '  ', time: '2026-01-01T12:00:00' })).toBe('肥哥校园 · 组局 01-01 12:00')
    expect(buildPartyShareTitle(null)).toBe('肥哥校园 · 组局')
    expect(buildPartyShareTitle(undefined)).toBe('肥哥校园 · 组局')
  })

  it('无时间不追加摘要；总长恒 ≤40 字（超长在摘要前截断加省略号）', () => {
    expect(buildPartyShareTitle({ title: '周末爬山' })).toBe('【组局】周末爬山')
    const long = buildPartyShareTitle({ title: '好'.repeat(60), time: '2026-01-01T12:00:00' })
    expect(long.length).toBeLessThanOrEqual(40)
    expect(long.endsWith('… 01-01 12:00')).toBe(true)
    const longNoTime = buildPartyShareTitle({ title: '好'.repeat(60) })
    expect(longNoTime.length).toBeLessThanOrEqual(40)
    expect(longNoTime.endsWith('…')).toBe(true)
  })
})

describe('isOnlineChargePayType / isOnlinePaidParty（V5-R1-6 存量兼容）', () => {
  it("新发布页写入 '在线收费' 判定为在线收费", () => {
    expect(isOnlineChargePayType('在线收费')).toBe(true)
    expect(isOnlineChargePayType('ONLINE')).toBe(true)
  })

  it('存量旧文案（AA制/到店AA/发起人请客）与空值均视为线下结算', () => {
    expect(isOnlineChargePayType('AA制')).toBe(false)
    expect(isOnlineChargePayType('到店AA')).toBe(false)
    expect(isOnlineChargePayType('发起人请客')).toBe(false)
    expect(isOnlineChargePayType('')).toBe(false)
    expect(isOnlineChargePayType(null)).toBe(false)
    expect(isOnlineChargePayType(undefined)).toBe(false)
  })

  it('在线收费组局 = 支付方式在线收费 且 price>0', () => {
    expect(isOnlinePaidParty('在线收费', 20)).toBe(true)
    expect(isOnlinePaidParty('ONLINE', '0.01')).toBe(true)
  })

  it('存量 price>0 但 payType 为旧文案/空 → 不视为在线收费（join 不拦截）', () => {
    expect(isOnlinePaidParty('AA制', 50)).toBe(false)
    expect(isOnlinePaidParty('到店AA', 30)).toBe(false)
    expect(isOnlinePaidParty(undefined, 50)).toBe(false)
  })

  it('在线收费但 price<=0/缺省 → 不需在线支付', () => {
    expect(isOnlinePaidParty('在线收费', 0)).toBe(false)
    expect(isOnlinePaidParty('在线收费', -1)).toBe(false)
    expect(isOnlinePaidParty('在线收费', null)).toBe(false)
  })
})

describe('isOrderAlreadyPaidError（V5-R2-F1 已支付死循环修复）', () => {
  it('后端错误码 40002(ORDER_ALREADY_PAID) 命中', () => {
    expect(isOrderAlreadyPaidError({ code: 40002, message: '已支付过该组局报名费，请直接加入' })).toBe(true)
    expect(isOrderAlreadyPaidError({ code: '40002', message: '' })).toBe(true)
  })

  it('无错误码时按文案兜底识别', () => {
    expect(isOrderAlreadyPaidError({ message: '订单已支付，请勿重复支付' })).toBe(true)
    expect(isOrderAlreadyPaidError({ message: '已支付过该组局报名费，请直接加入' })).toBe(true)
  })

  it('非已支付类错误不命中', () => {
    expect(isOrderAlreadyPaidError({ code: 500, message: '组局人数已满' })).toBe(false)
    expect(isOrderAlreadyPaidError({ message: '该组局为付费组局，请先完成支付后再加入' })).toBe(false)
    expect(isOrderAlreadyPaidError(new Error('网络错误'))).toBe(false)
    expect(isOrderAlreadyPaidError(null)).toBe(false)
    expect(isOrderAlreadyPaidError(undefined)).toBe(false)
    expect(isOrderAlreadyPaidError('字符串错误')).toBe(false)
  })
})
