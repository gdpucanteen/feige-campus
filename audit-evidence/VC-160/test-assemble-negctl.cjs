/* global process, require, __dirname */
/* eslint-disable no-console -- 负向控制的产出就是那张 ✔/✘ 表 */
// assemble-mutation-check.cjs 的负向控制：证明这几种"糊弄"会被它拦住，而不是它永远绿。
// 做法：把装配脚本原样复制到临时目录再跑 ⇒ 它的产物写在临时目录，真证据一个字节都不动。
const fs = require('fs')
const os = require('os')
const path = require('path')
const { spawnSync } = require('child_process')

const SRC = path.join(__dirname, 'assemble-mutation-check.cjs')
const HARNESS = path.join(__dirname, 'mutate-VC-160.mjs')
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'vc160-assemble-neg-'))
fs.copyFileSync(SRC, path.join(dir, 'assemble-mutation-check.cjs'))
// 装配脚本现在**从探针现派生期望集** ⇒ 临时目录里没有那份探针，它连自己的分母都无从算起。
// 这条复制也是 N10 能动刀子的前提（把 M70 改成 M700 ⇒ 编号不连续的守卫必须响）。
fs.copyFileSync(HARNESS, path.join(dir, 'mutate-VC-160.mjs'))

// 注意：node 内部的 '/tmp/…' 会解析成 C:\tmp，而 git-bash 的 /tmp 是 %TEMP% ⇒ 一律走 os.tmpdir()
// 批次文件：argv 给了就用 argv，否则把 %TEMP% 里的 hb<数字>.txt 全收（上一版写死 6 个文件名，
// 而批次个数随分母长；写死的那版在下一轮一开始就会以"读不到文件"的形式自毁）。
const fromArgv = process.argv.slice(2)
const names = fromArgv.length > 0
  ? fromArgv
  : fs.readdirSync(os.tmpdir()).filter((n) => /^hb\d+\.txt$/.test(n))
    .sort((a, b) => Number(a.slice(2, -4)) - Number(b.slice(2, -4))).map((n) => path.join(os.tmpdir(), n))
if (names.length < 2) throw new Error(`批次文件只有 ${names.length} 个（要求 ≥2，N9 的跨批重复要有两批才造得出来）⇒ 控制用例无意义`)
const B = names.map((n) => fs.readFileSync(path.isAbsolute(n) ? n : path.join(os.tmpdir(), n), 'utf8'))
if (B.some((t) => !t.trim())) throw new Error('批次文件读不到 ⇒ 控制用例无意义')

