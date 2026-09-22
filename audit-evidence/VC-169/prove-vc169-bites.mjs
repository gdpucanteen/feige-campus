/**
 * VC-169 变异检验：新写的账号安全页用例与"遮蔽输入形状守卫"到底咬不咬得住。
 *
 * 每条变异都改真实源文件的一个明确锚点，跑对应的 vitest 用例，要求"预期那几条红"，
 * 然后按字节还原并校验 sha256。全程 try/finally；任何一条没被判住就以非零退出。
 *
 * 复跑：export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"
 *      node audit-evidence/VC-169/prove-vc169-bites.mjs
 */
// 根 eslint flat config 的 Node 全局只声明给 scripts/**，本目录不在其中 ⇒ 显式声明。
/* global process */
/* eslint-disable no-console -- 探针/变异脚本的产出就是 console 里打印的分母与判定 */
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const REPO = join(dirname(fileURLToPath(import.meta.url)), '..', '..')
const PAGE = join(REPO, 'apps/mini-program/src/v2/pages/security/index.vue')
const AUTH = join(REPO, 'apps/mini-program/src/v2/pages/auth/index.vue')
const MP = join(REPO, 'apps/mini-program')

const MUTANTS = [
  {
    id: 'M1-session-kept-branch-gone',
    target: PAGE,
    why: '去掉"当前会话也失效就送去重新登录"的分支 ⇒ 用户留在一个必然 401 的页面上',
    from: '    if (!result.currentSessionKept) {',
    to: '    if (false && !result.currentSessionKept) {',
    spec: 'src/v2/pages/security',
    expectFail: ['currentSessionKept=false 时必须把用户送去重新登录'],
  },
  {
    id: 'M2-lock-risk-hint-gone',
    target: PAGE,
    why: '不提示"错密码计入登录失败预算" ⇒ 用户连点几次把自己的号锁了',
    from: "      lockRiskText.value = '当前密码连续输错会触发账号锁定，稍后再试或走找回密码'",
    to: '      lockRiskText.value = \'\'',
    spec: 'src/v2/pages/security',
    expectFail: ['当前密码不正确：沿用服务端文案，并提示会计入登录失败预算'],
  },
  {
    id: 'M3-length-cap-gone',
    target: PAGE,
    why: '把契约的 72 位硬上限从本地校验里去掉 ⇒ 超长发出去才由服务端拒绝（且它拒绝而不是截断）',
    from: '  () => form.currentPassword.length > 0 && form.newPassword.length > 0\n    && form.currentPassword.length <= PASSWORD_MAX_LENGTH && form.newPassword.length <= PASSWORD_MAX_LENGTH,',
    to: '  () => form.currentPassword.length > 0 && form.newPassword.length > 0,',
    spec: 'src/v2/pages/security',
    expectFail: ['超过契约硬上限'],
  },
  {
    id: 'M4-outcome-count-lost',
    target: PAGE,
    why: '成功文案不报被退出的设备数 ⇒ 把"其它设备已被登出"这个事实藏起来',
    from: '    ? `密码已修改，已退出其它 ${result.revokedOtherSessions} 台设备`',
    to: "    ? '密码已修改，其它设备已被退出'",
    spec: 'src/v2/pages/security',
    expectFail: ['revokedOtherSessions > 0 时如实报出被退出的设备数'],
  },
  {
    id: 'M5-bare-password-attribute',
    target: AUTH,
    why: '把登录口令退回裸写 `password` ⇒ 产物字面量是 ""，不是 true（两态产物见 prove-mask-shape.txt）',
    from: ':password="true" placeholder="登录口令"',
    to: 'password placeholder="登录口令"',
    spec: 'src/v2/password-input-shape.spec.ts',
    expectFail: ['不接受裸写属性'],
  },
]

const sha = (path) => createHash('sha256').update(readFileSync(path)).digest('hex').slice(0, 16)
const originals = new Map([[PAGE, readFileSync(PAGE)], [AUTH, readFileSync(AUTH)]])
// 动手前先记下"应该回到什么值"（存 hex，别存 Buffer —— 拿 Buffer 去和 hex 比必然不等，
// 那会把一次正常还原报成"还原失败"，而真正的损坏反而被淹在两条假红里）
const before = new Map([...originals.keys()].map((path) => [path, sha(path)]))
const failures = []
let ran = 0

function runVitest(spec) {
  const res = spawnSync('npx', ['vitest', 'run', spec], { cwd: MP, encoding: 'utf8', shell: process.platform === 'win32' })
  return { exit: res.status ?? -1, out: `${res.stdout ?? ''}${res.stderr ?? ''}` }
}

try {
  for (const mutant of MUTANTS) {
    // 一律在 LF 形态下匹配/替换：本仓没有 .gitattributes 且 autocrlf=true，
    // 别人（和 CI）从 HEAD 检出的每一行都以 CRLF 结尾 —— 锚点里带 \n 的跨行样本
    // 在检出树上会命中 0 处（M3 就是这样在 pristine 树里把探针停住的，见 execution.md §九）。
    // 单行锚点不受影响（JS 的 ^/$ 把 \r 也当行终止符），但等长归一之后两类都一定对得上。
    const src = originals.get(mutant.target).toString('utf8').replace(/\r\n/g, '\n')
    const hits = src.split(mutant.from).length - 1
    if (hits !== 1) throw new Error(`探针失效：${mutant.id} 的锚点在 ${mutant.target} 里命中 ${hits} 处（要求恰好 1）`)
    writeFileSync(mutant.target, src.replace(mutant.from, mutant.to))
    const run = runVitest(mutant.spec)
    ran += 1
    const misses = []
    if (run.exit === 0) misses.push('用例全绿 ⇒ 这条判据是空的')
    for (const title of mutant.expectFail) {
      if (!run.out.includes(title)) misses.push(`没有点名预期失败的用例「${title}」（可能红的是别处，判定不精确）`)
    }
    const badge = misses.length === 0 ? '✔' : '✘'
    console.log(`${badge} ${mutant.id}｜exit=${run.exit}｜${misses.length === 0 ? mutant.expectFail.join('；') : misses.join(' + ')}`)
    if (misses.length > 0) failures.push({ id: mutant.id, why: mutant.why, misses, output: run.out.slice(-900) })
    writeFileSync(mutant.target, originals.get(mutant.target))
  }
} finally {
  for (const [path, buffer] of originals) writeFileSync(path, buffer)
  for (const [path, expected] of before) {
    const now = sha(path)
    const ok = now === expected
    console.log(`[mutate] 还原 ${path.slice(REPO.length + 1)}：${ok ? 'sha256 一致' : '不一致 —— 立刻手工核对！'} ${expected} / ${now}`)
    if (!ok) failures.push({ id: 'restore', why: '还原失败', misses: [path], output: '' })
  }
}

if (ran !== MUTANTS.length) {
  console.error(`[mutate] 探针失效：实跑 ${ran} 条 / 计划 ${MUTANTS.length} 条，判绿无效`)
  process.exit(1)
}
console.log(`\n[mutate] 分母：${MUTANTS.length} 条变异｜实跑 ${ran}｜未达期望 ${failures.length}`)
for (const f of failures) console.error(`[mutate] ✘ ${f.id}（${f.why}）：${f.misses.join(' + ')}\n${f.output}`)
process.exit(failures.length === 0 ? 0 : 1)
