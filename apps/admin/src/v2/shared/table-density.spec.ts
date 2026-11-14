import fs from 'node:fs'
import path from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * 表格密度约定门禁（7.补.75）
 *
 * 约定（由本轮普查得出，不是拍脑袋定的）：
 *  - **页面级主表用 EP 默认密度**（`padding: 8px 0`）；不给 `size`；
 *  - **弹窗 / 抽屉 / 卡片分区 / 展开行 / 分页签里的子表可以用 `size="small"`**
 *    （`padding: 4px 0`）——子表嵌在别的内容里，紧凑才对；
 *  - 除此之外不允许第三种密度（`large` / `middle`）。
 *
 * 为什么需要这条：`size` 是模板属性，扫代码只能看到「谁用了 small」，看不到「它嵌在哪」。
 * 于是同一个仓库里会积累出「这张表紧、那张表松」而没人说得清理由的局面。
 * 本轮先把口径写死：**small 必须嵌在容器里**，页面主表一律默认。
 *
 * 判据用的是标签栈（不是缩进、不是文本搜索）：先把 `<script>` / `<style>` 剥掉，
 * 再逐标签入栈出栈，看 `el-table` 的严格祖先里有没有容器。
 * `el-card` 也算容器——仓库里 8 张「页面里的小卡片表」正是这个形态。
 */

const V2_ROOT = path.resolve(__dirname, '..')
const CONTAINERS = new Set(['el-card', 'el-dialog', 'el-drawer', 'el-table', 'el-collapse-item', 'el-tab-pane'])
const TAG = /<([A-Za-z][A-Za-z0-9-]*)((?:"[^"]*"|'[^']*'|[^>"'])*)>/g
const VOID_TAGS = new Set(['img', 'input', 'br', 'hr', 'svg', 'path', 'circle', 'line', 'rect', 'g', 'polygon', 'polyline', 'text', 'use', 'defs'])
const SIZE_ATTR = /\bsize="([^"]+)"/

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
  size: string
  nested: boolean
}

function scan(): { tables: number; findings: Finding[] } {
  const files = walkVue(path.join(V2_ROOT, 'views'))
  let tables = 0
  const findings: Finding[] = []
  for (const file of files) {
    const raw = fs.readFileSync(file, 'utf8')
    const body = raw
      .replace(/<script[\s\S]*?<\/script>/g, '')
      .replace(/<style[\s\S]*?<\/style>/g, '')
      .replace(/<!--[\s\S]*?-->/g, '')
    const stack: string[] = []
    TAG.lastIndex = 0
    for (let match = TAG.exec(body); match !== null; match = TAG.exec(body)) {
      const name = match[1]
      const attrs = match[2] ?? ''
      const selfClosing = attrs.trimEnd().endsWith('/')
      if (name === 'el-table') {
        tables += 1
        const sizeMatch = SIZE_ATTR.exec(attrs)
        const size = sizeMatch ? sizeMatch[1] : '-'
        const nested = stack.some((s) => CONTAINERS.has(s))
        if (size !== '-' && (size !== 'small' || !nested)) {
          findings.push({ file: path.relative(V2_ROOT, file).split(path.sep).join('/'), size, nested })
        }
      }
      if (selfClosing || VOID_TAGS.has(name)) continue
      stack.push(name)
    }
  }
  return { tables, findings }
}

describe('表格密度约定', () => {
  const result = scan()

  it('扫描口径有效：能扫到 ≥50 张 el-table', () => {
    // 82 张。注意别用 `<el-table\b`——`\b` 在 `-` 前也是边界，
    // 会把 `<el-table-column` 一起算成表格（上一版就是这样得出了 607 个的错数）。
    expect(result.tables).toBeGreaterThanOrEqual(50)
  })

  it('small 只允许出现在容器内的子表；页面主表一律默认密度', () => {
    expect(result.findings.map((f) => `${f.file} · size=${f.size}${f.nested ? '' : ' [页面主表]'}`)).toEqual([])
  })
})
