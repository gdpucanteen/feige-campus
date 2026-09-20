/**
 * VC-166 复核轮第二条变异：证明"分母齐备"那条用例真的咬得住。
 *
 * 那条用例的判据是"契约里的每条路径都出现在生成物里"。要证它不是装饰，
 * 就得让**只有覆盖缺一层**发生而**文本差异不背锅**：这里把生成物里第一个路由键改个尾缀
 * （`/api/v2/auth/login` → `/api/v2/auth/loginX`），于是
 *   · 分母用例必须报"只覆盖 N-1/N"（少了一条契约路径）
 *   · 一致性用例也会红（文本确实变了）—— 这是预期，不是失败
 * 反向还要证"数生成物里的斜杠键个数"这种做法为什么不能用：见 execution.md §三。
 *
 * 全程 try/finally + sha256 还原校验；只在工作树干净时跑。
 * 复跑：export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"
 *      node audit-evidence/VC-166/prove-coverage-bites.mjs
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
const GEN = join(PKG, 'generated', 'typescript', 'schema.d.ts')
const YAML = join(PKG, 'openapi.yaml')
const sha = (buf) => createHash('sha256').update(buf).digest('hex').slice(0, 16)

const original = readFileSync(GEN)
const before = sha(original)
const text = original.toString('utf8')

/** 生成物里的路由键（与 spec 里同一个形状）。 */
const keys = [...text.matchAll(/^\s*"((?:\/[^"]*))"\s*:\s*\{/gm)].map((m) => m[1])
if (keys.length === 0) {
  console.error('[cov-probe] 探针失效：生成物里一个路由键都没解析出来（不是"覆盖没问题"，是尺子断了）')
  process.exit(1)
}
const yamlText = readFileSync(YAML, 'utf8').replace(/\r\n/g, '\n')
/** 只挑一个确实在契约里出现的键来破坏，否则改完两边都不认 ⇒ 测不到我要测的那条判据。 */
const victim = keys.find((path) => yamlText.includes(`  ${path}:`))
if (!victim) {
  console.error(`[cov-probe] 探针失效：${keys.length} 个路由键里没有一个是契约里写的 ⇒ 拒绝动手`)
  process.exit(1)
}
const total = [...yamlText.matchAll(/^ {2}(\/[^:]+):$/gm)].map((m) => m[1]).length

const failures = []
try {
  writeFileSync(GEN, text.replace(`"${victim}": {`, `"${victim}X": {`))
  console.log(`[cov-probe] 已把 ${victim} 的键改名（契约路径 ${total} 条，生成物路由键 ${keys.length} 个）`)

  const res = spawnSync('npx', ['vitest', 'run', 'tests/generated-sync.spec.ts'], {
    cwd: PKG,
    encoding: 'utf8',
    shell: process.platform === 'win32',
  })
  const out = `${res.stdout ?? ''}${res.stderr ?? ''}`
  const coverageMessage = `只覆盖 ${total - 1}/${total} 条契约路径`
  const bit = {
    exit: res.status ?? -1,
    coverageFailed: out.includes('分母齐备') && out.includes(coverageMessage),
    namedVictim: out.includes(victim),
  }
  console.log(
    `[cov-probe] 变异后：exit=${bit.exit} 分母用例报红=${bit.coverageFailed}（判据原文 "${coverageMessage}"）点名被改的键=${bit.namedVictim}`
  )
  if (bit.exit === 0) failures.push('退出码 0 ⇒ 少一条契约路径没人管，分母断言是空的')
  if (!bit.coverageFailed) failures.push('分母用例没报红（或红得不是这条）⇒ 变异检验不成立')
  if (!bit.namedVictim) failures.push('失败信息没点名被改的键 ⇒ 报红也指不出问题在哪')
  if (failures.length > 0)
    console.log(
      out
        .split('\n')
        .slice(-25)
        .map((l) => `  | ${l}`)
        .join('\n')
    )
} finally {
  writeFileSync(GEN, original)
  const after = sha(readFileSync(GEN))
  const restored = after === before
  console.log(`[cov-probe] 还原校验：${restored ? 'sha256 一致' : '不一致 —— 立刻查工作树！'} ${before} / ${after}`)
  if (!restored) failures.push(`还原失败：${before} ≠ ${after}`)
}

if (failures.length > 0) {
  for (const f of failures) console.error(`[cov-probe] ✘ ${f}`)
  process.exit(1)
}
console.log('[cov-probe] ✔ 通过：少一条契约路径会被分母用例点名，且给出确切位置')
