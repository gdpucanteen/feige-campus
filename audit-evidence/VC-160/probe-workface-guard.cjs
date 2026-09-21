/* global process, require, __dirname */
/* eslint-disable no-console -- 探针的产出就是那张 ✔/✘ 表与分母行 */
/**
 * mutate-VC-160.mjs 那条"开跑前工作面必须干净"守卫的控制用例（exceptions 第 9 行欠的那一句）。
 *
 * 四条，缺一条都不算这条守卫有牙：
 *  G2 干净面必须**放行**（否则它只是一条"永远拒跑"的装饰）；
 *  G1 脏面必须**拒**，而且拒在动手之前（被检文件字节不许被这趟改过）；
 *  G3 把守卫那一行删掉 ⇒ 同一棵脏树必须不再报那句拒跑（证明 G1 的红来自守卫本身，
 *     而不是来自"临时检出树反正也跑不起来"这种巧合 —— 没有这条，G1 可以永远绿着退休）；
 *  G4 豁免必须**带理由**且把理由打印出来，裸 flag 不算豁免。
 *
 * 全部跑在 `git worktree add --detach` 出来的临时树上：G1 要把真文件改脏，
 * 这种动作绝不许发生在任何人的工作树里。跑完连树一起 remove。
 * 用法：node audit-evidence/VC-160/probe-workface-guard.cjs
 */
const { execFileSync, spawnSync } = require('child_process')
const { createHash } = require('crypto')
const fs = require('fs')
const os = require('os')
const path = require('path')

const REPO = path.resolve(__dirname, '..', '..')
const HARNESS = 'audit-evidence/VC-160/mutate-VC-160.mjs'
const TARGET = 'scripts/v2/check-contract-sync.mjs'
const GUARD_CALL = 'assertWorkFaceClean()'
const REFUSE_MARK = '拒跑：本趟会就地改写'
const PASS_MARK = '无未提交改动 ✔'
const EXEMPT_MARK = '按豁免放行'
const WT = path.join(os.tmpdir(), `fg-vc160-workface-${process.pid}`)

// 显式 pipe 掉 stderr：`git worktree add` 的 "Updating files: …" 进度走 stderr，
// 而 execFileSync 默认把子进程 stderr 继承给父进程 ⇒ 那些噪声会混进证据文件。
const git = (args, cwd) => execFileSync('git', args, {
  cwd: cwd ?? REPO, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'],
}).trim()
const sha = (p) => createHash('sha256').update(fs.readFileSync(p)).digest('hex')
const runGuard = (extra = []) => {
  const r = spawnSync(process.execPath, [path.join(WT, HARNESS), '--guard-only', ...extra], {
    cwd: WT, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'],
  })
  return { exit: r.status, out: `${r.stdout ?? ''}${r.stderr ?? ''}`.replace(/\r\n/g, '\n') }
}
const makeDirty = () => {
  const p = path.join(WT, TARGET)
  fs.appendFileSync(p, '\n// VC-160 工作面守卫的控制用例：这一行让被检文件在工作树里处于未提交状态\r\n')
  return sha(p)
}

const REAL_TARGET_SHA = sha(path.join(REPO, TARGET))
// 它自己也得守它教的那条规矩：临时树是从 HEAD 检出来的，若守卫那版改动还没提交，
// 临时树里跑的就是**上一版**harness —— 那时报出来的"放行/拒绝"与我正在验的这份代码无关。
{
  const face = git(['status', '--porcelain', '--', HARNESS, TARGET])
  if (face) {
    console.error('[workface] 拒跑：本探针的判据来自 HEAD，而下面这些路径在工作树里有未提交改动 ⇒ 先提交再来')
    for (const line of face.split('\n')) console.error(`  ${line}`)
    process.exit(2)
  }
}
let removed = false
const cleanup = () => {
  if (removed) return
  removed = true
  try { git(['worktree', 'remove', '--force', WT]) } catch { fs.rmSync(WT, { recursive: true, force: true }) }
  try { git(['worktree', 'prune']) } catch { /* 收不掉也不影响结论：目录已经没了 */ }
}
process.on('exit', cleanup)

fs.rmSync(WT, { recursive: true, force: true })
git(['worktree', 'add', '--detach', WT, 'HEAD'])
if (!fs.existsSync(path.join(WT, HARNESS))) throw new Error(`临时树没起来：${WT} 里读不到 ${HARNESS}`)
console.log(`[workface] 临时树：${WT} @${git(['rev-parse', '--short', 'HEAD'], WT)}（真树的 ${TARGET} 一个字节都不碰）`)

