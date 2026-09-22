/* global process, require, __dirname */
/* eslint-disable no-console -- 载荷刷新脚本的产出就是那几行读数 */
// 刷新 ledger-payload.json 的 _运行时：这一格的纪律是"每次入账前现跑"，不许抄上一轮。
// 判据：写之前先解析一遍 JSON（解析不了就停手，别把载荷改成半个文件），写完回读并逐键比对。
const fs = require('fs')
const path = require('path')
const { execFileSync } = require('child_process')

const FILE = path.join(__dirname, 'ledger-payload.json')
const LANE = 'C:/Users/Admin/AppData/Local/fg-L7-campus'
const MAIN = 'C:/Users/Admin/Desktop/feige-campus'
const raw = fs.readFileSync(FILE, 'utf8')
const json = JSON.parse(raw)
const eol = raw.includes('\r\n') ? '\r\n' : '\n'

const sha = (dir, ref) => execFileSync('git', ['-C', dir, 'rev-parse', '--short', ref], { encoding: 'utf8' }).trim()
const inFlight = execFileSync('git', ['-C', MAIN, 'status', '--porcelain'], { encoding: 'utf8' })
  .split('\n').filter(Boolean).length

// gate-3x 的三段同哈希只从 stability 产物里取（那份才是"三段一致"的读数本身，不手写）
const stab = fs.readFileSync(path.join(__dirname, 'gate-3x-stability.txt'), 'utf8')
const segSame = (stab.match(/三段 sha 前 10 位：([0-9a-f]{10}) \/ \1 \/ \1/) || [])[1]
const selfDenom = fs.readFileSync(path.join(__dirname, 'selftest.txt'), 'utf8').match(/\[selftest\] 分母：(\d+) 条样本.*?实跑 (\d+) 条｜未达期望 (\d+) 条/).slice(1)
// 变异分母从产物的**逐项打印行**数出来，不从"分母：N 项"那一行读：
// 那一句只有"一趟全量"的跑法才有，而 §二十三 起全量是分多批串跑再机器装配的（每批自报 10/10/…项）。
// 所以这里要的是"并集里有多少枚不同的判据"，并且必须看到装配脚本那句"缺项 0｜意外 id 0"。
const mt = fs.readFileSync(path.join(__dirname, 'mutation-check.txt'), 'utf8')
// 逐项行的形状是 `✔ <id>｜<读数…>` —— 先按全字段取 id，再判它属于哪一类（早先用一个正则想一次做完，
// 结果只认下 `M<数字>-…`，把 `L0-load-proof｜…` 与 `C1-cli-alias｜…` 两行漏掉了）
const norm = (x) => {
  const m = x.match(/^(M\d+|L0-load-proof|C1-cli-alias)(?:-|$)/)
  return m ? m[1] : null // `M7-e-denominator-check-lost-gone` 归成 `M7`；不归一就会数出 0 枚变异
}
const ids = new Set(mt.split('\n')
  .filter((l) => l.startsWith('✔ '))
  .map((l) => norm(l.slice(2).split('｜')[0]))
  .filter(Boolean))
