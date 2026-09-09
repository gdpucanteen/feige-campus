/**
 * 漂移哨兵（P0-8）：同一组 props 下，admin(px) 与 mini(rpx) 的关键样式输出
 * 必须保持 2 倍数值关系（1 设计单位 = 1px = 2rpx）。
 * 任何一端再手写字面量样式导致漂移时，此测试失败。
 */
import { describe, expect, it } from 'vitest'
import {
  computeWrapperStyle,
  computeTextStyle,
  computeButtonStyle,
  computeImageStyle,
  computeTabsContainerStyle,
  computeTabItemStyle,
  computeWeatherStyle,
  computeProgressBarStyle,
  computeProgressRingInnerStyle,
  computeStatCardStyle,
} from './styles'

/** '16px' vs '32rpx' → 数值 2 倍关系 */
function assertUnitParity(admin: string | number, mini: string | number, label: string) {
  const parse = (v: string | number) => Number(String(v).replace(/[^0-9.-]/g, ''))
  const a = parse(admin)
  const m = parse(mini)
  expect(m).toBe(a * 2)
  expect(String(admin)).toMatch(/px$/)
  expect(String(mini)).toMatch(/rpx$/)
  void label
}

const SAMPLE = {
  wrapper: { marginTop: 4, marginBottom: 2, marginLeft: 6, marginRight: 8, paddingTop: 10, paddingBottom: 12, borderRadius: 6, borderWidth: 1 },
  text: { fontSize: 16, letterSpacing: 2, paddingTop: 8 },
  button: { fontSize: 15 },
  image: { height: 120, borderRadius: 8 },
  tabsLine: { type: 'line' },
  tabsCard: { type: 'card' },
  weather: { variant: 'horizontal', borderRadius: 12, paddingTop: 16 },
  progress: { value: 60, max: 100, borderRadius: 6 },
  statCard: { borderRadius: 16, paddingTop: 20 },
}

describe('style drift sentinel: admin px === mini rpx / 2', () => {
  it('wrapper spacing parity', () => {
    const admin = computeWrapperStyle(SAMPLE.wrapper, 'admin')
    const mini = computeWrapperStyle(SAMPLE.wrapper, 'mini')
    ;(['marginTop', 'marginBottom', 'marginLeft', 'marginRight', 'paddingTop', 'paddingBottom', 'borderRadius'] as const).forEach((key) => {
      assertUnitParity(admin[key], mini[key], `wrapper.${key}`)
    })
    expect(admin.border).toBe('1px solid #e8e8e8')
    expect(mini.border).toBe('2rpx solid #e8e8e8')
  })

  it('text metrics parity (including the historic 8/12 padding)', () => {
    const admin = computeTextStyle(SAMPLE.text, 'admin')
    const mini = computeTextStyle(SAMPLE.text, 'mini')
    assertUnitParity(admin.fontSize, mini.fontSize, 'text.fontSize')
    assertUnitParity(admin.letterSpacing, mini.letterSpacing, 'text.letterSpacing')
    expect(admin.padding).toBe('8px 12px')
    expect(mini.padding).toBe('16rpx 24rpx')
  })

  it('button and image parity', () => {
    const btnAdmin = computeButtonStyle(SAMPLE.button, 'admin')
    const btnMini = computeButtonStyle(SAMPLE.button, 'mini')
    assertUnitParity(btnAdmin.fontSize, btnMini.fontSize, 'button.fontSize')
    expect(btnAdmin.background).toBe(btnMini.background)

    const imgAdmin = computeImageStyle(SAMPLE.image, 'admin')
    const imgMini = computeImageStyle(SAMPLE.image, 'mini')
    assertUnitParity(imgAdmin.height, imgMini.height, 'image.height')
    assertUnitParity(imgAdmin.borderRadius, imgMini.borderRadius, 'image.borderRadius')
  })

  it('tabs container and items parity across variants', () => {
    ;([SAMPLE.tabsLine, SAMPLE.tabsCard] as const).forEach((props, i) => {
      const admin = computeTabsContainerStyle(props, 'admin')
      const mini = computeTabsContainerStyle(props, 'mini')
      expect(admin.background).toBe(mini.background)
      if (admin.padding !== undefined) assertUnitParity(admin.padding as string, mini.padding as string, `tabs[${i}].padding`)
      const itemAdmin = computeTabItemStyle(props, 1, 1, 'admin')
      const itemMini = computeTabItemStyle(props, 1, 1, 'mini')
      assertUnitParity(itemAdmin.fontSize as string, itemMini.fontSize as string, `tabItem[${i}].fontSize`)
      expect(itemAdmin.color).toBe(itemMini.color)
    })
  })

  it('utility components parity', () => {
    const weatherAdmin = computeWeatherStyle(SAMPLE.weather, 'admin')
    const weatherMini = computeWeatherStyle(SAMPLE.weather, 'mini')
    assertUnitParity(weatherAdmin.padding as string, weatherMini.padding as string, 'weather.padding')
    assertUnitParity(weatherAdmin.borderRadius as string, weatherMini.borderRadius as string, 'weather.borderRadius')

    const progressAdmin = computeProgressBarStyle(SAMPLE.progress, 'admin')
    const progressMini = computeProgressBarStyle(SAMPLE.progress, 'mini')
    assertUnitParity(progressAdmin.borderRadius as string, progressMini.borderRadius as string, 'progress.borderRadius')

    const ringAdmin = computeProgressRingInnerStyle({ size: 120, strokeWidth: 8 }, 'admin')
    const ringMini = computeProgressRingInnerStyle({ size: 120, strokeWidth: 8 }, 'mini')
    assertUnitParity(ringAdmin.top as string, ringMini.top as string, 'ring.top')
    assertUnitParity(ringAdmin.width as string, ringMini.width as string, 'ring.width')

    const statAdmin = computeStatCardStyle(SAMPLE.statCard, 'admin')
    const statMini = computeStatCardStyle(SAMPLE.statCard, 'mini')
    assertUnitParity(statAdmin.padding as string, statMini.padding as string, 'statCard.padding')
  })

  it('never emits NaN units for dirty legacy values', () => {
    const dirty = { marginTop: 'invalid', paddingTop: NaN, borderRadius: null, borderWidth: '2' }
    const mini = computeWrapperStyle(dirty, 'mini')
    expect(mini.marginTop).toBe('0rpx')
    expect(mini.paddingTop).toBe('0rpx')
    expect(mini.borderRadius).toBe('0rpx')
    expect(String(mini.border)).not.toContain('NaN')
    expect(computeTextStyle({ lineHeight: 'oops' }, 'admin').lineHeight).toBe(1.6)
  })
})
