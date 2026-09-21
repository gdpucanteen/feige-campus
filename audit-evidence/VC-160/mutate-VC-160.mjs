// L7 变异检验（§4 判据 2）：把 VC-160 新加的每条判据逐个改坏，
// 断言 `--selftest` 当场失效，并且**失效的必须是预期中的那几条样本**。
// 自证加载的是被变异构件：先做一次"改常量 → 真实跑的输出必须带新数字"的加载证明，
// 再逐条变异（否则改的是 A、测的是 B，就是假判定）。

// 根 eslint flat config 的 Node 全局只声明给 scripts/**，本目录不在其中 ⇒ 显式声明。
/* global process, Buffer */
/* eslint-disable no-console -- 探针/变异脚本的产出就是 console 里打印的分母与判定 */
import { createHash } from 'node:crypto'
import { readFileSync, writeFileSync } from 'node:fs'
import { spawnSync } from 'node:child_process'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const REPO = join(dirname(fileURLToPath(import.meta.url)), '..', '..')
const TARGET = join(REPO, 'scripts', 'v2', 'check-contract-sync.mjs')
const ORIGINAL = readFileSync(TARGET)
const ORIGINAL_SHA = createHash('sha256').update(ORIGINAL).digest('hex')

function writeWithRetry(path, buffer, attempts = 6) {
  for (let i = 0; i < attempts; i += 1) {
    try {
      writeFileSync(path, buffer)
      return
    } catch (error) {
      if (i === attempts - 1) throw error
      const until = Date.now() + 120 * (i + 1)
      while (Date.now() < until) {
        /* Windows 编辑器/杀软占用时的退避 */
      }
    }
  }
}

function restore() {
  writeWithRetry(TARGET, ORIGINAL)
  const now = createHash('sha256').update(readFileSync(TARGET)).digest('hex')
  if (now !== ORIGINAL_SHA) throw new Error(`还原失败：sha256 ${now} ≠ ${ORIGINAL_SHA}`)
}

function runSelftest() {
  const res = spawnSync(process.execPath, [TARGET, '--selftest'], { cwd: REPO, encoding: 'utf8' })
  const out = `${res.stdout ?? ''}\n${res.stderr ?? ''}`.replace(/\r\n/g, '\n')
  return { exit: res.status ?? -1, out, failedSamples: [...out.matchAll(/✘\s+(S\d+-[a-z0-9-]+)/g)].map((m) => m[1]) }
}

/** 一次替换都必须恰好命中 1 处：命中 0 处的"变异"是空操作，会被当成"判据有效"蒙混过去。 */
function mutate(source, from, to) {
  const hits = source.split(from).length - 1
  if (hits !== 1) throw new Error(`变异锚点命中 ${hits} 处（要求恰好 1）：${from}`)
  return source.replace(from, to)
}

const LOAD_PROOF = (() => {
  // 常量值与现网漂移都不是本探针的"期望"，一律当场从磁盘/输出里读。
  // 钉死成 `= 3` 的那版在 E 棘轮被别的泳道改成 0 之后立刻命中 0 处 —— 而"命中 0 处"要么是拒绝动手（我这版的行为），
  // 要么更糟：静默空操作后被当成"判据有效"。
  const src = ORIGINAL.toString('utf8')
  const decl = /^const RESPONSE_DRIFT_MAXIMUM = (\d+)$/m.exec(src)
  if (!decl) throw new Error('探针失效：磁盘上找不到 RESPONSE_DRIFT_MAXIMUM 的声明行，加载证明无从注入')
  const gate = spawnSync(process.execPath, [TARGET], { cwd: REPO, encoding: 'utf8' })
  const baseline = /漂移 (\d+)\/(\d+)/.exec(`${gate.stdout ?? ''}${gate.stderr ?? ''}`)
  if (!baseline) throw new Error(`探针失效：现网跑不出"漂移 N/M"读数（exit=${gate.status}），加载证明没有可比对的基线`)
  const injected = Number(decl[1]) === 77 ? 78 : 77
  return {
    id: 'L0-load-proof',
    why: '证明改磁盘上的这份文件，门禁运行时就读到了新值（selftest 的夹具拷的也是这份磁盘内容）',
    from: decl[0],
    to: `const RESPONSE_DRIFT_MAXIMUM = ${injected}`,
    assert(out) {
      const needle = `漂移 ${baseline[1]}/${injected}`
      return out.includes(needle) ? [] : [`输出里找不到 ${needle} ⇒ 子进程加载的不是被变异构件`]
    },
  }
})()

