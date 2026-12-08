/**
 * 金额解析用例（P3-2）：后端可能下发 number，也可能下发 BigDecimal 序列化后的字符串。
 * 只认非负、形态明确的输入；认不出就返回空串，由调用方不渲染价格行（不静默显示 0）。
 */
import { describe, expect, it } from 'vitest'
import { formatPrice, minorAmountOf, yuanAmountOf } from './format-amount'

describe('minorAmountOf', () => {
  it('接受非负安全整数与纯数字字符串', () => {
    expect(minorAmountOf(1990)).toBe(1990)
    expect(minorAmountOf(0)).toBe(0)
    expect(minorAmountOf('1990')).toBe(1990)
    expect(minorAmountOf(' 1990 ')).toBe(1990)
  })

  it('拒绝小数分、负数、科学计数法与超长串', () => {
    expect(minorAmountOf('19.9')).toBeNull()
    expect(minorAmountOf(-1)).toBeNull()
    expect(minorAmountOf(1.5)).toBeNull()
    expect(minorAmountOf('1e3')).toBeNull()
    expect(minorAmountOf('1234567890123')).toBeNull()
    expect(minorAmountOf(null)).toBeNull()
    expect(minorAmountOf(undefined)).toBeNull()
  })
})

describe('yuanAmountOf', () => {
  it('接受 number 与一两位小数字符串', () => {
    expect(yuanAmountOf(19.9)).toBe(19.9)
    expect(yuanAmountOf('19.90')).toBe(19.9)
    expect(yuanAmountOf('19')).toBe(19)
  })

  it('拒绝货币符号、千分位、负数与三位小数', () => {
    expect(yuanAmountOf('¥19.90')).toBeNull()
    expect(yuanAmountOf('1,990')).toBeNull()
    expect(yuanAmountOf('-1')).toBeNull()
    expect(yuanAmountOf('19.999')).toBeNull()
    expect(yuanAmountOf('abc')).toBeNull()
    expect(yuanAmountOf(Number.NaN)).toBeNull()
  })
})

describe('formatPrice', () => {
  it('分优先，其次元', () => {
    expect(formatPrice(1990, 20)).toBe('¥19.90')
    expect(formatPrice('1990', undefined)).toBe('¥19.90')
    expect(formatPrice(undefined, '19.9')).toBe('¥19.90')
    expect(formatPrice(undefined, 19.9)).toBe('¥19.90')
  })

  it('无有效值返回空串（不渲染价格行）', () => {
    expect(formatPrice(undefined, undefined)).toBe('')
    expect(formatPrice('19.9', undefined)).toBe('')
    expect(formatPrice(undefined, '¥19.90')).toBe('')
  })
})