const cases = []
const record = (id, ok, detail) => { cases.push({ id, ok }); console.log(`${ok ? '✔' : '✘'} ${id}｜${detail}`) }

// G2 干净面放行
const cleanRun = runGuard()
record('G2-干净面必须放行', cleanRun.exit === 0 && cleanRun.out.includes(PASS_MARK),
  `exit=${cleanRun.exit}｜含"无未提交改动 ✔"=${cleanRun.out.includes(PASS_MARK)}`)

// G1 脏面必须拒，且拒在动手之前
const dirtySha = makeDirty()
const dirtyRun = runGuard()
record('G1-脏面必须拒跑且不碰文件',
  dirtyRun.exit === 2 && dirtyRun.out.includes(REFUSE_MARK) && sha(path.join(WT, TARGET)) === dirtySha,
  `exit=${dirtyRun.exit}｜点名拒跑=${dirtyRun.out.includes(REFUSE_MARK)}｜被检文件字节${sha(path.join(WT, TARGET)) === dirtySha ? '未被改动作' : '**被改了**'}`)

// G4 豁免：裸 flag 不算，带理由才算
const bareRun = runGuard(['--allow-dirty-workface'])
const exemptRun = runGuard(['--allow-dirty-workface=控制用例：证明豁免面会打印理由'])
record('G4-豁免必须带理由并打印',
  bareRun.exit === 2 && exemptRun.exit === 0 && exemptRun.out.includes(EXEMPT_MARK) && /理由=".+"/.test(exemptRun.out),
  `裸 flag exit=${bareRun.exit}｜带理由 exit=${exemptRun.exit} 且打印理由=${/理由=".+"/.test(exemptRun.out)}`)

// G3 摘掉守卫 ⇒ 同一棵脏树不许再报那句拒跑（否则 G1 的红无法归因给守卫）
const hp = path.join(WT, HARNESS)
const hsrc = fs.readFileSync(hp, 'utf8')
const eol = hsrc.includes('\r\n') ? '\r\n' : '\n'
const lines = hsrc.split(/\r?\n/)
const hits = lines.filter((l) => l.trim() === GUARD_CALL)
if (hits.length !== 1) throw new Error(`守卫调用行命中 ${hits.length} 处（要求恰好 1）⇒ G3 无从下手，先回看 harness 形状`)
fs.writeFileSync(hp, lines.map((l) => (l.trim() === GUARD_CALL ? '' : l)).join(eol), 'utf8')
if (sha(hp) === createHash('sha256').update(hsrc).digest('hex')) throw new Error('G3 的变异是空变异（文件没改掉）')
const noGuardRun = runGuard(['--allow-dirty-workface=控制用例：摘掉守卫之后同一棵脏树'])
const noGuardNoExempt = runGuard()
record('G3-摘掉守卫后，脏面不再被拒（红可归因给守卫）',
  !noGuardNoExempt.out.includes(REFUSE_MARK) && noGuardNoExempt.exit === 0 && !noGuardRun.out.includes(REFUSE_MARK),
  `摘守卫+脏面 exit=${noGuardNoExempt.exit}｜不再报那句拒跑=${!noGuardNoExempt.out.includes(REFUSE_MARK)}`)

// 收尾：真树必须一个字节没动，临时树必须干净地拆掉
cleanup()
const realNowSha = sha(path.join(REPO, TARGET))
record('G5-真树全程未被动过', realNowSha === REAL_TARGET_SHA && git(['status', '--porcelain', '--', TARGET]) === '',
  `真树 ${TARGET} sha${realNowSha === REAL_TARGET_SHA ? '一致' : '**变了**'}｜git status 该路径=${git(['status', '--porcelain', '--', TARGET]) || '(空)'}`)

const bad = cases.filter((c) => !c.ok)
console.log(`\n[workface] 分母：${cases.length} 条控制｜未达期望 ${bad.length} 条`)
console.log(bad.length ? bad.map((c) => c.id).join('、') : '✔ 干净放行 / 脏面拒绝 / 红可归因 / 豁免要理由 / 真树不动，五条都成立')
process.exit(bad.length === 0 ? 0 : 1)
