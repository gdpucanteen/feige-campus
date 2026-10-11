// 冲突预报：泳道那 15 个"主树也改过"的文件里，双方是否压在**同一块基线行段**上。
// 两侧都是对同一 base(d7f96837) 的编辑 ⇒ 用各自 diff 的基线侧区间(-a,b) 求交集，交集非空 = 真冲突候选。
import { execFileSync } from 'node:child_process'

const LANE = 'C:/Users/Admin/Desktop/feige-campus-threads-ui'
const MAIN = 'C:/Users/Admin/Desktop/feige-campus'
const BASE = 'd7f96837'

function git(cwd, args) {
  return execFileSync('git', ['-C', cwd, ...args], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 })
}

const laneFiles = git(LANE, ['diff', '--name-only', `${BASE}..fg-threads-ui`]).split('\n').filter(Boolean)
const mainDirty = git(MAIN, ['status', '--short']).split('\n')
  .map((line) => line.slice(3).trim())
  .filter(Boolean)
const overlap = laneFiles.filter((file) => mainDirty.includes(file))

function ranges(cwd, args) {
  const out = git(cwd, args)
  const list = []
  for (const match of out.matchAll(/^@@ -(\d+)(?:,(\d+))?/gm)) {
    const start = Number(match[1])
    const count = match[2] === undefined ? 1 : Number(match[2])
    list.push([start, start + Math.max(count, 1) - 1])
  }
  return list
}

let candidates = 0
console.log(`基线 ${BASE}；泳道改动 ${laneFiles.length} 个文件，主树未提交 ${mainDirty.length} 个，交集 ${overlap.length} 个\n`)
for (const file of overlap) {
  const lane = ranges(LANE, ['diff', '-U0', `${BASE}..fg-threads-ui`, '--', file])
  const main = ranges(MAIN, ['diff', '-U0', '--', file])
  const hits = []
  for (const [a1, a2] of lane) {
    for (const [b1, b2] of main) {
      if (a1 <= b2 && b1 <= a2) hits.push(`${Math.max(a1, b1)}-${Math.min(a2, b2)}`)
    }
  }
  // 主树那边还有"未跟踪新文件"：泳道里同名文件若已提交，则是 add/add 冲突
  const untracked = mainDirty.length > 0 && git(MAIN, ['ls-files', '--others', '--exclude-standard', file]).trim() !== ''
  const laneHas = git(LANE, ['ls-tree', '-r', '--name-only', 'fg-threads-ui', '--', file]).trim() !== ''
  const addAdd = untracked && laneHas
  if (hits.length > 0 || addAdd) candidates += 1
  const verdict = addAdd ? 'add/add（双方都新建了同名文件）'
    : hits.length > 0 ? `基线行段重叠 ${hits.slice(0, 6).join(', ')}${hits.length > 6 ? ` …共 ${hits.length} 处` : ''}`
      : '双方改的是不同行段 ⇒ 可自动合'
  console.log(`${hits.length > 0 || addAdd ? '⚠ ' : '· '} ${file}｜泳道 ${lane.length} 处 / 主树 ${main.length} 处｜${verdict}`)
}
console.log(`\n需要人工对齐的文件 ${candidates} / ${overlap.length}`)
