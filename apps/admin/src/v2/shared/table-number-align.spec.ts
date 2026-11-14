import fs from 'node:fs'
import path from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * 数值列右对齐门禁（7.补.72）
 *
 * 表格里的「数量 / 金额 / 积分 / 评分 / 占比 / 时长」一律右对齐：小数位对齐才能一眼比大小，
 * 左对齐时 8,888 与 1,234 的个位不在同一列，运营要在脑子里做补零。这是排版常识，不是审美偏好。
 *
 * 判据只看 `prop`（可静态判定），不看 `label`（是 i18n key，语义含糊）。
 * 用 `#default` 插槽渲染金额、prop 为空或非数值名的列**不在本门禁范围内**（无法静态判定类型）；
 * 这条边界写在这里，避免下一轮有人以为「全仓数值列都管到了」。
 */

const V2_ROOT = path.resolve(__dirname, '..')
const COLUMN_TAG = /<el-table-column\b[\s\S]{0,300}?\/?>/g
const PROP = /prop="([^"]+)"/
const NUMERIC_PROP = /(Count|Amount|Price|Fee|Gmv|Score|Balance|Points|Percent|Duration|Cents|Total|Minor|Days|Size|Rate|Ratio|Quantity)$/i
/** 名字像数值、实际是角色的：`raterRateRole` 之类 */
const NOT_NUMERIC = /rateRole$/i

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
  prop: string
}

function scan(): { columns: number; findings: Finding[] } {
  const files = walkVue(path.join(V2_ROOT, 'views'))
  let columns = 0
  const findings: Finding[] = []
  for (const file of files) {
    const text = fs.readFileSync(file, 'utf8')
    COLUMN_TAG.lastIndex = 0
    for (let match = COLUMN_TAG.exec(text); match !== null; match = COLUMN_TAG.exec(text)) {
      columns += 1
      const tag = match[0]
      const propMatch = PROP.exec(tag)
      if (!propMatch) continue
      const prop = propMatch[1]
      if (!NUMERIC_PROP.test(prop) || NOT_NUMERIC.test(prop)) continue
      if (tag.includes('align="right"')) continue
      findings.push({ file: path.relative(V2_ROOT, file).split(path.sep).join('/'), prop })
    }
  }
  return { columns, findings }
}

describe('数值列右对齐', () => {
  const result = scan()

  it('扫描口径有效：能扫到 >50 个 el-table-column', () => {
    // 防正则失效导致的假绿；当前全后台列的规模远大于 50。
    expect(result.columns).toBeGreaterThan(50)
  })

  it('数值 prop 的列一律 align="right"', () => {
    expect(result.findings.map((f) => `${f.file} · ${f.prop}`)).toEqual([])
  })
})
