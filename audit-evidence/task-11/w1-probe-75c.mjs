// W1 探针 III：H 段第二刀的可判形状量具。
// 问题：若把判据从"这一格有人在某处过闸"改成"每一处 new R(...) 的实参里都过闸"，
//       会不会有合法的过闸点长在构造表达式之外（先算好值再传进去）而被误判？
// 另外量：构造表达式互相嵌套的有几处——内层的键会不会渗到外层造成假绿。
// 用法：node audit-evidence/task-11/w1-probe-75c.mjs
import { readFileSync, readdirSync, statSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')
const DIR = join(REPO, 'server-v2', 'feige-web', 'src', 'main', 'java', 'com', 'feige', 'v2', 'web', 'rest', 'admin')
const strip = (s) => s.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/[^\n]*/g, '')
const balanced = (s, i) => { let d = 0; for (let k = i; k < s.length; k++) { if (s[k] === '(') d++; else if (s[k] === ')') { d--; if (!d) return k } } return -1 }
const GATE = /\b(requireEmitted|emitOrOmit)\(\s*"([^"]+)"/g

let fileKeys = 0, spanKeys = 0, nested = 0, sites = 0
for (const name of readdirSync(DIR).sort()) {
  if (!name.endsWith('.java')) continue
  const f = join(DIR, name)
  if (!statSync(f).isFile()) continue
  const src = strip(readFileSync(f, 'utf8'))
  // 文件级：整份源码里出现过的闸键（旧 H 段的读法）
  const all = new Set([...src.matchAll(GATE)].map((m) => m[2]))
  // 构造表达式级：每一处 new R(...) 的实参区间里的键
  const spans = []
  for (const m of src.matchAll(/\bnew\s+([A-Z]\w*)\s*\(/g)) {
    const open = m.index + m[0].length - 1
    const close = balanced(src, open)
    if (close < 0) { console.log(`  ! ${name}: new ${m[1]}( 括号配不上，区间读不出来`); continue }
    spans.push({ record: m[1], open, close, line: src.slice(0, m.index).split('\n').length })
  }
  sites += spans.length
  const inSpan = new Set()
  for (const s of spans) {
    const inner = src.slice(s.open, s.close)
    for (const m of inner.matchAll(GATE)) { inSpan.add(m[2]); spanKeys++ }
    // 嵌套：本 span 之内还有别的 new 吗
    for (const t of spans) if (t !== s && t.open > s.open && t.close < s.close) { nested++; console.log(`  [嵌套] ${name}:${s.line} new ${s.record}( 内含 new ${t.record}(`) }
  }
  const outside = [...all].filter((k) => !inSpan.has(k))
  if (outside.length) console.log(`  [只长在构造表达式之外] ${name}: ${outside.join(', ')}`)
  fileKeys += all.size
}
console.log(`\n读数面：构造表达式 ${sites} 处 / 实参区间内过闸 ${spanKeys} 次 / 文件级键数合计 ${fileKeys}`
  + ` / 嵌套构造 ${nested} 处（0 ⇒ span 相减这一刀今天没有对象，但判据要先立住）`)
