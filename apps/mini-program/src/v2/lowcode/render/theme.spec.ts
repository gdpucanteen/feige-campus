import { describe, expect, it } from 'vitest'
import { readFileSync, readdirSync } from 'node:fs'
import { resolve } from 'node:path'
import { pageSurfaceStyle, resolveThemeTokens, themeSurfaceStyle } from './theme'

describe('themeSurfaceStyle：主题必须落到页面根，而不是只影响 token:xxx', () => {
  it('缺主题不硬塞值，保持全局默认', () => {
    expect(themeSurfaceStyle(undefined)).toEqual({})
  })

  it('暗夜主题同时给出根底色/正文色和组件 CSS 变量', () => {
    const style = themeSurfaceStyle(resolveThemeTokens('theme-campus-night-v1'))
    expect(style.backgroundColor).toBe('#14161c')
    expect(style.color).toBe('#e6e8ee')
    expect(style['--feige-surface']).toBe('#1f2530')
    expect(style['--feige-text']).toBe('#e6e8ee')
    expect(style['--feige-border']).toBe('#3a4252')
    expect(style['--feige-primary']).toBe('#4c8dff')
  })

  it('未登记主题回退默认主题，不产生空变量', () => {
    const style = themeSurfaceStyle(resolveThemeTokens('theme-does-not-exist'))
    expect(style.backgroundColor).toBe('#f5f6fa')
    expect(Object.values(style).every((value) => value !== '')).toBe(true)
  })

  it('页面手填底色优先于主题底色，但主题变量不被清掉', () => {
    const style = pageSurfaceStyle(resolveThemeTokens('theme-campus-night-v1'), '#f9fafb')
    expect(style.backgroundColor).toBe('#f9fafb')
    expect(style['--feige-bg']).toBe('#f9fafb')
    expect(style['--feige-surface']).toBe('#1f2530')
    expect(style['--feige-text']).toBe('#e6e8ee')
  })

  it('页面底色为空串时回落到主题底色', () => {
    const style = pageSurfaceStyle(resolveThemeTokens('theme-campus-night-v1'), '   ')
    expect(style.backgroundColor).toBe('#14161c')
  })

  it('「跟随小程序皮肤」：一个变量都不写，壳内组件直接吃全局皮肤令牌', () => {
    // 这是 2026-12-01 的核心约定：低代码区块不能再自带一套"校园蓝"，
    // 否则用户切到明亮黄后，运营发布过的区块仍是蓝底灰卡。
    const inherit = resolveThemeTokens('theme-inherit-skin')
    expect(inherit).toBeUndefined()
    expect(themeSurfaceStyle(inherit)).toEqual({})
    expect(pageSurfaceStyle(inherit, undefined)).toEqual({})
    // 未指定主题 = 同一种语义（跟皮肤），不是"回退校园蓝"。
    expect(themeSurfaceStyle(resolveThemeTokens(undefined))).toEqual({})
  })

  it('跟随皮肤时仍尊重运营手填的页面底色', () => {
    const style = pageSurfaceStyle(resolveThemeTokens('theme-inherit-skin'), '#fdf6ef')
    expect(style).toEqual({ background: '#fdf6ef', backgroundColor: '#fdf6ef', '--feige-bg': '#fdf6ef' })
  })

  it('低代码组件不新增写死色：换主题时卡面/正文才有机会整体跟随', () => {
    // 白点/危险确认色属于“图形/语义强调”，不随页面正文主题变化；新增写死色必须显式进白名单。
    const allow = new Map<string, string[]>([
      ['LowcodeBannerCarousel.vue', ['rgba(255, 255, 255, 0.5)']],
      ['LowcodeSettingsAccount.vue', ['#ed4956']],
    ])
    const dir = resolve(process.cwd(), 'src/v2/lowcode/render/components')
    const unexpected: string[] = []
    for (const file of readdirSync(dir).filter((name) => name.endsWith('.vue'))) {
      const source = readFileSync(resolve(dir, file), 'utf8')
        .replace(/\/\*[\s\S]*?\*\//g, '')
        .replace(/\/\/[^\n]*/g, '')
      const colors = [
        ...source.matchAll(/#[0-9a-f]{3,8}\b/gi),
        ...source.matchAll(/rgba?\([^)]*\)/gi),
      ].map((match) => match[0])
      const allowed = allow.get(file) ?? []
      for (const color of colors) {
        if (!allowed.includes(color)) unexpected.push(`${file}: ${color}`)
      }
    }
    expect(unexpected, `以下组件写死了颜色，换主题会分叉：${unexpected.join(', ')}`).toEqual([])
  })
})
