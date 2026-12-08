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
    expect(style).toMatchObject({ width: 'calc(200 * var(--feige-rpx))', height: '50%' })
    expect(issues).toEqual([])
  })

  it('left/top 出现即注入绝对定位', () => {
    const { style } = normalizeLowcodeStyle({ left: 12 } as unknown as LowcodeStyle, THEME)
    expect(style).toMatchObject({ left: 'calc(12 * var(--feige-rpx))', position: 'absolute' })
  })

  it('padding/margin 简写按 length 对象输出', () => {
    const { style } = normalizeLowcodeStyle(
      { padding: { value: 24, unit: 'rpx' }, margin: { value: 12, unit: 'rpx' } } as unknown as LowcodeStyle,
      THEME,
    )
    expect(style.padding).toBe('calc(24 * var(--feige-rpx))')
    expect(style.margin).toBe('calc(12 * var(--feige-rpx))')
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
    expect(style['font-size']).toBe('calc(28 * var(--feige-rpx) * var(--feige-font-scale, 1))')
  })

  it('fontWeight/textAlign 直传；borderRadius 转 rpx', () => {
    const { style } = normalizeLowcodeStyle(
      { fontWeight: 700, textAlign: 'center', borderRadius: 12 } as unknown as LowcodeStyle,
      THEME,
    )
    expect(style['font-weight']).toBe(700)
    expect(style['text-align']).toBe('center')
    expect(style['border-radius']).toBe('calc(12 * var(--feige-rpx))')
  })

  it('borderWidth+borderColor 组合为 border 简写；缺 borderColor 产 issue；只有 borderColor 走 border-color', () => {
    const full = normalizeLowcodeStyle(
      { borderWidth: 1, borderColor: 'token:primary' } as unknown as LowcodeStyle,
      THEME,
    )
    expect(full.style.border).toBe('calc(1 * var(--feige-rpx)) solid #1677ff')

    const missingColor = normalizeLowcodeStyle({ borderWidth: 1 } as unknown as LowcodeStyle, THEME)
    expect(missingColor.style.border).toBeUndefined()
    expect(missingColor.issues.join(' ')).toContain('borderColor')

    const colorOnly = normalizeLowcodeStyle({ borderColor: 'token:warning' } as unknown as LowcodeStyle, THEME)
    expect(colorOnly.style['border-color']).toBe('#d48806')
  })

  // ---------- 2026-11-09 逐边边框：只留一条发丝线 ----------
  it('逐边边框：四边简写之外单边覆盖；width=0 拆边；只给边色只改该边颜色', () => {
    const hairline = normalizeLowcodeStyle({
      borderWidth: 1,
      borderColor: '#000000',
      borderBottomWidth: 1,
      borderBottomColor: 'token:primary',
      borderTopWidth: 0,
    } as unknown as LowcodeStyle, THEME)
    expect(hairline.issues).toEqual([])
    expect(hairline.style.border).toBe('calc(1 * var(--feige-rpx)) solid #000000')
    expect(hairline.style['border-bottom']).toBe('calc(1 * var(--feige-rpx)) solid #1677ff')
    expect(hairline.style['border-top-width']).toBe('0')
    expect(hairline.style['border-top-style']).toBe('none')

    const dotted = normalizeLowcodeStyle({
      borderWidth: 2,
      borderColor: '#333333',
      borderStyle: 'dotted',
    } as unknown as LowcodeStyle, THEME)
    expect(dotted.style.border).toBe('calc(2 * var(--feige-rpx)) dotted #333333')

    const colorOnly = normalizeLowcodeStyle({
      borderRightColor: 'token:warning',
      borderLeftWidth: 3,
      borderColor: '#444444',
    } as unknown as LowcodeStyle, THEME)
    expect(colorOnly.issues).toEqual([])
    expect(colorOnly.style['border-left']).toBe('calc(3 * var(--feige-rpx)) solid #444444')
    expect(colorOnly.style['border-right-color']).toBe('#d48806')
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

  // ---------- 2026-10-28 自定义能力补齐：改配置真生效断言 ----------
  it('四向独立间距：marginTop(距前一行)/marginBottom(后面空行)/左右、padding 四向各就各位', () => {
    const { style, issues } = normalizeLowcodeStyle({
      marginTop: { value: 16, unit: 'rpx' },
      marginRight: { value: 8, unit: 'px' },
      marginBottom: { value: 24, unit: 'rpx' },
      marginLeft: { value: 50, unit: 'percent' },
      paddingTop: { value: 10, unit: 'rpx' },
      paddingRight: { value: 12, unit: 'rpx' },
      paddingBottom: { value: 14, unit: 'rpx' },
      paddingLeft: { value: 16, unit: 'rpx' },
    }, THEME)
    expect(issues).toEqual([])
    expect(style['margin-top']).toBe('calc(16 * var(--feige-rpx))')
    expect(style['margin-right']).toBe('8px')
    expect(style['margin-bottom']).toBe('calc(24 * var(--feige-rpx))')
    expect(style['margin-left']).toBe('50%')
    expect(style['padding-top']).toBe('calc(10 * var(--feige-rpx))')
    expect(style['padding-right']).toBe('calc(12 * var(--feige-rpx))')
    expect(style['padding-bottom']).toBe('calc(14 * var(--feige-rpx))')
    expect(style['padding-left']).toBe('calc(16 * var(--feige-rpx))')
  })

  it('简写与单向共存：单向后写、CSS 级联逐向覆盖简写', () => {
    const { style } = normalizeLowcodeStyle({
      margin: { value: 10, unit: 'rpx' },
      marginTop: { value: 40, unit: 'rpx' },
    }, THEME)
    expect(style.margin).toBe('calc(10 * var(--feige-rpx))')
    expect(style['margin-top']).toBe('calc(40 * var(--feige-rpx))')
  })

  it('四角独立圆角：tl/tr/bl/br 各自转 rpx，与简写共存时逐角覆盖', () => {
    const { style, issues } = normalizeLowcodeStyle({
      borderRadius: 8,
      borderTopLeftRadius: 20,
      borderTopRightRadius: 16,
      borderBottomLeftRadius: 12,
      borderBottomRightRadius: 24,
    }, THEME)
    expect(issues).toEqual([])
    expect(style['border-radius']).toBe('calc(8 * var(--feige-rpx))')
    expect(style['border-top-left-radius']).toBe('calc(20 * var(--feige-rpx))')
    expect(style['border-top-right-radius']).toBe('calc(16 * var(--feige-rpx))')
    expect(style['border-bottom-left-radius']).toBe('calc(12 * var(--feige-rpx))')
    expect(style['border-bottom-right-radius']).toBe('calc(24 * var(--feige-rpx))')
  })

  it('字体三键：lineHeight 无单位倍数、letterSpacing rpx、fontFamily 直传', () => {
    const { style, issues } = normalizeLowcodeStyle({
      lineHeight: 1.5,
      letterSpacing: 2,
      fontFamily: 'PingFang SC',
    }, THEME)
    expect(issues).toEqual([])
    expect(style['line-height']).toBe('1.5')
    expect(style['letter-spacing']).toBe('calc(2 * var(--feige-rpx))')
    expect(style['font-family']).toBe('PingFang SC')
  })

  it('weapp 端保留原生 rpx，H5 端用 --feige-rpx 变量（避免 style 属性整条失效）', () => {
    const prev = process.env.TARO_ENV
    try {
      process.env.TARO_ENV = 'weapp'
      const weapp = normalizeLowcodeStyle({ width: 120, fontSize: 28 } as unknown as LowcodeStyle, THEME)
      expect(weapp.style.width).toBe('120rpx')
      expect(weapp.style['font-size']).toBe('calc(28rpx * var(--feige-font-scale, 1))')

      process.env.TARO_ENV = 'h5'
      const h5 = normalizeLowcodeStyle({ width: 120, fontSize: 28 } as unknown as LowcodeStyle, THEME)
      expect(h5.style.width).toBe('calc(120 * var(--feige-rpx))')
      expect(h5.style['font-size']).toBe('calc(28 * var(--feige-rpx) * var(--feige-font-scale, 1))')
    } finally {
      if (prev === undefined) delete process.env.TARO_ENV
      else process.env.TARO_ENV = prev
    }
  })
})
