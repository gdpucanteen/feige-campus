/* global process, require, __dirname */
/* eslint-disable no-console -- 证据探针：只打印负向控制结果 */
/**
 * 坐标复核器自己的两条负向控制。
 *
 * 为什么要单独一份：§十五 把"钉行号"拆成两类（L7 自己写的文件不钉号、别人写的照旧钉），
 * 这个改动的**风险方向**是"顺手把判据也关了" —— 不钉号之后，锚点消失还抓不抓得到？钉号那一类
 * 还能不能抓到行号漂移？两条各造一次故意坏掉，看到它红才算这条改动没把牙拔了。
 * 全程只动临时副本，不碰仓库里的探针。
 */
const { execFileSync } = require('node:child_process')
const fs = require('fs')
const path = require('path')

const REPO = path.resolve(process.argv[2] || path.join(__dirname, '..', '..'))
const PROBE = path.join(REPO, 'audit-evidence/VC-160/probe-handoff-coordinates.cjs')
if (!fs.existsSync(PROBE)) {
  console.error(`[probe-guards] 失败：${PROBE} 读不到 —— 这把负向控制量的是坐标复核器本体，请指到 campus 工作树`)
  process.exit(2)
}
const src = fs.readFileSync(PROBE, 'utf8')
const TMP = path.join(fs.mkdtempSync(path.join(process.env.TEMP || process.env.TMP || REPO, 'vc160-nc-')), 'probe-mutated.cjs')

const cases = [
  {
    id: 'NC1-pinned-line-drift-still-bites',
    what: '把 PasswordChangeResult 的钉死行号 636 改成 700 ⇒ 汇总里"行号已挪"必须 +1',
    edit: (s) => s.replace("IdentityApplicationService.java', 636,", "IdentityApplicationService.java', 700,"),
    expect: (line, code) => /行号已挪 1/.test(line) && code === 0,
  },
  {
    id: 'NC2-unpinned-anchor-loss-still-fatal',
    what: '把 C 段口径注释的锚点原文换成不存在的串 ⇒ "不存在"必须 +1 且 exit 1（不钉号≠不判消失）',
    edit: (s) => s.replace("'视图记录里出现'", "'这条注释被谁改掉了'"),
    expect: (line, code) => /不存在 1/.test(line) && code === 1,
  },
  {
    id: 'NC3-ambiguity-still-fatal',
    what: '把 tianque 的 needle 退回成裸路由名 ⇒ 命中两张表，"锚点不唯一"必须 +1 且 exit 1',
    edit: (s) => s.replace("'供应商回调：只能由天阙调用，前端不得调用'", "'/api/v2/callbacks/tianque/pay'"),
    expect: (line, code) => /锚点不唯一 1/.test(line) && code === 1,
  },
]

const results = []
try {
  for (const c of cases) {
    const next = c.edit(src)
    if (next === src) {
      results.push({ id: c.id, ok: false, detail: '负向控制本身失效：这一刀没改动任何东西' })
      console.log(`✘ ${c.id}｜${c.what}\n      探针失效：改动为空 ⇒ 锚点早已腐烂，不许算通过`)
      continue
    }
    fs.writeFileSync(TMP, next)
    let out = ''
    let code = 0
    try {
      out = execFileSync(process.execPath, [TMP, REPO], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] })
    } catch (e) {
      out = `${e.stdout ?? ''}${e.stderr ?? ''}`
      code = e.status ?? -1
    }
    const summary = out.split('\n').find((l) => l.startsWith('复核')) ?? '（没有汇总行 ⇒ 探针崩了）'
    const ok = c.expect(summary, code)
    results.push({ id: c.id, ok, detail: `${summary}｜exit=${code}` })
    console.log(`${ok ? '✔' : '✘'} ${c.id}｜${c.what}\n      ${summary}｜exit=${code}`)
  }
} finally {
  fs.rmSync(path.dirname(TMP), { recursive: true, force: true })
}
const bad = results.filter((r) => !r.ok).length
console.log(`\n[probe-guards] 分母：${results.length} 条负向控制｜未达期望 ${bad} 条`)
process.exit(bad === 0 ? 0 : 1)
