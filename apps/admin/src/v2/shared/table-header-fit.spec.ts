/**
 * 表头必须放得下：列的给定宽度要容得下它自己的中文表头，否则表头折成两行、
 * 整行表头高度翻倍（实测 `audit-logs` 的「学校（租户）」100px 时 cellH 19→38，
 * 加宽到 112px 后回到 19）。
 *
 * <p>为什么要门禁：列宽是**逐页手写**的数字，表头文案却在 i18n 里——
 * 两边没有任一处把它们放在一起看过。文案改长（「学校」→「学校（租户）」）时，
 * 折行不会报错，只是悄悄变丑。这里把两个来源接起来判。
 *
 * <p>估算口径（用真实测量校准过）：
 * 表头字号 12.5px（`styles/index.css` 的 `.el-table th`），CJK 按 1em 计 12.5px，
 * 拉丁字符按 0.53em 计 6.6px，空格 3.5px；`.cell` 左右内边距各 14px，故 +28px。
 * 校准证据：`audit-logs` 的「学校（租户）」在 width=100 时实测折行、112px 时实测单行
 * （12.5×6+28=103 → 100 不够、112 有余），估算值与实测一致。
 *
 * <p>管不到什么：
 * - `:label` 不是 `t('字面键')` 的列（例如 `dashboard` 用 `t(column.label)` 从配置里取）
 *   无法静态解析文案，直接跳过；这类列需要在页面上看一眼。
 * - 只判「放不放得下」，不判列宽合不合理：表头放得下但内容天天被省略号截断，
 *   仍是另一个问题（看 `show-overflow-tooltip`）。
 * - 只认 `width` / `min-width` 两个显式属性。EP 里没写宽度的列会按内容自动摊，
 *   不在此列。
 */
import { describe, expect, it } from 'vitest'
import fs from 'node:fs'
import path from 'node:path'

const repoRoot = path.resolve(__dirname, '../../../../../')
const viewsRoot = path.join(repoRoot, 'apps/admin/src/v2/views')
const zhAdmin = path.join(repoRoot, 'packages/i18n/src/locales/zh-CN/admin.json')

/** 表头字号（与 `styles/index.css` 的 `.el-table th` 一致）。 */
const HEADER_FONT_PX = 12.5
/** `.cell` 左右内边距合计（`0 14px`）。 */
const CELL_PADDING_PX = 28
/** 只差 1px 属于子像素误差，不算折行。 */
const TOLERANCE_PX = 1

/**
 * 已知放不下的列（棘轮基线）。2026-11-13 起清零：`boards/index.vue` 的「学校（租户）」
 * 已从 100px 加宽到 120px（12.5×6+28=103），不再折行，条目按防悬空规则删除。
 *
 * 数字**手改放宽不被允许**：有人加宽了列、条目不再是问题时要删条目，
 * 否则第三条断言会红（防豁免悬空）。
 */
const KNOWN_TIGHT: readonly { file: string; label: string }[] = []

interface Column {
  file: string
  label: string
  given: number
  need: number
}

function lookupLabel(dict: Record<string, unknown>, keyPath: string): string | null {
  let cur: unknown = dict
  for (const part of keyPath.split('.')) {
    if (typeof cur !== 'object' || cur === null) return null
    cur = (cur as Record<string, unknown>)[part]
    if (cur === undefined) return null
  }
  return typeof cur === 'string' ? cur : null
}

function textWidth(text: string): number {
  let total = 0
  for (const ch of text) {
    const code = ch.codePointAt(0) ?? 0
    if (code > 0x2e80) total += HEADER_FONT_PX
    else if (ch === ' ') total += 3.5
    else total += 6.6
  }
  return total
}

function walkVue(dir: string): string[] {
  const out: string[] = []
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) out.push(...walkVue(full))
    else if (entry.name.endsWith('.vue')) out.push(full)
  }
  return out
}

function collectColumns(): Column[] {
  const dict = JSON.parse(fs.readFileSync(zhAdmin, 'utf8')) as Record<string, unknown>
  const columns: Column[] = []
  for (const file of walkVue(viewsRoot)) {
    const source = fs.readFileSync(file, 'utf8')
    const body = source
      .replace(/<script[\s\S]*?<\/script>/g, '')
      .replace(/<style[\s\S]*?<\/style>/g, '')
    const rel = path.relative(viewsRoot, file).replace(/\\/g, '/')
    for (const match of body.matchAll(/<el-table-column\b((?:"[^"]*"|'[^']*'|[^>"'])*)>/g)) {
      const attrs = match[1] ?? ''
      // `:label` 是动态表达式（如 `t(column.label)`）时无从静态解析文案，跳过。
      // 必须先判它，否则会被后面那条 `label="..."` 正则把表达式原文当文案读进来。
      if (/\blabel=/.test(attrs) && !/:label="\s*t\(\s*'([^']+)'\s*\)\s*"/.test(attrs)) continue
      const i18nLabel = /:label="\s*t\(\s*'([^']+)'\s*\)\s*"/.exec(attrs)
      const literalLabel = /\blabel="([^"]*)"/.exec(attrs)
      let label: string | null = null
      if (i18nLabel) label = lookupLabel(dict, i18nLabel[1])
      else if (literalLabel) label = literalLabel[1]
      if (!label) continue
      const width = /\bwidth="(\d+)"/.exec(attrs)
      const minWidth = /min-width="(\d+)"/.exec(attrs)
      const given = Number((width ?? minWidth)?.[1])
      if (!Number.isFinite(given) || given <= 0) continue
      columns.push({
        file: rel,
        label,
        given,
        need: Math.round(textWidth(label) + CELL_PADDING_PX),
      })
    }
  }
  return columns
}

const allColumns = collectColumns()
const tight = allColumns.filter((c) => c.need > c.given + TOLERANCE_PX)
const keyOf = (c: { file: string; label: string }) => `${c.file}::${c.label}`

describe('表格列宽必须容得下表头', () => {
  it('扫描到的列数足够，避免解析失效导致哑绿', () => {
    expect(allColumns.length).toBeGreaterThan(300)
  })

  it('放不下的列只在已知基线内，不新增', () => {
    const known = new Set(KNOWN_TIGHT.map(keyOf))
    const offenders = tight
      .filter((c) => !known.has(keyOf(c)))
      .map((c) => `${c.file} 「${c.label}」 given=${c.given} need=${c.need}`)
    expect(offenders).toEqual([])
  })

  it('基线里的每一条仍然放不下，避免豁免悬空', () => {
    const actual = new Set(tight.map(keyOf))
    const stale = KNOWN_TIGHT.filter((k) => !actual.has(keyOf(k))).map(keyOf)
    expect(stale).toEqual([])
  })
})
