// 重叠文件里"双方各加了什么"：比较两侧新增行的重合度。
// 重合度高 = 同一批补链动作被两边各做一遍（可任取一边）；重合度低 = 两拨真的在写不同的东西。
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

for (const file of files) {
  const lane = added(LANE, ['diff', '-U0', `${BASE}..fg-threads-ui`, '--', file])
  const main = added(MAIN, ['diff', '-U0', '--', file])
  const mainSet = new Set(main)
  const laneSet = new Set(lane)
  const shared = lane.filter((line) => mainSet.has(line))
  const laneOnly = [...new Set(lane.filter((line) => !mainSet.has(line)))]
  const mainOnly = [...new Set(main.filter((line) => !laneSet.has(line)))]
  console.log(`\n### ${file}`)
  console.log(`  泳道新增 ${lane.length} 行 / 主树新增 ${main.length} 行 / 逐字相同 ${shared.length} 行`)
  console.log(`  只有泳道加的关键行（前 3）：${laneOnly.slice(0, 3).map((l) => l.slice(0, 72)).join(' ⏎ ') || '（无）'}`)
  console.log(`  只有主树加的关键行（前 3）：${mainOnly.slice(0, 3).map((l) => l.slice(0, 72)).join(' ⏎ ') || '（无）'}`)
  console.log(`  判定：${laneOnly.length === 0 || mainOnly.length === 0 ? '一边是另一边的子集 ⇒ 取超集那一份就完事' : '两边各有独有内容 ⇒ 合并必须人工读，不能 --theirs/--ours 一把梭'}`)
}
