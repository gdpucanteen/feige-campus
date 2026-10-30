/**
 * 硬编码用户可见文案扫描器（BUG-4 的真实现）
 *
 * 背景：`scripts/check-frontend-bugs.mjs` 里原有的 BUG-4 是**装饰门禁**——
 *   ① 只扫 `<template>` 单块，脚本层（ElMessage/ElMessageBox/文案 map）完全看不见；
 *   ② 整行只要含 `t('` 就整行跳过 ⇒ 同一行里漏掉的中文一起被洗白；
 *   ③ 只认 ≥2 个连续汉字 ⇒ 单字文案（是/否/…）漏报；
 *   ④ 命中 `href=`/`src=` 整行跳过；
 *   ⑤ 只写 `warnings`，而脚本退出判据是 `errors.length > 0` ⇒ **永远 exit 0**。
 *
 * 本模块把判据换成"精确引号字面量 + 分层语义"：
 *
 *   【模板层】命中一律算 `ui`（会渲染出来）：
 *     - 引号字面量（属性值、指令表达式里的字符串）；
 *     - **文本节点**：剥掉 `<tag …>` 与 `{{ 插值 }}` 后残留的 CJK
 *       （旧门禁唯一覆盖的形状，新扫描器不能反而收窄）。
 *
 *   【脚本层】只有落在已知 UI 语义位置才算 `ui`，其余进 `other`
 *     （可能是日志、键名、调试文本，不硬判；两侧都受棘轮约束）：
 *     - UI sink 内（ElMessage 系 / ElMessageBox 系 / ElLoading / ElNotification /
 *       new Error / throw / confirm / alert / prompt，含多行调用的参数区）；
 *     - 字面量紧邻的中文语义位置：对象值 `:`、三元分支 `?`/`:`、联合类型成员 `|`、
 *       `return`/`case` 右值、赋值右值（排除 `==`/`!=`/`>=` 等比较）、箭头函数体 `=>`、
 *       字符串拼接续行（行首字面量或 `+` 之后）；
 *     - 数组元素 `[...]`；
 *     - UI 语义函数的实参（errorTextOf/capabilityNotice… 按函数名判）。
 *
 * 偏严是安全的：判据喂给基线棘轮，误报只会让门更紧，不会放行漏网。
 * 调用方用**基线棘轮**（不得净增）落地，避免一次性全红而无法合入。
 *
 * 用法：
 *   node scripts/check-hardcoded-ui-text.mjs --list          # 列出全部命中
 *   node scripts/check-hardcoded-ui-text.mjs                 # 棘轮校验（退出码 0/1）
 *   node scripts/check-hardcoded-ui-text.mjs --update-baseline
 */

import { readFileSync, readdirSync, statSync, writeFileSync } from 'node:fs'
import { join, extname, relative, resolve, sep } from 'node:path'
import { fileURLToPath } from 'node:url'
import { dirname } from 'node:path'

const __dirname = dirname(fileURLToPath(import.meta.url))
export const DEFAULT_BASELINE = join(__dirname, 'bug4-baseline.json')

const CJK = /[\u3400-\u9fff]/
const QUOTES = ["'", '"', '`']
const UI_SINKS = [
  'ElMessage', 'ElMessageBox', 'ElLoading', 'ElNotification',
  'new Error', 'throw ', 'confirm(', 'alert(', 'prompt(',
]
/** 产出用户可见文案的辅助函数名（errorTextOf / capabilityNotice / *Label …） */
const UI_CALLEE = /text|message|label|title|placeholder|hint|confirm|alert|prompt|notify|notice|error|warn|tip|desc|reason|content/i

/* ---------------- 引号字面量 ---------------- */

/**
 * 在 line 的 [from, to) 区间里收集引号字面量，返回 [{ text, start }]（start 为开引号在**整行**中的下标，
 * 供调用方判断字面量前面的代码语义）。
 * 模板串里的 `${…}` 是表达式上下文：递归按代码扫，否则嵌套模板串
 * （`…${ok ? `甲 ${x}` : '乙'}…`）会被内层闭引号误切成两半。
 */
