// VC-166 复现探针（两态自证）：在**注入漂移之后**分别跑老套件与新门禁，
// 一次同时证明两件事 —— 老的对漂移无感知（所以这是真缺陷）、新的判得住（所以这不是装饰）。
// 这样无论在本卡落地前后重跑，读到的结论都一样；不依赖"当时那份树是什么样"。
// 全程只改 openapi.yaml 一处，跑完按字节还原并校验 sha256。

// 根 eslint flat config 的 Node 全局只声明给 scripts/**，本目录不在其中 ⇒ 显式声明。
/* global process */
/* eslint-disable no-console -- 探针/变异脚本的产出就是 console 里打印的分母与判定 */
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { tmpdir } from 'node:os'

const REPO = join(dirname(fileURLToPath(import.meta.url)), '..', '..')
const PKG = join(REPO, 'packages', 'api-contract')
const YAML = join(PKG, 'openapi.yaml')
const GEN = join(PKG, 'generated', 'typescript', 'schema.d.ts')
const NEW_SPEC = join(PKG, 'tests', 'generated-sync.spec.ts')
const sha = (buf) => createHash('sha256').update(buf).digest('hex').slice(0, 16)
const norm = (s) => s.replace(/\r\n/g, '\n')

function run(args, cwd = PKG) {
  const res = spawnSync(process.execPath, args, { cwd, encoding: 'utf8', shell: false })
  return { exit: res.status ?? -1, out: `${res.stdout ?? ''}${res.stderr ?? ''}`.replace(/\r\n/g, '\n') }
}
function vitest(specFile) {
  const res = spawnSync('npx', ['vitest', 'run', specFile], {
    cwd: PKG,
    encoding: 'utf8',
    shell: process.platform === 'win32',
  })
  // eslint-disable-next-line no-control-regex -- 剥掉 vitest 的 ANSI 转义，否则断言读到的是颜色码
  const out = `${res.stdout ?? ''}${res.stderr ?? ''}`.replace(/\r\n/g, '\n').replace(/\u001b\[[0-9;]*m/g, '')
  return {
    exit: res.status ?? -1,
    out,
    summary: out
      .split('\n')
      .filter((l) => /^\s*(Tests|Test Files)\s/.test(l))
      .map((l) => l.trim())
      .join(' ｜ '),
  }
}

const BACKUP = readFileSync(YAML)
const ANCHORS = [
  [
    '        nickname: { type: string, minLength: 1, maxLength: 32 }',
    '        nickName: { type: string, minLength: 1, maxLength: 32 }',
  ],
  [
    '      required: [phone, nickname, credential, homeSchoolId]',
    '      required: [phone, nickName, credential, homeSchoolId]',
  ],
]

console.log(
  `[probe] Node ${process.version}｜树 ${REPO}｜备份 sha ${sha(BACKUP)}｜门禁是否在位：${existsSync(NEW_SPEC) ? '是' : '否（本卡未落地）'}`
)

try {
  let yaml = norm(BACKUP.toString('utf8'))
  for (const [from, to] of ANCHORS) {
    const hits = yaml.split(from).length - 1
    if (hits !== 1) throw new Error(`变异锚点命中 ${hits} 处（要求恰好 1）：${from.trim()}`)
    yaml = yaml.replace(from, to)
  }
  writeFileSync(YAML, yaml)
  console.log('[probe] 已注入漂移：ProfileUpdateRequest.nickname → nickName（契约改了、提交物没重生成）\n')

  // ⓪ 漂移是真的吗：用仓库自带的 CLI 生成到临时文件，与提交进仓库的那一份比
  const cli = join(PKG, 'node_modules', 'openapi-typescript', 'bin', 'cli.js')
  const tmp = join(tmpdir(), `fg-vc166-fresh-${process.pid}.d.ts`)
  run([cli, YAML, '--output', tmp])
  const drifted = norm(readFileSync(tmp, 'utf8')) !== norm(readFileSync(GEN, 'utf8'))
  rmSync(tmp, { force: true })
  console.log(`⓪ 重新生成 vs 提交物：${drifted ? '🔴 已经不一致 ⇒ 漂移真实存在' : '一致 ⇒ 注入没生效，本次结论无效'}`)

  // ① 老套件：CI 判绿路径上原本就有的 34 条契约用例
  const legacy = vitest('tests/contract.spec.ts')
  console.log(`① 老套件 contract.spec.ts：exit=${legacy.exit} ${legacy.summary}`)
  console.log(
    `   ⇒ ${legacy.exit === 0 ? '🔴 全绿 —— 客户端正按过期类型编译，而它在 CI 里判过' : '老套件已能抓到（那本卡前提要修正）'}`
  )

  // ② 新门禁：同一条判绿路径上多了 generated-sync.spec.ts 之后
  if (existsSync(NEW_SPEC)) {
    const gate = vitest('tests/generated-sync.spec.ts')
    const named = /api:generate/.test(gate.out)
    const located = /第 \d+ 行起不同/.test(gate.out)
    console.log(`② 新门禁 generated-sync.spec.ts：exit=${gate.exit} ${gate.summary}`)
    console.log(
      `   ⇒ ${gate.exit !== 0 && named && located ? '✔ 判住，且给出差异行号 + 修复命令' : `🔴 判据没咬住（exit=${gate.exit} 指认位置=${located} 修复命令=${named}）`}`
    )
  } else {
    console.log('② 新门禁不在位：本探针在有 generated-sync.spec.ts 时会顺带验它判不判得住')
  }

  // ③ 逐字节比会不会假红（VC-163 的直接受害者）：Windows 工作区那份是 CRLF
  const check = run([cli, YAML, '--output', GEN, '--check'])
  console.log(`③ openapi-typescript --check（现成工具，全仓零调用方）：exit=${check.exit}`)
  console.log(`   ${check.out.trim().split('\n').slice(-1)[0]}`)
} finally {
  writeFileSync(YAML, BACKUP)
  console.log(
    `\n[probe] 还原校验：${sha(readFileSync(YAML)) === sha(BACKUP) ? 'sha256 一致 ✔' : '🔴 不一致，手工核对！'}`
  )
  const after = vitest('tests/generated-sync.spec.ts')
  console.log(
    `[probe] 还原后复跑新门禁：exit=${after.exit} ${after.summary} ⇒ ${after.exit === 0 ? '绿（干净树上不误伤）' : '🔴 干净树上也红 = 假红'}`
  )
}
