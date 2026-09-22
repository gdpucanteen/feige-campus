/* global process, require, __dirname */
/* eslint-disable no-console -- 证据探针：读数只打印给人看
 */
/**
 * 门禁人读输出（gate-3x.txt）的两种稳定性判据。
 *
 * 为什么要单独一份：本卡反复改打印面（点名、加段、换措辞），而"改了打印面没改判定"这句话
 * 此前只能靠人眼看 diff。两条模式把它变成机器判据：
 *   ①同一棵树跑三次必须**逐字节相同**（否则任何"读数稳定"的结论都不成立）；
 *   ②与上一轮的输出比，只许**插入点名行**：旧行必须按原顺序全部对上（删行/改字/换序都会破），
 *     新增行必须每行都是 `  · ` 形状。零新增时这一模式明确报"没用上"，不算通过。
 * 用法：node probe-gate-3x-stability.cjs [本轮文件] [上一轮文件]
 *   上一轮文件通常是 `git show HEAD:audit-evidence/VC-160/gate-3x.txt > 某处` 落出来的副本。
 * 分隔符由生成脚本写死：每段以 `EXIT_N=<code>` 收尾、段间一行 `---`。
 */
const fs = require('fs')
const path = require('path')
const crypto = require('node:crypto')

function loadChunks(file, tag) {
  if (!fs.existsSync(file)) {
    console.error(`[probe-3x] 失败：${tag} 文件 ${file} 读不到 —— 请指到 VC-160 证据目录下的 gate-3x.txt`)
    process.exit(2)
  }
  const raw = fs.readFileSync(file, 'utf8').replace(/\r\n/g, '\n')
  const chunks = []
  let cur = []
  for (const line of raw.split('\n')) {
    // 两种历史分隔符都认：本轮的 `EXIT_N=<code>` + `---`，与上一轮提交里的 `runN exit=<code>`。
    // 不认旧格式的话，跨轮比对会在"切几段"上先炸掉，看起来像判据坏了而不是格式换了。
    if (/^EXIT_\d+=\d+$/.test(line) || /^run\d+ exit=\d+$/.test(line) || line === '---') {
      if (cur.length) chunks.push(cur.join('\n'))
      cur = []
      continue
    }
    cur.push(line)
  }
  if (cur.join('\n').trim()) chunks.push(cur.join('\n'))
  if (chunks.length !== 3) {
    console.error(`[probe-3x] 失败：${tag} 切出 ${chunks.length} 段，期望 3 段（分隔符坏了，下面的结论都别看）`)
    process.exit(2)
  }
  // 每段必须是"一次完整运行"而不是空壳：绿结论行或红标记至少得有一个。
  const hollow = chunks.map((c, i) => (/^\[check-contract-sync\] 通过|^\s*✗ /m.test(c) ? 0 : i + 1)).filter(Boolean)
  if (hollow.length) {
    console.error(`[probe-3x] 失败：${tag} 第 ${hollow.join('/')} 段没有结论行 ⇒ 那一段根本没跑完，哈希一致没有意义`)
    process.exit(2)
  }
  return chunks
}

const sha10 = (s) => crypto.createHash('sha256').update(s).digest('hex').slice(0, 10)

const NEW = path.resolve(process.cwd(), process.argv[2] || path.join(__dirname, 'gate-3x.txt'))
const PREV = process.argv[3] ? path.resolve(process.cwd(), process.argv[3]) : null
// --allow-new <文本> / --allow-gone <文本>：把"这一行的变化是我交代过的"说出来。
// 只影响模式②；且坏样本自证那一段会**反过来检查**声明有没有把自证也吞掉。
const flags = process.argv.slice(4)
const ALLOW_NEW = []
const ALLOW_GONE = []
for (let i = 0; i < flags.length; i += 1) {
  if (flags[i] === '--allow-new') ALLOW_NEW.push(flags[++i] ?? '')
  else if (flags[i] === '--allow-gone') ALLOW_GONE.push(flags[++i] ?? '')
  else {
    console.error(`[probe-3x] 失败：不认识的参数 ${JSON.stringify(flags[i])}（判据不许靠"大概是笔误"跳过）`)
    process.exit(2)
  }
}
const chunks = loadChunks(NEW, '本轮')

const shas = chunks.map(sha10)
const counts = chunks.map((c) => c.split('\n').length)
console.log(`本轮（${NEW}）三段 sha 前 10 位：${shas.join(' / ')}｜行数：${counts.join(' / ')}`)
const same = new Set(shas).size === 1 && new Set(counts).size === 1
console.log(same ? '✔ 模式①：三段逐字节相同' : '✘ 模式①：三段不一致 —— 门禁输出不确定，任何"读数没变"的结论都不成立')
// 模式①自己的负对照：改一个字必须立刻不同（否则哈希没带上内容）。
const mutated = [...chunks]
mutated[0] = mutated[0].replace(/通过：/, '通过·')
const broken = new Set(mutated.map(sha10)).size !== 1
console.log(`  负对照：人为改第一段一个字 → ${broken ? '三段立刻不同 ✔' : '仍相同 ⇒ 这条判据是装饰'}`)
let ok = same && broken

