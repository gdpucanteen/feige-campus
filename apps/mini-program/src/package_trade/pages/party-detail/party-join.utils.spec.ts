import { describe, expect, it } from 'vitest'
import {
  PAY_POLL_INTERVAL_MS,
  PAY_POLL_MAX_TIMES,
  PAY_STATE_PAID,
  buildPaymentDescription,
  formatYuan,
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
