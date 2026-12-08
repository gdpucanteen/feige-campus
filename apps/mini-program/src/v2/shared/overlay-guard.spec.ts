/**
 * 浮层/底栏三条硬口径（2026-11-20 UI 深度审查）。
 *
 * 为什么要有这条：
 *  1) `inset: 0` 简写：weapp 老基础库的 WXSS 不认，遮罩几何直接失效——表现是
 *     "点了发布，只有半屏变暗，弹层不出来"。全仓已在 2026-11-20 改为四边显式。
 *  2) 固定底栏缺安全区：iPhone 全面屏上按钮压在 Home 指示条下面，点不准。
 *  3) `overflow-y: auto` 挂在小程序 `<view>` 上：WebView 里触摸不能滚，
 *     弹层内容超出后"后面的人/按钮根本划不出来"。必须换 `scroll-view`。
 *
 * 判断范围：`.vue` 的 `<style>` 段里**扁平规则**；全屏四边遮罩（top/right/bottom/left 全 0）
 * 属于铺满层，不需要安全区，自动跳过。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const V2_ROOT = path.resolve(HERE, '..')

/** 允许"贴底但无安全区"的例外，每条都要写清为什么。 */
const FIXED_BOTTOM_ALLOWLIST: Record<string, string> = {
  'pages/feed/index.vue → .v2-feed__aside':
    'H5 桌面宽屏右侧通高侧栏（≥1240px 才出现），固定 top:0/bottom:0，不贴手机安全区',
}

/** 允许在 view 上用 overflow 滚动的例外（都只在 H5 生效）。 */
const OVERFLOW_ALLOWLIST: Record<string, string> = {
  'pages/chat/index.vue → .v2-chat__messages':
    '只在 &--h5nav（H5 有全局底栏）分支内启用页面内滚动，weapp 走整页滚动',
  'pages/feed/index.vue → .v2-feed__aside':
    'H5 桌面宽屏（≥1240px）右侧通高侧栏，不到手机端，滚动由桌面浏览器负责',
}

interface Rule {
  file: string
  sel: string
  body: string
}

function styleText(source: string): string {
  const chunks: string[] = []
  const re = /<style[^>]*>([\s\S]*?)<\/style>/g
  for (let m = re.exec(source); m !== null; m = re.exec(source)) chunks.push(m[1] ?? '')
  return chunks.join('\n')
}

function walkVue(dir: string, acc: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walkVue(full, acc)
    else if (entry.name.endsWith('.vue')) acc.push(full)
  }
  return acc
}

