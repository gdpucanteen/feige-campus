/* global process, require */
/* eslint-disable no-console -- 解冲突脚本的产出就是那几行断言读数 */
/**
 * 第六次并入主树（ba57e2c7，L8 带进来整段 H 判据）的冲突解法。
 * 三处冲突全在 L7 独占的 scripts/v2/check-contract-sync.mjs（连续第四次）。
 *
 * 规矩（§十七 起立、§十八/§二十 各兑现一次）：**新段的 problems 必须在 verdict 三态之前推进去**，
 * 否则那一段的红只体现在退出码里、结论词仍印 PASS。所以 hunk③ 的次序是 "H 段在前、verdict 在后"。
 *
 * 脚本是 all-or-nothing：先断言"恰好 3 块 + 每块两侧各含哪几行特征"，任一不成立就整个不写文件。
 */
const fs = require('fs')
const path = require('path')

const FILE = path.join('C:/Users/Admin/AppData/Local/fg-L7-campus', 'scripts/v2/check-contract-sync.mjs')
const raw = fs.readFileSync(FILE, 'utf8')
const eol = raw.includes('\r\n') ? '\r\n' : '\n'
const text = raw.replace(/\r\n/g, '\n')

const blocks = [...text.matchAll(/^<<<<<<< HEAD\n([\s\S]*?)^=======\n([\s\S]*?)^>>>>>>> ba57e2c7\n/gm)]
// `--print=<i>` 只看 RESOLVED 的字面量，不需要文件还在冲突态（解完之后也要能验产出字节没变）
const printArg = process.argv.find((a) => a.startsWith('--print='))
if (!printArg && blocks.length !== 3) throw new Error(`期望恰好 3 处冲突，实得 ${blocks.length} ⇒ 不动文件`)
if (!printArg) {

const need = (hay, needles, label) => {
  for (const n of needles) if (!hay.includes(n)) throw new Error(`${label} 缺少特征行「${n}」⇒ 不动文件`)
}

const [h1, h2, h3] = blocks.map((m) => ({ ours: m[1], theirs: m[2], whole: m[0] }))
need(h1.ours, ['--self-test 是同义写法', '[--list-query] [--probe-nonadmin]'], 'hunk① 我方')
need(h1.theirs, ['[--list-query] [--list-emit] [--probe-nonadmin]', '--list-emit 展开 H 段逐格判定'], 'hunk① 对方')
need(h2.ours, ['对不上的键：${lost.join', 'G 段的第三边读不出来'], 'hunk② 我方')
need(h2.theirs, ['${keys} 条 key', 'G/H 段的第三边读不出来'], 'hunk② 对方')
need(h3.ours, ["if (backend.status !== 'OK') skipped.push", "verdict = problems.length > 0 ? 'FAIL'"], 'hunk③ 我方')
need(h3.theirs, ['checkAdminEmittedDomains(doc, backend.status', 'H 段：契约出参枚举格'], 'hunk③ 对方')
// 对方那侧的 `keys` 变量在我方版本里叫 keyNames（自动合并已把我方那行留在冲突块外）：
// 若真按对方文本接回来就是 ReferenceError ⇒ 必须换成现存的键名。
  if (!text.includes('const keyNames = [...source.matchAll')) throw new Error('自动合并没留下 keyNames 那行 ⇒ 判断前提变了')
}

