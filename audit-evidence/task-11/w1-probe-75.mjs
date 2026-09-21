// W1 探针（台账 §74.7 登记的 H 段盲区）：
//   「契约响应行 schema ⇄ rest/admin 下的 Java 视图记录」到底能不能从**属性集**派生，
//   而不是靠记录类名猜（AnnouncementView 在两个控制器里指两种形状，名字推不出唯一 schema）。
// 只做测量，不判分：读出四类形状——精确同集 / Java 少字段 / Java 多字段 / 无匹配。
// 另量一枚相关形状：枚举格**嵌在行内的 $ref 里**（author.verification），H 段当前只看行的一层属性。
// 用法：node audit-evidence/task-11/w1-probe-75.mjs
import { readFileSync, readdirSync, statSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = dirname(fileURLToPath(import.meta.url))
const REPO = resolve(HERE, '..', '..')
const CONTRACT = join(REPO, 'packages', 'api-contract', 'openapi.yaml')
const ADMIN_DIR = join(REPO, 'server-v2', 'feige-web', 'src', 'main', 'java', 'com', 'feige', 'v2', 'web', 'rest', 'admin')
const ADMIN_SCOPE = '/api/v2/admin'

const require = createRequire(join(REPO, 'packages', 'api-contract', 'package.json'))
const { parse } = require('yaml')
const doc = parse(readFileSync(CONTRACT, 'utf8'))

function deref(node) {
  if (!node || typeof node !== 'object') return null
  if (typeof node.$ref !== 'string') return node
  if (!node.$ref.startsWith('#/')) return null
  return node.$ref.slice(2).split('/').reduce((acc, p) => (acc ? acc[p.replace(/~/g, '/')] : undefined), doc) ?? null
}

/** 去掉注释后的 Java 源（与门禁同一口径：/* *\/ 与 // 两种）。 */
function stripComments(src) {
  return src.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/[^\n]*/g, '')
}

/** record 头 → 分量名列表：在括号里按**顶层逗号**切，每段最后一个标识符就是分量名。 */
function recordComponents(header) {
  const open = header.indexOf('(')
  let depth = 0, end = -1
  for (let i = open; i < header.length; i++) {
    const ch = header[i]
    if (ch === '(') depth++
    else if (ch === ')') { depth--; if (depth === 0) { end = i; break } }
  }
  if (end < 0) return null
  const inner = header.slice(open + 1, end)
  const parts = []
  let buf = '', d = 0
  for (const ch of inner) {
    if (ch === '<' || ch === '(' || ch === '[') d++
    if (ch === '>' || ch === ')' || ch === ']') d--
    if (ch === ',' && d === 0) { parts.push(buf); buf = '' } else buf += ch
  }
  parts.push(buf)
  return parts.map((p) => {
    const toks = p.trim().split(/[\s<>,]+/).filter(Boolean)
    return toks.length ? toks[toks.length - 1] : '(empty)'
  })
}

