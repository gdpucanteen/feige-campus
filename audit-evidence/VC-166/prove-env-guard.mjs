/**
 * VC-166 复核轮：证明 `generated-sync.spec.ts` 里那条"环境坏了 ≠ 契约坏了"的守卫真的咬得住。
 *
 * 做法（全程 try/finally，异常也不会把改动留在树上）：
 *   1. 断言锚点在 spec 里**恰好命中 1 处**（命中多处说明我在改一个不是我要改的东西）；
 *   2. 把 CLI 常量临时指向不存在的文件名；
 *   3. 跑 vitest，要求它以 `环境没装好` 失败，而**不是**以"契约漂移"（`api:generate` 那条修法提示）失败；
 *   4. 按字节还原并校验 sha256 与动手前一致。
 *
 * 只在干净工作树上跑。第 3 步若两条提示都没出现，说明用例根本没执行（假绿），同样判失败。
 *
 * 复跑：export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"
 *      node audit-evidence/VC-166/prove-env-guard.mjs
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
const PKG = join(REPO, 'packages', 'api-contract')
const SPEC = join(PKG, 'tests', 'generated-sync.spec.ts')
const ANCHOR = `'openapi-typescript', 'bin', 'cli.js'`
const BOGUS = `'openapi-typescript', 'bin', 'NOPE.cli.js'`

const sha = (buf) => createHash('sha256').update(buf).digest('hex').slice(0, 16)
const original = readFileSync(SPEC)
const before = sha(original)

/** 缺 CLI 时那一轮的真实形状：退出码、两类报错文案各自在不在。 */
function runVitest() {
  const res = spawnSync('npx', ['vitest', 'run', 'tests/generated-sync.spec.ts'], {
    cwd: PKG,
    encoding: 'utf8',
    shell: process.platform === 'win32',
  })
  const out = `${res.stdout ?? ''}${res.stderr ?? ''}`
  return {
    exit: res.status ?? -1,
    envGuarded: out.includes('环境没装好'),
    blamedContract: out.includes('api:generate'),
    tail: out.slice(-700),
  }
}

const failures = []
try {
  const src = original.toString('utf8')
  const hits = src.split(ANCHOR).length - 1
  if (hits !== 1) throw new Error(`探针失效：锚点在 spec 里命中 ${hits} 处（要求恰好 1），拒绝动手`)
  writeFileSync(SPEC, src.replace(ANCHOR, BOGUS))

  const round = runVitest()
  console.log(
    `[env-guard-probe] 缺 CLI 时：exit=${round.exit} 报"环境没装好"=${round.envGuarded} 误报成"契约漂移"=${round.blamedContract}`
  )
  if (round.exit === 0) failures.push('退出码 0 ⇒ 守卫没生效（缺依赖被当成通过）')
  if (!round.envGuarded) failures.push('没打印"环境没装好" ⇒ 守卫那条分支没被执行')
  if (round.blamedContract) failures.push('把缺依赖报成了契约漂移（"漂移 + 跑 api:generate"）⇒ 会把人指向错误的修法')
  console.log(
    round.tail
      .split('\n')
      .map((l) => `  | ${l}`)
      .join('\n')
  )
} finally {
  writeFileSync(SPEC, original)
  const after = sha(readFileSync(SPEC))
  const restored = after === before
  console.log(
    `[env-guard-probe] 还原校验：${restored ? 'sha256 一致' : '不一致 —— 立刻查工作树！'} ${before} / ${after}`
  )
  if (!restored) failures.push(`还原失败：${before} ≠ ${after}`)
}

if (failures.length > 0) {
  for (const f of failures) console.error(`[env-guard-probe] ✘ ${f}`)
  process.exit(1)
}
console.log('[env-guard-probe] ✔ 通过：缺依赖被判成"环境没装好"，且没有伪装成契约漂移')
