/* 把 §77 的正文重挂到 HEAD 版台账上：工作区那份在 W7 的 R14 那一行上是旧的，
   直接 add 会把他们刚提交的那一行回退掉（共享追加文件的典型自伤形状）。 */
const { execFileSync } = require('node:child_process')
const { readFileSync, writeFileSync } = require('node:fs')

const LEDGER = 'docs/architecture-v2/HANDOFF-2026-09-19.md'
const HEAD = execFileSync('git', ['show', `HEAD:${LEDGER}`], { encoding: 'utf8', maxBuffer: 1 << 26 })
const WORK = readFileSync(LEDGER, 'utf8')

const start = WORK.indexOf('\n### §77——')
if (start < 0) throw new Error('工作区台账里找不到 §77 —— 中止，不做任何写入')
if (HEAD.includes('### §77')) throw new Error('HEAD 里已经有 §77 了：那不是我这份正文，先看清来源再动')
const mine = WORK.slice(start)
if (HEAD.slice(-1) !== '\n') throw new Error(`HEAD 版台账结尾不是换行（${JSON.stringify(HEAD.slice(-4))}）`)

const rebuilt = HEAD + mine.replace(/^\n/, '')
writeFileSync(LEDGER, rebuilt)

const lines = rebuilt.split('\n')
const at = lines.findIndex((l) => l.startsWith('### §77'))
console.log(`[重建] HEAD ${HEAD.split('\n').length} 行 + 我的正文 ${mine.split('\n').length - 1} 行 ⇒ ${lines.length} 行`)
console.log(`[重建] §77 起于第 ${at + 1} 行；小节 ${lines.filter((l) => /^#### 77\./.test(l)).length} 个`)
const diff = execFileSync('git', ['diff', '--numstat', '--', LEDGER], { encoding: 'utf8' }).trim()
console.log(`[对账] git diff --numstat：${diff || '(无差异)'}`)
const minus = execFileSync('git', ['diff', '-U0', '--', LEDGER], { encoding: 'utf8' })
  .split('\n').filter((l) => l.startsWith('-') && !l.startsWith('---')).length
console.log(`[对账] 删除行数 ${minus}（必须是 0：这一笔只许追加）`)
console.log(`[对账] W7 那一行现在与 HEAD 一致：${
  execFileSync('git', ['diff', '--', LEDGER], { encoding: 'utf8', maxBuffer: 1 << 26 })
    .includes('feige_v2_dlq_open_count') ? '否——停，别提交' : '是'}`)
