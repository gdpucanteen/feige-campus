/* global process, require, __dirname, __filename */
/* eslint-disable no-console -- 装配量具的产出就是那两行分母 */
// 装配 mutation-check.txt：把串行分批的原始打印拼成一份证据，并机器核对"分批没有伪装成全量"。
// 用法：node audit-evidence/VC-160/assemble-mutation-check.cjs <被截断的全量趟> <批1> <批2> <批3>
// 之所以要有这个脚本而不是手工 cat：分母声明必须由脚本断言，否则"我数过了"这句话又回到人肉。
const fs = require('fs')
const path = require('path')

const OUT = path.join(__dirname, 'mutation-check.txt')
const [FULL_RUN, ...BATCHES] = process.argv.slice(2)
if (!FULL_RUN || BATCHES.length === 0) {
  throw new Error('用法：assemble-mutation-check.cjs <被截断的全量趟> <批1> <批2> …')
}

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
    }
  }
  if (denom.length === 0) throw new Error(`${p} 没有分母行 ⇒ 它没跑到收尾，不许进证据`)
  return { text, ids, denom }
}

const full = read(FULL_RUN)
const batches = BATCHES.map(read)

const expected = ['L0-load-proof', 'C1-cli-alias', ...Array.from({ length: 50 }, (_, i) => `M${i + 1}`)]
const seen = new Set([...batches.flatMap((b) => b.ids), ...full.ids])
const missing = expected.filter((e) => ![...seen].some((s) => s === e || s.startsWith(`${e}-`)))
const unexpected = [...seen].filter((s) => !expected.some((e) => s === e || s.startsWith(`${e}-`)))
if (missing.length) throw new Error(`缺逐项打印行的判据：${missing.join('、')}`)
if (unexpected.length) throw new Error(`出现不在期望集里的判据 id：${unexpected.join('、')}`)

// 被截断的那趟全量：开头 6 行是我后写的手下表头，第 8–9 行是 pid 锁的真实触发，正文从第 11 行起。
const fullLines = full.text.split('\n')
if (!fullLines[0].startsWith('# VC-160')) throw new Error('全量趟的开头不是我预期的手写表头 ⇒ 切片位置会错')
const lockProof = fullLines.slice(7, 9)
if (!lockProof[0].startsWith('[mutate] 拒跑')) throw new Error(`第 8 行不是锁拒跑行 ⇒ 切片错位：${lockProof[0]}`)
const body = fullLines.slice(10).join('\n').trimEnd()
if (!/分母：52 项/.test(body) || !/FULL-HARNESS exit=0/.test(body)) {
  throw new Error('全量趟的收尾两行（分母 52 项 / FULL-HARNESS exit=0）不在 ⇒ 那句话没有出处')
}

const out = `# VC-160 变异检验（判据 2）· 全量 52 项 = 1 加载证明（L0）+ 1 CLI 别名判据（C1）+ 50 条变异（M1–M50）
#
# 这一份是**串行分批**拼出来的，不是一趟全量的原件，所以逐批把来源写清楚，别把它当成"一趟 52 项"。
# 为什么要分批：单条变异要把整套 selftest 重跑一遍（≈35–40 s），一趟全量 ≈ 30 分钟；
#   后台跑有两回都被外部在 10 分钟上限处掐掉（子进程还活着但收尾 echo 没执行到）⇒ 拿不到可靠收尾。
# 为什么分批是安全的：本探针会**就地改写** scripts/v2/check-contract-sync.mjs 再还原，两趟并跑必然互相踩。
#   这一条这轮起是机器判据 —— pid 锁（拒绝第二个起跑者）+ 退出前还原 + 开跑前 50 枚锚点体检；
#   最底下"附"那段就是锁的一次真实触发，不是我造的输出。
# 每批结尾各有一条 [mutate] 还原校验：sha256 一致 与 还原后 selftest exit=0 ⇒ 该批没把门禁留在变异态。
# 每批的分母行都直接写着"本轮 N 项｜全量 50 条"，没跑的那部分不算数。

# ===== 批次 1／${BATCHES.length + 1}：--only=M1..M7（L0 + 7 条变异）=====
${batches[0].text.trimEnd()}

# ===== 批次 2／${BATCHES.length + 1}：--only=M8..M14（L0 + 7 条变异）=====
${batches[1].text.trimEnd()}

# ===== 批次 3／${BATCHES.length + 1}：--only=C1（L0 + CLI 别名判据三条）=====
${batches[2].text.trimEnd()}

# ===== 批次 4／${BATCHES.length + 1}：一趟真·全量（52 项）里 M15–M50 的打印段 + 该趟收尾三行 =====
# 出处说清楚：这一趟确实跑完了 52 项，并打印了收尾的"分母：52 项｜未达期望 0 项 / FULL-HARNESS exit=0"，
#   但我事后用一条 \`cat > 同一颗文件\` 给它写表头，把这趟自己的前半段打印（锚点体检 / L0 / C1 / M1–M14）截掉了。
#   M1–M14 与 C1 的逐项打印行由上面批次 1–3 补齐（同一棵干净树、每条都以 sha 还原校验收尾）。
#   留着这一趟的收尾两行，是为了让"52 项一趟跑全绿"这句话有原件可查，而不是只有一句声明。
${body}

# ===== 附：pid 锁的一次真实触发（第二个起跑者被拒，磁盘一点没动）=====
${lockProof.join('\n')}

# ===== 汇总（由 ${path.basename(__filename)} 机器核对，不是手写）=====
# 并集：${seen.size} 枚 ✔ 覆盖期望集全部 ${expected.length} 枚（L0 + C1 + M1–M50）｜缺项 ${missing.length}｜意外 id ${unexpected.length}。
# 任一 ✘ 逐项行、任一批缺分母行、任一批分母不是"未达期望 0 项" ⇒ 本脚本直接抛错，产物写不出来。
# 复跑装配：node audit-evidence/VC-160/assemble-mutation-check.cjs <全量趟> <批1> <批2> <批3>
`
fs.writeFileSync(OUT, out.replace(/\r\n/g, '\n'), 'utf8')
const bytes = fs.readFileSync(OUT)
if (bytes.includes(0)) throw new Error('产物里有 NUL 字节 ⇒ 不是纯文本，git 会按二进制处理，这条判据不许破')
console.log(`[assemble] 写出 ${path.relative(process.cwd(), OUT)}：${bytes.length} 字节、${out.split('\n').length - 1} 行、无 NUL`)
console.log(`[assemble] ✔ 并集 ${seen.size} 枚｜期望 ${expected.length} 枚｜缺 0｜意外 0｜批次 ${BATCHES.length + 1} 个`)