function collect(line, from, to, out) {
  let i = from
  while (i < to) {
    const q = line[i]
    if (QUOTES.indexOf(q) < 0) { i++; continue }
    if (line[i - 1] === '\\') { i++; continue }
    let j = i + 1
    let buf = ''
    let broken = false
    while (j < to) {
      if (line[j] === '\\') { buf += line[j + 1] ?? ''; j += 2; continue }
      if (line[j] === q) break
      if (q === '`' && line[j] === '$' && line[j + 1] === '{') {
        // 模板表达式：找到配对的 }（支持 ${} 嵌套），区间内递归按代码扫，外层文本原样保留
        let depth = 1
        let k = j + 2
        while (k < to && depth > 0) {
          if (line[k] === '{') depth++
          else if (line[k] === '}') depth--
          if (depth === 0) break
          k++
        }
        const exprEnd = Math.min(k, to)
        collect(line, j + 2, exprEnd, out)
        buf += line.slice(j, Math.min(k + 1, to))
        j = k + 1
        continue
      }
      // 非模板串里遇到 // 说明前面是代码（如 href="https://…"），引号并非字面量起点
      if (q !== '`' && line[j] === '/' && line[j + 1] === '/') { broken = true; break }
      buf += line[j]
      j++
    }
    if (broken) { i++; continue }
    if (buf && CJK.test(buf)) out.push({ text: buf, start: i })
    i = j + 1
  }
}

function literals(line) {
  const out = []
  collect(line, 0, line.length, out)
  return out
}

/* ---------------- 注释 blanking（保持行号与行长） ---------------- */

function blankBlock(line, open, close, state) {
  let out = ''
  let i = 0
  while (i < line.length) {
    if (state.inBlock) {
      const idx = line.indexOf(close, i)
      if (idx < 0) { out += ' '.repeat(line.length - i); return { text: out } }
      out += ' '.repeat(idx + close.length - i)
      i = idx + close.length
      state.inBlock = false
      continue
    }
    const idx = line.indexOf(open, i)
    if (idx < 0) { out += line.slice(i); return { text: out } }
    out += line.slice(i, idx) + ' '.repeat(open.length)
    i = idx + open.length
    state.inBlock = true
  }
  return { text: out }
}

function blankLineComment(line) {
  const slash = line.indexOf('//')
  // 行首 0 列的 `//` 只可能是行注释（URL 里的 // 必在引号内、下标 > 0），必须 blank；
  // 曾因写成 `slash <= 0` 让 layout/index.vue 等 CRLF 文件的行首注释整行漏进 other。
  if (slash < 0) return line
  const before = line.slice(0, slash)
  const unbalanced = QUOTES.some((q) => (before.split(q).length - 1) % 2 === 1)
  if (unbalanced) return line
  return before
}

/* ---------------- SFC 分层 ---------------- */

/** SFC 分层：取出某个标签的全部内容块（含 `<template #slot>` 等内层块），带起始行偏移 */
export function blocks(content, tag) {
  // 嵌套感知（2026-10-30 修）：旧实现用非贪婪 `([\s\S]*?)</template>`，在**第一个嵌套
  // `<template #default>` 的闭合处就收尾**——表格列、抽屉、弹窗等 slot 之后的模板文案
  // 从未进入分母（orders/users/funds-ledger 的"行数/操作/暂无导出记录"即被隐藏的债）。
  // 这里按开闭标签配平取顶层块；脚本块无嵌套，走同一实现。
  const re = new RegExp('<' + tag + '(\\s[^>]*)?>|</' + tag + '>', 'g')
  const out = []
  let depth = 0
  let startIdx = -1
  let m
  while ((m = re.exec(content)) !== null) {
    if (!m[0].startsWith('</')) {
      if (depth === 0) startIdx = m.index + m[0].length
      depth++
      continue
    }
    depth--
    if (depth === 0 && startIdx >= 0) {
      const start = content.slice(0, startIdx).split('\n').length - 1
      out.push({ lineOffset: start, text: content.slice(startIdx, m.index) })
      startIdx = -1
    }
  }
  return out
}

/**
 * 从字面量起点向左找**直接包含它的括号**，返回 { bracket, ident }：
 *   errorTextOf(cause, '…') → { bracket: '(',  ident: 'errorTextOf' }
 *   ['甲', '乙']            → { bracket: '[',  ident: '' }
 * 找不到（对象值/行首等）返回空串，由紧邻语义判据兜底。
 */
function enclosing(line, litStart) {
  let depth = 0
  for (let i = litStart - 1; i >= 0; i--) {
    const c = line[i]
    if (c === ')' || c === ']') depth++
    else if (c === '(' || c === '[') {
      if (depth === 0) {
        let j = i - 1
        while (j >= 0 && /\s/.test(line[j])) j--
        const end = j + 1
        while (j >= 0 && /[\w$.]/.test(line[j])) j--
        return { bracket: c, ident: line.slice(j + 1, end) }
      }
      depth--
    }
  }
  return { bracket: '', ident: '' }
}

/**
 * 脚本层：这个引号字面量是否落在 UI 语义位置。
 * 覆盖 data-flow 追不到的形状（对象值/三元/续行），漏一种就多一类漏网。
 */
