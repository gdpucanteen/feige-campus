/**
 * normalize-style 归一化测试（第十五轮，2026-10-25）。
 *
 * normalize-style 是每个节点 style 落到端上（H5/小程序）的第一道转换：
 * rpx/percent 换算、token 解析（失败必须可见）、border 简写、fontSize 双通道同源算式。
 * 此前无测试——一旦这里回归，所有页面所有节点的样式都会错位（且大多静默）。
 */
import { describe, expect, it } from 'vitest'
import { normalizeLowcodeStyle } from './normalize-style'
import type { components } from '@api-schema'

type LowcodeStyle = components['schemas']['LowcodeStyle']

const THEME = {
  primary: '#1677ff',
  text: '#1f2329',
  warning: '#d48806',
}

describe('normalizeLowcodeStyle', () => {
  it('数字长度一律 rpx；percent/受限串原样保留', () => {
    const { style, issues } = normalizeLowcodeStyle(
      { width: 200, height: '50%' } as unknown as LowcodeStyle,
      THEME,
    )
    expect(style).toMatchObject({ width: '200rpx', height: '50%' })
    expect(issues).toEqual([])
  })

  it('left/top 出现即注入绝对定位', () => {
    const { style } = normalizeLowcodeStyle({ left: 12 } as unknown as LowcodeStyle, THEME)
    expect(style).toMatchObject({ left: '12rpx', position: 'absolute' })
  })

  it('padding/margin 简写按 length 对象输出', () => {
    const { style } = normalizeLowcodeStyle(
      { padding: { value: 24, unit: 'rpx' }, margin: { value: 12, unit: 'rpx' } } as unknown as LowcodeStyle,
      THEME,
    )
    expect(style.padding).toBe('24rpx')
    expect(style.margin).toBe('12rpx')
  })

  it('token 解析：命中取主题值；未定义 token 丢弃属性并产 issue（失败可见）', () => {
    const ok = normalizeLowcodeStyle({ color: 'token:primary' } as unknown as LowcodeStyle, THEME)
    expect(ok.style.color).toBe('#1677ff')
    expect(ok.issues).toEqual([])

    const bad = normalizeLowcodeStyle({ color: 'token:undefined-token' } as unknown as LowcodeStyle, THEME)
    expect(bad.style.color).toBeUndefined()
    expect(bad.issues.join(' ')).toContain('undefined-token')
  })

  it('fontSize 双通道同源：calc(Nrpx * var(--feige-font-scale, 1))（与组件内算式一致）', () => {
    const { style } = normalizeLowcodeStyle({ fontSize: 28 } as unknown as LowcodeStyle, THEME)
    expect(style['font-size']).toBe('calc(28rpx * var(--feige-font-scale, 1))')
  })

  it('fontWeight/textAlign 直传；borderRadius 转 rpx', () => {
    const { style } = normalizeLowcodeStyle(
      { fontWeight: 700, textAlign: 'center', borderRadius: 12 } as unknown as LowcodeStyle,
      THEME,
    )
    expect(style['font-weight']).toBe(700)
    expect(style['text-align']).toBe('center')
    expect(style['border-radius']).toBe('12rpx')
  })

  it('borderWidth+borderColor 组合为 border 简写；缺 borderColor 产 issue；只有 borderColor 走 border-color', () => {
    const full = normalizeLowcodeStyle(
      { borderWidth: 1, borderColor: 'token:primary' } as unknown as LowcodeStyle,
      THEME,
    )
    expect(full.style.border).toBe('1rpx solid #1677ff')

    const missingColor = normalizeLowcodeStyle({ borderWidth: 1 } as unknown as LowcodeStyle, THEME)
    expect(missingColor.style.border).toBeUndefined()
    expect(missingColor.issues.join(' ')).toContain('borderColor')

    const colorOnly = normalizeLowcodeStyle({ borderColor: 'token:warning' } as unknown as LowcodeStyle, THEME)
    expect(colorOnly.style['border-color']).toBe('#d48806')
  })

  it('boxShadow/opacity/overflow 直传', () => {
    const { style } = normalizeLowcodeStyle(
      { boxShadow: '0 4rpx 12rpx rgba(0,0,0,0.08)', opacity: 0.5, overflow: 'hidden' } as unknown as LowcodeStyle,
      THEME,
    )
    expect(style['box-shadow']).toBe('0 4rpx 12rpx rgba(0,0,0,0.08)')
    expect(style.opacity).toBe('0.5')
    expect(style.overflow).toBe('hidden')
  })

  it('style 缺省：空样式无 issue', () => {
    const { style, issues } = normalizeLowcodeStyle(undefined, THEME)
    expect(style).toEqual({})
    expect(issues).toEqual([])
  })
})
