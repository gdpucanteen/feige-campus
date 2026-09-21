/* global process, require */
/* eslint-disable no-console -- 一次性改稿脚本：把第五次合并的 4 处冲突按"两侧都留"落回去
 */
/**
 * 第五次并入主树（`d4df1f07`，L8 在 `scripts/v2/check-contract-sync.mjs` 里加了整段 G 判据）。
 * 四处冲突，解法各自都能追溯到一件事；任一断言不成立就整个不写文件 —— 两侧都是整块时，
 * 手工解最容易犯的错是"留下我以为的那一版"而说不出丢了哪几行。
 */
const fs = require('fs')
const path = require('path')

const F = path.resolve(process.cwd(), 'scripts/v2/check-contract-sync.mjs')
const text = fs.readFileSync(F, 'utf8')
const eol = text.includes('\r\n') ? '\r\n' : '\n'
const RE = /<<<<<<< HEAD\r?\n([\s\S]*?)=======\r?\n([\s\S]*?)>>>>>>> codex\/v2-foundation\r?\n?/g
const blocks = [...text.matchAll(RE)]
if (blocks.length !== 4) { console.error(`✘ 冲突块 ${blocks.length} 处（预期 4）⇒ 不动文件`); process.exit(1) }

function need(cond, why) { if (!cond) { console.error(`✘ ${why} ⇒ 不动文件`); process.exit(1) } }
const L = (s) => s.split(/\r?\n/)

// ---- ① 用法行：两侧都留（我的两种自证拼法 + 他们的两个新 flag） ----
const b0o = L(blocks[0][1]); const b0t = L(blocks[0][2])
need(b0o[0].includes('--selftest') && b0o[1].includes('--self-test'), '①我侧不是那三行用法')
need(b0t[0].includes('--list-query') && b0t[1].includes('--probe-nonadmin'), '①对方侧不是 G 的两个 flag')
const R0 = [...b0o, ...b0t].join(eol) + eol

// ---- ② F 段收尾 + 对方整段 G 函数：地板取两侧并集（四条清单），返回同时带 coverageFloor 与 derivedEnumParams ----
const b1o = L(blocks[1][1]); const b1t = L(blocks[1][2])
need(b1o[5].startsWith('  const coverageFloor = ') && b1o[5].includes('ADMIN_PARAM_SUBSET_PAIRS'), '②我侧地板行不在第 5 行')
need(b1t[1].includes('floor = ') && b1t[1].includes('ADMIN_ENUM_PARAM_PAIRS'), '②对方侧地板行不认识了')
need(b1o[10].trimStart().startsWith('return {') && b1o[10].includes('coverageFloor'), '②我侧 return 行不认识了')
need(b1t[7].includes('derivedEnumParams'), '②对方 return 的第二行（derivedEnumParams）不在第 7 行')
need(b1t[8] === '}', '②对方函数收尾的 } 不在第 8 行')
const floorLine = '  const coverageFloor = ADMIN_DOMAIN_PAIRS.length + ADMIN_PARAM_PAIRS.length'
  + ' + ADMIN_PARAM_SUBSET_PAIRS.length + ADMIN_ENUM_PARAM_PAIRS.length'
const msgLine = '      `F 段对账从 ${coverageFloor} 降到 ${compared}：值域链路上有人改了名或删了数组'
  + '（含子集路由与"契约参数"那两段）`)'
const returnLine = '  return { problems, compared, coverageFloor, derivedParams: derivedParamPaths.length,'
  + ' derivedEnums: derivedStateEnums.length,'
