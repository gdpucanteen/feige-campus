/**
 * 动作与令牌完整性守护（第十一轮，2026-10-25）。
 *
 * 用户点击按钮触发动作，两处断链会让"点了没反应/颜色没生效"：
 *  1. NATIVE_BUSINESS_ACTIONS 跳转目标路径不在 app.config 注册 → 点击黑屏/页面不存在；
 *  2. 模板/注册表引用 `token:xxx` 但主题表没有该 token → 端侧解析失败丢弃属性，
 *     颜色/背景静默不生效（如跑腿下单按钮 bgColor token:cta 未定义 = 按钮无背景色）。
 * 本守护把两处机械钉死。
 */
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { NATIVE_BUSINESS_ACTIONS } from '../action/action-executor'
import { LOWCODE_THEME_TOKEN_NAMES } from '../../../../../../packages/api-contract/src/lowcode/theme-registry'

/** app.config.ts 静态清单提取：主包 pages + 分包（root 拼接）+ tabBar pagePath + customRoutes 值。 */
function registeredMiniProgramPages(): Set<string> {
  const raw = readFileSync(`${process.cwd()}/src/app.config.ts`, 'utf8')
  const pages = new Set<string>()
  for (const m of raw.matchAll(/'(\/?(?:v2\/)[^']*?\/index)'/g)) {
    pages.add(m[1].replace(/^\//, ''))
  }
  // 分包（含 2026-12-01 起的"单页分包"一行写法 root + pages: ['index']）
  for (const block of raw.matchAll(/root: '([^']+)',\s*pages: \[([\s\S]*?)\]/g)) {
    const root = block[1].replace(/^\//, '')
    for (const m of block[2].matchAll(/'([^']+)'/g)) {
      const rel = m[1].replace(/^\//, '')
      pages.add(rel === 'index' || rel.endsWith('/index') ? `${root}/${rel}` : `${root}/${rel}/index`)
    }
  }
  return pages
}

/** 扫描契约层源码中所有 token:xxx 引用（模板 + 组件注册表 + 样式规格）。 */
function allTokenReferences(): Set<string> {
  const roots = [
    `${process.cwd()}/../../packages/api-contract/src/lowcode/templates.ts`,
    `${process.cwd()}/../../packages/api-contract/src/lowcode/component-registry.ts`,
  ]
  const refs = new Set<string>()
  for (const file of roots) {
    const raw = readFileSync(file, 'utf8')
    for (const m of raw.matchAll(/token:([a-z][a-z0-9-]*)/g)) {
      refs.add(m[1])
    }
  }
  return refs
}

describe('原生业务动作跳转目标存在性', () => {
  const pages = registeredMiniProgramPages()

  it('每条原生动作的跳转路径都在 app.config 真实注册（点击不黑屏）', () => {
    const missing: string[] = []
    for (const action of NATIVE_BUSINESS_ACTIONS) {
      if (!pages.has(action.path.replace(/^\//, ''))) {
        missing.push(`${action.key} → ${action.path} 未注册`)
      }
    }
    expect(missing, '动作跳转目标必须真实存在').toEqual([])
  })
})

describe('token 引用完整性（防颜色静默不生效）', () => {
  it('模板与注册表引用的每个 token 都在主题表有定义', () => {
    const known = new Set(LOWCODE_THEME_TOKEN_NAMES)
    const undefinedTokens = [...allTokenReferences()].filter((name) => !known.has(name)).sort()
    expect(undefinedTokens, '以下 token 被引用但主题表无定义，端侧会丢弃属性').toEqual([])
  })

  it('主题 token 名集合稳定且含页面级正文色（防误删导致解析失败）', () => {
    expect(LOWCODE_THEME_TOKEN_NAMES).toContain('text')
    expect(LOWCODE_THEME_TOKEN_NAMES).toContain('background')
    expect(LOWCODE_THEME_TOKEN_NAMES.length).toBeGreaterThanOrEqual(7)
  })
})
