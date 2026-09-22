/* global process, require, __dirname, __filename */
/* eslint-disable no-console -- 装配量具的产出就是那两行分母 */
// 装配 mutation-check.txt：把串行分批的原始打印拼成一份证据，并机器核对"分批没有伪装成全量"。
// 用法：node assemble-mutation-check.cjs [批次文件...] [--full=<一趟全量的原始输出>] [--note=<表头追加一行，可重复>]
// 之所以要有这个脚本而不是手工 cat：分母声明必须由脚本断言，否则"我数过了"这句话又回到人肉。
const fs = require('fs')
const path = require('path')

const OUT = path.join(__dirname, 'mutation-check.txt')
const HARNESS = path.join(__dirname, 'mutate-VC-160.mjs')
const argv = process.argv.slice(2)
const fullArg = argv.find((a) => a.startsWith('--full='))
const notes = argv.filter((a) => a.startsWith('--note=')).map((a) => a.slice(7))
const parts = argv.filter((a) => !a.startsWith('--'))
if (parts.length === 0) throw new Error('用法：assemble-mutation-check.cjs <批次文件...> [--full=<file>] [--note=<文本>]')

/**
 * 期望集**从探针自己派生**（读 `MUTANTS` 里的 `id: 'M\d+-'`），不抄在这里的常数。
 * 为什么：上一版钉的是 `M1–M50`，补了新变异的那一刻它就变成"少跑 20 项也照样全绿"的假分母 ——
 * 与这整张卡要杀的"合并后新增判据不带样本"是同一种腐坏。
 */
