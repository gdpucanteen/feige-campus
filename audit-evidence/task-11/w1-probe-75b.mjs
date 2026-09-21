// W1 探针 II（台账 §74.7 的 H 段盲区）：把「每一处发射都判了没有」量出来。
// 依赖探针 I 的结论：契约行 ⊃ Java record 是**子集**关系（契约声明 14 列、Java 只发 10 列），
// 所以这里用「record 分量集 ⊆ 行属性集」定位映射，再扫每一处 new R(...) 的实参区间里过没过错。
// 只测量，不判分。用法：node audit-evidence/task-11/w1-probe-75b.mjs
import { readFileSync, readdirSync, statSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = dirname(fileURLToPath(import.meta.url))
const REPO = resolve(HERE, '..', '..')
const CONTRACT = join(REPO, 'packages', 'api-contract', 'openapi.yaml')
const ADMIN_DIR = join(REPO, 'server-v2', 'feige-web', 'src', 'main', 'java', 'com', 'feige', 'v2', 'web', 'rest', 'admin')

const require = createRequire(join(REPO, 'packages', 'api-contract', 'package.json'))
const { parse } = require('yaml')
const doc = parse(readFileSync(CONTRACT, 'utf8'))
const deref = (node) => {
  if (!node || typeof node !== 'object') return null
  if (typeof node.$ref !== 'string') return node
  if (!node.$ref.startsWith('#/')) return null
  return node.$ref.slice(2).split('/').reduce((a, p) => (a ? a[p.replace(/~/g, '/')] : undefined), doc) ?? null
}
const strip = (src) => src.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/[^\n]*/g, '')

// ---- 契约面：行 schema + 行内嵌套的枚举 schema，合成一张「行」清单
const ADMIN_SCOPE = '/api/v2/admin'
const rows = new Map()
function noteRow(name, schema, required, route) {
  if (!schema?.properties) return
  const props = Object.keys(schema.properties)
  const enums = props.filter((p) => Array.isArray(deref(schema.properties[p])?.enum))
  if (!enums.length) return
  const req = Array.isArray(required) ? required : []
  const cur = rows.get(name) ?? { props: new Set(), enums: new Set(), required: new Set(), routes: new Set(), enumName: new Map() }
  props.forEach((p) => cur.props.add(p))
  enums.forEach((p) => {
    cur.enums.add(p)
    const ref = schema.properties[p].$ref
    cur.enumName.set(p, typeof ref === 'string' ? ref.split('/').pop() : '(inline)')
  })
  req.filter((p) => props.includes(p)).forEach((p) => cur.required.add(p))
  cur.routes.add(route)
  rows.set(name, cur)
}
for (const [route, item] of Object.entries(doc.paths ?? {})) {
  if (!route.startsWith(ADMIN_SCOPE)) continue
  for (const [verb, op] of Object.entries(item ?? {})) {
    if (!['get', 'post', 'put', 'patch', 'delete'].includes(verb) || !op?.responses) continue
    const label = `${verb.toUpperCase()} ${route}`
    for (const [code, res] of Object.entries(op.responses)) {
      if (!/^2/.test(String(code))) continue
      const declared = res?.content?.['application/json']?.schema
      const top = deref(declared)
      if (!top) continue
      const rowRef = top.properties?.items?.items ?? null
      const row = rowRef ? deref(rowRef) : top
      const rowName = typeof rowRef?.$ref === 'string' ? rowRef.$ref.split('/').pop()
        : (typeof declared?.$ref === 'string' ? declared.$ref.split('/').pop() : null)
      if (rowName) {
        noteRow(rowName, row, row?.required, label)
        // 行内的 $ref：把嵌套对象也当一行（author.verification 就藏在这里）
        for (const [prop, def] of Object.entries(row?.properties ?? {})) {
          const nested = deref(def)
          const nName = typeof def.$ref === 'string' ? def.$ref.split('/').pop() : null
          if (nName && nested?.properties) {
            noteRow(nName, nested, nested.required, label)
            // 记一下它是谁的子对象，便于读报告（noteRow 对"一枚枚举格都没有"的 schema 不建条目）
            if (rows.has(nName)) (rows.get(nName).hosts ??= new Set()).add(`${rowName}.${prop}`)
          } else void prop
        }
      }
    }
  }
}

// ---- Java 面：record 声明 + 每一处构造表达式的实参区间
function javaFiles(dir) {
  const out = []
  for (const name of readdirSync(dir).sort()) {
    const f = join(dir, name)
    if (!name.endsWith('.java') || !statSync(f).isFile()) continue
    out.push({ name, path: f, src: strip(readFileSync(f, 'utf8')) })
  }
  return out
}
function componentsOf(header) {
  const open = header.indexOf('(')
  let depth = 0, end = -1
  for (let i = open; i < header.length; i++) {
    if (header[i] === '(') depth++
    else if (header[i] === ')') { depth--; if (depth === 0) { end = i; break } }
  }
  if (end < 0) return null
  const parts = []
  let buf = '', d = 0
  for (const ch of header.slice(open + 1, end)) {
    if ('<(['.includes(ch)) d++
    if (')]>'.includes(ch)) d--
    if (ch === ',' && d === 0) { parts.push(buf); buf = '' } else buf += ch
  }
  parts.push(buf)
  return parts.map((p) => {
    const t = p.trim().split(/[\s<>,]+/).filter(Boolean)
    return t.length ? t[t.length - 1] : '(empty)'
  })
}
function balanced(src, openIdx) {
  let d = 0
  for (let i = openIdx; i < src.length; i++) {
    if (src[i] === '(') d++
    else if (src[i] === ')') { d--; if (d === 0) return i }
  }
  return -1
}
const GATE = /\b(requireEmitted|emitOrOmit)\(\s*"([^"]+)"/g

