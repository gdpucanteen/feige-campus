/* global process, require, __dirname */
/* eslint-disable no-console -- 探针的产出就是那张逐作业的对账表
 */
/**
 * "跑 node 脚本的 CI 作业，必须在它之前装过依赖"——把 VC-162 从一次手工实测升成可复跑的判据。
 *
 * 为什么要有这一支：`v2-purity` 作业只有 `checkout + setup-node`，却挂着
 * `node scripts/v2/check-contract-sync.mjs`，而那枚门禁要 `require('yaml')`
 * （由 `createRequire` 钉到 `packages/api-contract`）⇒ 这一步在 CI 里**结构性必红**。
 * 方向是 fail-closed（不会假绿），代价是"这个作业的绿灯从来不存在"没人再去看。
 * `.github/**` 不在 L7 写域，所以我不能替 L1 补那一行；我能补的是**判据**：
 * 谁缺装依赖、缺在哪一步、是哪个脚本的哪一枚裸 import 造成的，逐条点名，
 * 并且 L1 补完之后这一支会自己变绿（VC-162 的出口判据从"改一下"变成"改到这支 exit 0"）。
 *
 * 判据只算真依赖：把脚本自己的相对 import 一起追进去（否则"A.mjs 只 import ./lib.mjs，
 * 而 lib.mjs 要 yaml"这一型看不见），再排除 `node:` 前缀与内置模块。
 * 用法：node probe-ci-node-deps.cjs [--workflows=<目录>] [--self-test]
 */
const fs = require('fs')
const path = require('path')
const { builtinModules } = require('node:module')

const BUILTIN = new Set(builtinModules)
const REPO = path.resolve(__dirname, '..', '..')
const argv = process.argv.slice(2)
const SELF_TEST = argv.includes('--self-test')
const WF_ARG = (argv.find((a) => a.startsWith('--workflows=')) ?? '').slice('--workflows='.length)

/** 一个作业里按顺序收集到的步骤：`{name, text, kind}`，kind = uses|run。 */
function parseJobs(fileText) {
  const lines = fileText.replace(/\r\n/g, '\n').split('\n')
  const jobs = []
  let inJobs = false
  let cur = null
  let step = null
  const pushStep = () => {
    if (step && cur) cur.steps.push(step)
    step = null
  }
  for (const line of lines) {
    if (/^jobs:\s*$/.test(line)) { inJobs = true; continue }
    if (!inJobs) continue
    if (/^[^\s]/.test(line)) { pushStep(); cur = null; inJobs = false; continue }
    const jobM = line.match(/^ {2}([A-Za-z0-9_-]+):\s*$/)
    if (jobM) { pushStep(); cur = { id: jobM[1], steps: [] }; jobs.push(cur); continue }
    if (!cur) continue
    const stepM = line.match(/^ {6}-\s*(.*)$/)
    if (stepM) {
      pushStep()
      const inline = stepM[1].match(/^name:\s*(.*)$/)
      step = {
        name: inline ? inline[1].trim() : '',
        text: stepM[1],
        kind: stepM[1].startsWith('uses:') ? 'uses' : 'run',
      }
      continue
    }
    const nameM = line.match(/^ {8}(?:-\s*)?name:\s*(.*)$/)
    if (nameM && step) { step.name = nameM[1].trim(); if (step.text.startsWith('- name:') || step.text.startsWith('name:')) step.text = ''; continue }
    if (step && /^\s{8,}/.test(line)) step.text += `\n${line.trim()}`
  }
  pushStep()
  return jobs
}

