import { describe, expect, it } from 'vitest'
import {
  computeButtonStyle,
  computeCardBodyPadding,
  computeDividerStyle,
  computeFloatButtonStyle,
  computeGridStyle,
  computeImageGroupGridStyle,
  computeImageStyle,
  computeNoticeStyle,
  computeProgressBarStyle,
  computeProgressRingInnerStyle,
  computeProgressRingStyle,
  computeSearchBarStyle,
  computeSpacerStyle,
  computeStatCardStyle,
  computeTagStyle,
  computeTextStyle,
  computeWeatherStyle,
  computeWrapperStyle,
} from './styles'

describe('page renderer style computation', () => {
  it('computes wrapper spacing, background, and border per platform', () => {
    expect(computeWrapperStyle({ marginTop: 4, paddingTop: 8, borderRadius: 6, bgColor: '#fff', borderWidth: 2, borderColor: '#abc' }, 'admin')).toEqual({
      marginTop: '4px', marginBottom: '0px', marginLeft: '0px', marginRight: '0px',
      paddingTop: '8px', paddingBottom: '0px', borderRadius: '6px', background: '#fff',
      border: '2px solid #abc', overflow: 'hidden',
    })
    expect(computeWrapperStyle({ bgColor: 'transparent', borderWidth: 0 }, 'mini').border).toBe('none')
    expect(computeWrapperStyle({}, 'mini').marginTop).toBe('0rpx')
  })

  it('uses text defaults and converts dimensional values for mini', () => {
    expect(computeTextStyle({ fontSize: 16, letterSpacing: 1, color: '#111' }, 'mini')).toMatchObject({
      fontSize: '32rpx', letterSpacing: '2rpx', color: '#111', fontWeight: 'normal', textAlign: 'left', wordBreak: 'break-word',
    })
  })

  it('maps image modes and applies width fallback', () => {
    expect(computeImageStyle({ height: 100, mode: 'aspectFill' }, 'admin')).toMatchObject({ width: '100%', height: '100px', objectFit: 'cover' })
    expect(computeImageStyle({ mode: 'aspectFit', width: '240px' }, 'admin').objectFit).toBe('contain')
    expect(computeImageStyle({ mode: 'center' }, 'admin').objectFit).toBe('contain')
    expect(computeImageStyle({ mode: 'scaleToFill' }, 'admin').objectFit).toBe('fill')
    expect(computeImageStyle({ mode: 'unknown' }, 'admin').objectFit).toBe('cover')
  })

  it('computes button variants and defaults', () => {
    expect(computeButtonStyle({ fullWidth: true, round: true, bold: true, bgColor: '#222', textColor: '#eee' }, 'mini')).toMatchObject({
      width: '100%', padding: '16rpx 48rpx', borderRadius: '48rpx', fontWeight: 'bold', background: '#222', color: '#eee',
    })
    expect(computeButtonStyle({}, 'admin')).toMatchObject({ width: 'auto', borderRadius: '6px', fontWeight: 'normal', background: '#4f46e5', color: '#fff' })
  })

  it('supports solid and dashed dividers, spacers, and card padding', () => {
    expect(computeDividerStyle({}, 'admin')).toMatchObject({ height: '1px', background: '#e8e8e8', margin: '8px 0', borderTop: 'none' })
    expect(computeDividerStyle({ dashed: true, height: 2, margin: 4, color: '#f00' }, 'mini')).toEqual({
      height: '4rpx', background: 'none', margin: '8rpx 0', borderTop: '2rpx dashed #f00',
    })
    expect(computeSpacerStyle({}, 'admin')).toEqual({ height: '16px', background: '#f5f5f5' })
    expect(computeCardBodyPadding({ bodyPadding: 10 }, 'mini')).toBe('20rpx')
  })

  it('computes notice, search, grid, and image-group layouts', () => {
    expect(computeNoticeStyle({}, 'admin')).toMatchObject({ background: '#fff7e6', padding: '8px 12px', gap: '8px', display: 'flex' })
    expect(computeSearchBarStyle({ shape: 'round' }, 'mini').borderRadius).toBe('40rpx')
    expect(computeSearchBarStyle({ shape: 'square' }, 'admin').borderRadius).toBe('4px')
    expect(computeGridStyle({ columns: 3 }, 'admin')).toEqual({ display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: '8px' })
    expect(computeImageGroupGridStyle({ columns: 2, gap: 12 }, 'mini')).toEqual({ display: 'grid', gridTemplateColumns: 'repeat(2, 1fr)', gap: '24rpx' })
  })

  it('handles weather variants and their visual branches', () => {
    expect(computeWeatherStyle({ variant: 'glass', bgColor: '#fff', borderRadius: 8, paddingTop: 10 }, 'admin')).toMatchObject({ background: 'transparent', borderRadius: '8px', padding: '10px 16px', boxShadow: 'none' })
    expect(computeWeatherStyle({ variant: 'horizontal' }, 'mini').boxShadow).toBe('0 4rpx 24rpx rgba(0,0,0,0.06)')
    expect(computeWeatherStyle({ variant: 'compact' }, 'admin').background).toBe('#fff')
  })

  it('clamps progress values and renders striped or animated bars', () => {
    expect(computeProgressBarStyle({ value: 150, max: 100 }, 'admin')).toMatchObject({ width: '100%', transition: 'width 0.6s ease', background: 'linear-gradient(90deg, #4f46e5, #6366f1)' })
    expect(computeProgressBarStyle({ value: -5, max: 100, striped: true, animated: true, borderRadius: 4 }, 'mini')).toMatchObject({ width: '0%', transition: 'width 0.8s ease', borderRadius: '8rpx' })
    expect(computeProgressBarStyle({ value: 25, max: 50, striped: true }, 'admin').background).toContain('repeating-linear-gradient')
    expect(computeProgressBarStyle({}, 'admin').width).toBe('60%')
    expect(computeProgressBarStyle({ value: 0 }, 'admin').width).toBe('0%')
  })

  it('renders progress rings and inner cutouts with safe background fallback', () => {
    expect(computeProgressRingStyle({ value: 125, max: 100, size: 50 }, 'mini')).toMatchObject({ width: '100rpx', height: '100rpx', background: 'conic-gradient(#4f46e5 100%, #e8e8e8 100%)' })
    expect(computeProgressRingStyle({}, 'admin').background).toBe('conic-gradient(#4f46e5 75%, #e8e8e8 75%)')
    expect(computeProgressRingInnerStyle({ size: 50, strokeWidth: 6, bgColor: 'transparent' }, 'admin')).toMatchObject({ width: '38px', height: '38px', background: '#f5f5f5', top: '6px', left: '6px' })
    expect(computeProgressRingInnerStyle({ size: 50, strokeWidth: 6, bgColor: '#fff' }, 'mini').background).toBe('#fff')
  })

  it('computes stat card gradients and tag color, border, and background precedence', () => {
    expect(computeStatCardStyle({}, 'admin')).toMatchObject({ background: 'linear-gradient(135deg, #667eea, #764ba2)', borderRadius: '16px', padding: '20px 20px' })
    expect(computeTagStyle({ color: '#f00' }, { tagBg: '#fee', tagBorder: true, gap: 2, tagRadius: 5, textSize: 12 }, 'mini')).toMatchObject({ color: '#f00', background: '#fee', border: '2rpx solid #f00', borderRadius: '10rpx', marginRight: '4rpx' })
    expect(computeTagStyle({}, { tagBorder: false, tagBg: 'transparent' }, 'admin').background).toBe('#4f46e515')
    expect(computeTagStyle({}, { tagBorder: true }, 'admin').background).toBe('transparent')
  })

  it('places floating buttons in each supported corner and falls back safely', () => {
    const common = { size: 40, offsetBottom: 10, offsetSide: 12 }
    expect(computeFloatButtonStyle({ ...common, position: 'bottom-right' }, 'admin')).toMatchObject({ bottom: '10px', right: '12px' })
    expect(computeFloatButtonStyle({ ...common, position: 'bottom-left' }, 'admin')).toMatchObject({ bottom: '10px', left: '12px' })
    expect(computeFloatButtonStyle({ ...common, position: 'top-right' }, 'mini')).toMatchObject({ top: '20rpx', right: '24rpx', width: '80rpx' })
    expect(computeFloatButtonStyle({ ...common, position: 'top-left' }, 'admin')).toMatchObject({ top: '10px', left: '12px' })
    expect(computeFloatButtonStyle({ ...common, position: 'center' }, 'admin')).not.toHaveProperty('top')
  })
})
