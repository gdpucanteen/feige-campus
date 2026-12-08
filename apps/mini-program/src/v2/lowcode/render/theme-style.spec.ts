import { describe, expect, it } from 'vitest'
import { findThemeDefinition } from '../../../../../../packages/api-contract/src/lowcode/theme-registry'
import { lowcodeThemeCssVars } from './theme-style'

function channel(value: number): number {
  const c = value / 255
  return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4
}
function luminance(hex: string): number {
  const v = hex.replace('#', '')
  const [r, g, b] = [0, 2, 4].map((i) => parseInt(v.slice(i, i + 2), 16))
  return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)
}
function contrast(a: string, b: string): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x)
  return (hi + 0.05) / (lo + 0.05)
}

describe('lowcodeThemeCssVars', () => {
  it('把主题 token 限定为根节点内的 --feige-* 变量，不依赖全局暗色属性', () => {
    const night = findThemeDefinition('theme-campus-night-v1')!
    const style = lowcodeThemeCssVars(night.tokens)!
    expect(style.background).toBe('#14161c')
    expect(style.color).toBe('#e6e8ee')
    expect(style['--feige-bg']).toBe('#14161c')
    expect(style['--feige-surface']).toBe('#1f2530')
    expect(style['--feige-text']).toBe('#e6e8ee')
    expect(style['--feige-text-secondary']).toBe('#9aa3b8')
    expect(style['--feige-border']).toBe('#3a4252')
    expect(style['--feige-hairline']).toBe('rgba(255, 255, 255, 0.15)')
    // 暗蓝主色上必须用深色前景，不能沿用全局浅色主题的白字。
    expect(style['--feige-primary-contrast']).toBe('#000000')
    expect(style['--feige-accent-contrast']).toBe('#000000')
    // 全局语义软底是浅色（#fffbeb/#ecfdf5/#fef2f2），不能直接落在暗色页上；
    // 暗色主题必须改成同语义色的低透明度叠加，截图才不会出现整块白条。
    for (const name of ['--feige-warning-bg', '--feige-success-bg', '--feige-danger-bg', '--feige-primary-soft']) {
      expect(style[name], name).toMatch(/^rgba\(\d+, \d+, \d+, 0\.16\)$/)
    }
    expect(style['--feige-warning-bg']).not.toBe('#fffbeb')
  })

  it('暗夜主题的正文/次级/三级文字在页面底和卡片面上都达到 AA 4.5:1', () => {
    const night = findThemeDefinition('theme-campus-night-v1')!
    const tokens = night.tokens
    const pairs = [
      ['text', 'background'],
      ['text', 'surface'],
      ['text-secondary', 'background'],
      ['text-secondary', 'surface'],
      ['text-tertiary', 'surface'],
    ] as const
    for (const [fg, bg] of pairs) {
      expect(contrast(tokens[fg], tokens[bg]), `${fg} on ${bg}`).toBeGreaterThanOrEqual(4.5)
    }
  })

  it('浅色主题不会被误写成暗色发丝线/黑字主色按钮', () => {
    const def = findThemeDefinition('theme-campus-default-v1')!
    const style = lowcodeThemeCssVars(def.tokens)!
    expect(style['--feige-hairline']).toBe('rgba(0, 0, 0, 0.1)')
    expect(style['--feige-primary-contrast']).toBe('#000000')
  })

  it('没有主题 token 时返回 undefined，保持原兜底而不是注入半套颜色', () => {
    // 「跟随小程序皮肤」= 表为空 / 未指定，两种情形都必须"一个变量都不写"：
    // 写成空对象会让调用方以为主题生效了，实际颜色来自全局皮肤。
    expect(lowcodeThemeCssVars(undefined)).toBeUndefined()
    expect(lowcodeThemeCssVars({})).toBeUndefined()
    expect(lowcodeThemeCssVars({ background: '' })).toBeUndefined()
  })
})
