#!/usr/bin/env node
/**
 * I18N-0xx: 低代码发布校验消息的「契约 ↔ 语言包」一致性门禁。
 *
 * 背景：`check-source-keys.mjs` 只能扫到源码里**字面出现**的 i18n 键（t('…') / pe('…') / code: …）。
 * 但发布校验消息的键是**运行时**拼的：契约层（api-contract/lowcode）在 issue 上带 `messageKey`，
 * 视图层 `issueMsg()` 才拼成 `admin.v2.pageEditor.${messageKey}`。
 * 于是下面这些缺陷可以在前六道门禁全绿的情况下溜进生产：
 *   - 契约新增了校验分支、写了 messageKey，但语言包没这条 ⇒ 界面回退源语言中文；
 *   - 语言包有键，但契约里没人用 ⇒ 死键（改文案的人以为改了，其实没生效）；
 *   - zh-CN 译文与契约 message 原文漂移 ⇒ 两处中文不一致，谁是基准说不清；
 *   - 插值参数对不上 ⇒ 界面渲染出 `{min}` 裸占位，或报 Missing required param。
 *
 * 判据（以契约层源码为唯一权威）：
 *   ① 源码每个 messageKey 站点都能在四语言的 validationMsgs 里找到，且无多出/缺漏；
 *   ② zh-CN 逐字等于契约里的 message 原文（占位符归一后比对）；
 *   ③ zh-CN 的占位符集合 == 站点 messageParams 的键集合；
 *   ④ 其余语言占位符集合 == zh-CN。
 *
 * 站点两种形态都收：
 *   A. 对象属性 `issues.push({ …, messageKey: 'validationMsgs.x', messageParams: { … } })`
 *   B. 位置参数 `fail(issues, code, path, message, 'validationMsgs.x', { … })`
 *
 * 退出码非 0 即不一致。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.join(__dirname, '..', '..', '..')

/** 契约层里产出 issue 的源文件（新增校验实现时在此登记）。 */
const SOURCES = [
  'packages/api-contract/src/lowcode/page-schema-v3.ts',
  'packages/api-contract/src/lowcode/component-registry.ts',
  'packages/api-contract/src/lowcode/data-source-registry.ts',
]
const LANGS = ['zh-CN', 'en-US', 'ja-JP', 'zh-TW']
const LOCALE_REL = (lang) => path.join('packages', 'i18n', 'src', 'locales', lang, 'admin.json')
const PREFIX = 'validationMsgs.'
/** 插值位归一标记：模板插值 ${…} 与语言包的 {name} 都归一到它。 */
const MARK = '\u0001'

/** 读取字符串字面量；模板插值 ${…}（含内嵌引号/花括号）整体归一为 MARK。 */
function readLiteral(src, start) {
  const quote = src[start]
  let i = start + 1
  let out = ''
  while (i < src.length) {
    const ch = src[i]
    if (ch === '\\') { out += src[i] + src[i + 1]; i += 2; continue }
    if (ch === quote) return { text: out, end: i }
    if (quote === '`' && ch === '$' && src[i + 1] === '{') {
      let depth = 1
      let j = i + 2
      while (j < src.length && depth > 0) {
        const c = src[j]
        if (c === '{') depth += 1
        else if (c === '}') depth -= 1
        else if (c === '"' || c === "'" || c === '`') { const lit = readLiteral(src, j); j = lit.end + 1; continue }
        j += 1
      }
      out += MARK
      i = j
      continue
    }
    out += ch
    i += 1
  }
  throw new Error('未闭合字符串字面量 @' + start)
}

/** 按顶层逗号切分实参；字符串字面量用 \u0004/\u0005 包裹，避免其中的逗号被误切。 */
function splitArgs(src) {
  const args = []
  let buf = ''
  let depth = 0
  let i = 0
  while (i < src.length) {
    const ch = src[i]
    if (ch === '"' || ch === "'" || ch === '`') {
      const lit = readLiteral(src, i)
      buf += '\u0004' + lit.text + '\u0005'
      i = lit.end + 1
      continue
    }
    if (ch === '(' || ch === '[' || ch === '{') depth += 1
    else if (ch === ')' || ch === ']' || ch === '}') depth -= 1
    else if (ch === ',' && depth === 0) { args.push(buf.trim()); buf = ''; i += 1; continue }
    buf += ch
    i += 1
  }
  if (buf.trim()) args.push(buf.trim())
  return args
}