const MUTANTS = [
  {
    id: 'M1-coverage-lost-becomes-skip',
    why: '摘掉"下限>0 却扫不到 Controller ⇒ 判失败"这条主判据（VC-160 的头条假绿通道）',
    from: "      status: 'LOST',",
    to: "      status: 'SKIP',",
    expectSamples: ['S2-backend-unwired', 'S3-unwired-with-e-slack', 'S5-shape-root-deleted'],
  },
  {
    id: 'M2-shape-scan-lost-disabled',
    why: '让 B=OK 而 C/D/E 零对账时不再判失败（交付层包漂移的兜底）',
    from: "  if (backend.status === 'OK' && shapeGaps.length > 0) {",
    to: '  if (false && shapeGaps.length > 0) {',
    expectSamples: ['S4-shape-root-moved'],
  },
  {
    id: 'M3-empty-input-ratchet-advice',
    why: '恢复"零对账也建议把棘轮改小"——这正是把人推向棘轮=0 的那句误导',
    from: 'responses.problems.length < RESPONSE_DRIFT_MAXIMUM && responses.compared > 0',
    to: 'responses.problems.length < RESPONSE_DRIFT_MAXIMUM',
    expectSamples: ['S10-greenfield-skip'],
  },
  {
    id: 'M4-zero-compare-prints-ok',
    why: '让 D/E 在一条都没比的时候自称 OK（空输入与零结果不可区分的打印面）',
    from: "${responses.compared > 0 ? 'OK' : 'SKIP'}",
    to: "'OK'",
    expectSamples: ['S10-greenfield-skip'],
  },
  {
    id: 'M5-stray-diagnosis-gone',
    why: '去掉"扫描根之外还有多少个 @*Mapping"的诊断计数 ⇒ 漂移不再可归因',
    from: '  const strays = strayMappingFiles()',
    to: '  const strays = 0',
    expectSamples: ['S4-shape-root-moved'],
  },
  {
    id: 'M6-blind-spots-stop-being-named',
    why: 'A 侧未解析只报个数、不逐条点名（本轮新判据的反面：计数回到没人能接手的形状）',
    from: '      for (const site of summary.client.unresolvedSites) console.log(`  · ${site}`)',
    to: '      void summary.client.unresolvedSites',
    expectSamples: ['S13-blind-spots-named'],
  },
  {
    id: 'M7-e-denominator-check-lost',
    why: 'E 段"该比集合"少计一条时，分母闭合判据必须响；把它改哑 ⇒ S1/S13 这两条恒真的样本会一起失去鉴别力',
    from: '      candidates += 1',
    to: '      candidates += 0',
    expectSamples: ['S1-pristine', 'S13-blind-spots-named'],
  },
  {
    id: 'M8-c-status-decoupled-from-hits',
    why: '把 C 打印行的状态词重新只绑"扫描跑没跑起来"（现网命中 0 处时看不出问题，宽根/新代码一命中就自称 OK）',
    from: "wire.hits.length === 0 ? 'OK' : '不 OK'",
    to: "'OK'",
    expectSamples: ['S15-wire-drift-bites'],
  },
  {
    id: 'M9-descriptor-star-listing-gone',
    why: 'A 描述符只留计数、★ 明细清空：有计数就等于"看得见"是本卡反复踩的同一个坑，S13 必须因此失效',
    from: '    for (const item of blindDescriptors) console.log(',
    to: '    for (const item of []) console.log(',
    expectSamples: ['S13-blind-spots-named'],
  },
]

const results = []
try {
  {
    const mutated = mutate(ORIGINAL.toString('utf8'), LOAD_PROOF.from, LOAD_PROOF.to)
    writeWithRetry(TARGET, Buffer.from(mutated))
    const gate = spawnSync(process.execPath, [TARGET], { cwd: REPO, encoding: 'utf8' })
    const out = `${gate.stdout ?? ''}${gate.stderr ?? ''}`
    const misses = LOAD_PROOF.assert(out)
    results.push({
      id: LOAD_PROOF.id,
      ok: misses.length === 0 && gate.status === 1,
      detail: misses.join('；') || `exit=${gate.status}，输出按新值 ${LOAD_PROOF.to} 变化`,
    })
    console.log(`${results.at(-1).ok ? '✔' : '✘'} ${LOAD_PROOF.id}｜${results.at(-1).detail}`)
    restore()
  }
  for (const mutant of MUTANTS) {
    writeWithRetry(TARGET, Buffer.from(mutate(ORIGINAL.toString('utf8'), mutant.from, mutant.to)))
    const run = runSelftest()
    const expectedHit = mutant.expectSamples.filter((s) => run.failedSamples.includes(s))
    const ok = run.exit !== 0 && expectedHit.length === mutant.expectSamples.length
    results.push({
      id: mutant.id,
      ok,
      selftestExit: run.exit,
      detected: run.failedSamples,
      expected: mutant.expectSamples,
    })
    console.log(
      `${ok ? '✔' : '✘'} ${mutant.id}｜selftest exit=${run.exit}｜预期失效样本 ${mutant.expectSamples.join(',')}｜实报 ${run.failedSamples.join(',') || '（无）'}`
    )
    for (const line of run.out.split('\n').filter((l) => l.startsWith('✘'))) console.log(`      ${line}`)
    restore()
  }
} finally {
  restore()
  const after = createHash('sha256').update(readFileSync(TARGET)).digest('hex')
  console.log(`\n[mutate] 还原校验：sha256 ${after === ORIGINAL_SHA ? '一致' : '不一致（危险，手工核对）'} ${after}`)
  const clean = spawnSync(process.execPath, [TARGET, '--selftest'], { cwd: REPO, encoding: 'utf8' })
  console.log(`[mutate] 还原后 selftest exit=${clean.status}`)
}

const bad = results.filter((r) => !r.ok)
console.log(`\n[mutate] 分母：${results.length} 项（1 加载证明 + ${MUTANTS.length} 条变异）｜未达期望 ${bad.length} 项`)
process.exit(bad.length === 0 ? 0 : 1)
