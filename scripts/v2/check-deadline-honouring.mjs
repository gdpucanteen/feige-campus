#!/usr/bin/env node
/**
 * 时限"两段对齐"门禁（2026-11-13）
 *
 * 背景：V186 与 §12.8.15 是同一类 bug 的两个方向——
 *   扫描侧读了后台热配置、apply 侧还按启动期静态常量判，结果"页面播 10 分钟、实际 30 分钟才关单"，无异常无日志。
 * 两边的单测各自都绿，因为中间那根线断了没人测。
 *
 * 本门禁查两件事，都是"读代码结构"就能查、不需要跑起来的事：
 *
 *   A. apply 侧每个超时分支都必须认扫描给的 deadline。
 *      定位 `switch (task.kind())`，逐分支检查是否出现 `task.deadline()`。
 *      只有"整支不推进订单"的分支（AUTO_RELEASE 等，另行处理）不受这条约束，需显式登记。
 *
 *   B. 五个窗口在业务侧真的有人读。
 *      `TradeDeadlineSource` 的 paymentWindow / shipmentWindow / buyerAutoConfirmWindow /
 *      refundApproveWindow / ratingWindow 在 feige-commerce 生产代码里各自至少有 1 处调用——
 *      否则"热配置"这条链是断的。后两枚是 2026-11-14 接的：退款自动通过窗口、二手评价窗口。
 *
 * 用法：node scripts/v2/check-deadline-honouring.mjs [--json] [--selftest]
 */
import { readFileSync, readdirSync, statSync } from 'node:fs'
import { join, dirname, relative } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = join(dirname(fileURLToPath(import.meta.url)), '..', '..')
const commerceMain = join(repoRoot, 'server-v2', 'feige-commerce', 'src', 'main', 'java')
const sourceInterface = join(commerceMain, 'com', 'feige', 'v2', 'commerce', 'domain', 'support', 'TradeDeadlineSource.java')

/**
 * apply 分支允许的时间判定来源。判据不是"必须用某一种写法"，而是"必须来自与扫描共享的那一个源"：
 *   扫描算 deadline → apply 认 deadline；扫描查落库列 → apply 读同一个落库字段；
 *   扫描读热配置 → apply 读同一枚热配置。
 * 只有"自己按启动期静态常量重新算一遍"才是违规——那正是 V186 / §12.8.15 的病灶。
 */
