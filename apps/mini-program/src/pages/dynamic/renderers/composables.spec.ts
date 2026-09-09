import { describe, expect, it, vi } from 'vitest'
vi.mock('@tarojs/taro', () => ({ default: {} }))
import { getBtnStyle, getProgressBarStyle, getWrapperStyle, toNumber, toPositiveInt } from './composables'

describe('dynamic renderer shared styles', () => {
  it('normalizes legacy numeric strings and invalid values', () => {
    expect(toNumber('24', 14)).toBe(24)
    expect(toNumber('invalid', 14)).toBe(14)
    expect(toNumber(undefined, 14)).toBe(14)
    expect(toNumber('', 14)).toBe(14)
    expect(toNumber('   ', 14)).toBe(14)
    expect(toNumber(null, 14)).toBe(14)
    expect(toNumber(true, 14)).toBe(14)
  })

  it('clamps positive integer settings used for layout and pagination', () => {
    expect(toPositiveInt('3', 2, 6)).toBe(3)
    expect(toPositiveInt('0', 2, 6)).toBe(2)
    expect(toPositiveInt('-1', 2, 6)).toBe(2)
    expect(toPositiveInt('99', 2, 6)).toBe(6)
  })

  it('does not emit NaN styles for migrated wrapper values', () => {
    const style = getWrapperStyle({ marginTop: 'invalid', borderWidth: 'invalid' })
    expect(style.marginTop).toBe('0rpx')
    // P0-8 收敛后 wrapper 边框走 schema 包 border 简写，脏值归一后为 none
    expect(style.border).toBe('none')
  })

  it('keeps button and progress styles numeric when values are strings', () => {
    expect(getBtnStyle({ fontSize: '16' }).fontSize).toBe('32rpx')
    expect(getProgressBarStyle({ value: 'bad', max: '100', borderRadius: 'bad' }).width).toBe('0%')
    expect(getProgressBarStyle({ value: '50', max: '100' }).width).toBe('50%')
  })
})
