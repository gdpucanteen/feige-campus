/* global process, require, __dirname */
/* eslint-disable no-console -- 负对照脚本：产出就是判定
 */
/**
 * `check-md-tables.cjs` 的三条负向控制 —— 证明这把它自己的尺子有牙。
 * 全程只动临时副本，不碰仓库里的 md。
 */
const fs = require('fs')
const path = require('path')
const { spawnSync } = require('node:child_process')

const DIR = __dirname
const TOOL = path.join(DIR, 'check-md-tables.cjs')
if (!fs.existsSync(TOOL)) {
  console.error(`[md-neg] 失败：量具本体 ${TOOL} 读不到`)
  process.exit(2)
}
const SRC = path.join(DIR, 'exceptions.md')
const SRC_FENCED = path.join(DIR, 'handoff-L6-L8.md')
const TMP = fs.mkdtempSync(path.join(process.env.TEMP || '/tmp', 'vc160-mdneg-'))
const cases = [
  {
    id: 'N1-bare-pipe-in-cell',
    what: '在某单元格里塞一根裸竖线 ⇒ 该行必须被点名（格数被撑成 8）',
    edit: (lines) => {
      const i = lines.findIndex((l) => /^\| 7 \| /.test(l))
      lines[i] = lines[i].replace('本轮从"推论"升成"实测"', '本轮从"推论"升成"实测" | 这根竖线是多余的')
      return { lines, touched: i >= 0 }
    },
  },
  {
    id: 'N2-escaped-pipe-still-legal',
    // 这条是**肯定性**断言：转义写法不能被误判成坏行，否则所有人会把合法写法也改掉
    what: '把某格里的内容改成带 `\\|` 的合法写法 ⇒ 必须仍然判干净',
    edit: (lines) => {
      const i = lines.findIndex((l) => /^\| 7 \| /.test(l))
      lines[i] = lines[i].replace('结构性必红', '结构性必红（写法示例：`a\\|b`）')
      return { lines, touched: i >= 0 }
    },
    expectClean: true,
  },
  {
    id: 'N3-unbalanced-fence',
    what: '删掉一个围栏收尾 ⇒ 该文件的围栏奇偶必须报红（否则扫描面哑掉也能报绿）',
    src: SRC_FENCED,
    edit: (lines) => {
      const first = lines.findIndex((l) => /^\s*```/.test(l))
      const second = lines.findIndex((l, i) => i > first && /^\s*```/.test(l))
      if (first < 0 || second < 0) return { lines, touched: false }
      lines.splice(second, 1)
      return { lines, touched: true }
    },
  },
]

const results = []
try {
  for (const c of cases) {
    const source = c.src ?? SRC
    const base = fs.readFileSync(source, 'utf8').replace(/\r\n/g, '\n').split('\n')
    const { lines, touched } = c.edit(base)
    if (!touched) {
      results.push({ id: c.id, ok: false, detail: '负向控制本身失效：这一刀没改动任何东西' })
      console.log(`✘ ${c.id}｜${c.what}\n      刀没落在文件上 ⇒ 不许算通过`)
      continue
    }
    const f = path.join(TMP, `${c.id}.md`)
    fs.writeFileSync(f, lines.join('\n'))
    const res = spawnSync(process.execPath, [TOOL, f], { encoding: 'utf8' })
    const out = `${res.stdout ?? ''}${res.stderr ?? ''}`.trim().split('\n').at(-1) ?? ''
    const named = /格数不符的行 [1-9]/.test(out) || /围栏标记/.test(out)
    const ok = c.expectClean ? !named : named
    results.push({ id: c.id, ok, detail: out })
    console.log(`${ok ? '✔' : '✘'} ${c.id}｜${c.what}\n      ${out}`)
  }
} finally {
  fs.rmSync(TMP, { recursive: true, force: true })
}
const bad = results.filter((r) => !r.ok).length
console.log(`\n[md-neg] 分母：${results.length} 条负向控制｜未达期望 ${bad} 条`)
process.exit(bad === 0 ? 0 : 1)
