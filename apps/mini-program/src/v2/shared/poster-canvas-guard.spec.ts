/**
 * weapp 画布必须给 CSS 尺寸 —— 2026-11-22 静态扫描发现的回归门禁。
 *
 * 为什么要有这条：
 *   `canvas type="2d"` 的 CSS 盒默认是 300×150，而海报的绘制缓冲区是 600×840
 *   （`shared/poster/poster-shared.ts` 的 POSTER_W/POSTER_H）。只画不给 CSS 尺寸，
 *   真机上就是一张被压成 2:1 的海报——H5 走的是 `<image mode="widthFix">`，高度自动，
 *   所以 H5 走查怎么都看不出来（本轮 12 次 H5 走查都没命中，靠"模板类名有没有对应样式块"的
 *   脚本扫出来才暴露）。
 *
 * 判断口径：
 *   - 扫 `src/v2/**` 的 `.vue` 模板里所有带 `type="2d"` 的 `<canvas>`
 *   - 取元素上的类名，把每个类名在**同一文件样式块**里的规则合并起来
 *   - 必须同时声明 width 与 height（width:100% 之类不算 height 有值，仍要被抓）
 *   - 例外必须逐条登记理由，避免白名单变成垃圾桶
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const V2_ROOT = path.resolve(HERE, '..')

const CANVAS_ALLOWLIST: Record<string, string> = {}

interface Rule {
  sel: string
  body: string
}

function walk(dir: string, acc: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walk(full, acc)
    else if (entry.name.endsWith('.vue')) acc.push(full)
  }
  return acc
}

function flatRules(file: string): Rule[] {
  const css = fs.readFileSync(file, 'utf8').replace(/\/\*[\s\S]*?\*\//g, '')
  const out: Rule[] = []
  const re = /^([^;{}]+)\{([^{}]*)\}/gm
  for (let m = re.exec(css); m !== null; m = re.exec(css)) {
    out.push({ sel: (m[1] ?? '').trim().replace(/\s+/g, ' '), body: m[2] ?? '' })
  }
  return out
}

/** 选择器是否**恰好**命中该类名（不能用 includes：`.x--disabled` 会把 `.x` 也算命中，负向自测抓不出来） */
function matchesClass(sel: string, cls: string): boolean {
  const bare = cls.includes('--') ? cls.slice(0, cls.indexOf('--')) : cls
  const tail = bare.slice(bare.lastIndexOf('__') >= 0 ? bare.lastIndexOf('__') + 2 : 0)
  return sel.split(',').some((p) => {
    const s = p.trim()
    return s.endsWith(`.${cls}`) || s.endsWith(`&__${tail}`) || s.endsWith(`&${cls.slice(cls.indexOf('__') + 2)}`)
  })
}

describe('weapp 2d 画布必须显式声明 CSS 宽高', () => {
  const files = walk(V2_ROOT)

  it('每个 type="2d" 画布的类名都能在同一文件里找到 width + height', () => {
    const offenders: string[] = []
    for (const file of files) {
      const src = fs.readFileSync(file, 'utf8')
      const rel = path.relative(V2_ROOT, file).split(path.sep).join('/')
      const rules = flatRules(file)
      for (const m of src.matchAll(/<canvas[^>]*type="2d"[^>]*>/g)) {
        const tag = m[0]
        const classMatch = /class="([^"]+)"/.exec(tag)
        const classes = (classMatch?.[1] ?? '').split(/\s+/).filter(Boolean)
        if (!classes.length) {
          offenders.push(`${rel} → 画布没有类名，无法核验尺寸`)
          continue
        }
        const bodies = classes
          .flatMap((cls) => rules.filter((r) => matchesClass(r.sel, cls)).map((r) => r.body))
          .join(';')
        const key = `${rel} → ${classes.join(' ')}`
        if (CANVAS_ALLOWLIST[key]) continue
        const hasWidth = /(^|;)\s*width\s*:/.test(bodies)
        // width:100% 只给了宽，canvas 的高度仍是默认 150px —— 必须显式给 height
        const hasHeight = /(^|;)\s*height\s*:/.test(bodies)
        if (!hasWidth || !hasHeight) {
          offenders.push(`${key}（width=${hasWidth ? '有' : '缺'} / height=${hasHeight ? '有' : '缺'}）`)
        }
      }
    }
    expect(
      offenders,
      `canvas type="2d" 默认 CSS 盒 300×150，缺尺寸会把 600×840 的海报压扁：\n${offenders.join('\n')}`,
    ).toEqual([])
  })

  it('这个门禁本身确实扫到了三处画布（防"零命中假绿"）', () => {
    const hits = files.filter((f) => /<canvas[^>]*type="2d"/.test(fs.readFileSync(f, 'utf8')))
    expect(hits.length).toBeGreaterThanOrEqual(3)
  })

  it('例外清单自带理由（避免白名单变成垃圾桶）', () => {
    for (const why of Object.values(CANVAS_ALLOWLIST)) expect(why.length).toBeGreaterThan(10)
  })
})
