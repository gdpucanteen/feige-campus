// 重叠文件里"双方各加了什么"：比较两侧新增行的重合度。
// 重合度高 = 同一批补链动作被两边各做一遍；重合度低 = 两拨真的在写不同的东西。
// 口径硬边界：本脚本只看 `+` 行，**看不见删行与改行**，所以它不配下"随便取一边"的结论
// （一边新增 0 行时"子集"是空读数，照取会复活对方删掉的行——merge-coordination §5 实录）。
import { execFileSync } from 'node:child_process'

const LANE = 'C:/Users/Admin/Desktop/feige-campus-threads-ui'
const MAIN = 'C:/Users/Admin/Desktop/feige-campus'
const BASE = 'd7f96837'
const files = process.argv.slice(2)

function git(cwd, args) {
  return execFileSync('git', ['-C', cwd, ...args], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 })
}
function added(cwd, args) {
  const out = git(cwd, args)
  const list = []
  for (const line of out.split('\n')) {
    if (line.startsWith('+') && !line.startsWith('+++')) {
      const text = line.slice(1).trim()
      if (text.length > 0) list.push(text)
    }
  }
  return list
}

if (files.length === 0) {
  // 不带文件参数时空转、退出码还是 0——"什么都没打"长得像"没有重叠"，这是最坏的一种假干净。
  throw new Error('用法：node overlap-detail.mjs <文件1> [<文件2> …]（先跑 conflict-forecast.mjs 取交集清单）')
}

for (const file of files) {
  const lane = added(LANE, ['diff', '-U0', `${BASE}..fg-threads-ui`, '--', file])
  const main = added(MAIN, ['diff', '-U0', '--', file])
  // 主树未跟踪的文件 `git diff` 是 0 hunk（不是"没改"）：必须单独定罪，否则下一句"一行都没加"会替它撒了个更圆的谎。
  const mainStatus = git(MAIN, ['status', '--porcelain', '--', file]).slice(0, 2).trim()
  const mainSet = new Set(main)
  const laneSet = new Set(lane)
  const shared = lane.filter((line) => mainSet.has(line))
  const laneOnly = [...new Set(lane.filter((line) => !mainSet.has(line)))]
  const mainOnly = [...new Set(main.filter((line) => !laneSet.has(line)))]
  console.log(`\n### ${file}`)
  console.log(`  泳道新增 ${lane.length} 行 / 主树新增 ${main.length} 行 / 逐字相同 ${shared.length} 行（主树该文件 git 状态：${mainStatus || '干净'}）`)
  console.log(`  只有泳道加的关键行（前 3）：${laneOnly.slice(0, 3).map((l) => l.slice(0, 72)).join(' ⏎ ') || '（无）'}`)
  console.log(`  只有主树加的关键行（前 3）：${mainOnly.slice(0, 3).map((l) => l.slice(0, 72)).join(' ⏎ ') || '（无）'}`)
  // 判定只说"+ 行集合"能说的话：一边一行都没加时，"子集"是空读数（对方可能是纯删/纯改行），
  // 照着"取超集那一份"合会把别人删掉的行复活。见 merge-coordination §5 那条实录。
  const verdict = mainStatus === '??'
    ? '主树那份**未跟踪** ⇒ 本跑具对它失明（0 新增是瞎，不是没加）⇒ 用整文件 blob 逐字节比（先 tr -d \'\\r\'）'
    : (lane.length === 0 || main.length === 0
        ? '一边**一行都没加** ⇒ 子集判定不适用（可能是纯删/改行）⇒ 取哪一边要比整文件 blob 或走三方合并'
        : (laneOnly.length === 0 || mainOnly.length === 0
            ? '+ 行集合上一边是另一边的子集 ⇒ 同一批动作两边各做一遍（仍不含删改信息，别据此下"随便取一边"）'
            : '两边各有独有内容 ⇒ 合并必须人工读，不能 --theirs/--ours 一把梭'))
  console.log(`  判定：${verdict}`)
}