const Q = "'" // 内联一条只含单引号的字符串要绕 quotes 规则，就把它提成常量
const RESOLVED = [
  // ① 用法行：两侧都留（我的两种自证 flag 说明 + 对方新增的 --list-emit）
  ` *   node scripts/v2/check-contract-sync.mjs --selftest   # 喂坏样本，断言每条都被判住（条数由自证段自己打印，不钉在这里）
 *   --self-test 是同义写法：CI 里其余 v2 门禁（check-sql-shape / check-v2-migrations / assert-surefire-ran）
 *   用的都是带连字符的 \`--self-test\`，接线时不必为这一个门禁改邻居的拼法。
 *     [--list-query] [--list-emit] [--probe-nonadmin]
 *   --list-query   展开 G 段逐格判定；--list-emit 展开 H 段逐格判定；
 *   --probe-nonadmin 另附 G′ 那份"只测量不判分"的非管理端读数
`,
  // ② 计数与点名都留：措辞跟对方升到 G/H，机制跟我方（点名对不上的那条键；变量名用现存的 keyNames）
  [
    '      `能力登记表有 ${keyNames.length} 条 key，只解析出 ${pairs.length} 条 key+kind 配对：G/H 段的第三边读不出来，不能当作通过。`',
    '      + `\\n        对不上的键：${lost.join(' + Q + '、' + Q + ') || ' + Q + '（一条都没少，是有键重复配对了——检查 kind 的引号/字段顺序/隔行的注释）' + Q + '}`)',
  ].join('\n') + '\n',
  // ③ 新段在 verdict 之前（与 §十七/§十八 同一条规矩）
  `  // ==================== H 段：契约出参枚举格 ⇄ 服务端登记 ⇄ 调用点出口 ⇄ 前端"不发"登记 =========
  const emissions = checkAdminEmittedDomains(doc, backend.status === 'OK')
  problems.push(...emissions.problems)

  // verdict 三态：PASS 之外一律不许被读成"已通过"（VC-160）。SKIP 段单独点名，
  // 这样 CI 与人都能区分"比了 101 条且一致"与"一条都没比"。
  const skipped = []
  if (backend.status !== 'OK') skipped.push(\`B 后端=\${backend.status}\`)
  if (shape.status !== 'OK') skipped.push('C/D/E 交付层形状=SKIP')
  if (bodies.checked === 0) skipped.push('D 请求体=0 对账')
  if (responses.compared === 0) skipped.push('E 响应体=0 对账')
  const verdict = problems.length > 0 ? 'FAIL' : (skipped.length > 0 ? 'PASS_WITH_SKIP' : 'PASS')

`,
]

// 打印某一处的产出：用来证明"我改了引号写法之后，落盘的字节与当初一致"
// （`node tmp-resolve-merge-6.cjs --print=1 | diff - <(sed -n '…p' scripts/v2/check-contract-sync.mjs)`）
if (printArg) {
  const i = Number(printArg.split('=')[1])
  if (!Number.isInteger(i) || !RESOLVED[i]) throw new Error(`--print 下标无效：${printArg}`)
  process.stdout.write(RESOLVED[i])
  process.exit(0)
}

let out = text
blocks.forEach((b, i) => {
  const whole = b[0] // ← 这里踩过一次：写成 b.whole（那是上面 h1/h2/h3 才有的字段）就是 undefined，
  //   而 String.replace(undefined, X) 会把字符串 "undefined" 当锚点 —— 文件里真有这个词，于是"空操作守卫"
  //   被一次巧合绕过了，改到别处去、冲突标记还剩着。所以既查命中数，也查最后残留。
  const hits = out.split(whole).length - 1
  if (hits !== 1) throw new Error(`第 ${i + 1} 处锚点在当前文本里命中 ${hits} 次（要求恰 1）⇒ 不动文件`)
  out = out.replace(whole, () => RESOLVED[i]) // 函数式替换体：RESOLVED 里有 $ref / ${} 这类片段，字符串替换会动它们
})
if (/^<<<<<<< |^>>>>>>> /m.test(out)) throw new Error('还剩冲突标记 ⇒ 不动文件')
fs.writeFileSync(FILE, out.replace(/\n/g, eol), 'utf8')

const back = fs.readFileSync(FILE, 'utf8')
for (const probe of ['--list-emit 展开 H 段', 'checkAdminEmittedDomains', '对不上的键', 'const verdict = problems.length']) {
  if (!back.includes(probe)) throw new Error(`回读缺「${probe}」`)
}
console.log(`[resolve-6] 三处冲突按断言解完｜残留标记 0｜回读四处特征串齐｜换行符 ${eol === '\r\n' ? 'CRLF' : 'LF'}`)
console.log(`[resolve-6] 行数 ${text.split('\n').length} → ${out.split('\n').length}`)