// 最小差异（LCS 回溯）。不用"贪心保序匹配"：那一版改一行就把后面整段报成新增（40 行），
// 诊断价值归零 —— 判据仍然红，但红得说不清是哪一行，等于没点名。
function diffLines(a, b) {
  const keep = Array.from({ length: a.length + 1 }, () => new Array(b.length + 1).fill(0))
  for (let i = a.length - 1; i >= 0; i -= 1) {
    for (let j = b.length - 1; j >= 0; j -= 1) {
      keep[i][j] = a[i] === b[j] ? keep[i + 1][j + 1] + 1 : Math.max(keep[i + 1][j], keep[i][j + 1])
    }
  }
  const removed = []
  const added = []
  let i = 0
  let j = 0
  while (i < a.length && j < b.length) {
    if (a[i] === b[j]) { i += 1; j += 1 }
    else if (keep[i + 1][j] >= keep[i][j + 1]) removed.push(a[i++])
    else added.push(b[j++])
  }
  while (i < a.length) removed.push(a[i++])
  while (j < b.length) added.push(b[j++])
  return { removed, added }
}

if (PREV) {
  const a = loadChunks(PREV, '上一轮')[0].split('\n')
  const b = chunks[0].split('\n')
  const { removed, added } = diffLines(a, b)
  // 默认口径：新增只许是指点名行、旧行一行不许动。并入主树那一类提交里"读数随代码变"是正当的，
  // 但**必须由调用方逐条声明**（--allow-new / --allow-gone 各带一段必须出现在该行里的文本）。
  // 不声明就红；声明了什么，输出里就原样打印什么 —— 安静放行才是这一族缺陷的样子。
  const addedNamed = added.filter((l) => /^ {2}· /.test(l))
  const addedDeclared = added.filter((l) => !/^ {2}· /.test(l) && ALLOW_NEW.some((p) => l.includes(p)))
  const addedBad = added.filter((l) => !/^ {2}· /.test(l) && !ALLOW_NEW.some((p) => l.includes(p)))
  const goneDeclared = removed.filter((l) => ALLOW_GONE.some((p) => l.includes(p)))
  const goneBad = removed.filter((l) => !ALLOW_GONE.some((p) => l.includes(p)))
  const clean = addedBad.length === 0 && goneBad.length === 0
  console.log(`对上一轮（${PREV}）：旧 ${a.length} 行 → 新 ${b.length} 行｜新增 ${added.length}（点名 ${addedNamed.length}＋声明 ${addedDeclared.length}｜违规 ${addedBad.length}）｜被删改旧行 ${removed.length}（声明 ${goneDeclared.length}｜违规 ${goneBad.length}）`)
  for (const l of addedBad) console.log(`  ✘ 未声明的新增行 ${JSON.stringify(l)}`)
  for (const l of goneBad) console.log(`  ✘ 未声明就消失/被改的旧行 ${JSON.stringify(l)}`)
  for (const l of addedDeclared) console.log(`  ⚠ 按声明放行的新增 ${JSON.stringify(l.slice(0, 88))}`)
  for (const l of goneDeclared) console.log(`  ⚠ 按声明放行的旧行改动 ${JSON.stringify(l.slice(0, 88))}`)
  if (!clean) console.log('✘ 模式②：既有读数被动过、或新增没逐条交代（上面点名）')
  else if (added.length === 0) console.log('  ⚠ 模式②本轮零新增：它无从证明任何事（这是"没用上"，不是"通过"）')
  else console.log(`✔ 模式②：新增 ${added.length} 行全部交代过（点名 ${addedNamed.length}／声明 ${addedDeclared.length}），旧行要么没动要么按声明放行`)
  ok = ok && clean
}

// 模式②的坏样本自证：一条"旧行被改"必须同时被抓到。
// 为什么就地算而不是再起子进程：这一条量的是 diffLines 本身，喂它一份已知坏的 prev 就够，
// 子进程只会把"分隔符解析"那层的故障混进来。
// 为什么改**最后一行**而不是改某个具体读数：把"契约 116"这种现网数字写进判据里，哪天它自己变成 117
// 就等于"坏样本不再坏"，这条自证会反过来误杀整轮（本卡 §十四 刚为同一枚硬币道过歉）。
// 为什么再补一条"声明也不能关掉判据"：加了 --allow-new 之后最容易发生的腐坏是
// "把违规行也一并声明掉"，于是这把尺子永远绿。这里用一份**故意不给任何声明**的坏样本自证它仍会红。
{
  const cur = chunks[0].split('\n')
  const bad = [...cur]
  const last = bad.length - 1
  bad[last] = `${bad[last]}（这一行被谁改过）`
  const d = diffLines(bad, cur)
  const notNaming = d.added.filter((l) => !/^ {2}· /.test(l))
  const caught = d.removed.length === 1 && notNaming.length === 1
  console.log(`坏样本自证（给末行加一串后缀当"上一轮"）：removed ${d.removed.length}／added ${d.added.length}／其中非点名形状 ${notNaming.length} ⇒ ${caught ? '✔ 模式②可失败' : '✘ 模式②是装饰（没抓到已知的一处改动）'}`)
  const excused = d.added.filter((l) => ALLOW_NEW.some((p) => l.includes(p)) || /^ {2}· /.test(l))
  const stillRed = ALLOW_NEW.length > 0 && excused.length === d.added.length && d.removed.length > 0 && d.removed.every((l) => ALLOW_GONE.some((p) => l.includes(p)))
  if (ALLOW_NEW.length + ALLOW_GONE.length > 0) {
    console.log(stillRed
      ? '✘ 本轮声明把坏样本也一并放行了 ⇒ 声明用过头，这条判据本轮不算有效'
      : '✔ 抽查：本轮声明没有把上面那条坏样本也吞掉')
  }
  ok = ok && caught && !stillRed
}
process.exit(ok ? 0 : 1)