function javaRecords() {
  const out = []
  for (const name of readdirSync(ADMIN_DIR).sort()) {
    if (!name.endsWith('.java')) continue
    const file = join(ADMIN_DIR, name)
    if (!statSync(file).isFile()) continue
    const src = stripComments(readFileSync(file, 'utf8'))
    for (const m of src.matchAll(/\brecord\s+([A-Z]\w*)\s*(<[^>]*>)?\s*\(/g)) {
      const start = m.index
      const header = src.slice(start, start + 4000)
      const comps = recordComponents(header)
      out.push({ record: m[1], file: name, components: comps ?? [], nested: comps === null })
    }
  }
  return out
}

// ---------- 契约面：管理端 2xx 的响应行 schema ----------
const rows = new Map() // schemaName -> { props, enums[], required[], routes:Set }
const nestedRefs = new Map() // parentRow -> [{ prop, refName, enumProps[] }]
for (const [route, item] of Object.entries(doc?.paths ?? {})) {
  if (!route.startsWith(ADMIN_SCOPE)) continue
  for (const [verb, op] of Object.entries(item ?? {})) {
    if (!['get', 'post', 'put', 'patch', 'delete'].includes(verb) || !op?.responses) continue
    for (const [code, res] of Object.entries(op.responses)) {
      if (!/^2/.test(String(code))) continue
      const declared = res?.content?.['application/json']?.schema
      if (!declared) continue
      const top = deref(declared)
      if (!top) continue
      const rowRef = top.properties?.items?.items ?? null
      const rowName = typeof rowRef?.$ref === 'string' ? rowRef.$ref.split('/').pop()
        : (typeof declared.$ref === 'string' ? declared.$ref.split('/').pop() : '(inline)')
      const row = rowRef ? deref(rowRef) : top
      if (!row?.properties) continue
      const req = Array.isArray(row.required) ? row.required : []
      const props = Object.keys(row.properties)
      const enums = props.filter((p) => Array.isArray(deref(row.properties[p])?.enum))
      const known = rows.get(rowName) ?? { props: new Set(), enums: new Set(), required: new Set(), routes: new Set(), nested: [] }
      props.forEach((p) => known.props.add(p))
      enums.forEach((p) => known.enums.add(p))
      req.filter((p) => props.includes(p)).forEach((p) => known.required.add(p))
      known.routes.add(`${verb.toUpperCase()} ${route}`)
      // 行内的 $ref：本身有枚举属性 ⇒ 这一层的值域当前不在 H 的分母里
      for (const p of props) {
        const target = deref(row.properties[p])
        if (!target || Array.isArray(target.enum)) continue
        const inner = Object.keys(target.properties ?? {}).filter((q) => Array.isArray(deref(target.properties[q])?.enum))
        const refName = typeof row.properties[p].$ref === 'string' ? row.properties[p].$ref.split('/').pop() : '(inline)'
        if (inner.length) known.nested.push({ prop: p, refName, inner })
      }
      rows.set(rowName, known)
    }
  }
}

const recs = javaRecords()
const setKey = (xs) => [...xs].sort().join('|')

console.log(`契约侧派生出 ${rows.size} 张管理端响应行 schema；rest/admin 下 ${recs.length} 条 Java record 声明`)
console.log('')
console.log('=== 1) 契约行 schema 的属性集 ⇄ Java record 分量集 ===')
const byProps = new Map()
for (const r of recs) byProps.set(setKey(r.components), [...(byProps.get(setKey(r.components)) ?? []), r])

for (const [rowName, info] of [...rows.entries()].sort()) {
  const key = setKey(info.props)
  const exact = byProps.get(key) ?? []
  const partial = recs.filter((r) => r !== exact.flat() && setKey(info.props).split('|')
    .some((p) => r.components.includes(p)) && setKey(r.components) !== key)
  const overlap = recs
    .map((r) => ({ r, same: r.components.filter((c) => info.props.has(c)).length }))
    .filter((x) => x.same > 0)
    .sort((a, b) => b.same - a.same)
    .slice(0, 3)
  console.log(`\n[${rowName}] ${info.routes.size} 路由 枚举格=${[...info.enums].join(',') || '无'}`
    + ` 嵌套枚举=${info.nested.map((n) => `${n.prop}.${n.inner.join(',')}`).join(' ') || '无'}`)
  console.log(`  属性(${info.props.size}): ${[...info.props].join(', ')}`)
  console.log(`  精确同集的 Java record: ${exact.length ? exact.map((e) => `${e.record}(${e.file})`).join(' + ') : '—— 无 ——'}`)
  if (!exact.length && overlap.length) {
    console.log(`  最高重合: ${overlap.map((x) => `${x.r.record}@${x.r.file} ${x.same}/${info.props.size}`
      + `(缺:[${[...info.props].filter((p) => !x.r.components.includes(p)).join(',')}]`
      + ` 多:[${x.r.components.filter((c) => !info.props.has(c)).join(',')}])`).join('\n            ')}`)
  }
}

console.log('\n=== 2) 一张 Java record 同时精确撞上多张契约行（名字推不出的证据） ===')
let collide = 0
for (const [key, list] of byProps) {
  if (list.length < 2) continue
  const hits = [...rows.entries()].filter(([n, i]) => setKey(i.props) === key)
  if (hits.length >= 1 && list.length >= 2) {
    collide++
    console.log(`  分量集 ${key} → record: ${list.map((r) => `${r.record}@${r.file}`).join(' + ')}`
      + ` | 契约行: ${hits.map((h) => h[0]).join(' + ') || '无'}`)
  }
}
if (!collide) console.log('  （没有分量集完全相同的两条 record）')

console.log('\n=== 3) 行内嵌套的枚举格（当前不在 H 分母里） ===')
let n = 0
for (const [rowName, info] of [...rows.entries()].sort()) {
  for (const x of info.nested) {
    n++
    console.log(`  ${rowName}.${x.prop} → ${x.refName}: ${x.inner.join(', ')}`)
  }
}
if (!n) console.log('  （无）')

console.log('\n=== 4) 契约行没有任何精确同集 record（发射点无法定位） ===')
const orphans = [...rows.entries()].filter(([name, i]) => !(byProps.get(setKey(i.props)) ?? []).length)
for (const [name, i] of orphans) console.log(`  ${name} (${i.routes.size} 路由, 枚举格 ${[...i.enums].length})`)
if (!orphans.length) console.log('  （无：每张契约行都能按属性集唯一定位）')
console.log(`\n读数面：契约行 ${rows.size} 张 / 精确匹配 ${rows.size - orphans.length} 张 / 嵌套枚举格 ${n} 枚 / Java record ${recs.length} 条`)