/** 从 `{ key: expr, k2: expr2 }` 文本里取键名（按顶层逗号切分后取首个顶层冒号前的内容）。 */
function objectKeys(raw) {
  let text = raw.trim()
  if (text.startsWith('{') && text.endsWith('}')) text = text.slice(1, -1)
  const parts = []
  let buf = ''
  let depth = 0
  let i = 0
  while (i < text.length) {
    const ch = text[i]
    if (ch === '"' || ch === "'" || ch === '`') { const lit = readLiteral(text, i); buf += lit.text; i = lit.end + 1; continue }
    if (ch === '(' || ch === '[' || ch === '{') depth += 1
    else if (ch === ')' || ch === ']' || ch === '}') depth -= 1
    else if (ch === ',' && depth === 0) { parts.push(buf); buf = ''; i += 1; continue }
    buf += ch
    i += 1
  }
  if (buf.trim()) parts.push(buf)
  const keys = []
  for (const part of parts) {
    let d = 0
    let j = 0
    let key = ''
    while (j < part.length) {
      const ch = part[j]
      if (ch === '"' || ch === "'" || ch === '`') { const lit = readLiteral(part, j); key += lit.text; j = lit.end + 1; continue }
      if (ch === '(' || ch === '[' || ch === '{') d += 1
      else if (ch === ')' || ch === ']' || ch === '}') d -= 1
      else if (ch === ':' && d === 0) break
      key += ch
      j += 1
    }
    if (key.trim()) keys.push(key.trim())
  }
  return keys
}

const unwrap = (s) => s.split('\u0004').join('').split('\u0005').join('')

const problems = []
/** slug -> { file, message, params } */
const sites = new Map()

function record(rel, rawKey, rawMessage, rawParams) {
  const keyValue = unwrap(rawKey)
  // 函数签名里的 `messageKey?: string` 不是调用点
  if (!keyValue.startsWith(PREFIX)) {
    if (/^messageKey\??\s*:/.test(keyValue)) return
    problems.push(`${rel}: messageKey 缺少 ${PREFIX} 前缀 -> ${keyValue}`)
    return
  }
  const slug = keyValue.slice(PREFIX.length)
  const entry = { file: rel, message: unwrap(rawMessage), params: rawParams ? objectKeys(rawParams) : [] }
  if (sites.has(slug)) {
    if (sites.get(slug).message !== entry.message) problems.push(`${rel}: 键 ${slug} 重复且消息不同`)
    return
  }
  sites.set(slug, entry)
}

