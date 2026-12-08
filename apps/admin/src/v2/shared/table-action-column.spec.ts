import fs from 'node:fs'
import path from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * 操作列固定门禁（7.补.73）
 *
 * 后台表格的操作列（详情 / 编辑 / 删除 / 处置…）必须 `fixed="right"` + 显式 `width`：
 *
 *  - 不固定：表格横向滚动时操作按钮被推出视口，运营要先拖到底再点，且**拖回去就找不到原来那行**
 *    （`orders` 24 列、`users` 49 列、`errand` 20 列这种表尤其明显）；
 *  - 不给宽度：按钮数量一变列宽就跳，`fixed` 列宽度跳动会把右侧整块内容挤变形。
 *
 * 现状（改前）：21 页固定、12 页没固定（`errand/settings` 3 个、`secondhand/review` 2 个、
 * `secondhand/settings` 2 个、`rewards` 2 个、`media-review` / `notifications` / `riders` /
 * `secondhand/catalog` / `security/policy` 各 1 个），本轮全部补齐。
 */

const V2_ROOT = path.resolve(__dirname, '..')
const COLUMN_TAG = /<el-table-column\b[\s\S]{0,400}?\/?>/g
const LABEL = /:?label="([^"]+)"/
/** 操作列的名字：中文「操作」或 i18n key 里的 Actions/actions/colAction */
const ACTION_LABEL = /(操作|Actions|colActions|colAction|actions)/i
/**
 * 例外：`approvals` 第一列是**动作名**（APPROVE / REJECT…），不是行操作列。
 * 2026-11-13 把它从 `fixed="right"` 改回 `fixed="left"`——它和真正的操作列一起钉在右边，
 * 会让整张表没有阅读起点。它是左固定列，不该被这条「操作列必须右固定」的门禁判红。
 */
const ACTION_NAME_LABELS = new Set([
  "t('admin.v2.approvals.colAction')",
  // sanction-appeals 的 `actions` 是「被判罚的动作清单」（禁言/封禁…），是内容列不是行操作列；
  // 真正的操作列 `colActions` 已 width + fixed=right，这里不该被同一条门禁判红。
  "t('admin.v2.sanctionAppeals.actions')",
])

function walkVue(dir: string, acc: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walkVue(full, acc)
    else if (entry.name.endsWith('.vue')) acc.push(full)
  }
  return acc
}

interface Finding {
  file: string
  label: string
  missFixed: boolean
  missWidth: boolean
}

function scan(): { actions: number; findings: Finding[] } {
  const files = walkVue(path.join(V2_ROOT, 'views'))
  let actions = 0
  const findings: Finding[] = []
  for (const file of files) {
    const text = fs.readFileSync(file, 'utf8')
    COLUMN_TAG.lastIndex = 0
    for (let match = COLUMN_TAG.exec(text); match !== null; match = COLUMN_TAG.exec(text)) {
      const tag = match[0]
      const labelMatch = LABEL.exec(tag)
      if (!labelMatch || !ACTION_LABEL.test(labelMatch[1])) continue
      if (ACTION_NAME_LABELS.has(labelMatch[1])) continue
      actions += 1
      const missFixed = !tag.includes('fixed="right"')
      const missWidth = !tag.includes('width=')
      if (missFixed || missWidth) {
        findings.push({
          file: path.relative(V2_ROOT, file).split(path.sep).join('/'),
          label: labelMatch[1],
          missFixed,
          missWidth,
        })
      }
    }
  }
  return { actions, findings }
}

describe('操作列必须 fixed="right" 且给宽度', () => {
  const result = scan()

  it('扫描口径有效：能扫到 ≥20 个操作列', () => {
    expect(result.actions).toBeGreaterThanOrEqual(20)
  })

  it('每个操作列都固定右侧并声明宽度', () => {
    expect(
      result.findings.map(
        (f) => `${f.file} · ${f.label}${f.missFixed ? ' [未固定]' : ''}${f.missWidth ? ' [未给宽度]' : ''}`,
      ),
    ).toEqual([])
  })
})
