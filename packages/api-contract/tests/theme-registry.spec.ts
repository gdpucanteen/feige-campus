import { describe, expect, it } from 'vitest'
import {
  DEFAULT_THEME_REF,
  LOWCODE_THEMES,
  LOWCODE_THEME_DEFINITIONS,
  LOWCODE_THEME_TOKEN_NAMES,
  findThemeDefinition,
  resolveThemeTokens,
  themeCatalog,
} from '../src/lowcode/theme-registry'

describe('lowcode 主题注册表', () => {
  it('每套主题都覆盖全部 token 名（缺名会让端侧 token 解析失败）', () => {
    expect(LOWCODE_THEME_DEFINITIONS.length).toBeGreaterThanOrEqual(2)
    for (const def of LOWCODE_THEME_DEFINITIONS) {
      for (const token of LOWCODE_THEME_TOKEN_NAMES) {
        expect(def.tokens[token], `${def.ref} 缺 token ${token}`).toBeTruthy()
      }
    }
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

  it('resolveThemeTokens：未登记或未提供时回退默认主题（渲染兜底）', () => {
    const fallback = LOWCODE_THEMES[DEFAULT_THEME_REF]
    expect(resolveThemeTokens(undefined)).toBe(fallback)
    expect(resolveThemeTokens('theme-not-registered-v1')).toBe(fallback)
    const ocean = findThemeDefinition('theme-campus-ocean-v1')
    expect(ocean).toBeDefined()
    expect(resolveThemeTokens('theme-campus-ocean-v1')).toBe(ocean?.tokens)
  })

  it('默认主题 token 值与端侧既有基线一致（兼容不回归）', () => {
    expect(LOWCODE_THEMES[DEFAULT_THEME_REF]).toEqual({
      primary: '#1677ff',
      text: '#1f2329',
      'text-secondary': '#909399',
      warning: '#d48806',
      success: '#52c41a',
      danger: '#ff4d4f',
      background: '#f5f6fa',
      border: '#d9d9d9',
      surface: '#ffffff',
      'text-tertiary': '#c0c4cc',
      cta: '#1677ff',
    })
  })

  /**
   * 页面根以 theme.background 作底色、theme.text 作默认前景色。若两者亮度接近，
   * 未显式设色的节点就会落在「同色文字压在背景上」——用户看到的是一页空白。
   * 这条守护把「主题选了却不可读」挡在契约层。
   */
  it('每套主题的正文色与背景色亮度必须拉开（防同色不可读）', () => {
    const luminance = (hex: string): number => {
      const raw = hex.replace('#', '')
      const full = raw.length === 3 ? raw.split('').map((c) => c + c).join('') : raw
      const [r, g, b] = [0, 2, 4].map((i) => parseInt(full.slice(i, i + 2), 16) / 255)
      const lin = (c: number): number => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4)
      return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }
    for (const def of LOWCODE_THEME_DEFINITIONS) {
      const fg = luminance(def.tokens.text)
      const bg = luminance(def.tokens.background)
      const ratio = (Math.max(fg, bg) + 0.05) / (Math.min(fg, bg) + 0.05)
      // WCAG AA 正文阈值 4.5:1；主题是页面级正文，不得低于此线。
      expect(ratio, `${def.ref} 正文/背景对比度 ${ratio.toFixed(2)}:1 不足 4.5:1`).toBeGreaterThanOrEqual(4.5)
    }
  })

  it('themeCatalog 与定义同源（编辑器下拉候选）', () => {
    expect(themeCatalog()).toBe(LOWCODE_THEME_DEFINITIONS)
  })
})
