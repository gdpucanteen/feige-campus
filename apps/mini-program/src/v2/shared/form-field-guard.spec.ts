/**
 * 输入框占位与键盘口径（2026-11-20 UI 深度审查）
 *
 * 为什么要有这条：
 *  1) weapp 的 placeholder 颜色**只能**由 `placeholder-class` 指定；不挂类就落回小程序默认灰
 *     (#808080)，与令牌 `--feige-text-placeholder`（浅 #6b6b6b / 深 #949494）有色差，
 *     深色模式下尤其明显——这类差异在截图里一眼能看出来，但没人会逐页测。
 *  2) 底部弹层/对话输入框贴键盘，不给 `cursor-spacing` 时光标可能正好落在键盘下沿，
 *     正在输入的字被挡掉。
 *
 * 范围：`src/v2/**` 下的 `.vue` 模板（不含 spec）。只要求"有 placeholder 的字段"两件套齐全，
 * 不要求每个字段都用同一套样式——页面自己的 `xxx__ph` 类同样合规。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const V2_ROOT = path.resolve(HERE, '..')

/** 允许缺 `placeholder-class` 的例外，必须写清理由。 */
const PLACEHOLDER_ALLOWLIST: Record<string, string> = {}

function walkVue(dir: string, acc: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walkVue(full, acc)
    else if (entry.name.endsWith('.vue')) acc.push(full)
  }
  return acc
}

interface Field {
  file: string
  line: number
  tag: string
  attrs: string
}

function fields(file: string): Field[] {
  const src = fs.readFileSync(file, 'utf8')
  // 只匹配开标签：<input ...> / <textarea ...>，属性跨行也算
  const re = /<(input|textarea)\b([^>]*)>/g
  const rel = path.relative(V2_ROOT, file).split(path.sep).join('/')
  const out: Field[] = []
  for (let m = re.exec(src); m !== null; m = re.exec(src)) {
    const attrs = m[2] ?? ''
    const line = src.slice(0, m.index).split('\n').length
    out.push({ file: rel, line, tag: m[1] ?? '', attrs })
  }
  return out
}

describe('输入框占位/键盘口径', () => {
  const all = walkVue(V2_ROOT).flatMap(fields)

  it('有 placeholder 的 input/textarea 必须给 placeholder-class（否则 weapp 落回默认灰）', () => {
    const offenders: string[] = []
    for (const f of all) {
      if (!/(^|\s):?placeholder(=|\s)/.test(f.attrs) && !f.attrs.includes(':placeholder')) continue
      if (/placeholder-class/.test(f.attrs)) continue
      const key = `${f.file}:${f.line}`
      if (PLACEHOLDER_ALLOWLIST[key]) continue
      offenders.push(key)
    }
    expect(
      offenders,
      `给这些字段补 placeholder-class（页面自己的 __ph 类或全局 feige-ph）：\n${offenders.join('\n')}`,
    ).toEqual([])
  })

  it('有 placeholder 的 input/textarea 必须给 cursor-spacing（键盘不压光标）', () => {
    const offenders: string[] = []
    for (const f of all) {
      if (!f.attrs.includes('placeholder')) continue
      if (/cursor-spacing/.test(f.attrs)) continue
      offenders.push(`${f.file}:${f.line}`)
    }
    expect(offenders, `补 cursor-spacing="20"：\n${offenders.join('\n')}`).toEqual([])
  })

  it('例外清单自带理由（避免白名单变成垃圾桶）', () => {
    for (const why of Object.values(PLACEHOLDER_ALLOWLIST)) {
      expect(why.length).toBeGreaterThan(10)
    }
  })
})
