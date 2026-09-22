#!/usr/bin/env node
/* global process, require, __dirname */
/* eslint-disable no-console -- 探针的产出就是那张 ✔/✘ 表与分母行 */
/*
 * probe-evidence-continuity.cjs · 回答一个具体问题：
 *
 *   §二十五 那份 89 项变异证据（mutation-check.txt），今天还描述得动**磁盘上这一版**判据吗？
 *
 * 为什么要单独有这一支：证据跑在 `4487d61d`，而它之后 HEAD 又前进了好几笔，其中 `1a0bf941`
 * 改的正是**跑变异的 harness 自己**（第 9 行的工作面守卫）。那一批里没有任何东西会因此报错 ——
 * "变异定义没改"这件事目前只有我读 diff 的目测在担保。本卡的整张主题就是"读数不许靠人记得"，
 * 所以这一格也得有机器判据。
 *
 * 四面：
 *   F1 被测面没动：门禁本体自证据基线以来零改动，且磁盘上的 sha 前缀 == 证据头部记录的那个值
 *      （值从证据文件现读，不写死 —— 写死就等于给自己埋一颗"改了常量这天它变成假红"的雷）。
 *   F2 判据定义面没动：从两个提交里各自切出 MUTANTS 表文本，逐字节比 sha。
 *   F3 切片自证（F2 的负对照）：分别改表内**第一条**与**最后一条**的一个字符 ⇒ 切片 sha 必须变。
 *      缺这一条，F2 可以靠"切片其实只切到了开头一小段"永远绿着退休。
 *   F4 端到端实跑：真跑证据里第一条与最后一条变异（≈2×62 s），把 harness 现在打印的逐项行
 *      与证据里那两行**逐字**比。F1–F3 全绿而 F4 不匹配，才说明"改的虽然只是守卫，
 *      但它确实动了判据行为" —— 读代码永远量不出这一种。
 *
 * --skip-rerun 只跑 F1–F3，并**如实把 F4 标成未跑**（不是安静少一条）。
 */
const { execFileSync, spawnSync } = require('node:child_process')
const fs = require('node:fs')
const path = require('node:path')
const crypto = require('node:crypto')

const REPO = path.resolve(__dirname, '..', '..')
const EVID = path.join(__dirname, 'mutation-check.txt')
const HARNESS = path.join(__dirname, 'mutate-VC-160.mjs')
const TARGET = path.join(REPO, 'scripts', 'v2', 'check-contract-sync.mjs')
const HARNESS_REL = path.relative(REPO, HARNESS).replace(/\\/g, '/')
const TARGET_REL = path.relative(REPO, TARGET).replace(/\\/g, '/')
const SKIP_RERUN = process.argv.slice(2).includes('--skip-rerun')

const git = (args, cwd) => execFileSync('git', args, {
  cwd: cwd ?? REPO,
  encoding: 'utf8',
  stdio: ['ignore', 'pipe', 'pipe'],
}).trim()
const sha = (buf) => crypto.createHash('sha256').update(buf).digest('hex')

/** 从 harness 文本里切出变异表：`const MUTANTS = [` 起，到其后第一个顶格 `]` 止。 */
function sliceTable(src, where) {
  const start = src.indexOf('const MUTANTS = [')
  if (start < 0) throw new Error(`${where} 里找不到 "const MUTANTS = [" ⇒ 表搬家了，本探针要跟着改`)
  const end = src.indexOf('\n]', start)
  if (end < 0) throw new Error(`${where} 里变异表没有顶格收尾的 "]" ⇒ 切片无从下手`)
  return src.slice(start, end)
}

const results = []
let declaredMutants = 0
const pin = (id, ok, detail) => {
  results.push({ id, ok })
  console.log(`${ok ? '✔' : '✘'} ${id}｜${detail}`)
}

