/* global process, require, __dirname */
/* eslint-disable no-console -- 证据探针：读数只打印给人看 */
// 量一件事：A 段只认 apiClient.<method>(path, ...) 形态。
// 还有多少种"把路径交给别人去 fetch"的形态散落在 apps/*/src/v2 里？
const fs = require('fs')
const path = require('path')

// 默认量本脚本所在的那棵树（不带参数也能跑）；带参数则可指向别的 campus 树。
const REPO = path.resolve(process.argv[2] || path.join(__dirname, '..', '..'))
const ROOTS = ['apps/admin/src/v2', 'apps/mini-program/src/v2'].map((r) => path.join(REPO, r))
for (const r of ROOTS) {
  if (!fs.existsSync(r)) {
    console.error(`[probe-shapes] 失败：${REPO} 里没有 ${path.relative(REPO, r)} —— 这把量具量的是 campus 树的 V2 前端，请把它指到 campus 工作树（不是审批工作台仓）`)
    process.exit(2)
  }
}
console.log(`[probe-shapes] 读取树：${REPO}`)

function walk(dir, acc = []) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name)
    if (e.isDirectory()) walk(p, acc)
    else if (e.name.endsWith('.ts') && !e.name.endsWith('.spec.ts') && !e.name.endsWith('.test.ts')) acc.push(p)
  }
  return acc
}

const PATTERNS = [
  ['path: 描述符', /^\s*path:\s*(\S+)/],
  ['url: 描述符', /^\s*url:\s*(\S+)/],
  ['return { ... path', /return\s*\{[^}]*path:/],
  ['new EventSource', /new EventSource\s*\(/],
  ['WebSocket(', /new WebSocket\s*\(/],
  ['fetch(', /(?<![a-zA-Z.])fetch\s*\(/],
]

const hits = []
for (const root of ROOTS) {
  if (!fs.existsSync(root)) continue
  for (const f of walk(root)) {
    const lines = fs.readFileSync(f, 'utf8').replace(/\r\n/g, '\n').split('\n')
    lines.forEach((line, i) => {
      for (const [name, re] of PATTERNS) {
        if (re.test(line)) hits.push({ name, where: `${path.relative(REPO, f).split(path.sep).join('/')}:${i + 1}`, text: line.trim().slice(0, 110) })
      }
    })
  }
}

const byName = new Map()
for (const h of hits) {
  if (!byName.has(h.name)) byName.set(h.name, [])
  byName.get(h.name).push(h)
}
for (const [name, list] of byName) {
  console.log(`--- ${name}: ${list.length} 处`)
  for (const h of list) console.log(`    ${h.where}  ${h.text}`)
}
console.log(`合计 ${hits.length} 处 / 扫描文件 ${ROOTS.flatMap((r) => (fs.existsSync(r) ? walk(r) : [])).length} 个`)