function scriptLiteralIsUi(line, lit) {
  const before = line.slice(0, lit.start).replace(/\s+$/, '')
  const last = before.slice(-1)
  if (last === ':' || last === '?' || last === '|' || last === '+') return true // 对象值 / 三元分支 / 联合成员 / 拼接
  if (/\breturn$/.test(before) || /\bcase$/.test(before)) return true          // return '中文' / case '中文'
  if (/=>$/.test(before)) return true                                          // 箭头函数体
  if (last === '=' && !/[=!<>]/.test(before.slice(-2, -1))) return true        // 赋值右值（排除 ==/!=/>=/<=）
  if (before === '') return true                                               // 拼接续行：行首即字面量
  const { bracket, ident } = enclosing(line, lit.start)
  if (bracket === '[') return true                                             // 数组元素（文案数组）
  if (bracket === '(' && ident && UI_CALLEE.test(ident)) return true           // UI 语义函数的实参
  return false
}

function scanLayer(text, layer, file, lineOffset, hits) {
  const isTpl = layer === 'template'
  const state = { inBlock: false }
  let sinkDepth = 0 // >0 表示正处于某个 UI sink 调用的参数区（多行调用）
  const lines = text.split('\n')
  for (let i = 0; i < lines.length; i++) {
    // 显式豁免：`bug4-ignore: <理由>` 必须同一行且带 ≥2 字理由（数据样例/内容默认值不是 UI 文案）。
    // 判据在 blanking 之前取原始行：理由本身写在注释里，blanking 之后就看不见了。
    const ignored = /bug4-ignore:\s*(?![-*>])\S{2,}/.test(lines[i])
    let line = blankBlock(lines[i], isTpl ? '<!--' : '/*', isTpl ? '-->' : '*/', state).text
    if (state.inBlock) continue
    if (!isTpl) line = blankLineComment(line)
    // sink 配平追踪必须对**每一行**做（sink 起始行本身通常不含中文，先 continue 就永远不进参数区）。
    const balance = (line.match(/\(/g) || []).length - (line.match(/\)/g) || []).length
    const lineHasSink = UI_SINKS.some((s) => line.indexOf(s) >= 0)
    if (lineHasSink || sinkDepth > 0) sinkDepth = Math.max(0, sinkDepth + balance)
    if (ignored || !CJK.test(line)) continue
    const push = (sink, raw) => hits.push({
      file,
      line: lineOffset + i + 1,
      layer,
      sink,
      text: raw.length > 64 ? raw.slice(0, 61) + '...' : raw,
    })
    if (isTpl) {
      // 模板层：属性/指令里的字面量 + 文本节点（剥标签与插值后的残留）
      for (const lit of literals(line)) push('ui', lit.text)
      const stripped = line.replace(/<[^>]*>/g, ' ').replace(/\{\{[\s\S]*?\}\}/g, ' ')
      const seg = stripped.trim()
      if (CJK.test(seg)) push('ui', seg)
      continue
    }
    for (const lit of literals(line)) {
      push(lineHasSink || sinkDepth > 0 || scriptLiteralIsUi(line, lit) ? 'ui' : 'other', lit.text)
    }
  }
}

/** 扫描单个 .vue 源码，返回 { ui: Hit[], other: Hit[] } */
export function scanSource(content, file = '<memory>') {
  const hits = []
  for (const b of blocks(content, 'template')) scanLayer(b.text, 'template', file, b.lineOffset, hits)
  for (const b of blocks(content, 'script')) scanLayer(b.text, 'script', file, b.lineOffset, hits)
  return {
    ui: hits.filter((h) => h.sink === 'ui'),
    other: hits.filter((h) => h.sink === 'other'),
  }
}

export function scanFile(path) {
  let content = ''
  try { content = readFileSync(path, 'utf-8') } catch { /* 读不到按空处理 */ }
  return scanSource(content, path)
}

export function walkDir(dir, ext = '.vue') {
  const out = []
  for (const item of readdirSync(dir)) {
    const full = join(dir, item)
    const st = statSync(full)
    if (st.isDirectory()) out.push(...walkDir(full, ext))
    else if (extname(full) === ext) out.push(full)
  }
  return out
}

/**
 * 仓库根相对路径（正斜杠）——**基线键必须是可移植路径**：
 * 2026-10-22 上线前审查在另一 Windows 工作树（不同绝对路径）与 CI（ubuntu）上发现，
 * 旧基线存的是 `C:\Users\...` 绝对路径，换路径后全部判"已不在扫描范围"，
 * BUG-4 在 CI/干净 worktree 必然红。这里统一转成 `apps/admin/...` 形式的仓库相对键。
 */
export function repoRelative(p) {
  return relative(join(__dirname, '..'), p).split(sep).join('/')
}

