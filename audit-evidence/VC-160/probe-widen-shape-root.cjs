// 一次性实验：把门禁 C/D/E 的扫描根从"交付层包"放宽到"整个 server-v2"，量出代价，然后原样还原。
// 只在我这棵隔离树里跑；跑完 sha256 必须与动手前一致，否则报错退出（不给下一轮留半个变异体）。
/* global process, require, __dirname */
/* eslint-disable no-console -- 证据探针：读数只打印给人看 */
const fs = require('fs')
const path = require('path')
const { spawnSync } = require('child_process')
const { createHash } = require('crypto')

// 仓库根：命令行第一个参数，否则从本文件位置往上推（audit-evidence/VC-160/ 的两级之上）。
const REPO = path.resolve(process.argv[2] || path.join(__dirname, '..', '..'))
const TARGET = path.join(REPO, 'scripts/v2/check-contract-sync.mjs')
const ANCHOR = "const SHAPE_ROOT = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web')"
const WIDE = "const SHAPE_ROOT = join(REPO, 'server-v2')"
const sha = () => createHash('sha256').update(fs.readFileSync(TARGET)).digest('hex')

const original = fs.readFileSync(TARGET)
const before = sha()
if (original.toString('utf8').split(ANCHOR).length - 1 !== 1) throw new Error('锚点不唯一，实验不做')

function run(args) {
  const res = spawnSync(process.execPath, [path.join('scripts', 'v2', 'check-contract-sync.mjs'), ...args], {
    cwd: REPO,
    encoding: 'utf8',
  })
  return { exit: res.status ?? -1, stdout: res.stdout ?? '', stderr: res.stderr ?? '' }
}

let summary = null
let text = ''
try {
  fs.writeFileSync(TARGET, original.toString('utf8').replace(ANCHOR, WIDE))
  const json = run(['--json'])
  summary = JSON.parse(json.stdout) // 故意只吃 stdout：混进 stderr 就说明 --json 不纯，那是要报的缺陷
  text = run([]).stdout
  console.log(`宽根 gate exit=${json.exit}`)
} finally {
  fs.writeFileSync(TARGET, original)
  const after = sha()
  console.log(`还原 ${path.relative(REPO, TARGET)}：${before === after ? 'sha256 一致' : '不一致 —— 立刻手工核对！'} ${before.slice(0, 16)} / ${after.slice(0, 16)}`)
  if (before !== after) process.exit(2)
}

if (!summary) process.exit(1)
const s = summary.summary
const byRule = {}
for (const p of summary.problems) byRule[p.rule] = (byRule[p.rule] ?? 0) + 1
// 状态词只说"这一段扫起来了吗"，不说"落没落在红线上"——后者看 hits 与 problems。
// 打印时必须自己把两者拼起来，否则又造出一个"C 线格式：OK，命中 141"的读数（这轮在门禁自己身上刚修过一次）。
// 门禁自己的人读行原样带出来：修打印面之后，宽根下它应当自己就说"不 OK"。
const gateCLine = (text.match(/\[check-contract-sync\] C [^\n]*/) ?? ['(人读输出里没有 C 段行 —— 打印面变了，去核对)'])[0]
console.log(`C 线格式：扫描 ${s.shape.status}／判定 ${s.wire.hits === 0 ? '无命中' : `${s.wire.hits} 处命中`}，Java 文件 ${s.shape.javaFiles} 个，记录声明 ${s.wire.records} 个`)
console.log(`门禁人读行：${gateCLine}`)
console.log(`D 请求体：${s.bodies.checked}/${s.bodies.total}（未点名 ${(s.bodies.notCompared ?? []).length} 条）`)
console.log(`E 响应体：该比 ${s.responses.candidates}、比了 ${s.responses.compared}、未判分 ${s.responses.unresolved}、漂移 ${s.responses.drift}`)
console.log(`判红分布：${JSON.stringify(byRule)}`)
const kinds = new Set(summary.problems.map((p) => p.rule))
console.log(`问题总数 ${summary.problems.length}；规则种别 ${[...kinds].join(', ')}`)
for (const rule of ['RESPONSE_FIELD_MISSING_IN_BACKEND', 'RESPONSE_FIELD_NOT_IN_CONTRACT', 'BODY_FIELD_MISSING_IN_BACKEND', 'TENANT_ID_WIRE_TYPE']) {
  const sample = summary.problems.find((p) => p.rule === rule)
  if (sample) console.log(`  例(${rule})：${sample.detail.slice(0, 150)}`)
}

// 关键分账：这些判红到底在 src/main（真交付面）还是 src/test（测试码不该进门禁）
const inTest = summary.problems.filter((p) => /src[\\/]test[\\/]/.test(p.detail))
console.log(`按位置分账：src/test ${inTest.length} 条 / src/main ${summary.problems.length - inTest.length} 条`)
for (const p of summary.problems.filter((x) => !/src[\\/]test[\\/]/.test(x.detail)).slice(0, 6)) {
  console.log(`  main(${p.rule})：${p.detail.slice(0, 150)}`)
}
// 宽根之后新被判账的 E 条目（本轮最想要的收益）
const stillOpen = s.responses.notJudged ?? []
console.log(`宽根后 E 仍未判分 ${stillOpen.length} 条：${stillOpen.map((x) => x.split(' —— ')[0]).join(', ')}`)
