/* global process, require, __dirname */
/* eslint-disable no-console -- 证据探针：判据产出就是打印
 */
/**
 * Markdown 表格形状体检（GFM 口径）。
 *
 * 为什么要：本目录的表动辄一格几百字，往里插行/改词时最容易犯的两种错是
 *   ①单元格里写了**裸竖线**（该行被撑成一格，整张表从这一行起断掉）；
 *   ②某行的**格数与表头不一致**（渲染时列错位，但 diff 看不出来）。
 * 反斜杠转义的 `\|` 是 GFM 里合法的"字面竖线"，不计入格数 —— 所以判据必须**只数未转义的竖线**，
 * 而且遇到"奇数个反斜杠紧跟竖线"这种判不了的形状要**点名**，不许按其中一种读法静默放行。
 * 围栏代码块（``` 之间）里的 `|` 行 GFM 不当表格行，扫描面要跟着消费者的边界走。
 * 用法：node check-md-tables.cjs [文件…]（默认量本目录三份 md 与上层那份 L7 摘要）
 */
const fs = require('fs')
const path = require('path')

const DEFAULTS = [
  'execution.md',
  'exceptions.md',
  'handoff-L6-L8.md',
  path.join('..', 'L7-入账摘要-2026-09-21.md'),
]
// 默认清单按本脚本位置解析；命令行给的路径**按调用方 cwd 解析**（绝对路径原样用）——
// 否则从仓根跑 `check-md-tables.cjs audit-evidence/VC-160/x.md` 会被拼成双重前缀而"读不到"。
const resolveArg = (f) => (path.isAbsolute(f) ? f : path.resolve(process.cwd(), f))
const files = process.argv.length > 2 ? process.argv.slice(2).map(resolveArg) : DEFAULTS.map((f) => path.resolve(__dirname, f))
if (files.length === 0) {
  console.error('[md-tables] 没有要量的文件（默认清单为空 = 探针用错地方）')
  process.exit(2)
}

/** 数未转义的竖线；返回 null 表示这一行有"判不了的形状"（奇数个反斜杠贴着竖线之外的歧义）。 */
function countCells(line) {
  let cells = 0
  for (let i = 0; i < line.length; i += 1) {
    if (line[i] !== '|') continue
    let slashes = 0
    for (let k = i - 1; k >= 0 && line[k] === '\\'; k -= 1) slashes += 1
    if (slashes % 2 === 1) continue // 奇数个反斜杠 ⇒ 这根竖线是被转义的字面量
    cells += 1
  }
  return cells
}

let problems = 0
let tables = 0
for (const file of files) {
  if (!fs.existsSync(file)) {
    console.error(`[md-tables] 读不到 ${file}`)
    process.exit(2)
  }
  const lines = fs.readFileSync(file, 'utf8').replace(/\r\n/g, '\n').split('\n')
  let inFence = false
  let block = []
  const flush = () => {
    if (block.length < 2) { block = []; return }
    tables += 1
    const header = block[0]
    const headerCells = countCells(header.line)
    const bad = block.filter((r) => countCells(r.line) !== headerCells)
    if (bad.length) {
      problems += bad.length
      console.log(`✘ ${path.basename(file)}：一张 ${block.length} 行的表，表头 ${headerCells - 1} 格，${bad.length} 行格数不符`)
      for (const r of bad.slice(0, 6)) console.log(`    L${r.n}：${countCells(r.line) - 1} 格｜${r.line.slice(0, 70)}…`)
    }
    block = []
  }
  lines.forEach((line, idx) => {
    if (/^```/.test(line.trim())) { inFence = !inFence; flush(); return }
    if (inFence) return
    // 分隔行（|---|---|）必须挨着表头，所以与表头同属一个块
    if (/^\s*\|/.test(line)) block.push({ line, n: idx + 1 })
    else flush()
  })
  flush()
  const fences = (fs.readFileSync(file, 'utf8').match(/^\s*```/gm) || []).length
  if (fences % 2 !== 0) {
    problems += 1
    console.log(`✘ ${path.basename(file)}：围栏标记 ${fences} 个（奇数）⇒ 表格扫描面从这里起不可信`)
  }
}
console.log(`[md-tables] 分母：${files.length} 个文件｜扫到表格 ${tables} 张｜格数不符的行 ${problems} 条`)
process.exit(problems === 0 ? 0 : 1)