const harnessSrc = fs.readFileSync(HARNESS, 'utf8').replace(/\r\n/g, '\n')
const MUTANT_IDS = [...new Set([...harnessSrc.matchAll(/^ {4}id: '(M\d+)-/gm)].map((m) => m[1]))]
if (MUTANT_IDS.length === 0) throw new Error('期望集派生失败：探针里一条 id: M.. 的声明都没读到 ⇒ 探针形状变了，先修这里')
const gap = Array.from({ length: MUTANT_IDS.length }, (_, i) => `M${i + 1}`)
  .filter((id) => !MUTANT_IDS.includes(id))
if (gap.length) throw new Error(`变异编号不连续，缺 ${gap.join('、')} ⇒ 有一项被删掉或编号跳了，分母不可信`)
MUTANT_IDS.sort((a, b) => Number(a.slice(1)) - Number(b.slice(1)))
const EXPECTED = ['L0-load-proof', 'C1-cli-alias', ...MUTANT_IDS]
const TOTAL = EXPECTED.length
const LAST_M = MUTANT_IDS[MUTANT_IDS.length - 1]

const read = (p) => {
  const text = fs.readFileSync(p, 'utf8').replace(/\r\n/g, '\n')
  const ids = []
  const denom = []
  for (const line of text.split('\n')) {
    const item = line.match(/^([✔✘]) ([A-Za-z0-9-]+)/)
    if (item) {
      if (item[1] === '✘') throw new Error(`${p} 里有未达期望的项：${line}`)
      ids.push(item[2])
    }
    if (line.startsWith('[mutate] 分母：')) {
      denom.push(line)
      if (!/未达期望 0 项/.test(line)) throw new Error(`${p} 的分母行不是"未达期望 0 项"：${line}`)
      // "全量 N 条"是探针自己写的分母 ⇒ 拿它核对这一批是不是**当前探针那一轮**的读数。
      // 少了这一条，上一轮残留在 %TEMP% 里的批次文件也能拼出一份"89 枚全绿"的假证据。
      const declared = line.match(/全量 (\d+) 条/)
      if (!declared) throw new Error(`${p} 的分母行没有"全量 N 条" ⇒ 它不是分批探针的打印，不许进证据：${line}`)
      if (Number(declared[1]) !== MUTANT_IDS.length) {
        throw new Error(`${p} 写着"全量 ${declared[1]} 条"，探针现在是 ${MUTANT_IDS.length} 条 ⇒ 上一轮的读数，不许拼进本证据`)
      }
    }
  }
  if (denom.length === 0) throw new Error(`${p} 没有分母行 ⇒ 它没跑到收尾，不许进证据`)
  return { text, ids, denom }
}

const batches = parts.map(read)
const full = fullArg ? read(fullArg.slice(7)) : null
if (full && !new RegExp(`分母：${TOTAL} 项`).test(full.text)) {
  throw new Error(`--full 指的文件里没有"分母：${TOTAL} 项"那一行 ⇒ 它不是一趟全量`)
}

const seen = new Set(batches.flatMap((b) => b.ids).concat(full ? full.ids : []))
const missing = EXPECTED.filter((e) => ![...seen].some((s) => s === e || s.startsWith(`${e}-`)))
const unexpected = [...seen].filter((s) => !EXPECTED.some((e) => s === e || s.startsWith(`${e}-`)))
if (missing.length) throw new Error(`缺逐项打印行的判据：${missing.join('、')}`)
if (unexpected.length) throw new Error(`出现不在期望集里的判据 id：${unexpected.join('、')}`)
// 每一枚都要有"至少一次"的打印，也不许有两次：同 id 出现在两批（或一批里两次）⇒ 拼装会留两份正文，
// 并集仍然"全绿"，但文件里那枚判据的代价被算了两次、读数也就不是"52 项一趟"的那个意思了。
// （--full 那份例外：它是"另一趟"，本来就带全部 52 项，所以只与批次分开列、不参与这项统计。）
const perBatchDup = batches
  .map((b, i) => ({ i, dup: [...new Set(b.ids.filter((v, k) => b.ids.indexOf(v) !== k))] }))
  .filter((x) => x.dup.length)
if (perBatchDup.length) throw new Error(`批内有重复 id：${JSON.stringify(perBatchDup)}`)
const tally = {}
for (const b of batches) for (const id of b.ids) tally[id] = (tally[id] ?? 0) + 1
const crossDup = Object.entries(tally).filter(([id, n]) => n > 1 && id !== 'L0-load-proof')
if (crossDup.length) throw new Error(`同一枚判据在多批里各有一份正文（L0 除外）：${crossDup.map(([id, n]) => `${id}×${n}`).join('、')} ⇒ 不许拿它当"跑了两遍"，也不许混进一份证据`)

const batchBlocks = batches
  .map((b, i) => `# ===== 批次 ${i + 1}／${batches.length}（本轮 ${b.ids.length} 项，L0 每批都跑一次）=====\n${b.text.trimEnd()}`)
  .join('\n\n')

const fullBlock = full
  ? `\n\n# ===== 另附：一趟真·全量（${TOTAL} 项）的原始输出 =====\n${full.text.trimEnd()}`
  : `\n\n# 本轮**没有**"一趟 ${TOTAL} 项"的原件可引 —— ${TOTAL} 项全部由上面的串行批次覆盖，每批自报分母。`

const lockProof = full ? [...full.text.split('\n')].filter((l) => l.startsWith('[mutate] 拒跑')) : []

const out = `# VC-160 变异检验（判据 2）· 全量 ${TOTAL} 项 = 1 加载证明（L0）+ 1 CLI 别名判据（C1）+ ${MUTANT_IDS.length} 条变异（M1–${LAST_M}）
#
# 这一份是**串行分批**跑出来的，不是一趟全量的原件，所以逐批把来源写清楚，别把它当成"一趟 ${TOTAL} 项"。
# 为什么要分批：单条变异要把整套 selftest 重跑一遍，一趟全量要几十分钟（本轮实测速度写在下一段注里，
#   不由本脚本估 —— 每项耗时随样本数而变，写死的秒数每一轮都会变成假读数）；
#   后台跑过两回都被外部在 10 分钟上限处掐掉（子进程还活着但收尾 echo 没执行到）⇒ 拿不到可靠收尾。
# 为什么分批是安全的：本探针会**就地改写** scripts/v2/check-contract-sync.mjs 再还原，两趟并跑必然互相踩。
#   这一条是机器判据 —— pid 锁（拒绝第二个起跑者）+ 退出前还原 + 开跑前 ${MUTANT_IDS.length} 枚锚点体检。
${notes.map((n) => `# ${n}`).join('\n')}
# 每批结尾各有一条 [mutate] 还原校验：sha256 一致 与 还原后 selftest exit=0 ⇒ 该批没把门禁留在变异态。
# 每批的分母行都直接写着"本轮 N 项｜全量 ${MUTANT_IDS.length} 条"，没跑的那部分不算数。

${batchBlocks}${fullBlock}
${lockProof.length ? `\n# ===== 附：pid 锁的真实触发（第二个起跑者被拒，磁盘一点没动）=====\n${lockProof.join('\n')}\n` : ''}
# ===== 汇总（由 ${path.basename(__filename)} 机器核对，不是手写）=====
# 期望集由探针自己的 \`id: 'M..'\` 现派生（不抄常数）：并集 ${seen.size} 枚 ✔ 覆盖 ${TOTAL} 枚（L0 + C1 + M1–${LAST_M}）｜缺项 ${missing.length}｜意外 id ${unexpected.length}｜批内重复 0。
# 任一 ✘ 逐项行、任一批缺分母行、任一批分母不是"未达期望 0 项" ⇒ 本脚本直接抛错，产物写不出来。
# 复跑装配：node audit-evidence/VC-160/assemble-mutation-check.cjs <批次文件...> [--full=<file>] [--note=<文本>]
`
fs.writeFileSync(OUT, out.replace(/\r\n/g, '\n'), 'utf8')
const bytes = fs.readFileSync(OUT)
if (bytes.includes(0)) throw new Error('产物里有 NUL 字节 ⇒ 不是纯文本，git 会按二进制处理，这条判据不许破')
console.log(`[assemble] 写出 ${path.relative(process.cwd(), OUT)}：${bytes.length} 字节、${out.split('\n').length - 1} 行、无 NUL`)
console.log(`[assemble] ✔ 并集 ${seen.size} 枚｜期望 ${EXPECTED.length} 枚｜缺 0｜意外 0｜批次 ${batches.length} 个｜一趟全量原件 ${full ? '有' : '无'}`)
