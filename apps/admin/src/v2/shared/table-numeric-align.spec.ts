import fs from 'node:fs'
import path from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * 数值列右对齐门禁·插槽版（7.补.83）
 *
 * 与同目录 `table-number-align.spec.ts`（7.补.72）**互补，不是重复**：
 *
 *  - 那一版只按 `prop` 静态判定（`prop="amountMinor"` 这种），并在注释里明确声明
 *    「用 `#default` 插槽渲染金额、prop 为空或非数值名的列不在本门禁范围内」；
 *  - 本轮漏掉的 9 列恰好全在它的盲区里：插槽里调 `formatMoneyMinor` / `formatBps` 渲染，
 *    列上没有 `prop`——`ratings` 评分、`riders` 余额、`riders/earnings` 金额、
 *    `users` 时间线费用/价格/积分增量、`secondhand/settings` 价格与时长、`orders` 跑腿悬赏。
 *
 * 「旧门禁全绿、数值列却仍左对齐」这件事本身就是证据：门禁声明边界之外没人管。
 * 所以这里换判据——看单元格 body 里是否出现数值格式化函数。
 *
 * 三个**非数值列**也会命中（body 里有金额格式化函数），按 (文件, 标签) 精确登记为白名单：
 *  - `riderEarnings.colWithdrawalId`：提现单号（文本，`show-overflow-tooltip`）；
 *  - `riderEarnings.colFailureReason`：失败原因（文本）；
 *  - `secondhandReview.colListing`：标题 + 「价格 · 成色」复合单元格，右对齐会把标题也推到右边。
 */

const V2_ROOT = path.resolve(__dirname, '..')
const COLUMN_START = '<el-table-column'
const COLUMN_END = '</el-table-column>'
/** 数值格才会出现的格式化函数（与页面实际用法对齐，宁可少判不可错杀） */
const NUMERIC_CELL =
  /formatMoneyMinor|formatBps|amountText|pointsDeltaText|formatPercent|formatMinor|toLocaleString/

const NON_NUMERIC: ReadonlyArray<[string, string]> = [
  ['views/riders/earnings.vue', "t('admin.v2.riderEarnings.colWithdrawalId')"],
  ['views/riders/earnings.vue', "t('admin.v2.riderEarnings.colFailureReason')"],
  ['views/secondhand/review.vue', "t('admin.v2.secondhandReview.colListing')"],
]

function walkVue(dir: string, acc: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walkVue(full, acc)
    else if (entry.name.endsWith('.vue')) acc.push(full)
  }
  return acc
}

interface Column {
  file: string
  line: number
  label: string
  tag: string
  body: string
}

function scan(): Column[] {
  const out: Column[] = []
  for (const file of walkVue(path.join(V2_ROOT, 'views'))) {
    const text = fs.readFileSync(file, 'utf8')
    const lines = text.split('\n')
    const rel = path.relative(V2_ROOT, file).split(path.sep).join('/')
    for (let i = 0; i < lines.length; i += 1) {
      if (!lines[i].includes(COLUMN_START)) continue
      // 标签可能跨行，取到第一个闭合的 '>'
      let j = i
      while (j < lines.length && !lines[j].includes('>')) j += 1
      const tag = lines.slice(i, j + 1).join(' ')
      let k = j + 1
      const body: string[] = []
      if (!tag.trimEnd().endsWith('/>')) {
        while (k < lines.length) {
          body.push(lines[k])
          if (lines[k].includes(COLUMN_END)) break
          k += 1
        }
      }
      out.push({
        file: rel,
        line: i + 1,
        label: /:?label="([^"]+)"/.exec(tag)?.[1] ?? '?',
        tag,
        body: body.join(' '),
      })
      i = k
    }
  }
  return out
}

describe('数值列必须 align="right"', () => {
  const columns = scan()
  // Expand cells contain nested details; their arrow is not a numeric table column.
  const numeric = columns.filter((c) => !/\btype="expand"/.test(c.tag) && NUMERIC_CELL.test(c.body))
  const allowed = new Set(NON_NUMERIC.map(([f, l]) => `${f}|${l}`))

  it('扫描口径有效：能扫到 ≥20 个数值列', () => {
    expect(numeric.length).toBeGreaterThanOrEqual(20)
  })

  it('每个数值列都右对齐（复合单元格与文本列已在白名单登记）', () => {
    const bad = numeric
      .filter((c) => !allowed.has(`${c.file}|${c.label}`))
      .filter((c) => !c.tag.includes('align="right"'))
      .map((c) => `${c.file}:${c.line} · ${c.label}`)
    expect(bad).toEqual([])
  })
})
