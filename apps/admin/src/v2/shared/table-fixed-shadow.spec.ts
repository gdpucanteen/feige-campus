import fs from 'node:fs'
import path from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * 固定列分层投影门禁（7.补.74）
 *
 * 背景：7.补.73 把 20 个操作列都改成 `fixed="right"` 之后，紧接着的问题就是
 * 「钉住的那一列怎么和滚动的正文区分开」。
 *
 * Element Plus 的做法是给 `--el-table-fixed-left-column / --el-table-fixed-right-column`
 * 两个 CSS 变量，由 `.is-scrolling-left / -middle` 状态决定**什么时候**把投影叠到
 * `.el-table-fixed-column--*:before` 上——内容没超宽时不出现，超出去才出现。
 * 默认值是 `inset ±10px 0 10px -10px #00000026`（15% 黑）。
 *
 * 暗色下这 15% 黑压 `#12121a` 的表体基本看不见，固定列等于没有分层提示。
 * 所以 `html.dark .el-table` 必须重新定义这两个变量（深色投影 + 1px 亮边）。
 *
 * 另一条：不许再给 `.el-table-fixed-column--right` **单元格**挂常亮 `box-shadow`。
 * 那会在只有 6 列、根本不需要横向滚动的表上也凭空出现一条竖暗带。
 */

const CSS_PATH = path.resolve(__dirname, '..', '..', 'styles', 'index.css')

function block(css: string, selector: string): string | null {
  const index = css.indexOf(selector)
  if (index < 0) return null
  const open = css.indexOf('{', index)
  if (open < 0) return null
  let depth = 0
  for (let i = open; i < css.length; i += 1) {
    if (css[i] === '{') depth += 1
    else if (css[i] === '}') {
      depth -= 1
      if (depth === 0) return css.slice(open + 1, i)
    }
  }
  return null
}

describe('固定列分层投影', () => {
  const css = fs.readFileSync(CSS_PATH, 'utf8')
  const light = block(css, '\n.el-table {') ?? block(css, '.el-table {')
  const dark = block(css, 'html.dark .el-table {')

  it('浅色定义了左右两个固定列投影变量', () => {
    expect(light).not.toBeNull()
    expect(light).toMatch(/--el-table-fixed-right-column:/)
    expect(light).toMatch(/--el-table-fixed-left-column:/)
  })

  it('暗色重新定义了这两个变量（黑色投影压深色底等于没有投影）', () => {
    expect(dark).not.toBeNull()
    expect(dark).toMatch(/--el-table-fixed-right-column:/)
    expect(dark).toMatch(/--el-table-fixed-left-column:/)
    // 暗色值必须比默认 #00000026 更强，或带亮边；这里只要求不是 EP 默认值。
    expect(dark).not.toMatch(/#00000026/)
  })

  it('不再给固定列单元格挂常亮 box-shadow', () => {
    const cellRule = block(css, '.el-table-fixed-column--right {')
    expect(cellRule === null || !cellRule.includes('box-shadow')).toBe(true)
  })
})