// —— 前提：证据文件与它记录的基线都读得到（读不到是"比不了"，不是"通过"）
let base = ''
let gatePrefix = ''
{
  if (!fs.existsSync(EVID)) {
    console.error(`[continuity] 拒跑：读不到证据文件 ${EVID} —— 这是环境缺件，不是判据通过`)
    process.exit(2)
  }
  const head = fs.readFileSync(EVID, 'utf8').split('\n').slice(0, 20).join('\n')
  const m = head.match(/基线：跑在已提交的 ([0-9a-f]{7,40})（门禁 sha 前 10 ([0-9a-f]{10})）/)
  const dm = head.match(/(\d+) 条变异（M1–M\d+）/)
  if (!m) {
    console.error('[continuity] 拒跑：证据头部那行"基线：跑在已提交 X（门禁 sha 前 10 Y）"不见了 ⇒')
    console.error('           要么头部改了写法（本探针要跟着改），要么这份证据没记基线（那它无从复核）')
    process.exit(2)
  }
  if (!dm) {
    console.error('[continuity] 拒跑：证据头部没写"N 条变异（M1–Mn）" ⇒ 条数没有真源，本探针不许拿自己心里的数当期望')
    process.exit(2)
  }
  base = m[1]
  gatePrefix = m[2]
  declaredMutants = Number(dm[1])
  try {
    git(['rev-parse', '--verify', `${base}^{commit}`])
  } catch {
    console.error(`[continuity] 拒跑：证据里的基线 ${base} 在本树解不出（rebase/cherry-pick 之后指针会变死号）`)
    process.exit(2)
  }
  console.log(`[continuity] 证据基线 ${base}｜门禁 sha 前 10 ${gatePrefix}｜本树尖端 ${git(['rev-parse', '--short', 'HEAD'])}`)
}

// —— F4 会真跑变异（就地改写门禁再还原），所以工作面必须干净，且只许在隔离树跑
if (!SKIP_RERUN) {
  const dirty = git(['status', '--porcelain', '--', TARGET_REL, HARNESS_REL])
  if (dirty) {
    console.error('[continuity] 拒跑：本轮要真跑变异，而下面这些路径有未提交改动 ⇒ 先提交再来（同第 9 行那条规矩）')
    for (const line of dirty.split('\n').filter(Boolean)) console.error(`  · ${line}`)
    console.error('           只要结论不出自 HEAD，这一支报的绿就不属于任何人。')
    process.exit(2)
  }
}

// —— F1 被测面
{
  const diff = git(['diff', '--name-only', `${base}..HEAD`, '--', TARGET_REL])
  const now = sha(fs.readFileSync(TARGET)).slice(0, 10)
  pin('F1-门禁本体自证据基线以来未改动', diff === '' && now === gatePrefix,
    `diff ${base}..HEAD 命中 ${diff ? diff.split('\n').length : 0} 个文件｜磁盘 sha 前 10 ${now}`
    + `（证据记的是 ${gatePrefix}）`)
}

