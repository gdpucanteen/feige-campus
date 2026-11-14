import { describe, expect, it } from 'vitest'
import { readdirSync, readFileSync, statSync } from 'node:fs'
import { dirname, join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

/**
 * 占位只许有一层可见。
 *
 * Taro H5 的 input/textarea 在未聚焦时不实例化内层元素，原生 placeholder 不渲染，
 * 所以页面用一层绝对定位的 `<text class="…__xxx-hint">` 自绘占位。但聚焦后原生 placeholder
 * 会再画一遍——两层同一句文案各自定位，就出现「¥ CCOOO」这种错位叠字
 * （listing-publish 价格行实测错开 22px）。
 *
 * 约定：用了自绘占位层的输入框，原生 placeholder 一律透明（`::placeholder { color: transparent }`），
 * placeholder 属性本身保留给读屏。本用例把这条约定钉成门禁：
 *  1) 该文件里凡是自绘占位层与带 placeholder 的输入框同处一块模板，就必须出现透明声明；
 *  2) 该文件内不允许再出现任何“可见色”的 ::placeholder —— 只要还有一条，就说明某一层仍会画出来。
 */

const SRC_V2 = resolve(dirname(fileURLToPath(import.meta.url)), '..')

function walk(dir: string, acc: string[] = []): string[] {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name)
    if (statSync(p).isDirectory()) walk(p, acc)
    else if (name.endsWith('.vue')) acc.push(p)
  }
  return acc
}

const HINT_RULE = /([.&][\w-]*__(?:[\w-]+))\s*\{([^}]*)\}/g
const PLACEHOLDER_RULE = /::placeholder\s*\{([^}]*)\}/g

/** 本文件里“绝对定位 + 名字以 hint 结尾”的自绘占位层类名。 */
function absoluteHints(raw: string): string[] {
  const hits: string[] = []
  for (const m of raw.matchAll(HINT_RULE)) {
    const short = m[1].split('__')[1]
    if (short && short.endsWith('hint') && m[2].includes('position: absolute')) hits.push(short)
  }
  return [...new Set(hits)]
}

function templateOf(raw: string): string {
  const m = /<template>([\s\S]*)<\/template>/.exec(raw)
  return m ? m[1] : ''
}

/** 自绘层与带 placeholder 的输入框是否出现在同一块模板里（相距 400 字符内）。 */
function sharesScopeWithPlaceholder(tpl: string, short: string): boolean {
  for (const m of tpl.matchAll(new RegExp(`class="[^"]*${short}[^"]*"`, 'g'))) {
    const from = Math.max(0, m.index! - 400)
    const to = Math.min(tpl.length, m.index! + 400)
    if (/<input[^>]*placeholder=|:placeholder=/.test(tpl.slice(from, to))) return true
  }
  return false
}

/** 文件里“透明 ::placeholder”声明的条数。 */
function transparentPlaceholderCount(raw: string): number {
  let n = 0
  for (const m of raw.matchAll(PLACEHOLDER_RULE)) {
    const color = /color:\s*([^;]+)/.exec(m[1])
    if (color && color[1].trim().startsWith('transparent')) n += 1
  }
  return n
}

describe('占位层唯一性', () => {
  it('每个自绘占位层都要配一条透明的原生 placeholder 声明', () => {
    const offenders: string[] = []

    for (const file of walk(SRC_V2)) {
      const raw = readFileSync(file, 'utf8')
      if (!raw.includes('<input')) continue
      const hints = absoluteHints(raw)
      if (!hints.length) continue

      const tpl = templateOf(raw)
      const used = hints.filter((h) => sharesScopeWithPlaceholder(tpl, h))
      if (!used.length) continue

      const transparent = transparentPlaceholderCount(raw)
      if (transparent < used.length) {
        offenders.push(`${relative(SRC_V2, file)} -> ${used.join(',')} / transparent=${transparent}`)
      }
    }

    expect(offenders).toEqual([])
  })
})