/** 探针里现有的变异编号（与装配脚本同一口径现派生，不抄 M50 这个旧数）。 */
const MUTANT_NUMS = [...new Set([...fs.readFileSync(HARNESS, 'utf8').replace(/\r\n/g, '\n')
  .matchAll(/^ {4}id: '(M\d+)-/gm)].map((m) => Number(m[1].slice(1))))].sort((a, b) => a - b)
const LAST_M = MUTANT_NUMS[MUTANT_NUMS.length - 1]
if (MUTANT_NUMS.length < 50) throw new Error(`探针里只读到 ${MUTANT_NUMS.length} 条变异编号 ⇒ 派生口径不对，用例失去意义`)

// 默认 glob 的 `%TEMP%/hb*.txt` 会连上一轮的批次一起收（本轮就被坑过一次：它在 N4 里以
// "M87 不在最后一批" 的形式炸，那句话读起来像用例坏了，其实是用例喂了旧读数）。
if (fromArgv.length === 0) {
  const stale = B.filter((t) => Number((t.match(/全量 (\d+) 条/) ?? [])[1]) !== MUTANT_NUMS.length)
  if (stale.length) {
    throw new Error(`默认 glob 收来的 ${B.length} 份批次里有 ${stale.length} 份不是本轮探针的读数（探针现在 ${MUTANT_NUMS.length} 条）`
      + ' ⇒ 把本轮批次文件按名字传进 argv，别信 %TEMP% 里的旧 hb*.txt')
  }
}


const write = (name, text, derivedFrom) => {
  // 负向控制自己的"变异"必须先证明自己真的改到了字节 —— 否则它会以"判据没拦住"的形式骗人
  if (derivedFrom !== undefined && text === derivedFrom) throw new Error(`用例 ${name} 的输入没被改掉（空变异）`)
  const p = path.join(dir, name)
  fs.writeFileSync(p, text, 'utf8')
  return p
}
const plain = () => B.map((t, i) => write(`b${i}.txt`, t))
// 取某一批里任意一条变异正文行（不写死 id：批次内容换了用例不该跟着坏）
const pickMutant = (text) => {
  const line = text.split('\n').find((l) => /^✔ M\d+-/.test(l))
  if (!line) throw new Error('该批里找不到 ✔ M<数字>- 行 ⇒ 用例前提变了')
  return line
}

const cases = [
  {
    name: 'N1-未达期望的项混进批次',
    needle: '有未达期望的项',
    args: () => { const p = plain(); p[0] = write('x0.txt', B[0].replace(/^✔ M1-/m, '✘ M1-'), B[0]); return p },
  },
  {
    name: 'N2-批次没跑到收尾（缺分母行）',
    needle: '没有分母行',
    args: () => { const p = plain(); p[1] = write('x1.txt', B[1].split('\n').filter((l) => !l.startsWith('[mutate] 分母：')).join('\n'), B[1]); return p },
  },
  {
    name: 'N3-分母行写着"未达期望 1 项"',
    needle: '未达期望 0 项',
    args: () => { const p = plain(); p[2] = write('x2.txt', B[2].replace('未达期望 0 项', '未达期望 1 项'), B[2]); return p },
  },
  {
    name: `N4-并集缺 M${LAST_M}（拿分批冒充全量）`,
    needle: '缺逐项打印行',
    args: () => {
      const last = B.length - 1
      // ✔ 行后面跟着的是"该趟 selftest 报的 ✘ 样本行"（检测到变异才会打印），条数随样本而变 ⇒ 用 `*`
      const re = new RegExp(`^✔ M${LAST_M}-[^\\n]*(?:\\n {6}✘ [^\\n]*)*`, 'm')
      if (!re.test(B[last])) throw new Error(`M${LAST_M} 不在最后一批里 ⇒ 分批边界变了，N4 无从下手`)
      const p = plain()
      p[last] = write(`x${last}.txt`, B[last].replace(re, ''), B[last])
      return p
    },
  },
  {
    name: `N5-冒出期望集外的判据 id（M${LAST_M + 1}）`,
    needle: '不在期望集里',
    args: () => { const p = plain(); p[3] = write('x3.txt', `${B[3]}\n✔ M${LAST_M + 1}-not-in-expected-set｜假造\n`, B[3]); return p },
  },
  {
    name: 'N6-同一枚 id 在一批里出现两次',
    needle: '批内有重复 id',
    // 复制该批**自己已有**的那一行（第一版拿别的批的 id 来"造重复"，跨批了当然抓不到）
    args: () => {
      const line = pickMutant(B[3])
      const p = plain(); p[3] = write('x3.txt', `${B[3]}\n${line}｜重复\n`, B[3]); return p
    },
  },
  {
    name: 'N9-同一枚 id 跨两批各留一份正文',
    needle: '同一枚判据在多批里',
    args: () => {
      const line = pickMutant(B[3])
      const p = plain(); p[4] = write('x4.txt', `${B[4]}\n${line}\n`, B[4]); return p
    },
  },
  {
    // 装配量具自己那条"批次分母对不上"的守卫也要有反向对照：把某一批的"全量 N 条"改回上一轮的数，
    // 它必须拒绝 —— 否则 %TEMP% 里残留的旧批次能冒充本轮。
    name: `N11-批次写着上一轮的分母（"全量 ${MUTANT_NUMS.length} 条" 改成 ${MUTANT_NUMS.length - 1}）`,
    needle: '上一轮的读数',
    args: () => {
      const p = plain()
      p[1] = write('stale.txt', B[1].replace(new RegExp(`全量 ${MUTANT_NUMS.length} 条`), `全量 ${MUTANT_NUMS.length - 1} 条`), B[1])
      return p
    },
  },
  {
    name: `N7---full 指的文件里没有"分母：${MUTANT_NUMS.length + 2} 项"`,
    needle: '它不是一趟全量',
    args: () => [...plain(), '--full=' + write('notfull.txt', B[0], B[0] + 'x')],
  },
  {
    name: `N8-正向对照：真 ${B.length} 批（不带 --full）必须装配成功`,
    needle: '',
    expectOk: true,
    args: () => plain(),
  },
  {
    // 期望集现在**从探针现派生**，所以派生本身也要有反向对照：编号断一节 ⇒ 必须停，
    // 否则"少一条变异"会被读成"分母本来就少一项"。
    name: `N10-探针编号不连续（把 M${LAST_M} 改成 M${LAST_M}0）`,
    needle: '变异编号不连续',
    args: () => {
      const hp = path.join(dir, 'mutate-VC-160.mjs')
      const src = fs.readFileSync(hp, 'utf8')
      write('mutate-VC-160.mjs', src.replace(new RegExp(`id: 'M${LAST_M}-`, 'g'), `id: 'M${LAST_M}0-`), src)
      return plain()
    },
    after: () => fs.copyFileSync(HARNESS, path.join(dir, 'mutate-VC-160.mjs')),
  },
]

let bad = 0
for (const c of cases) {
  const r = spawnSync(process.execPath, [path.join(dir, 'assemble-mutation-check.cjs'), ...c.args()], { encoding: 'utf8' })
  if (c.after) c.after()
  const msg = (r.stderr || '') + (r.stdout || '')
  const refused = c.expectOk ? r.status === 0 : r.status !== 0 && msg.includes(c.needle)
  if (!refused) bad++
  console.log(`${refused ? '✔' : '✘'} ${c.name}｜exit=${r.status}｜${refused ? (c.expectOk ? '如期装配成功' : `如期抛错：${c.needle}`) : '没拦住 ⇒ 输出：' + msg.slice(0, 160)}`)
}
console.log(`[negctl] ${cases.length} 条控制｜未拦住 ${bad} 条`)
fs.rmSync(dir, { recursive: true, force: true })
process.exit(bad === 0 ? 0 : 1)