for (const rel of SOURCES) {
  const file = path.join(repoRoot, rel)
  if (!fs.existsSync(file)) { problems.push(`缺源文件 ${rel}`); continue }
  const src = fs.readFileSync(file, 'utf8')

  // 形态 B：fail(issues, code, path, message, key[, params])
  const callRe = /\bfail\(/g
  let m
  while ((m = callRe.exec(src)) !== null) {
    const open = m.index + m[0].length - 1
    let depth = 0
    let i = open
    while (i < src.length) {
      const ch = src[i]
      if (ch === '"' || ch === "'" || ch === '`') { const lit = readLiteral(src, i); i = lit.end + 1; continue }
      if (ch === '(') depth += 1
      else if (ch === ')') { depth -= 1; if (depth === 0) break }
      i += 1
    }
    const args = splitArgs(src.slice(open + 1, i))
    if (args.length < 5) {
      if (args.length > 0) problems.push(`${rel}: fail() 实参不足 5 个，疑似漏写 messageKey`)
      continue
    }
    record(rel, args[4], args[3], args[5])
  }

  // 形态 A：messageKey: '…'（message 在前、messageParams 在后，均须同属一个 push 语句）
  const propRe = /messageKey:\s*(['"`])/g
  const pushRe = /\b(?:issues|blocking|advisories)\.push\(/g
  while ((m = propRe.exec(src)) !== null) {
    const lit = readLiteral(src, m.index + m[0].length - 1)
    pushRe.lastIndex = 0
    let stmtStart = 0
    let mm
    while ((mm = pushRe.exec(src)) !== null && mm.index < m.index) stmtStart = mm.index
    pushRe.lastIndex = m.index
    mm = pushRe.exec(src)
    const stmtEnd = mm && mm.index > m.index ? mm.index : src.length

    const before = src.slice(stmtStart, m.index)
    let last = null
    let m2
    const msgRe = /\bmessage:\s*(['"`])/g
    while ((m2 = msgRe.exec(before)) !== null) last = m2
    if (!last) { problems.push(`${rel}: ${lit.text} 找不到 message`); continue }
    const msgLit = readLiteral(before, last.index + last[0].length - 1)

    const after = src.slice(lit.end, stmtEnd)
    const pm = /messageParams:\s*\{/.exec(after)
    let rawParams = null
    if (pm) {
      const start = after.indexOf('{', pm.index)
      let d = 0
      let j = start
      while (j < after.length) {
        const ch = after[j]
        if (ch === '"' || ch === "'" || ch === '`') { const l2 = readLiteral(after, j); j = l2.end + 1; continue }
        if (ch === '{') d += 1
        else if (ch === '}') { d -= 1; if (d === 0) { j += 1; break } }
        j += 1
      }
      rawParams = after.slice(start, j)
    }
    record(rel, lit.text, msgLit.text, rawParams)
  }
}

// 语言包侧
const tables = {}
for (const lang of LANGS) {
  const file = path.join(repoRoot, LOCALE_REL(lang))
  if (!fs.existsSync(file)) { problems.push(`缺语言包 ${LOCALE_REL(lang)}`); continue }
  const doc = JSON.parse(fs.readFileSync(file, 'utf8'))
  const table = doc?.admin?.v2?.pageEditor?.validationMsgs
  if (!table) { problems.push(`${lang}: 缺 admin.v2.pageEditor.validationMsgs`); continue }
  tables[lang] = table
}

/** zh-CN 反解：先还原字面花括号的 vue-i18n 转义，再把 {name} 归一为 MARK。 */
function unescapeZh(text) {
  return text
    .split("{'{'}").join('\u0002')
    .split("{'}'}").join('\u0003')
    .replace(/\{([A-Za-z0-9_]+)\}/g, MARK)
    .split('\u0002').join('{')
    .split('\u0003').join('}')
}
const placeholdersOf = (text) => (text.match(/\{([A-Za-z0-9_]+)\}/g) || []).map((s) => s.slice(1, -1)).sort()

// ① 键集合
const base = tables['zh-CN'] || {}
const localeKeys = Object.keys(base)
for (const lang of LANGS) {
  const t = tables[lang]
  if (!t) continue
  for (const k of localeKeys) if (!(k in t)) problems.push(`${lang}: 缺键 ${k}`)
  for (const k of Object.keys(t)) if (!(k in base)) problems.push(`${lang}: 多键 ${k}`)
}
for (const slug of sites.keys()) if (!(slug in base)) problems.push(`语言包缺契约键 ${slug}（${sites.get(slug).file}）`)
for (const k of localeKeys) if (!sites.has(k)) problems.push(`语言包有键 ${k} 但契约无对应站点（死键）`)

// ②③④ 逐条比对
for (const [slug, info] of sites) {
  const zh = base[slug]
  if (zh === undefined) continue
  if (unescapeZh(zh) !== info.message) {
    problems.push(
      `${slug}: zh-CN 与契约 message 不一致\n      契约: ${JSON.stringify(info.message)}\n      zh-CN: ${JSON.stringify(unescapeZh(zh))}`,
    )
  }
  const srcParams = [...info.params].sort()
  const zhPh = placeholdersOf(zh)
  if (zhPh.join(',') !== srcParams.join(',')) {
    problems.push(`${slug}: 插值参数不一致（契约 [${srcParams}] / zh-CN [${zhPh}]）`)
  }
  for (const lang of LANGS.slice(1)) {
    const t = tables[lang]
    if (!t || t[slug] === undefined) continue
    const ph = placeholdersOf(t[slug])
    if (ph.join(',') !== zhPh.join(',')) {
      problems.push(`${slug}: ${lang} 占位符 [${ph}] 与 zh-CN [${zhPh}] 不一致`)
    }
  }
}

if (problems.length > 0) {
  console.error(`❌ 发布校验消息与契约不一致（${problems.length} 处）：`)
  for (const p of problems) console.error('  - ' + p)
  process.exit(1)
}
const withParams = [...sites.values()].filter((v) => v.params.length > 0).length
console.log(
  `✅ 发布校验消息一致（契约 ${sites.size} 个站点 × ${LANGS.length} 语言，` +
    `其中 ${withParams} 个带插值参数，无差异）`,
)