/** 汇总为 { 文件: { ui, other }, total: { ui, other } }（用于基线比对） */
export function summarize(files) {
  const perFile = {}
  let totalUi = 0
  let totalOther = 0
  for (const f of files) {
    const r = scanFile(f)
    if (!r.ui.length && !r.other.length) continue
    perFile[repoRelative(f)] = { ui: r.ui.length, other: r.other.length }
    totalUi += r.ui.length
    totalOther += r.other.length
  }
  return { perFile, total: { ui: totalUi, other: totalOther } }
}

/**
 * 基线棘轮：返回"相对基线净增"的回归条目（空数组 = 通过）。纯函数，便于单测。
 *
 * scanned 为本次扫描的**全部**文件（含零命中文件）——没有它就无法区分两种"基线里有、
 * 当前 perFile 里没有"：① 文件被 i18n 化**清零**（收敛，好事，不许报）；② 文件被删/移出
 * 扫描范围（债务静默消失，必须报）。summarize 只收纳有命中的文件，故必须显式传入。
 */
export function findRegressions(current, base, scanned = null) {
  const regress = []
  for (const [f, cur] of Object.entries(current.perFile)) {
    const b = base.perFile[f]
    if (!b) {
      if (cur.ui > 0) regress.push(`新文件出现 ui 命中：${f} ui=${cur.ui}`)
      continue
    }
    if (cur.ui > b.ui) regress.push(`${f} ui ${b.ui} → ${cur.ui}（+${cur.ui - b.ui}）`)
    if (cur.other > b.other) regress.push(`${f} other ${b.other} → ${cur.other}（+${cur.other - b.other}）`)
  }
  const scannedSet = scanned ? new Set(scanned) : null
  for (const f of Object.keys(base.perFile)) {
    if (current.perFile[f]) continue
    if (scannedSet && scannedSet.has(f)) continue // 仍在扫描范围且已清零 = 收敛，不是回潮
    regress.push(`${f} 已不在扫描范围（基线失效，请重跑 --update-baseline）`)
  }
  if (current.total.ui > base.total.ui) regress.push(`总 ui ${base.total.ui} → ${current.total.ui}`)
  if (current.total.other > base.total.other) regress.push(`总 other ${base.total.other} → ${current.total.other}`)
  return regress
}

/* ---------------- CLI ---------------- */

function rel(p) { return relative(join(__dirname, '..'), p).split(sep).join('/') }

function main() {
  const args = process.argv.slice(2)
  const root = join(__dirname, '..', 'apps', 'admin', 'src')
  const files = walkDir(root)
  const sum = summarize(files)

  if (args.includes('--list')) {
    for (const f of files) {
      const r = scanFile(f)
      for (const h of [...r.ui, ...r.other]) {
        console.log(`[${h.sink}] ${rel(h.file)}:${h.line} (${h.layer}) ${h.text}`)
      }
    }
    console.log(`TOTAL ui=${sum.total.ui} other=${sum.total.other} files=${files.length}`)
    return 0
  }

  const baselinePath = (() => {
    const i = args.indexOf('--baseline')
    return i >= 0 && args[i + 1] ? args[i + 1] : DEFAULT_BASELINE
  })()

  if (args.includes('--update-baseline')) {
    writeFileSync(baselinePath, JSON.stringify(sum, null, 2) + '\n')
    console.log(`baseline 已重写：ui=${sum.total.ui} other=${sum.total.other}（${Object.keys(sum.perFile).length} 个文件）`)
    return 0
  }

  let base = { perFile: {}, total: { ui: 0, other: 0 } }
  try { base = JSON.parse(readFileSync(baselinePath, 'utf-8')) } catch { /* 无基线按 0 */ }

  // 基线键已是仓库相对路径；scanned 也必须用同一键空间（否则所有基线文件会被误判为"已不在扫描范围"）
  const regress = findRegressions(sum, base, files.map(repoRelative))

  console.log(`BUG-4(硬编码用户可见文案)：${files.length} 个 .vue，ui=${sum.total.ui}（基线 ${base.total.ui}）、other=${sum.total.other}（基线 ${base.total.other}）`)
  if (regress.length) {
    console.error(`\n❌ BUG-4 回潮 ${regress.length} 项：`)
    regress.forEach((r) => console.error('  - ' + r))
    console.error('  （确有理由改动时：node scripts/check-hardcoded-ui-text.mjs --update-baseline）')
    return 1
  }
  console.log('  ✓ 未超出基线（棘轮通过）')
  return 0
}

// 仅当作为 CLI 直接运行时才退出；被 import（单测/其它门禁复用）时不产生副作用。
const invokedDirectly = process.argv[1] !== undefined
  && resolve(process.argv[1]) === fileURLToPath(import.meta.url)
if (invokedDirectly) process.exit(main())