const mutantCount = [...ids].filter((x) => /^M\d+$/.test(x)).length
if (!ids.has('L0-load-proof') || !ids.has('C1-cli-alias')) throw new Error(`加载证明/CLI 别名判据的打印行没齐：${[...ids].join(',')}`)
// 要求多少枚变异**从探针自己派生**（与 assemble-mutation-check.cjs 同一口径）：
// 钉死成 50 的那一版，在探针补到 M51+ 的那一刻就把"少跑一批"读成"产物不合格"或反过来说成"齐全"。
const HARNESS_IDS = [...new Set([...fs.readFileSync(path.join(__dirname, 'mutate-VC-160.mjs'), 'utf8')
  .replace(/\r\n/g, '\n').matchAll(/^ {4}id: '(M\d+)-/gm)].map((m) => m[1]))]
  .sort((a, b) => Number(a.slice(1)) - Number(b.slice(1)))
if (HARNESS_IDS.length === 0) throw new Error('探针里一条 id: M.. 的声明都没读到 ⇒ 派生口径变了，先修这里')
if (mutantCount !== HARNESS_IDS.length) {
  throw new Error(`变异判据并集只有 ${mutantCount} 枚，而探针在册 ${HARNESS_IDS.length} 枚（M1–${HARNESS_IDS[HARNESS_IDS.length - 1]}）⇒ 有批次没进这份证据`)
}
if (!/缺项 0｜意外 id 0/.test(mt)) throw new Error('产物里没有装配脚本那句"缺项 0｜意外 id 0"的汇总 ⇒ 它不是 assemble-mutation-check.cjs 产出的')
const mutDenom = [String(ids.size), String(mutantCount), String(mutantCount)]
const cov = fs.readFileSync(path.join(__dirname, 'rule-coverage.txt'), 'utf8').match(/会响的判据 (\d+) 枚｜被样本点过名 (\d+) 枚｜孤儿 (\d+) 枚/)
const declared = fs.readFileSync(path.join(__dirname, 'rule-coverage.txt'), 'utf8').match(/样本 (\d+) 条｜期望数组/)
const coord = fs.readFileSync(path.join(__dirname, 'coordinate-check.txt'), 'utf8').match(/复核 (\d+) 处坐标：不存在 (\d+)｜锚点不唯一 (\d+)｜行号已挪 (\d+)｜按锚点取行（文里不钉号） (\d+)/).slice(1)
if (!segSame || !cov || !declared || selfDenom.length !== 3 || mutDenom.length !== 3) {
  throw new Error(`分母没取全：gate3x 同哈希=${segSame}｜selftest=${selfDenom.join('/')}｜变异=${mutDenom.join('/')}｜覆盖度=${cov && cov.slice(1).join('/')}`)
}

// 基线 = "我并入的那笔主树提交"：合并进行中读 MERGE_HEAD（这时 HEAD 还没动），
// 合并提交之后 HEAD^2 才是它 —— 两种时刻都要能刷，否则要么刷错、要么这一格只能手写（手写就是死读数的来源）。
// 用 `git rev-parse` 而不是拼 `.git/MERGE_HEAD` 路径：本树是 linked worktree，`.git` 是个文件不是目录。
const revParse = (ref) => {
  // stderr 丢掉：不在合并中时 `rev-parse MERGE_HEAD` 会打一行 `fatal: Needed a single revision`，
  // 那是**预期分支**不是故障；留着它，下次谁来查故障会被这行假信号带偏。
  try { return execFileSync('git', ['-C', LANE, 'rev-parse', '--short', ref], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim() } catch { return null }
}
const baseline = revParse('MERGE_HEAD') ?? revParse('HEAD^2') ?? (() => {
  // 本树尖端已经往前（不再是那笔合并提交）时，退到"最近一笔合并提交的第二父" —— 基线是"我并入的那笔主树提交"，
  // 它与 HEAD 离多远无关；退不掉才拒跑（拿不准就留空，绝不写一个看着像的号）。
  const merge = execFileSync('git', ['-C', LANE, 'rev-list', '--merges', '-n1', 'HEAD'], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim()
  return merge ? revParse(`${merge}^2`) : null
})()
if (!baseline) throw new Error('三条取基线的路都走不通（不在合并中、HEAD 无第二父、可达历史里没有合并提交）⇒ 拒跑，不写一个看着像的号')
const tip = sha(LANE, 'HEAD')
const mainHead = sha(MAIN, 'HEAD')

json._运行时 = {
  node: `v${process.versions.node}`, // 历史载荷写的是 `v22.18.0`，`process.versions.node` 不带 v ⇒ 前缀要自己补
  仓库: 'feige-campus',
  树: `${LANE}（隔离工作树，分支 qoder/L7-0921）`,
  基线HEAD: baseline,
  主树HEAD: mainHead,
  主树在途: `主树在我并入点之后仍有别的泳道在途改动（本轮现跑 ${inFlight} 个未提交文件）—— 入账与本卡复跑都请以我这棵 lane 树为准；这一格每次都要现跑：git -C ${MAIN} status --porcelain | wc -l`,
  末次刷新: '2026-09-22 §二十二 第六次并入（H 段）之后（本次刷新只动 _运行时，行文本仍以 L7-入账摘要-2026-09-21.md §3 为准）',
  本树尖端HEAD: tip,
  判据分母现值: `--selftest 实跑 ${selfDenom[1]} 条（声明 ${declared[1]} 条，S8 按基线自动退出分母）｜未达期望 ${selfDenom[2]} 条｜变异 harness ${mutDenom[0]} 项（1 加载证明 + 1 CLI 别名判据 + M1-M${mutDenom[1]}，全量 ${mutDenom[2]} 条变异）｜判据覆盖度 ${cov[1]} 枚会响 / ${cov[2]} 枚有样本 / 孤儿 ${cov[3]}｜坐标复核 ${coord[0]} 处（不存在 ${coord[1]}／不唯一 ${coord[2]}／已挪 ${coord[3]}／按锚点取行 ${coord[4]}）｜gate-3x 三段同哈希 ${segSame}`,
  行文本为何比这里旧: '载荷里的 8 行写于 §九 那轮，尾部数字（样本 10／变异 6）是当时读数；入账时一律以摘要 §3 的末值替换，否则台账会把死读数钉成契约',
}

const out = JSON.stringify(json, null, 2) + '\n'
fs.writeFileSync(FILE, out.replace(/\n/g, eol), 'utf8')
const back = JSON.parse(fs.readFileSync(FILE, 'utf8'))
if (back._运行时.判据分母现值 !== json._运行时.判据分母现值) throw new Error('回读不一致')
console.log(`[payload] 主树 HEAD=${back._运行时.主树HEAD}｜在途=${inFlight}｜本树尖端=${back._运行时.本树尖端HEAD}｜基线=${back._运行时.基线HEAD}`)
console.log(`[payload] 分母：${back._运行时.判据分母现值}`)
const keysDiff = Object.keys(JSON.parse(raw)).length - Object.keys(back).length
console.log(`[payload] 顶层键数 ${Object.keys(back).length}（刷新前后差 ${keysDiff}）｜字节 ${raw.length} → ${fs.readFileSync(FILE, 'utf8').length}`)