const files = javaFiles(ADMIN_DIR)
const records = []
for (const f of files) {
  for (const m of f.src.matchAll(/\brecord\s+([A-Z]\w*)\s*(<[^>]*>)?\s*\(/g)) {
    const comps = componentsOf(f.src.slice(m.index, m.index + 4000))
    if (comps) records.push({ record: m[1], file: f.name, components: new Set(comps) })
  }
}
const constructions = []
for (const f of files) {
  for (const m of f.src.matchAll(/\bnew\s+([A-Z]\w*)\s*\(/g)) {
    const open = m.index + m[0].length - 1
    const close = balanced(f.src, open)
    if (close < 0) continue
    const keys = [...f.src.slice(open, close).matchAll(GATE)].map((x) => `${x[2]}:${x[1] === 'requireEmitted' ? 'require' : 'omit'}`)
    constructions.push({ record: m[1], file: f.name, keys, line: f.src.slice(0, m.index).split('\n').length })
  }
}

// ---- 对账：record → 它可能是哪一行的发射形状（分量集 ⊆ 行属性集）
// 形状身份 = (记录名, 声明所在文件)：rest/admin 下 ActionReceipt / AnnouncementView / RatingView /
// FeedbackView 各在两个控制器里重名，只按名字 join 会把 A 文件的构造点算到 B 文件头上。
console.log(`契约（含行内嵌套）带枚举格的行 ${rows.size} 张；Java record ${records.length} 条；构造表达式 ${constructions.length} 处`)
const declFiles = new Map()
for (const r of records) declFiles.set(r.record, [...(declFiles.get(r.record) ?? []), r.file])
let crossFile = 0
for (const s of constructions) {
  const owners = declFiles.get(s.record)
  if (owners && !owners.includes(s.file)) {
    crossFile++
    console.log(`  [跨文件构造] ${s.record}@${s.file}:${s.line} 用的形状声明在 ${owners.join(',')}`)
  }
}
console.log(`跨文件构造 ${crossFile} 处 / 共 ${constructions.length} 处\n`)

let subCount = 0, amb = 0, holeSites = 0, noRecord = 0, okSites = 0
for (const [rowName, info] of [...rows.entries()].sort()) {
  const carriers = records.filter((r) => [...r.components].every((c) => info.props.has(c))
    && [...r.components].some((c) => info.enums.has(c)))
  const required = [...info.enums].map((e) => `${rowName}.${e}`)
  console.log(`\n[${rowName}] 枚举格 ${required.length}（${[...info.routes].join(', ')}）`
    + `${info.hosts ? ` 宿主=${[...info.hosts].join(',')}` : ''}`)
  if (!carriers.length) {
    noRecord++
    console.log('  没有分量集为其子集的 record ⇒ 发射点定位不了')
    continue
  }
  for (const c of carriers) {
    const alsoRows = [...rows.entries()].filter(([n2, i2]) => n2 !== rowName
      && [...c.components].every((x) => i2.props.has(x)) && [...c.components].some((x) => i2.enums.has(x))).map(([n2]) => n2)
    const sites = constructions.filter((s) => s.record === c.record && s.file === c.file)
    subCount++
    if (alsoRows.length) {
      amb++
      console.log(`  ! ${c.record}@${c.file} 同时是 ${rowName} 与 ${alsoRows.join(',')} 的子集形状`)
    }
    if (!sites.length) {
      console.log(`  ${c.record}@${c.file}: 同文件零构造点（枚举格 ${[...c.components].filter((x) => info.enums.has(x)).join(',') || '无'}）`)
      continue
    }
    for (const s of sites) {
      const need = [...c.components].filter((x) => info.enums.has(x)).map((x) => `${rowName}.${x}`)
      const missing = need.filter((k) => !s.keys.some((got) => got.startsWith(`${k}:`)))
      const extra = s.keys.filter((got) => !need.some((k) => got.startsWith(`${k}:`)))
      if (missing.length) holeSites++
      else okSites++
      console.log(`  ${missing.length ? 'HOLE' : 'ok'} ${c.record}@${c.file}:${s.line} 需要 ${need.join(',') || '无'}`
        + ` | 实参里过闸 ${s.keys.join(',') || '无'}`
        + `${missing.length ? ` | 缺 ${missing.join(',')}` : ''}`
        + `${extra.length ? ` | 另 ${extra.length} 枚键=${extra.join(',')}` : ''}`)
    }
  }
}
console.log(`\n读数面：契约行 ${rows.size} / 候选发射形状 ${subCount}（其中形状撞两行的 ${amb}）`
  + ` / 构造点 判=${okSites} 缺=${holeSites} / 定位不了发射点的行 ${noRecord} / 跨文件构造 ${crossFile}`)
