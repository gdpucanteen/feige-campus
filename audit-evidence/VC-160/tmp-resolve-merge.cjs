/* global process, require */
/* eslint-disable no-console -- 一次性解冲突脚本：打印解法
 */
/**
 * 第二次落在 L7 写域里的合并冲突（`scripts/v2/check-contract-sync.mjs`，2 处）。
 * 两侧都要留：
 *   冲突 1：我这侧是 verdict 三态 + skippedSegments，对方那侧是新加的 F 段（管理端筛选值域对账）。
 *           ⇒ F 段必须在 verdict **之前**跑，否则 F 的 problems 进不了三态判定。
 *   冲突 2：我这侧是 C/D/E 的"状态词跟命中数挂钩 + 分母 + 逐条点名"，对方那侧是旧版 D/E 两行 + F 打印行。
 *           ⇒ 取我这侧（信息是我这侧的超集：同一行里带 checked/total、记录数、handler 数、未判分点名），
 *             再把对方的 F 打印行原样接上。
 * 每条替换都断言"标记块必须存在且唯一"，不匹配就不写文件。
 */
const fs = require('fs')
const path = require('path')

const F = path.resolve(process.cwd(), 'scripts/v2/check-contract-sync.mjs')
const raw = fs.readFileSync(F, 'utf8')
const eol = raw.includes('\r\n') ? '\r\n' : '\n'
const lines = raw.split(eol)
const markers = lines.map((l, i) => (/^<<<<<<< /.test(l) ? i : -1)).filter((i) => i >= 0)
if (markers.length !== 2) {
  console.error(`期望 2 处冲突，实得 ${markers.length} ⇒ 不动文件`)
  process.exit(1)
}

function hunk(start) {
  const sep = lines.findIndex((l, i) => i > start && /^=======$/.test(l))
  const end = lines.findIndex((l, i) => i > sep && /^>>>>>>> /.test(l))
  if (sep < 0 || end < 0) throw new Error(`冲突块 ${start} 结构不完整`)
  return { ours: lines.slice(start + 1, sep), theirs: lines.slice(sep + 1, end), end }
}

const h1 = hunk(markers[0])
const h2 = hunk(markers[1])
const hasVerdict = h1.ours.some((l) => /const verdict = /.test(l))
const hasF = h1.theirs.some((l) => /checkAdminStateDomains\(doc\)/.test(l))
const cdeMine = h2.ours.some((l) => /C 线格式：/.test(l)) && h2.ours.some((l) => /E 响应体字段：/.test(l))
// 对方那侧要丢掉的是"旧版 D/E 两行"（我这侧的同名行是它们的超集），剩下的整段都归 F。
const staleDE = h2.theirs.filter((l) => /console\.log\(\`\[check-contract-sync\] [DE] /.test(l))
const fPrintTheirs = h2.theirs.filter((l) => !/console\.log\(\`\[check-contract-sync\] [DE] /.test(l))
if (!hasVerdict || !hasF || !cdeMine || staleDE.length !== 2 || fPrintTheirs.length !== 3) {
  console.error(`判据不成立：verdict=${hasVerdict} F段=${hasF} CDE=${cdeMine} 旧D/E行=${staleDE.length} F打印行数=${fPrintTheirs.length} ⇒ 不动文件`)
  process.exit(1)
}
// 从后往前替换，避免下标漂移
const merged2 = [...h2.ours, ...fPrintTheirs]
lines.splice(markers[1], h2.end - markers[1] + 1, ...merged2)
const merged1 = [...h1.theirs, '', ...h1.ours]
lines.splice(markers[0], h1.end - markers[0] + 1, ...merged1)
fs.writeFileSync(F, lines.join(eol))
const after = fs.readFileSync(F, 'utf8')
console.log(`解完 2 处：残留冲突标记 ${(after.match(/^(<<<<<<<|=======$|>>>>>>>)/gm) || []).length} 个｜行数 ${after.split(eol).length}`)
console.log(`verdict 在 F 段之后：${after.indexOf('checkAdminStateDomains(doc)') < after.indexOf('const verdict =') ? '是' : '否（错，F 的问题进不了三态）'}`)
process.exit(after.includes('<<<<<<<') || after.includes('>>>>>>>') ? 1 : 0)
