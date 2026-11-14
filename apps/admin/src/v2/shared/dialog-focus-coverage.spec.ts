import fs from 'node:fs'
import path from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * 弹窗焦点归还覆盖门禁（7.补.71）
 *
 * 背景：7.补.65 立了 `useDialogFocusReturn`（关闭弹窗把焦点还给触发按钮），但全后台 70 个
 * `el-dialog` 里只接了 10 个，剩 60 个散在 29 个他人正在改的文件里。一次性补齐会踩到
 * 别人未提交的模板，所以这里做成**棘轮**：
 *
 *   - 已接的数量只能变多（`missing` 逐文件不得高于基线根 `dialog-focus-baseline.json`）；
 *   - 基线里没有的文件（= 新增文件或从未欠账的文件）必须**一个都不缺**；
 *   - 某个文件补齐后，把基线数字改小（`--update` 语义靠人手改 JSON，避免脚本悄悄放松）。
 *
 * 这条门禁不会让红灯消失，它让「欠账」变得可见且不可增长——新增弹窗忘了接，CI 立刻红。
 */

const V2_ROOT = path.resolve(__dirname, '..')
const BASELINE_PATH = path.join(__dirname, 'dialog-focus-baseline.json')
const DIALOG_TAG = /<el-dialog\b[\s\S]*?>/g
const HAS_FOCUS_RETURN = /Focus\.restore|focus\.restore|restoreFocus|useDialogFocusReturn/

interface Baseline {
  totalDialogsAtBaseline: number
  missing: Record<string, number>
}

function walkVue(dir: string, acc: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walkVue(full, acc)
    else if (entry.name.endsWith('.vue')) acc.push(full)
  }
  return acc
}

function relOf(file: string): string {
  return path.relative(V2_ROOT, file).split(path.sep).join('/')
}

/** 每个文件「有 el-dialog 但没有 @closed 里 restore」的个数。 */
function missingByFile(): { total: number; missing: Record<string, number> } {
  const viewsRoot = path.join(V2_ROOT, 'views')
  const files = walkVue(viewsRoot)
  let total = 0
  const missing: Record<string, number> = {}
  for (const file of files) {
    const text = fs.readFileSync(file, 'utf8')
    for (const tag of text.match(DIALOG_TAG) ?? []) {
      total += 1
      if (HAS_FOCUS_RETURN.test(tag)) continue
      const rel = relOf(file)
      missing[rel] = (missing[rel] ?? 0) + 1
    }
  }
  return { total, missing }
}

describe('弹窗焦点归还覆盖（棘轮基线）', () => {
  const baseline = JSON.parse(fs.readFileSync(BASELINE_PATH, 'utf8')) as Baseline
  const current = missingByFile()

  it('扫描口径有效：能扫到全后台 >50 个 el-dialog', () => {
    // 防「正则失效 → 0 个弹窗 → 所有断言空过」的假绿。
    expect(current.total).toBeGreaterThan(50)
    expect(current.total).toBeGreaterThanOrEqual(baseline.totalDialogsAtBaseline)
  })

  it('没有任何文件比基线更差（新增弹窗必须接焦点归还）', () => {
    const regressions: string[] = []
    for (const [rel, count] of Object.entries(current.missing)) {
      const allowed = baseline.missing[rel] ?? 0
      if (count > allowed) regressions.push(`${rel}：现存 ${count} 个未接，基线允许 ${allowed} 个`)
    }
    expect(regressions).toEqual([])
  })

  it('基线里登记的文件都还在（过期条目要删，不能留幽灵豁免）', () => {
    const ghosts: string[] = []
    for (const rel of Object.keys(baseline.missing)) {
      if (!fs.existsSync(path.join(V2_ROOT, rel))) ghosts.push(rel)
    }
    expect(ghosts).toEqual([])
  })

  it('欠账总量不超过基线（补齐的文件请同步改小 JSON）', () => {
    const totalMissing = Object.values(current.missing).reduce((a, b) => a + b, 0)
    const baselineMissing = Object.values(baseline.missing).reduce((a, b) => a + b, 0)
    expect(totalMissing).toBeLessThanOrEqual(baselineMissing)
  })
})
