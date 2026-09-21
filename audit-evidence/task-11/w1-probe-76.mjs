// W1 探针 IV（§75.7 留下的那一格）：契约 **required 的非枚举格**有没有"值到场"的保证。
// H 段只判枚举行的取值域；而 §75 修掉的那枚缺陷（author 半空）形状是"必发的格发了 null ⇒ non_null 省略"，
// 与值域无关。这里先量这一类到底有多少、其中多少的来源是可空的裸读，再决定要不要立第三刀。
// 只测量，不判分。用法：node audit-evidence/task-11/w1-probe-76.mjs
import { readFileSync, readdirSync, statSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')
const CONTRACT = join(REPO, 'packages', 'api-contract', 'openapi.yaml')
const ADMIN_DIR = join(REPO, 'server-v2', 'feige-web', 'src', 'main', 'java', 'com', 'feige', 'v2', 'web', 'rest', 'admin')
const require = createRequire(join(REPO, 'packages', 'api-contract', 'package.json'))
const { parse } = require('yaml')
const doc = parse(readFileSync(CONTRACT, 'utf8'))
const deref = (n) => {
  if (!n || typeof n !== 'object') return null
  if (typeof n.$ref !== 'string') return n
  if (!n.$ref.startsWith('#/')) return null
  return n.$ref.slice(2).split('/').reduce((a, p) => (a ? a[p.replace(/~/g, '/')] : undefined), doc) ?? null
}
const strip = (s) => s.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/[^\n]*/g, '')
const balanced = (s, i) => { let d = 0; for (let k = i; k < s.length; k++) { if (s[k] === '(') d++; else if (s[k] === ')') { d--; if (!d) return k } } return -1 }
const topLevelSplit = (text) => {
  const parts = []; let buf = '', d = 0
  for (const ch of text) {
    if ('<([{'.includes(ch)) d++
    if ('>)]}'.includes(ch)) d--
    if (ch === ',' && d === 0) { parts.push(buf.trim()); buf = '' } else buf += ch
  }
  parts.push(buf.trim())
  return parts.filter(Boolean)
}

// ---------- 契约：required 且非 enum 的格（行 + 行内一层 $ref）
const rows = new Map()
const note = (name, schema, route) => {
  if (!schema?.properties) return
  const props = Object.keys(schema.properties)
  const req = Array.isArray(schema.required) ? schema.required : []
  const cur = rows.get(name) ?? { props: new Set(), req: new Set(), routes: new Set(), kinds: new Map() }
  props.forEach((p) => cur.props.add(p))
  req.filter((p) => props.includes(p)).forEach((p) => {
    if (!Array.isArray(deref(schema.properties[p])?.enum)) cur.req.add(p)
    const target = deref(schema.properties[p])
    cur.kinds.set(p, target?.type ?? (typeof schema.properties[p].$ref === 'string' ? schema.properties[p].$ref.split('/').pop() : '?'))
  })
  cur.routes.add(route)
  rows.set(name, cur)
}
for (const [route, item] of Object.entries(doc.paths ?? {})) {
  if (!route.startsWith('/api/v2/admin')) continue
  for (const [verb, op] of Object.entries(item ?? {})) {
    if (!['get', 'post', 'put', 'patch', 'delete'].includes(verb)) continue
    for (const [code, res] of Object.entries(op.responses ?? {})) {
      if (!/^2/.test(String(code))) continue
      const declared = res?.content?.['application/json']?.schema
      const top = deref(declared)
      if (!top) continue
      const rowRef = top.properties?.items?.items ?? null
      const name = typeof rowRef?.$ref === 'string' ? rowRef.$ref.split('/').pop()
        : (typeof declared?.$ref === 'string' ? declared.$ref.split('/').pop() : null)
      const row = rowRef ? deref(rowRef) : top
      if (!name) continue
      note(name, row, `${verb.toUpperCase()} ${route}`)
      for (const [, def] of Object.entries(row?.properties ?? {})) {
        const nestedName = typeof def.$ref === 'string' ? def.$ref.split('/').pop() : null
        const nested = nestedName ? deref(def) : null
        if (nestedName && nested?.properties && !Array.isArray(nested.enum)) note(nestedName, nested, `${verb.toUpperCase()} ${route}`)
      }
    }
  }
}

