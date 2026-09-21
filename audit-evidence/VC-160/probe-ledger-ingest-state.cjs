/* global process, require, console */
/* eslint-disable no-console -- 只读探针：给 L1 的入账摘要现量分母 */
/**
 * 台账入账状态复核（只读）。
 * 为什么不用 ledger-edit.mjs --verify-only 的读数直接抄进摘要：那张表 8 个会话都在写，
 * 摘要落笔到 L1 落笔之间必然漂移（NEW-182 那课）。所以这里把"怎么数"钉成脚本，
 * L1 跑一遍就能拿到同一口径的当前值。
 */
const { execFileSync } = require('child_process')
const path = require('path')

const REPO = path.resolve(process.argv[2] || '.')
const DOC = 'docs/最高质量修复执行文档-2026-09-18.md'
const REF = process.argv[3] || 'HEAD'

// 从 git 取，而不是读工作副本：工作副本可能正被别人改到一半。
const text = execFileSync('git', ['-C', REPO, 'show', `${REF}:${DOC}`], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 }).replace(/\r\n/g, '\n')
const lines = text.split('\n')

function section(title) {
  const start = lines.findIndex((l) => l.startsWith(title))
  if (start < 0) return { start: -1, rows: [] }
  let end = start + 1
  while (end < lines.length && !/^#{1,4} /.test(lines[end])) end += 1
  return { start: start + 1, end, rows: lines.slice(start, end).filter((l) => /^\|\s*\*{0,2}(NEW|VC|TD|LEG|S)-/.test(l)) }
}

const d1 = section('### 附录 D-1')
const d2 = section('### 附录 D-2')
// D-1 的"行数"有两种数法：按卡号前缀（我这里的 rows）与按九格表体（ledger-edit.mjs --verify-only 的口径，83）。
// 两种都给，别让人以为它们在数同一件事 —— §2.2 E-2 记录的就是"同一张表五套数字"。
const nineCells = (sec) => lines.slice(sec.start - 1, sec.end).filter((l) => /^\|/.test(l) && l.split('|').length === 11).length
const keys = (sec) => sec.rows.map((l) => /^\|\s*\*{0,2}([A-Za-z]+-[0-9+\/~, ]+)/.exec(l)?.[1]?.trim()).filter(Boolean)
const d2Keys = keys(d2)

// L7 本轮交出去的三张卡 + 号段映射后的 NEW 号，两边都查。
const L7 = ['VC-160', 'VC-161', 'VC-162', 'VC-163', 'VC-164', 'VC-165', 'VC-166', 'VC-167', 'VC-168', 'VC-169']
const mapped = L7.map((k) => k.replace('VC-', 'NEW-'))
const inLedger = [...L7, ...mapped].filter((k) => text.includes(k))

// 号段空闲度：整仓文本里出现过的 NEW-1xx / NEW-18x / NEW-19x
const used = new Set([...text.matchAll(/NEW-(\d{2,3})\b/g)].map((m) => Number(m[1])))
const freeIn = (from, to) => {
  const taken = []
  for (let n = from; n <= to; n += 1) if (used.has(n)) taken.push(n)
  return taken
}

console.log(`台账：${REPO} @${REF} :: ${DOC}（${lines.length} 行）`)
console.log(`D-1 小节 @${d1.start}..${d1.end}：九格表体 ${nineCells(d1)} 行（含表头）、按卡号前缀可解析 ${d1.rows.length} 行；D-2 @${d2.start}..${d2.end}：四格口径可解析 ${d2Keys.length} 行`)
console.log('  ↑ 与 `node docs/evidence/P2-57/ledger-edit.mjs --verify-only` 的"D-1 83｜D-2 98"是两个口径：那条数九格/四格表体，这里数带卡号前缀的行。摘要里引用时说明是哪个口径。')
console.log(`L7 号段在台账里出现过的：${inLedger.length ? inLedger.join(' ') : '（一个都没有）'}`)
console.log(`D-2 末尾 6 个卡号：${d2Keys.slice(-6).join(' ')}`)
console.log(`NEW-160~169 已占：[${freeIn(160, 169).join(',')}]｜NEW-184~199 已占：[${freeIn(184, 199).join(',')}]`)
console.log(`D-2 里"负责人/来源"提到 L7 的行：${d2.rows.filter((l) => /\bL7\b/.test(l)).length}｜D-1 里：${d1.rows.filter((l) => /\bL7\b/.test(l)).length}`)