const ALLOWED_SOURCES = [
  { name: 'task.deadline', re: /task\.deadline\(\)/, why: '扫描算好的截止时刻' },
  { name: '订单落库时限', re: /\border\.(acceptanceDeadline|pickupDeadline|deliveryDeadline|postSaleDeadline|paymentDeadline|autoCompleteDeadline)(At)?\s*\(/, why: '下单/接单时落到订单上的时限字段（扫描查的就是这一列）' },
  { name: '热配置重算', re: /paymentWindow\s*\(\)|shipmentWindow\s*\(\)|buyerAutoConfirmWindow\s*\(\)|refundApproveWindow\s*\(\)|ratingWindow\s*\(\)|ratingDeadline\s*\(|releaseGrace\s*\(|autoCompleteHours|fulfillmentPolicy\s*\./, why: '当轮热配置，与扫描/落库同源' },
]

/** apply 分支里可以"不做时间判定"的例外：这些分支由状态驱动，时钟不参与。 */
const EXEMPT_KINDS = new Map([
  // V187 起 REFUND_AUTO_APPROVAL 不再豁免：apply 也认 task.deadline()（运营把窗口拉长后，
  // 一条早于新窗口的旧任务不会再被立刻通过）。这条曾经是例外，正是"两段不同源"的藏身处。
  ['SETTLEMENT_SUBMIT', '重投命令：判据是结算状态与退款在途，幂等键驱动，不看时间'],
])

const jsonMode = process.argv.includes('--json')
const selfTest = process.argv.includes('--selftest')

function walkJava(dir, files = []) {
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry)
    const stat = statSync(full)
    if (stat.isDirectory()) {
      if (entry === 'test' || entry === 'build') continue
      walkJava(full, files)
    } else if (entry.endsWith('.java')) {
      files.push(full)
    }
  }
  return files
}

/** 从 `switch (...)` 的 `{` 起做括号配平，取回整个 switch 块（按字符扫描，不依赖缩进）。 */
function sliceBraceBlock(text, openBraceIndex) {
  let depth = 0
  for (let i = openBraceIndex; i < text.length; i++) {
    const ch = text[i]
    if (ch === '{') depth++
    else if (ch === '}') {
      depth--
      if (depth === 0) return text.slice(openBraceIndex, i + 1)
    }
  }
  return null
}

/**
 * 把所有 `enum TimeoutKind { ... }` 的常量名收集起来。
 * 必须动态取：Java 的 switch 写的是裸常量名（`case PAYMENT_TIMEOUT ->`），没有 `TimeoutKind.` 前缀；
 * 第一版按 `case TimeoutKind.X` 切分支，结果一个都抓不到，报告"0 个分支通过"——虚假通过比报错更危险。
 */
function collectTimeoutKinds(files) {
  const kinds = new Set()
  for (const file of files) {
    const headerRe = /enum\s+TimeoutKind\s*\{/g
    let m
    while ((m = headerRe.exec(file.text)) !== null) {
      const block = sliceBraceBlock(file.text, m.index + m[0].length - 1)
      if (!block) continue
      const stripped = block
        .replace(/\/\*[\s\S]*?\*\//g, '')
        .replace(/\/\/[^\n]*/g, '')
      for (const k of stripped.matchAll(/\b([A-Z][A-Z0-9_]{3,})\b/g)) kinds.add(k[1])
    }
  }
  return kinds
}

/**
 * 把一个 switch 块按 `case X:`（语句式）或 `case X ->`（表达式式）切开，只认 TimeoutKind 常量名。
 */
function splitCases(block, kindSet) {
  const labelRe = /\bcase\s+([A-Z_]+(?:\s*,\s*[A-Z_]+)*)\s*(?:->|:)/g
  const marks = []
  let m
  while ((m = labelRe.exec(block)) !== null) {
    const kinds = m[1].split(',').map((s) => s.trim()).filter((s) => kindSet.has(s))
    if (kinds.length === 0) continue
    marks.push({ kinds, start: m.index, bodyStart: m.index + m[0].length })
  }
  const cases = []
  for (let i = 0; i < marks.length; i++) {
    const end = i + 1 < marks.length ? marks[i + 1].start : block.length
    const body = block.slice(marks[i].bodyStart, end)
    for (const kind of marks[i].kinds) cases.push({ kind, body })
  }
  return cases
}

const files = walkJava(commerceMain).map((f) => ({
  path: f,
  rel: relative(repoRoot, f),
  base: f.split(/[\\/]/).pop(),
  text: readFileSync(f, 'utf8'),
}))

/**
 * 判定一个 apply 分支的"时间来源"。
 * 分支体常常只是一句委派（`attemptAutoCompletion(task, traceId)`），真正的比较在被调用方法里，
 * 所以要往下跟一层：否则"委派型分支"会被误报成违规，而误报多了这条门禁就会被关掉。
 */
function resolveSource(fileText, body, depth = 2) {
  const direct = ALLOWED_SOURCES.find((s) => s.re.test(body))
  if (direct) return direct
  if (depth <= 0) return null
  const callNames = [...body.matchAll(/\b([a-z][A-Za-z0-9_]*)\s*\(/g)].map((x) => x[1])
  for (const name of callNames) {
    const defRe = new RegExp(`\\b${name}\\s*\\([^)]*\\)\\s*\\{`, 'g')
    const m = defRe.exec(fileText)
    if (!m) continue
    const calleeBlock = sliceBraceBlock(fileText, m.index + m[0].length - 1)
    if (!calleeBlock) continue
    const nested = resolveSource(fileText, calleeBlock, depth - 1)
    if (nested) return nested
  }
  return null
}

const timeoutKinds = collectTimeoutKinds(files)

// ---- 检查 A：apply 侧逐分支认 deadline ----
const branchViolations = []
const branchChecked = []

for (const file of files) {
  const switchRe = /switch\s*\(\s*task\.kind\(\)\s*\)\s*\{/g
  let m
  while ((m = switchRe.exec(file.text)) !== null) {
    const block = sliceBraceBlock(file.text, m.index + m[0].length - 1)
    if (!block) continue
    for (const c of splitCases(block, timeoutKinds)) {
      const source = resolveSource(file.text, c.body)
      const exempt = EXEMPT_KINDS.has(c.kind)
      branchChecked.push({ file: file.rel, kind: c.kind, source: source ? source.name : null, exempt })
      if (!source && !exempt) branchViolations.push({ file: file.rel, kind: c.kind })
    }
  }
}

let selfTestCaught = null
if (selfTest) {
  // 自检：模拟一个"只按启动期静态常量判、完全不看共享源"的分支，必须被拦下
  const fake = { file: '(selftest)', kind: 'PAYMENT_TIMEOUT', body: 'return timeouts.paymentExpired(order.createdAt(), time.now()) ? close() : Optional.empty();' }
  const source = resolveSource('', fake.body)
  selfTestCaught = !source && !EXEMPT_KINDS.has(fake.kind)
}

// ---- 检查 B：五个窗口在业务侧真的有人读 ----
const WINDOWS = ['paymentWindow', 'shipmentWindow', 'buyerAutoConfirmWindow', 'refundApproveWindow', 'ratingWindow']
const windowCalls = new Map(WINDOWS.map((w) => [w, []]))
const sourceText = readFileSync(sourceInterface, 'utf8')

for (const file of files) {
  if (file.path === sourceInterface) continue
  for (const w of WINDOWS) {
    const re = new RegExp(`\\.${w}\\s*\\(`, 'g')
    const count = (file.text.match(re) || []).length
    if (count > 0) windowCalls.get(w).push({ file: file.rel, count })
  }
}

// 接口自己声明了这三个方法：确认声明仍在，否则"窗口"这个概念已经被删掉了，B 的判定失去意义
const declaredWindows = WINDOWS.filter((w) =>
  new RegExp(`\\b${w}\\s*\\(`).test(sourceText)
)

const hotWindowViolations = WINDOWS
  .filter((w) => declaredWindows.includes(w))
  .filter((w) => windowCalls.get(w).length === 0)
  .map((w) => ({ window: w }))

// ---- 检查 C：接口层不得自己推算窗口 ----
// 这条来自 V187 的实际 bug：控制器用 `cancelledAt + commercePolicy.settlementRetryDelay()` 算退款倒计时，
// 运营把窗口改掉后，页面播的截止时刻和调度器实际通过的时刻不是同一个。接口层手里没有 TradeDeadlineSource，
// 所以只要它在算窗口，就必然是拿静态启动值算——直接禁止，而不是逐处提醒。
const webMain = join(repoRoot, 'server-v2', 'feige-web', 'src', 'main', 'java')
const STATIC_WINDOW_MATH = [
  { name: 'CommercePolicy 单窗口', re: /commercePolicy\s*\.\s*(paymentWindow|shipmentWindow|buyerAutoConfirmWindow|refundApproveWindow|settlementRetryDelay)\s*\(/ },
  { name: 'CommercePolicy 窗口族', re: /\bpolicy\s*\.\s*timeouts\s*\(\s*\)\s*\.\s*\w*Window\s*\(/ },
  { name: 'TradeDeadlinePolicy 静态值', re: /\bTradeDeadlinePolicy\s*\./ },
]
const webViolations = []
for (const file of walkJava(webMain)) {
  const text = readFileSync(file, 'utf8')
  for (const p of STATIC_WINDOW_MATH) {
    if (p.re.test(text)) webViolations.push({ file: relative(repoRoot, file), pattern: p.name })
  }
}

let selfTestWebCaught = null
if (selfTest) {
  // 自检：把当初那条真 bug 的写法喂给检查 C，必须被拦下
  const buggy = 'return order.cancelledAt().plus(commercePolicy.settlementRetryDelay());'
  const buggyRating = 'return completedAt.plus(Duration.ofDays(TradeDeadlinePolicy.DEFAULT_RATING_WINDOW_DAYS));'
  selfTestWebCaught = STATIC_WINDOW_MATH.some((p) => p.re.test(buggy))
    && STATIC_WINDOW_MATH.some((p) => p.re.test(buggyRating))
}

const result = {
  branchCheckedCount: branchChecked.length,
  branchViolations,
  declaredWindows,
  hotWindowViolations,
  windowCallSites: Object.fromEntries(WINDOWS.map((w) => [w, windowCalls.get(w)])),
  webViolations,
}

if (jsonMode) {
  console.log(JSON.stringify(result, null, 2))
} else {
  console.log(`[check-deadline-honouring] apply 侧分支 ${result.branchCheckedCount} 个`)
  for (const b of branchChecked) {
    const label = b.source
      ? `认${b.source}`
      : (b.exempt ? `例外·${EXEMPT_KINDS.get(b.kind)}` : '违反')
    console.log(`  ${label}：${b.file.split(/[\\/]/).pop()} → ${b.kind}`)
  }
  for (const w of WINDOWS) {
    const sites = windowCalls.get(w)
    console.log(`  窗口 ${w}：${sites.length} 个业务调用点${sites.length ? '（' + sites.map((s) => s.file.split(/[\\/]/).pop() + '×' + s.count).join('、') + '）' : ''}`)
  }
  for (const v of branchViolations) {
    console.error(`  apply 分支没认 deadline：${v.file} → ${v.kind}（要么改成 deadline 优先，要么登记进 EXEMPT_KINDS 并写清原因）`)
  }
  for (const v of hotWindowViolations) {
    console.error(`  窗口没有业务调用点：TradeDeadlineSource#${v.window}（热配置链是断的）`)
  }
  for (const v of webViolations) {
    console.error(`  接口层自己在算时限：${v.file} → ${v.pattern}（倒计时必须调 trade 服务的 deadline 方法，与调度器同源）`)
  }
  if (selfTest) {
    const ok = selfTestCaught && selfTestWebCaught
    console.log(ok
      ? '[check-deadline-honouring] selftest 通过：只读静态常量的 apply 分支、接口层自算时限、接口层直读策略静态值都被拦下'
      : '[check-deadline-honouring] selftest 失败：合成违规没有被拦下')
    process.exit(ok ? 0 : 1)
  }
  if (branchViolations.length === 0 && hotWindowViolations.length === 0 && webViolations.length === 0) {
    console.log('[check-deadline-honouring] 通过：apply 分支全部认 deadline，五个窗口都有业务调用点，接口层没有自算时限、也没直读策略静态值')
  }
}

process.exit(branchViolations.length === 0 && hotWindowViolations.length === 0 && webViolations.length === 0 ? 0 : 1)