// —— F2 + F3 判据定义面
let firstId = ''
let lastId = ''
{
  const atBase = sliceTable(git(['show', `${base}:${HARNESS_REL}`], REPO), base)
  const atHead = sliceTable(fs.readFileSync(HARNESS, 'utf8'), '工作树（== HEAD）')
  firstId = (atHead.match(/id: '(M[0-9]+[^']*)'/) ?? [])[1] ?? ''
  const tail = atHead.slice(-4000)
  lastId = [...tail.matchAll(/id: '(M[0-9]+[^']*)'/g)].at(-1)?.[1] ?? ''
  const ids = (atHead.match(/id: '/g) ?? []).length
  const degenerate = !firstId || !lastId || ids < 2
  if (degenerate) {
    console.error(`[continuity] 拒跑：切片自证前提不成立（表内 id ${ids} 条、首 ${firstId || '（无）'}、末 ${lastId || '（无）'}）`)
    process.exit(2)
  }
  pin('F2-变异表在两棵 HEAD 之间逐字节相同', sha(atBase) === sha(atHead) && ids === declaredMutants,
    `表长 ${atBase.length}/${atHead.length} 字符｜表内 ${ids} 条 id（证据声明 ${declaredMutants} 条）｜`
    + `sha 前 12 ${sha(atBase).slice(0, 12)} vs ${sha(atHead).slice(0, 12)}`)

  // F3：改头一条、改末一条 —— 两次都必须让切片 sha 变化，否则 F2 的切片是退化的
  const headIdx = atHead.indexOf(firstId)
  const tailIdx = atHead.lastIndexOf(lastId)
  const nudge = (s, i) => s.slice(0, i) + (s[i] === 'x' ? 'y' : 'x') + s.slice(i + 1)
  const changedHead = sha(nudge(atHead, headIdx)) !== sha(atHead)
  const changedTail = sha(nudge(atHead, tailIdx)) !== sha(atHead)
  pin('F3-切片自证：改首条与改末条都必须让 F2 变红', changedHead && changedTail,
    `改首条(${firstId})→sha 变=${changedHead}｜改末条(${lastId})→sha 变=${changedTail}`
    + '（任一侧不变 ⇒ 切片没覆盖到那一头，F2 是恒真断言）')
}

// —— F4 端到端实跑
if (!SKIP_RERUN) {
  const pick = (id) => {
    const line = fs.readFileSync(EVID, 'utf8').split('\n').find((l) => l.startsWith('✔ ') && l.includes(`${id}｜`))
    return line ?? null
  }
  const want = [firstId, lastId]
  const r = spawnSync(process.execPath, [HARNESS, `--only=${want.join(',')}`], {
    cwd: REPO, encoding: 'utf8', maxBuffer: 1 << 28,
  })
  const out = `${r.stdout ?? ''}${r.stderr ?? ''}`
  const denomLine = out.split('\n').find((l) => l.startsWith('[mutate] 分母：')) ?? '（没有分母行）'
  console.log(`      harness 收尾：${denomLine}`)
  console.log(`      harness 还原校验：${out.split('\n').filter((l) => l.startsWith('[mutate] 还原')).join(' ／ ') || '（没有还原行 ⇒ 危险）'}`)
  let matched = 0
  for (const id of want) {
    const recorded = pick(id)
    const nowLine = out.split('\n').find((l) => (l.startsWith('✔ ') || l.startsWith('✘ ')) && l.includes(`${id}｜`))
    if (!recorded) {
      pin(`F4-${id} 现在这一行与证据逐字相同`, false, '证据里找不到这一项的 ✔ 行 ⇒ 无从比对')
      continue
    }
    const ok = nowLine === recorded && r.status === 0
    pin(`F4-${id} 现在这一行与证据逐字相同`, ok,
      ok ? '逐字相同（含 selftest exit 与预期/实报样本名）'
        : `不等同（harness exit=${r.status}）\n      证据：${recorded}\n      现跑：${nowLine ?? '（这一项没打印出来）'}`)
    if (ok) matched++
  }
  console.log(`      F4 口径：实跑 ${want.length} 条变异，与证据逐字相同 ${matched} 条`)
}

// F4 没跑不是"少一条"，是"结论降级" ⇒ 计进未达期望（exit 1），否则包装层看起来像通过。
const skippedFaces = SKIP_RERUN ? ['F4-端到端实跑'] : []
const bad = results.filter((x) => !x.ok)
console.log(`\n[continuity] 分母：${results.length + skippedFaces.length} 面（实跑 ${results.length} 面${SKIP_RERUN ? '，F4 未跑' : ''}）｜未达期望 ${bad.length + skippedFaces.length} 面`)
for (const s of skippedFaces) console.log(`  ⚠ ${s}｜本轮按 --skip-rerun 跳过 ⇒ "判据行为没变"这一条没有被实跑证明，结论不许当"四面全过"引用`)
process.exit(bad.length === 0 && skippedFaces.length === 0 ? 0 : 1)
