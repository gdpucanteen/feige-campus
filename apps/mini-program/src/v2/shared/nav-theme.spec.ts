/**
 * 底栏兜底色与设计令牌的一致性（2026-11-11）。
 *
 * 这个用例存在的理由：`nav-theme.ts` 里的灰阶必须与 `design-tokens.scss` 的 tertiary 档同值，
 * 否则「H5 底栏」与「weapp 底栏」会和页面正文用两种灰，而且看不出来——两边分别取色，
 * 谁都不会报错。这里把 SCSS 真读出来比对，漂移当场变红。
 *
 * 另外钉住选中态的对比度下限：`foreground` 是"比正文更亮/更暗"的那一档，如果谁把它
 * 改成浅灰，标签会糊在底上——这个数字不写死在注释里，写在断言里。
 */
import { readFileSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { NAV_THEME_COLORS, navThemeColors } from './nav-theme'

/**
 * 拿 SCSS 的路径：`import.meta.url` 在本仓的测试变换下不一定带 `file:` 前缀（实测报
 * `The URL must be of scheme file`），所以带一条 cwd 兜底——vitest 在本包目录里跑，
 * `src/v2/shared/` 相对 cwd 稳定。
 */
function tokensPath(): string {
  try {
    const url = import.meta.url
    if (typeof url === 'string' && url.startsWith('file:')) return fileURLToPath(url.replace('nav-theme.spec.ts', 'design-tokens.scss'))
  } catch {
    // 落到下面的 cwd 兜底
  }
  return path.join(process.cwd(), 'src', 'v2', 'shared', 'design-tokens.scss')
}

const TOKENS_PATH = tokensPath()
const tokens = readFileSync(TOKENS_PATH, 'utf8')

function blockAt(source: string, startIndex: number): string {
  let depth = 0
  for (let i = startIndex; i < source.length; i += 1) {
    if (source[i] === '{') depth += 1
    else if (source[i] === '}') {
      depth -= 1
      if (depth === 0) return source.slice(startIndex, i + 1)
    }
  }
  throw new Error('未闭合的样式块')
}

/** 浅色令牌在 `page {` 里；深色在 `@mixin feige-dark-vars {`（被 data-theme 与媒体查询两处共用）。 */
function tokenValue(blockAnchor: string, name: string): string {
  const at = tokens.indexOf(blockAnchor)
  if (at < 0) throw new Error(`找不到令牌块：${blockAnchor}`)
  const block = blockAt(tokens, tokens.indexOf('{', at))
  const match = block.match(new RegExp(`${name}:\\s*(#[0-9a-fA-F]{6})`))
  if (match === null) throw new Error(`块 ${blockAnchor} 里没有 ${name}`)
  return match[1].toLowerCase()
}

function channel(value: number): number {
  const c = value / 255
  return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4
}

function luminance(hex: string): number {
  const n = Number.parseInt(hex.slice(1), 16)
  return 0.2126 * channel((n >> 16) & 0xff) + 0.7152 * channel((n >> 8) & 0xff) + 0.0722 * channel(n & 0xff)
}

function contrast(a: string, b: string): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x)
  return (hi + 0.05) / (lo + 0.05)
}

describe('底栏兜底色', () => {
  it('未选中灰阶与 design-tokens 的 tertiary 档同值（浅/深都要对上）', () => {
    expect(NAV_THEME_COLORS.light.muted).toBe(tokenValue('page {', '--feige-text-tertiary'))
    expect(NAV_THEME_COLORS.dark.muted).toBe(tokenValue('@mixin feige-dark-vars {', '--feige-text-tertiary'))
  })

  it('选中态对比度：浅色压白底、深色压 #101010，都远高于正文 4.5 线', () => {
    expect(contrast(NAV_THEME_COLORS.light.foreground, '#ffffff')).toBeGreaterThan(12)
    expect(contrast(NAV_THEME_COLORS.dark.foreground, '#101010')).toBeGreaterThan(12)
  })

  it('按主题取色：两端共用同一入口，不会一端深一端浅', () => {
    expect(navThemeColors(true)).toEqual(NAV_THEME_COLORS.dark)
    expect(navThemeColors(false)).toEqual(NAV_THEME_COLORS.light)
  })

  /**
   * weapp 的 `custom-tab-bar/index.js` 被 Taro 按 script 解析：写 `import` 直接编译失败
   * （`'import' and 'export' may appear only with sourceType: module`），写 `require` 又解析不到 `.ts`
   * （`Cannot find module '../v2/shared/nav-theme'`）——两条路都实测过了。所以那边只能保留字面量，
   * 用这个用例对读兜住：谁把灰阶改成第三个数而没同步，这里立刻红。
   */
  it('weapp 底栏的字面量与共享常量逐字一致（该文件无法 import，只能对读）', () => {
    const tabbar = readFileSync(path.join(process.cwd(), 'src', 'custom-tab-bar', 'index.js'), 'utf8')
    const fg = tabbar.match(/const themeFg = dark \? '([^']+)' : '([^']+)'/)
    const mut = tabbar.match(/const themeMut = dark \? '([^']+)' : '([^']+)'/)
    expect(fg).not.toBeNull()
    expect(mut).not.toBeNull()
    // 顺序是 dark ? 深 : 浅
    expect([fg![1], fg![2]]).toEqual([NAV_THEME_COLORS.dark.foreground, NAV_THEME_COLORS.light.foreground])
    expect([mut![1], mut![2]]).toEqual([NAV_THEME_COLORS.dark.muted, NAV_THEME_COLORS.light.muted])
  })

  it('H5 底栏不再自带一份字面量（H5 走共享常量，只有 weapp 因编译限制保留）', () => {
    const appTs = readFileSync(path.join(process.cwd(), 'src', 'app.ts'), 'utf8')
    expect(appTs).toContain('navThemeColors(dark)')
    expect(appTs).not.toMatch(/const themeMut = dark \?/)
  })
})
