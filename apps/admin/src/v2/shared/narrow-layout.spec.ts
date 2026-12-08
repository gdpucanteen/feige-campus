import fs from 'node:fs'
import path from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * 后台窄屏兜底门禁（F-29）
 *
 * 列表页筛选栏多为页面私有类名（`__filters` / `__filter-row`），固定 px 宽度在
 * 分屏/窄窗口里会把右侧查询按钮挤出可视区。全局样式集中兜底，新增页面无需逐页
 * 再写一遍 @media；这里钉住兜底仍在，避免后续样式重构把窄屏支持悄悄删掉。
 */
const css = fs.readFileSync(path.resolve(__dirname, '../../styles/index.css'), 'utf8')

function block(startMarker: string): string {
  const start = css.indexOf(startMarker)
  expect(start, `缺少 ${startMarker}`).toBeGreaterThanOrEqual(0)
  const open = css.indexOf('{', start)
  let depth = 0
  for (let i = open; i < css.length; i += 1) {
    if (css[i] === '{') depth += 1
    else if (css[i] === '}') {
      depth -= 1
      if (depth === 0) return css.slice(start, i + 1)
    }
  }
  throw new Error(`${startMarker} 未闭合`)
}

describe('后台窄屏兜底', () => {
  const narrow900 = block('@media (max-width: 900px)')
  const narrow640 = block('@media (max-width: 640px)')

  it('900px 以下：抽屉铺满、表格不超容器，筛选栏可换行且控件可伸缩', () => {
    expect(narrow900).toContain('.el-drawer')
    expect(narrow900).toContain('width: 100% !important')
    expect(narrow900).toContain('.el-table')
    expect(narrow900).toContain('max-width: 100%')
    expect(narrow900).toContain('[class*="__filters"]')
    expect(narrow900).toContain('[class*="__filter-row"]')
    expect(narrow900).toContain('flex-wrap: wrap')
    expect(narrow900).toContain('flex: 1 1 160px')
    expect(narrow900).toContain('min-width: 140px')
  })

  it('640px 以下：弹窗收进视口，表格单元格内距压缩', () => {
    expect(narrow640).toContain('.el-dialog:not(.is-fullscreen)')
    expect(narrow640).toContain('calc(100vw - 24px)')
    expect(narrow640).toContain('.el-table .cell')
    expect(narrow640).toContain('padding: 0 8px')
  })
})
