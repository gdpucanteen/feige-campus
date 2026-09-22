/* global process, require, __dirname */
/* eslint-disable no-console -- 量具的产出就是 console 里那张分母表
 */
/**
 * 判据覆盖度分母：门禁里一共多少枚"会响的规则 ID"、其中多少枚被 `--selftest` 的样本点过名。
 *
 * 为什么要这么一枚探针：本卡反复手算"33 个规则 ID、被点过名的 12 个"这类读数
 * （§十四、§十七 各算一次），每手算一次就多得一处会算错、且下一个人无法复算的地方。
 * "判据零样本承重"正是 VC-160 的整条主线（一条从不响的判据与一条不存在的判据对外同形），
 * 所以这个数应当由脚本现跑给出，而不是写在散文里。
 *
 * 口径（两侧都要，缺一侧就是假分母）：
 *   1) 规则 ID 只取 `fail(<list>, 'ID'` 的调用点 —— 从常量表/注释里捞会把死字符串算进分母
 *      （本卡 §九 那族缺陷的镜像版本）。
 *   2) "被点过名"取样本的 `mustInclude` / `mustNotInclude` 数组 —— `mustNotInclude` 也算点名：
 *      "这条判据不许在不该响的时候响"同样是承重（S1/S10 就是这么钉的）。
 *
 * 三条负向控制（证明这把尺能量到东西）：N1 摘期望→变孤儿；N2 注入判据→进孤儿；N3 期望打错字母→空洞期望抓到。
 *
 * 用法：node probe-rule-coverage.cjs [--json]
 * 退出码：0=两侧解析都成立且无空洞期望（孤儿只点名、不判红：它是 backlog，见 §十八）；
 *        1=任一负向控制失败，或存在"点名了却哪儿都不存在"的空洞期望。
 */
const fs = require('fs')
const path = require('path')
const { createHash } = require('crypto')

const REPO = path.resolve(__dirname, '..', '..')
const TARGET = path.join(REPO, 'scripts', 'v2', 'check-contract-sync.mjs')
const raw = fs.readFileSync(TARGET, 'utf8')
const src = raw.replace(/\r\n/g, '\n')
const RULE_SHAPE = /^[A-Z][A-Z0-9_]{3,}$/
const EXPECT_ARRAY = /must(?:Include|NotInclude):\s*\[[^\]]*\]/g

function arraysIn(text) {
  return [...text.matchAll(EXPECT_ARRAY)].map((m) => m[0])
}

