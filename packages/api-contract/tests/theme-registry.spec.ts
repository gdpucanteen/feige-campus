import { describe, expect, it } from 'vitest'
import {
  DEFAULT_THEME_REF,
  INHERIT_THEME_REF,
  LOWCODE_THEMES,
  LOWCODE_THEME_DEFINITIONS,
  LOWCODE_THEME_TOKEN_NAMES,
  findThemeDefinition,
  isInheritTheme,
  resolveThemeTokens,
  themeCatalog,
} from '../src/lowcode/theme-registry'

describe('lowcode 主题注册表', () => {
  it('每套配色主题都覆盖全部 token 名（缺名会让端侧 token 解析失败）', () => {
    const tokenThemes = LOWCODE_THEME_DEFINITIONS.filter((def) => def.inheritsSkin !== true)
    expect(tokenThemes.length).toBeGreaterThanOrEqual(2)
    for (const def of tokenThemes) {
      for (const token of LOWCODE_THEME_TOKEN_NAMES) {
        expect(def.tokens[token], `${def.ref} 缺 token ${token}`).toBeTruthy()
      }
    }
  })

  it('「跟随小程序皮肤」是唯一不带 token 的主题，且不可被误当成配色', () => {
    const inherits = LOWCODE_THEME_DEFINITIONS.filter((def) => def.inheritsSkin === true)
    expect(inherits).toHaveLength(1)
    expect(inherits[0]!.ref).toBe(INHERIT_THEME_REF)
    expect(Object.keys(inherits[0]!.tokens)).toHaveLength(0)
    expect(inherits[0]!.withdrawn).not.toBe(true)
  })

  it('ref 唯一且匹配 schema 的 themeRef 形态', () => {
    const refs = LOWCODE_THEME_DEFINITIONS.map((def) => def.ref)
    expect(new Set(refs).size).toBe(refs.length)
    for (const ref of refs) expect(ref).toMatch(/^theme-[a-z0-9][a-z0-9-]{0,62}$/)
  })

  it('契约中文标签齐备（门禁 check-registry-labels 的输入）', () => {
    for (const def of LOWCODE_THEME_DEFINITIONS) {
      expect(def.displayName.length).toBeGreaterThan(0)
      expect(def.description.length).toBeGreaterThan(0)
    }
  })

  it('LOWCODE_THEMES 由定义派生，与定义不分叉', () => {
    expect(Object.keys(LOWCODE_THEMES).length).toBe(LOWCODE_THEME_DEFINITIONS.length)
    for (const def of LOWCODE_THEME_DEFINITIONS) {
      expect(LOWCODE_THEMES[def.ref]).toEqual(def.tokens)
    }
  })

  it('findThemeDefinition：命中 / 未登记 / 空值', () => {
    expect(findThemeDefinition(DEFAULT_THEME_REF)?.ref).toBe(DEFAULT_THEME_REF)
    expect(findThemeDefinition('theme-not-registered-v1')).toBeUndefined()
    expect(findThemeDefinition(undefined)).toBeUndefined()
    expect(findThemeDefinition('')).toBeUndefined()
  })

  it('暗夜主题恢复可选：token 完整，且不再标记 withdrawn', () => {
    const night = findThemeDefinition('theme-campus-night-v1')
    expect(night, '主题定义必须存在').toBeDefined()
    expect(night?.withdrawn).not.toBe(true)
    expect(night?.tokens.text).toBe('#e6e8ee')
    expect(night?.tokens.background).toBe('#14161c')
    // 七套配色 + 「跟随皮肤」都必须可选；漏标 withdrawn 会让编辑器下拉少一项却查不到原因。
    const selectable = LOWCODE_THEME_DEFINITIONS.filter((def) => def.withdrawn !== true)
    expect(selectable).toHaveLength(8)
    expect(selectable.some((def) => def.ref === 'theme-campus-night-v1')).toBe(true)
    expect(selectable.some((def) => def.ref === INHERIT_THEME_REF)).toBe(true)
  })

  it('resolveThemeTokens：未登记回退默认；跟随皮肤/未指定返回 undefined', () => {
    const fallback = LOWCODE_THEMES[DEFAULT_THEME_REF]
    // 未指定与「跟随皮肤」是同一语义：不覆盖任何令牌，页面跟随当前皮肤。
    expect(resolveThemeTokens(undefined)).toBeUndefined()
    expect(resolveThemeTokens(INHERIT_THEME_REF)).toBeUndefined()
    expect(isInheritTheme(undefined)).toBe(true)
    expect(isInheritTheme(INHERIT_THEME_REF)).toBe(true)
    expect(isInheritTheme('theme-campus-ocean-v1')).toBe(false)
    // 脏数据（已下架/拼错）仍回退默认配色，保证渲染不炸。
    expect(resolveThemeTokens('theme-not-registered-v1')).toBe(fallback)
    const ocean = findThemeDefinition('theme-campus-ocean-v1')
    expect(ocean).toBeDefined()
    expect(resolveThemeTokens('theme-campus-ocean-v1')).toBe(ocean?.tokens)
  })

  it('默认主题 token 值与端侧既有基线一致（兼容不回归）', () => {
    expect(LOWCODE_THEMES[DEFAULT_THEME_REF]).toEqual({
      primary: '#1677ff',
      text: '#1f2329',
      'text-secondary': '#5c6370',
      warning: '#d48806',
      success: '#52c41a',
      danger: '#ff4d4f',
      background: '#f5f6fa',
      border: '#d9d9d9',
      surface: '#ffffff',
      'text-tertiary': '#666b78',
      cta: '#1677ff',
    })
  })

  /**
   * 页面根以 theme.background 作底色、theme.text 作默认前景色；卡片又以 surface 作底色。
   * 正文/次要/辅助三级文字都会用于真实的小字（描述、时间、计数），不能只保证正文。
   * 这条守护把「主题选了却读不清」挡在契约层。
   */
  it('每套主题三级文字在 background/surface 上都达到 AA 4.5:1', () => {
    const luminance = (hex: string): number => {
      const raw = hex.replace('#', '')
      const full = raw.length === 3 ? raw.split('').map((c) => c + c).join('') : raw
      const [r, g, b] = [0, 2, 4].map((i) => parseInt(full.slice(i, i + 2), 16) / 255)
      const lin = (c: number): number => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4)
      return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }
    const contrast = (a: string, b: string): number => {
      const la = luminance(a)
      const lb = luminance(b)
      return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05)
    }
    for (const def of LOWCODE_THEME_DEFINITIONS) {
      if (def.inheritsSkin === true) continue
      for (const fgKey of ['text', 'text-secondary', 'text-tertiary'] as const) {
        for (const bgKey of ['background', 'surface'] as const) {
          const ratio = contrast(def.tokens[fgKey], def.tokens[bgKey])
          expect(
            ratio,
            `${def.ref} ${fgKey}/${bgKey} 对比度 ${ratio.toFixed(2)}:1 不足 4.5:1`,
          ).toBeGreaterThanOrEqual(4.5)
        }
      }
    }
  })

  it('themeCatalog 与定义同源（编辑器下拉候选）', () => {
    expect(themeCatalog()).toBe(LOWCODE_THEME_DEFINITIONS)
  })
})