/** 一个 .mjs/.cjs/.js 脚本（连同它自己的相对 import，闭包展开）里用到的裸包名。 */
function bareSpecs(rootFile, seen = new Set()) {
  const abs = path.resolve(rootFile)
  if (seen.has(abs) || !fs.existsSync(abs)) return []
  seen.add(abs)
  const src = fs.readFileSync(abs, 'utf8')
  const out = new Set()
  const follow = []
  for (const m of src.matchAll(/(?:require\(|from\s+|import\s*\()\s*'([^']+)'/g)) {
    const spec = m[1]
    if (spec.startsWith('.') ) { follow.push(path.resolve(path.dirname(abs), spec)); continue }
    if (spec.startsWith('node:') || spec.startsWith('/') || BUILTIN.has(spec)) continue
    if (BUILTIN.has(spec.replace(/^node:/, ''))) continue
    out.add(spec)
  }
  for (const f of follow) for (const s of bareSpecs(f, seen)) out.add(s)
  return [...out]
}

const INSTALL_RE = /\b(pnpm|npm|yarn)\s+(install|ci)\b/

function analyze(workflowDir) {
  const rows = []
  const files = fs.readdirSync(workflowDir).filter((f) => /\.ya?ml$/.test(f)).sort()
  for (const f of files) {
    for (const job of parseJobs(fs.readFileSync(path.join(workflowDir, f), 'utf8'))) {
      const nodeSteps = []
      let installAt = -1
      job.steps.forEach((s, i) => {
        if (INSTALL_RE.test(s.text) && installAt < 0) installAt = i
        for (const m of s.text.matchAll(/node\s+([\w./-]+\.(?:mjs|cjs|js))/g)) nodeSteps.push({ step: i, name: s.name || s.text.slice(0, 40), script: m[1] })
      })
      if (nodeSteps.length === 0) continue
      const risky = []
      for (const ns of nodeSteps) {
        const abs = path.resolve(workflowDir, '..', '..', ns.script.replace(/^\.\//, ''))
        if (!fs.existsSync(abs)) { risky.push({ ...ns, missing: true, deps: [] }); continue }
        const deps = bareSpecs(abs)
        if (deps.length) risky.push({ ...ns, missing: false, deps })
      }
      rows.push({
        file: f, job: job.id, nodeSteps: nodeSteps.length, installAt,
        needCount: risky.length, risky,
      })
    }
  }
  return rows
}

function report(rows) {
  let violations = 0
  for (const r of rows) {
    // 违例 = 这一步要装过的依赖（或脚本在仓里根本读不到），而 install 步在它之后 / 压根没有。
    const offenders = r.risky.filter((x) => r.installAt < 0 || x.step < r.installAt)
    if (offenders.length === 0) continue
    violations += 1
    console.log(`✘ ${r.file} :: ${r.job}｜跑 node 脚本 ${r.nodeSteps} 步｜${r.risky.length} 步要装过的依赖｜install 步=${r.installAt < 0 ? '无' : `第 ${r.installAt + 1} 步`}｜本轮违例 ${offenders.length} 步`)
    for (const x of offenders) {
      console.log(`    · ${x.name} → ${x.script}${x.missing ? '【脚本在仓里读不到】' : `【裸依赖：${x.deps.join(', ')}】`}`)
    }
  }
  for (const r of rows) {
    const offenders = r.risky.filter((x) => r.installAt < 0 || x.step < r.installAt)
    if (offenders.length) continue
    console.log(`✔ ${r.file} :: ${r.job}｜跑 node 脚本 ${r.nodeSteps} 步｜要装依赖的 ${r.risky.length} 步全部在 install 之后${r.installAt < 0 ? '（本作业没有装依赖的步骤，但这些脚本只用内置模块）' : `（install = 第 ${r.installAt + 1} 步）`}`)
  }
  return violations
}

if (SELF_TEST) {
  // 判据自己也要能红。五形各打一处：缺装依赖 / 补上 install 就消 / 顺序反过来仍红 / 只用内置不算违例 / 作业面为空不许报"通过"。
  const os = require('node:os')
  const fixture = fs.mkdtempSync(path.join(os.tmpdir(), 'vc162-selftest-'))
  const wf = path.join(fixture, '.github', 'workflows')
  fs.mkdirSync(wf, { recursive: true })
  fs.mkdirSync(path.join(fixture, 'scripts'), { recursive: true })
  fs.writeFileSync(path.join(fixture, 'scripts', 'needs-dep.mjs'),
    "import { createRequire } from 'node:module'\nconst require = createRequire(import.meta.url)\nconst { parse } = require('yaml')\nexport default parse\n")
  fs.writeFileSync(path.join(fixture, 'scripts', 'pure.mjs'), "import fs from 'node:fs'\nexport default fs\n")
  const bare = (name) => `name: ${name}\njobs:\n  j-${name}:\n    steps:\n      - uses: actions/checkout@v4\n      - name: gate\n        run: node scripts/needs-dep.mjs\n`
  const withInstall = bare('bad').replace('      - name: gate', '      - run: pnpm install --frozen-lockfile\n      - name: gate')
  const builtinOnly = `name: ok\njobs:\n  j-ok:\n    steps:\n      - name: builtin only\n        run: node scripts/pure.mjs\n`
  const write = (t) => {
    for (const f of fs.readdirSync(wf)) fs.rmSync(path.join(wf, f))
    fs.writeFileSync(path.join(wf, 'f.yml'), t)
  }
  const cases = []
  const check = (name, expect, got) => {
    const ok = got === expect
    cases.push({ name, ok })
    console.log(`  ${ok ? '✔' : '✘'} ${name}｜拿到 ${got}｜期望 ${expect}`)
  }
  console.log('[vc162-selftest] 控制：S1 缺装依赖 / S2 补上即消 / S3 顺序反过来仍红 / S4 只用内置不算 / S5 空面不判通过')
  write(bare('bad'))
  check('S1-缺装依赖的作业必须判违例', 1, report(analyze(wf)))
  write(withInstall)
  check('S2-同一作业补一条 install（放在门禁之前）必须转绿', 0, report(analyze(wf)))
  // 只差顺序：install 挂在门禁**之后**，仍然够不着那一步 ⇒ 必须仍红。
  write(withInstall.replace('      - run: pnpm install --frozen-lockfile\n      - name: gate', '      - name: gate') + '      - run: pnpm install --frozen-lockfile\n')
  check('S3-install 排在门禁之后必须仍红（顺序是判据的一部分）', 1, report(analyze(wf)))
  write(builtinOnly)
  check('S4-只用内置模块的 node 步骤不算违例', 0, report(analyze(wf)))
  fs.rmSync(path.join(wf, 'f.yml'))
  const emptyRows = analyze(wf)
  check('S5-作业面解析为空时主判据走"无从判起"分支（rows=0，不许报通过）', 0, emptyRows.length)
  fs.rmSync(fixture, { recursive: true, force: true })
  const bad = cases.filter((c) => !c.ok)
  if (cases.length !== 5) throw new Error(`本轮只跑到 ${cases.length} 条控制（写的是 5）⇒ 分母不许自己缩`)
  console.log(`[vc162-selftest] 分母：${cases.length} 条｜未达期望 ${bad.length} 条`)
  if (bad.length) for (const c of bad) console.log(`  ✘ ${c.name}`)
  process.exit(bad.length ? 1 : 0)
}

const dir = WF_ARG || path.join(REPO, '.github', 'workflows')
if (!fs.existsSync(dir)) {
  console.error(`[vc162] 失败：读不到作业目录 ${dir} ⇒ "没有违例"与"什么都没看"必须分开报`)
  process.exit(2)
}
const rows = analyze(dir)
if (rows.length === 0) {
  console.error(`[vc162] 失败：${dir} 里一个跑 node 的作业都没解析出来 ⇒ 解析器或作业形状变了，这条判据现在无从判起`)
  process.exit(2)
}
console.log(`[vc162] 读取面：${dir}`)
const v = report(rows)
console.log(`[vc162] 分母：${rows.length} 个跑 node 的作业｜违例（有裸依赖却没装）${v} 个`)
process.exit(v === 0 ? 0 : 1)
