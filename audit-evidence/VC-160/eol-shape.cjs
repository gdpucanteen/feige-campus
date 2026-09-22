/* global process, require */
/* eslint-disable no-console -- 一次性量具：打印行尾形状 */
/**
 * 行尾形状体检：CRLF 数 vs 纯 LF 数。
 * 为什么要有：这台机器 `core.autocrlf=true` 且无 `.gitattributes` ⇒ 检出树是 CRLF，
 * 而编辑工具写进去的行是 LF ⇒ **同一个文件里会混着两种行尾**。混了之后，任何 `$` 收尾的
 * 多行正则（`/m`）只在"LF 那些行"上成立，判据看起来绿、换棵树跑就变样。
 * 用法：node eol-shape.cjs <文件…>；任一行尾混合即 exit 1。
 */
const fs = require('fs')
const path = require('path')

const args = process.argv.slice(2)
if (args.length === 0) {
  console.error('[eol] 用法：node eol-shape.cjs <文件…>（要检出的文件，不给参数就是探针用错地方）')
  process.exit(2)
}
let mixed = 0
for (const a of args) {
  const p = path.resolve(a)
  if (!fs.existsSync(p)) {
    console.error(`[eol] 读不到 ${p}`)
    process.exit(2)
  }
  const raw = fs.readFileSync(p, 'latin1')
  if (raw.length === 0) {
    console.error(`[eol] ${p} 是空文件`)
    process.exit(2)
  }
  const crlf = (raw.match(/\r\n/g) || []).length
  const lfOnly = (raw.match(/[^\r]\n/g) || []).length + (/^\n/.test(raw) ? 1 : 0)
  const trailingNewline = raw.endsWith('\n')
  const isMixed = crlf > 0 && lfOnly > 0
  if (isMixed) mixed += 1
  console.log(`${isMixed ? '✘ 混' : '✔ 纯'} ${path.basename(p)}｜CRLF ${crlf}｜纯 LF ${lfOnly}｜末行换行 ${trailingNewline ? '有' : '无'}`)
}
console.log(`[eol] 分母：${args.length} 个文件｜行尾混合 ${mixed} 个`)
process.exit(mixed === 0 ? 0 : 1)