function flatRules(file: string): Rule[] {
  const css = styleText(fs.readFileSync(file, 'utf8')).replace(/\/\*[\s\S]*?\*\//g, '')
  const rel = path.relative(V2_ROOT, file).split(path.sep).join('/')
  const out: Rule[] = []
  const re = /([^{}]+)\{([^{}]*)\}/g
  for (let m = re.exec(css); m !== null; m = re.exec(css)) {
    out.push({ file: rel, sel: (m[1] ?? '').trim().replace(/\s+/g, ' '), body: m[2] ?? '' })
  }
  return out
}

function isFullBleedMask(body: string): boolean {
  const zero = (prop: string) => new RegExp(`${prop}:\\s*0(?:rpx|px)?\\s*;`).test(body)
  return zero('top') && zero('right') && zero('bottom') && zero('left')
}

describe('浮层/底栏硬口径', () => {
  const rules = walkVue(V2_ROOT).flatMap(flatRules)

  it('不得再用 inset 简写（weapp 老基础库不识别，遮罩会失效）', () => {
    const offenders = rules
      .filter((r) => /(?:^|;|\s)inset\s*:/.test(r.body))
      .map((r) => `${r.file} → ${r.sel}`)
    expect(offenders, `改用 top/right/bottom/left 四边显式：\n${offenders.join('\n')}`).toEqual([])
  })

  it('贴底固定栏（非全屏遮罩）必须给 Home 指示条留安全区', () => {    const offenders: string[] = []
    for (const r of rules) {
      if (!/position:\s*fixed/.test(r.body)) continue
      if (!/bottom:\s*0(?:rpx|px)?\s*;/.test(r.body)) continue
      if (isFullBleedMask(r.body)) continue
      if (/safe-area-inset-bottom/.test(r.body)) continue
      const key = `${r.file} → ${r.sel}`
      if (FIXED_BOTTOM_ALLOWLIST[key]) continue
      offenders.push(key)
    }
    expect(
      offenders,
      `贴底栏必须 padding-bottom: calc(... + env(safe-area-inset-bottom))，否则挡住 Home 条：\n${offenders.join('\n')}`,
    ).toEqual([])
  })

  it('view 上不得用 overflow 滚动（触摸滚不动，要换 scroll-view）', () => {
    const offenders: string[] = []
    for (const r of rules) {
      if (!/overflow-y:\s*(auto|scroll)/.test(r.body)) continue
      const key = `${r.file} → ${r.sel}`
      if (OVERFLOW_ALLOWLIST[key]) continue
      offenders.push(key)
    }
    expect(
      offenders,
      `小程序 view 的 overflow 不响应触摸滚动，改用 <scroll-view scroll-y>：\n${offenders.join('\n')}`,
    ).toEqual([])
  })

  it('例外清单自带理由（避免白名单变成垃圾桶）', () => {
    for (const why of [...Object.values(FIXED_BOTTOM_ALLOWLIST), ...Object.values(OVERFLOW_ALLOWLIST)]) {
      expect(why.length).toBeGreaterThan(10)
    }
  })

  it('固定层写满宽度又带左右内边距时必须 border-box（否则面板比屏幕宽）', () => {
    const offenders: string[] = []
    for (const r of rules) {
      if (!/position:\s*fixed/.test(r.body)) continue
      if (!/width:\s*100%/.test(r.body)) continue
      if (!/padding:\s*[^;]*rpx\s+[^;]*rpx/.test(r.body)) continue
      if (/box-sizing:\s*border-box/.test(r.body)) continue
      offenders.push(`${r.file} → ${r.sel}`)
    }
    expect(
      offenders,
      `width:100% 是 content-box 基准，左右 padding 会额外撑宽（弹出面板右侧被切）：\n${offenders.join('\n')}`,
    ).toEqual([])
  })

  it('为 H5 全局底栏让位时必须读 --h5-bottomnav-h，不得硬编码底栏高度', () => {
    // 底栏只在 tab 语义页存在（app.ts 非 tab 页把 --h5-bottomnav-h 写 0px）。
    // 硬编码「底栏高」做 padding-bottom 的后果：非 tab 页（发帖/详情/设置…）底部白留一整条空档。
    const offenders: string[] = []
    for (const r of rules) {
      const m = /padding-bottom:\s*calc\(([^;]*)\)/.exec(r.body)
      if (!m) continue
      const expr = m[1] ?? ''
      if (/--h5-bottomnav-h/.test(expr)) continue
      const bigRpx = [...expr.matchAll(/(\d+(?:\.\d+)?)rpx/g)].map((x) => Number(x[1]))
      const bigPx = [...expr.matchAll(/(\d+(?:\.\d+)?)px/g)].map((x) => Number(x[1]))
      const hardcoded = bigRpx.some((v) => v >= 100 && v <= 200) || bigPx.some((v) => v >= 52 && v <= 104)
      if (!hardcoded) continue
      offenders.push(`${r.file} → ${r.sel}`)
    }
    expect(
      offenders,
      `用 var(--h5-bottomnav-h, env(safe-area-inset-bottom)) 代替固定底栏高度：\n${offenders.join('\n')}`,
    ).toEqual([])
  })

  it('模板里不得用 .self 修饰符（小程序端不生效，点面板会误关弹层）', () => {
    const offenders: string[] = []
    for (const file of walkVue(V2_ROOT)) {
      const rel = path.relative(V2_ROOT, file).split(path.sep).join('/')
      const tpl = fs.readFileSync(file, 'utf8')
      if (/@(?:tap|click|longpress)\.self/.test(tpl)) offenders.push(rel)
    }
    expect(
      offenders,
      `Taro 的 .self 只在 H5 生效；weapp 上点面板同样冒泡到遮罩。改成遮罩 @tap 关闭 + 面板 @tap.stop：\n${offenders.join('\n')}`,
    ).toEqual([])
  })
})
