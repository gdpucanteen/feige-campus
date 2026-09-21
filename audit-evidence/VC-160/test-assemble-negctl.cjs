/* global process, require, __dirname */
/* eslint-disable no-console -- 负向控制的产出就是那张 ✔/✘ 表 */
// assemble-mutation-check.cjs 的负向控制：证明这五类"糊弄"会被它拦住，而不是它永远绿。
// 做法：把装配脚本原样复制到临时目录再跑 ⇒ 它的产物写在临时目录，真证据一个字节都不动。
const fs = require('fs')
const os = require('os')
const path = require('path')
const { spawnSync } = require('child_process')

const SRC = path.join(__dirname, 'assemble-mutation-check.cjs')
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'vc160-assemble-neg-'))
fs.copyFileSync(SRC, path.join(dir, 'assemble-mutation-check.cjs'))

// 注意：node 内部的 '/tmp/…' 会解析成 C:\tmp，而 git-bash 的 /tmp 是 %TEMP% ⇒ 这里必须走 os.tmpdir()
const real = (n) => fs.readFileSync(path.join(os.tmpdir(), n), 'utf8')
const FULL = real('partA.txt')
const B = ['1', '2', '3'].map((n) => real(`partB${n}.txt`))

const write = (name, text, derivedFrom) => {
  // 负向控制自己的"变异"必须先证明自己真的改到了字节 —— 否则它会以"判据没拦住"的形式骗人
  if (derivedFrom !== undefined && text === derivedFrom) throw new Error(`用例 ${name} 的输入没被改掉（空变异）`)
  const p = path.join(dir, name)
  fs.writeFileSync(p, text, 'utf8')
  return p
}

const cases = [
  {
    name: 'N1-未达期望的项混进批次',
    needle: '有未达期望的项',
    args: () => [write('full.txt', FULL), write('b1.txt', B[0].replace(/^✔ M1-/m, '✘ M1-'), B[0]), write('b2.txt', B[1]), write('b3.txt', B[2])],
  },
  {
    name: 'N2-批次没跑到收尾（缺分母行）',
    needle: '没有分母行',
    args: () => [write('full.txt', FULL), write('b1.txt', B[0]), write('b2.txt', B[1].split('\n').filter((l) => !l.startsWith('[mutate] 分母：')).join('\n'), B[1]), write('b3.txt', B[2])],
  },
  {
    name: 'N3-分母行写着"未达期望 1 项"',
    needle: '未达期望 0 项',
    args: () => [write('full.txt', FULL), write('b1.txt', B[0]), write('b2.txt', B[1].replace('未达期望 0 项', '未达期望 1 项'), B[1]), write('b3.txt', B[2])],
  },
  {
    name: 'N4-并集缺 M50（拿分批冒充全量）',
    needle: '缺逐项打印行',
    args: () => [write('full.txt', FULL.replace(/^✔ M50-[^\n]*(?:\n {6}✘ [^\n]*){1,2}/gm, ''), FULL), write('b1.txt', B[0]), write('b2.txt', B[1]), write('b3.txt', B[2])],
  },
  {
    name: 'N5-冒出期望集外的判据 id',
    needle: '不在期望集里',
    args: () => [write('full.txt', FULL), write('b1.txt', B[0]), write('b2.txt', B[1]), write('b3.txt', `${B[2]}\n✔ M51-not-in-expected-set｜假造\n`, B[2])],
  },
  {
    name: 'N6-正向对照：真四份输入必须装配成功',
    needle: '',
    expectOk: true,
    args: () => [write('full.txt', FULL), write('b1.txt', B[0]), write('b2.txt', B[1]), write('b3.txt', B[2])],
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
if (fs.existsSync(path.join(dir, 'mutation-check.txt'))) console.log('[neg] 注意：临时目录里出现了产物（哪个用例跑到了写盘）')
console.log(`[negctl] ${cases.length} 条负向控制｜未拦住 ${bad} 条`)
fs.rmSync(dir, { recursive: true, force: true })
process.exit(bad === 0 ? 0 : 1)