// ---------- Java：record 分量的**类型 + 名字**，以及每处构造的实参（按序位对齐）
const files = readdirSync(ADMIN_DIR).filter((n) => n.endsWith('.java')).sort()
  .map((n) => ({ name: n, src: strip(readFileSync(join(ADMIN_DIR, n), 'utf8')) }))
const shapes = new Map()   // `${file}#${record}` -> [{type,name}]
const sites = new Map()    // 同上 -> [[argExpr,...]]
for (const f of files) {
  for (const m of f.src.matchAll(/\brecord\s+([A-Z]\w*)\s*(?:<[^>]*>)?\s*\(/g)) {
    const open = m.index + m[0].length - 1
    const close = balanced(f.src, open)
    if (close < 0) continue
    const comps = topLevelSplit(f.src.slice(open + 1, close)).map((part) => {
      const toks = part.split(/[\s<>,]+/).filter(Boolean)
      return { name: toks[toks.length - 1], type: toks.slice(0, -1).join(' ') }
    })
    shapes.set(`${f.name}#${m[1]}`, comps)
  }
  for (const m of f.src.matchAll(/\bnew\s+([A-Z]\w*)\s*\(/g)) {
    const open = m.index + m[0].length - 1
    const close = balanced(f.src, open)
    if (close < 0) continue
    const key = `${f.name}#${m[1]}`
    ;(sites.get(key) ?? sites.set(key, []).get(key)).push(topLevelSplit(f.src.slice(open + 1, close)))
  }
}

// ---------- 分类：这一格在这一处发射，值有没有到场的保证
const NULLABLE = /\bfield\(|\binstant\(|\blongField\(|\bboolField\(|\bbooleanField\(|\.orElse\(|\?\s*null\s*:/
const SAFE = /requireEmitted\(|\.name\(\)\)|\.value\(\)|Instant\.|V2Wire\.|Boolean\.TRUE|"/
let counted = 0
const buckets = { 有保证: [], 可空裸读: [], 读不懂: [], 无人发: [] }
for (const [rowName, info] of [...rows.entries()].sort()) {
  for (const prop of [...info.req].sort()) {
    counted += 1
    const carriers = [...shapes.entries()].filter(([, comps]) =>
      comps.every((c) => info.props.has(c.name)) && comps.some((c) => c.name === prop))
    const real = carriers
    if (!real.length) { buckets.无人发.push(`${rowName}.${prop} (${info.kinds.get(prop)})`); continue }
    let verdict = null
    for (const [key, comps] of real) {
      const slot = comps.findIndex((c) => c.name === prop)
      const primitive = ['boolean', 'int', 'long', 'double'].includes(comps[slot].type)
      for (const args of sites.get(key) ?? []) {
        const expr = args[slot] ?? `〈实参 ${args.length} 个，槽位 ${slot} 越界〉`
        const tag = primitive ? '有保证(原生类型)' : NULLABLE.test(expr) ? '可空裸读' : SAFE.test(expr) ? '有保证' : '读不懂'
        const line = `${rowName}.${prop} ← ${key}[${slot}] ${tag}   ${expr.slice(0, 78)}`
        if (tag.startsWith('可空')) { buckets.可空裸读.push(line); verdict = '可空' }
        else if (tag === '读不懂') { buckets.读不懂.push(line); verdict = verdict ?? '读不懂' }
        else if (!verdict) buckets.有保证.push(line)
      }
    }
  }
}
console.log(`契约 required 且非枚举的格：${counted} 枚（行含行内一层 $ref；分母由契约派生）\n`)
for (const [name, list] of Object.entries(buckets)) {
  console.log(`=== ${name}：${list.length} 行 ===`)
  for (const line of list.slice(0, name === '有保证' ? 18 : 60)) console.log('  ' + line)
  if (list.length > (name === '有保证' ? 18 : 60)) console.log(`  …另 ${list.length - 18} 行`)
  console.log('')
}