/** 从一份门禁源码文本里量出：会响的规则 ID、被样本点名的 token、孤儿、空洞期望。 */
function measure(text) {
  const fired = new Set()
  const firedAt = new Map() // 规则 ID → `fail(…, 'ID'` 的**调用点数**（同一枚 ID 可能被两处分支各 fail 一次）
  for (const m of text.matchAll(/\bfail\([^,]+,\s*'([A-Z][A-Z0-9_]{3,})'/g)) {
    fired.add(m[1])
    firedAt.set(m[1], (firedAt.get(m[1]) ?? 0) + 1)
  }
  const named = new Set()
  for (const arr of arraysIn(text)) {
    for (const s of arr.matchAll(/'([^']+)'/g)) if (RULE_SHAPE.test(s[1])) named.add(s[1])
  }
  // "空洞期望"：点名了一个全大写 token，而这个名字在期望数组之外**任何地方都不出现**
  // ⇒ 它既不是规则 ID、也不是消息里的字符串，那条期望与"永真"同形（典型来源：规则 ID 打错一个字母）。
  const outside = arraysIn(text).reduce((acc, arr) => acc.replace(arr, ''), text)
  const vacuous = [...named].filter((token) => !outside.includes(token)).sort()
  const orphans = [...fired].filter((id) => !named.has(id)).sort()
  return {
    fired,
    firedAt,
    named,
    orphans,
    vacuous,
    samples: (text.match(/\{ id: 'S\d+-/g) ?? []).length,
    expectations: arraysIn(text).length,
  }
}

/** 把所有期望数组里对某个 token 的引用摘掉（源码别处的同名字符串不动）。 */
function dropExpectationToken(text, token) {
  const needle = `'${token}'`
  return text.replace(EXPECT_ARRAY, (arr) => {
    if (!arr.includes(needle)) return arr
    const kept = arr.match(/'[^']+'/g).filter((t) => t !== needle).join(', ')
    return arr.replace(/\[[^\]]*\]/, `[${kept}]`)
  })
}

const real = measure(src)
const sha = createHash('sha256').update(raw).digest('hex').slice(0, 10)
const out = {
  gateSha256_10: sha,
  ruleIdsFired: real.fired.size,
  ruleIdsNamed: real.fired.size - real.orphans.length,
  samplesDeclared: real.samples,
  expectationArrays: real.expectations,
  orphans: real.orphans,
  vacuousExpectations: real.vacuous,
}
if (process.argv.includes('--json')) console.log(JSON.stringify(out, null, 2))
else {
  console.log(`[rule-coverage] 读取树：${REPO}`)
  console.log(`[rule-coverage] 门禁 sha 前 10：${sha}（读数现取，不钉提交号）`)
  console.log(`[rule-coverage] 会响的判据 ${out.ruleIdsFired} 枚｜被样本点过名 ${out.ruleIdsNamed} 枚｜孤儿 ${real.orphans.length} 枚`)
  // 一处一枚 ID 有**两个 `fail` 调用点**时，一摘只摘得掉一处 ⇒ 这种 ID 至少要两条样本、两把反向对照
  // （本轮 G 段的 QUERY_PARAM_UNRESOLVABLE / QUERY_GAP_STALE 就是这一形，见 execution.md §二十一）。
  const orphanLines = real.orphans.map((id) => {
    const sites = real.firedAt.get(id) ?? 0
    return `  · ${id} —— 没有任何样本断言它会响/不许响（源码里 ${sites} 处 fail${sites > 1 ? ' ⇒ 按"每处一刀"配样本' : ''}）`
  })
  for (const line of orphanLines) console.log(line)
  // 打印面自己也要有闸：这一列曾经"18 枚"配 19 行（同一枚 ID 按调用点各列一行）⇒ 数出来的和列出来的不是一回事。
  if (orphanLines.length !== real.orphans.length || new Set(real.orphans).size !== real.orphans.length) {
    throw new Error(`孤儿列出行数 ${orphanLines.length} ≠ 枚数 ${real.orphans.length}（或名单里有重复 ID）⇒ 打印面在骗人`)
  }
  console.log(`[rule-coverage] 样本 ${out.samplesDeclared} 条｜期望数组 ${out.expectationArrays} 个｜空洞期望 ${real.vacuous.length} 个`)
  for (const token of real.vacuous) console.log(`  ✘ ${token} —— 出现在样本期望里，但这个名字在门禁里哪儿都不存在`)
}

let ok = true
if (real.vacuous.length > 0) {
  console.log('[rule-coverage] ✘ 有期望钉在不存在的名字上（那条样本无从判红，却计入分母）')
  ok = false
}
// 孤儿判据从"只点名"升成"判红"：本轮把 33 枚全部补完之后，这一格就是零，
// 此后任何人新增一枚 `fail(…, 'NEW_RULE')` 而不带样本，都会被这把尺子当场拦下
// （AGENTS.md 那条"新增门禁必须内置 --selftest"从此有了一台机器可查的读数）。
if (real.orphans.length > 0) {
  console.log(`[rule-coverage] ✘ ${real.orphans.length} 枚判据零样本承重：要么补一条夹具变异 + 一条样本 + 一枚反向对照，要么这条判据本就该删`)
  ok = false
}

// N1：摘掉一条真实存在的期望 ⇒ 那枚规则 ID 必须立刻变成孤儿。挑哪一枚由源码决定（不写死）。
{
  const counted = [...real.fired]
    .map((id) => ({ id, count: arraysIn(src).filter((arr) => arr.includes(`'${id}'`)).length }))
    .filter((row) => row.count > 0)
    .sort((a, b) => a.count - b.count || (a.id < b.id ? -1 : 1))
  const pick = counted[0] ?? { id: '', count: 0 }
  const patched = dropExpectationToken(src, pick.id)
  const left = pick.id ? arraysIn(patched).filter((arr) => arr.includes(`'${pick.id}'`)).length : -1
  const m = measure(patched)
  const caught = pick.count > 0 && left === 0 && !real.orphans.includes(pick.id) && m.orphans.includes(pick.id)
  console.log(`N1 摘掉一条期望（挑 ${pick.id || '（无人引用）'}，被 ${pick.count} 个期望数组引用）：摘后残留 ${left}｜孤儿 ${real.orphans.length} → ${m.orphans.length} 且含它 ${m.orphans.includes(pick.id) ? '是' : '否'} ⇒ ${caught ? '✔ 期望侧解析可失败' : '✘ 期望侧解析是装饰'}`)
  ok = ok && caught
}
// N2：凭空注入一枚会响的判据 ⇒ 它必须立刻出现在孤儿里（证明判据侧真的取自 fail 调用点）。
{
  const patched = src.replace('function walkJava(dir) {',
    "function probeOrphan() {\n  const p = []\n  fail(p, 'PROBE_ORPHAN_RULE', 'x')\n}\n\nfunction walkJava(dir) {")
  const m = measure(patched)
  const added = m.fired.size - real.fired.size
  const caught = patched !== src && added === 1 && m.orphans.includes('PROBE_ORPHAN_RULE')
  console.log(`N2 注入一枚无样本判据：会响的判据 ${real.fired.size} → ${m.fired.size}｜它进孤儿名单 ${m.orphans.includes('PROBE_ORPHAN_RULE') ? '是' : '否'} ⇒ ${caught ? '✔ 判据侧解析可失败' : '✘ 判据侧解析是装饰'}`)
  ok = ok && caught
}
// N3：把一条期望改成打错的规则 ID ⇒ 空洞期望判据必须抓到。
{
  const pick = [...real.fired].find((id) => arraysIn(src).some((arr) => arr.includes(`'${id}'`)))
  const typo = `${pick ?? 'NONE'}D`
  const patched = src.replace(EXPECT_ARRAY, (arr) => (pick && arr.includes(`'${pick}'`) ? arr.replace(`'${pick}'`, `'${typo}'`) : arr))
  const m = measure(patched)
  const caught = Boolean(pick) && patched !== src && m.vacuous.includes(typo) && !m.vacuous.includes(pick)
  console.log(`N3 把期望里的规则 ID 打错一个字母（${pick} → ${typo}）：空洞期望 ${real.vacuous.length} → ${m.vacuous.length}｜抓到 ${m.vacuous.includes(typo) ? '是' : '否'} ⇒ ${caught ? '✔ 空洞期望判据可失败' : '✘ 空洞期望判据是装饰'}`)
  ok = ok && caught
}
console.log(ok
  ? `[rule-coverage] ✔ 两侧解析均可失败，且 ${real.fired.size} 枚会响的判据全部有样本点名（孤儿为 0 已是硬判据：以后加判据不带样本就红）`
  : '[rule-coverage] ✘ 探针自身失效、有空洞期望、或有判据零样本承重 ⇒ 这份分母不许引用')
process.exit(ok ? 0 : 1)