const comment = ['  // 分母：四条清单都要逐条对上，少一条就是改名/删条目级别的事故。',
  '  // 两侧各补过一格：我这边把子集路由（ADMIN_PARAM_SUBSET_PAIRS）算进来（实测见 `f-floor-before-after.txt`：',
  '  //   旧地板只算两条清单，掏空子集那段循环体，门禁在现网代码上仍 exit=0 且自称"15/15 项对账"），',
  '  //   对方那侧加了"契约参数"（ADMIN_ENUM_PARAM_PAIRS）。取并集而不是各留一边：地板少算哪一段，那一段',
  '  //   就能被整段掏空而不响 —— 清单缩小不该由地板管（地板跟着缩），地板管的正是"清单没短、却没比那么多"。']
const R1 = [...comment, floorLine, '  if (compared < coverageFloor) {',
  "    fail(problems, 'STATE_DOMAIN_COVERAGE_REGRESSION',", msgLine, '  }', returnLine,
  b1t[7], ...b1t.slice(8)].join(eol) + eol

// ---- ③ G 段的调用必须在 verdict 三态之前：否则 G 的 problems 进不了三态判定 ----
const b2o = L(blocks[2][1]); const b2t = L(blocks[2][2])
need(b2o.some((l) => l.includes('const verdict =')) && b2o.some((l) => l.includes('const skipped = []')), '③我侧缺 verdict/skipped')
need(b2t.some((l) => l.includes('checkAdminQueryParams(doc')) && b2t.some((l) => l.includes('queries.problems')), '③对方侧缺 G 段调用')
const R2 = [...b2t, '', ...b2o].join(eol) + eol

// ---- ④ 收尾那行人读的话：机制取对方（say()：--json 下走 stderr），内容取我方（verdict 三态 + 未对账段点名 + B2 口径） ----
const b3o = L(blocks[3][1]); const b3t = L(blocks[3][2])
need(b3o.some((l) => l.includes('if (!asJson)')) && b3o.some((l) => l.includes('verdict === ')), '④我侧缺 asJson 守卫或 verdict')
need(b3o.some((l) => l.includes('未对账段')), '④我侧缺 skipped 点名')
need(b3t.some((l) => l.includes('say(`[check-contract-sync] 通过')), '④对方侧不是 say() 那两行')
const R3 = ['  // 机制取对方（say()：`--json` 下走 stderr，stdout 保持纯 JSON —— 与我这边的 `!asJson` 守卫是同一件事），',
  '  // 内容取我方（结论词跟 verdict、带 shape 与未对账段点名），并把对方那句"为什么 SKIP"并进来。',
  "  const b2 = backend.status === 'OK'",
  '    ? `B2 无处理器 ${unbacked.length} 条（上限 ${BACKEND_MISSING_MAXIMUM}）`',
  '    : `B2 后端存在性本轮未对账（${backend.reason || backend.status}），**不得计为通过**`',
  '  say(`[check-contract-sync] ${verdict === \'PASS\' ? \'通过\' : \'通过但有段未对账\'}：A 侧无断链，未登记差异 0；backend=${backend.status} shape=${shape.status}、${b2}` +',
  '      (skipped.length > 0 ? ` ⚠️ 未对账段：${skipped.join(\'、\')}` : \'\')',
  '      + (queries.skipped ? `；G 查询参数未对账（${queries.reason || \'SKIP\'})）` : \'\'))',
  ''].join(eol)

let out = text
const resolved = [R0, R1, R2, R3]
// 从后往前替换，避免下标漂移
for (let i = blocks.length - 1; i >= 0; i -= 1) {
  out = `${out.slice(0, blocks[i].index)}${resolved[i]}${out.slice(blocks[i].index + blocks[i][0].length)}`
}
if (/<<<<<<<|=======|>>>>>>>/.test(out.replace(/\/\*+\s*\n/g, ''))) {
  const left = (out.match(/^<<<<<<<|^>>>>>>>/gm) ?? []).length
  need(left === 0, `还残留 ${left} 个冲突标记`)
}
fs.writeFileSync(F, out)
console.log(`✔ 4 处冲突按"两侧都留 + 各自理由"落回（eol=${eol === '\r\n' ? 'CRLF' : 'LF'}）`)
