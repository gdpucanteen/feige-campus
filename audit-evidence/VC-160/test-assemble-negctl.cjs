/* global process, require, __dirname */
/* eslint-disable no-console -- 负向控制的产出就是那张 ✔/✘ 表 */
// assemble-mutation-check.cjs 的负向控制：证明这几种"糊弄"会被它拦住，而不是它永远绿。
// 做法：把装配脚本原样复制到临时目录再跑 ⇒ 它的产物写在临时目录，真证据一个字节都不动。
const fs = require('fs')
const os = require('os')
const path = require('path')
const { spawnSync } = require('child_process')

const SRC = path.join(__dirname, 'assemble-mutation-check.cjs')
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'vc160-assemble-neg-'))
fs.copyFileSync(SRC, path.join(dir, 'assemble-mutation-check.cjs'))

// 注意：node 内部的 '/tmp/…' 会解析成 C:\tmp，而 git-bash 的 /tmp 是 %TEMP% ⇒ 一律走 os.tmpdir()
const real = (n) => fs.readFileSync(path.join(os.tmpdir(), n), 'utf8')
const B = [1, 2, 3, 4, 5, 6].map((i) => real(`hb${i}.txt`))
if (B.some((t) => !t.trim())) throw new Error('批次文件读不到 ⇒ 控制用例无意义')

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
    name: 'N4-并集缺 M50（拿分批冒充全量）',
    needle: '缺逐项打印行',
    args: () => { const p = plain(); p[5] = write('x5.txt', B[5].replace(/^✔ M50-[^\n]*(?:\n {6}✘ [^\n]*){1,2}/gm, ''), B[5]); return p },
  },
  {
    name: 'N5-冒出期望集外的判据 id',
    needle: '不在期望集里',
    args: () => { const p = plain(); p[3] = write('x3.txt', `${B[3]}\n✔ M51-not-in-expected-set｜假造\n`, B[3]); return p },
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
    name: 'N7---full 指的文件里没有"分母：52 项"',
    needle: '它不是一趟全量',
    args: () => [...plain(), '--full=' + write('notfull.txt', B[0], B[0] + 'x')],
  },
  {
    name: 'N8-正向对照：真六批（不带 --full）必须装配成功',
    needle: '',
    expectOk: true,
    args: () => plain(),
  },
]

let bad = 0
for (const c of cases) {
  const r = spawnSync(process.execPath, [path.join(dir, 'assemble-mutation-check.cjs'), ...c.args()], { encoding: 'utf8' })
  const msg = (r.stderr || '') + (r.stdout || '')
  const refused = c.expectOk ? r.status === 0 : r.status !== 0 && msg.includes(c.needle)
  if (!refused) bad++
  console.log(`${refused ? '✔' : '✘'} ${c.name}｜exit=${r.status}｜${refused ? (c.expectOk ? '如期装配成功' : `如期抛错：${c.needle}`) : '没拦住 ⇒ 输出：' + msg.slice(0, 160)}`)
}
console.log(`[negctl] ${cases.length} 条控制｜未拦住 ${bad} 条`)
fs.rmSync(dir, { recursive: true, force: true })
process.exit(bad === 0 ? 0 : 1)
