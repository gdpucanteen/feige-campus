/**
 * §77.1 的覆盖面读数：十一条列表路由对应的行 schema，在契约里各自有几枚 `required` 格。
 *
 * <p>读法与 IT 里的 `requiredCellsOf` 保持一致（同一套正则、同一处归一换行），这样"分母"这个词
 * 在两边指的是同一个东西。IT 只断言门槛（>60 个 格×行），绿树上读者拿不到计数——所以另开这支
 * 静态探针把分母打出来。
 *
 * 用法：node audit-evidence/task-11/w1-probe-77-denominator.mjs
 */
import { readFileSync } from 'node:fs'

const ROUTE_TO_ROW = [
  ['/users', 'AdminUserRecord'],
  ['/contents', 'AdminContentRecord'],
  ['/orders', 'AdminOrderRecord'],
  ['/boards', 'Board'],
  ['/announcements', 'Announcement'],
  ['/pages', 'PageTemplate'],
  ['/courses', 'Course'],
  ['/activities', 'Activity'],
  ['/ratings', 'Rating'],
  ['/feedback', 'Feedback'],
  ['/audit-logs', 'AuditLog'],
]

const SCHEMA_NAME = /^    (\w+):\s*$/
const REQUIRED_LINE = /^      required:\s*\[([^\]]*)]$/

const yaml = readFileSync('packages/api-contract/openapi.yaml', 'utf8').replace(/\r\n/g, '\n')
const bySchema = new Map()
let current = null
for (const line of yaml.split('\n')) {
  const name = SCHEMA_NAME.exec(line)
  if (name) {
    current = name[1]
    continue
  }
  const required = REQUIRED_LINE.exec(line)
  if (current && required && !bySchema.has(current)) {
    bySchema.set(current, required[1].split(',').map((cell) => cell.trim()).filter(Boolean))
  }
}

let total = 0
let missing = 0
for (const [route, row] of ROUTE_TO_ROW) {
  const cells = bySchema.get(row)
  if (!cells) {
    missing += 1
    console.log(`  读不到  ${route.padEnd(16)} → ${row}   <== 契约里没有这张行的 required 清单`)
    continue
  }
  total += cells.length
  console.log(`  ${String(cells.length).padStart(4)} 枚  ${route.padEnd(16)} → ${row}  [${cells.join(', ')}]`)
}
console.log(`\n十一张行的必发格合计 = ${total}；读不到清单的行 = ${missing}（必须为 0）`)
// 肯定性断言：只报"合计 52"不够——读法整体塌掉时同样得到一个数（0），所以抽查一枚逐格对死。
const board = bySchema.get('Board')
if (!board || board.join(',') !== 'id,name,state,sortIndex') {
  throw new Error(`抽查失败：Board 的 required 读成 ${JSON.stringify(board)}，读法已经不信`)
}
if (total < 40 || missing > 0) throw new Error(`分母不可信：合计 ${total}、读不到 ${missing}`)
console.log('[抽查] Board = id,name,state,sortIndex ⇒ 读法与 IT 同源，分母可信')
if (missing > 0) process.exit(1)
